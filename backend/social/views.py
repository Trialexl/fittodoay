from __future__ import annotations

import mimetypes
from datetime import date, timedelta
from decimal import Decimal

from django.db import transaction
from django.db.models import Q
from django.http import FileResponse, Http404
from django.shortcuts import get_object_or_404
from django.utils import timezone
from rest_framework import generics, status
from rest_framework.exceptions import PermissionDenied
from rest_framework.response import Response
from rest_framework.views import APIView

from accounts.models import User, UserProfile
from programs.models import DayTemplate, ProgramFolder
from workouts.models import WorkoutDay
from workouts.services import active_set_progress
from .models import Block, Follow, Publication, SocialNotification, WorkoutComment, WorkoutLike
from .services import blocked_ids, visible_days, friend_ids, notify_publication
from .pagination import (
    ChronologicalCursorPagination,
    FeedCursorPagination,
    SocialCursorPagination,
)
from .serializers import (
    AvatarUploadSerializer,
    CommentSerializer,
    FollowSerializer,
    NotificationSerializer,
    PrivacySerializer,
    PublicationSerializer,
    SocialUserSerializer,
    avatar_url,
    social_context,
)


def lock_pair(user, target_id):
    list(User.objects.select_for_update().filter(pk__in=[user.pk, target_id]).order_by("pk"))


def social_user_or_404(viewer, user_id):
    return get_object_or_404(
        User.objects.exclude(pk__in=blocked_ids(viewer)).select_related("profile"),
        pk=user_id,
        is_active=True,
        profile__isnull=False,
    )


def own_profile_or_404(request):
    profile = getattr(request.user, "profile", None)
    if profile is None:
        raise Http404
    return profile


def accepted_follow(follower, following) -> bool:
    return Follow.objects.filter(
        follower=follower, following=following, status=Follow.Status.ACCEPTED
    ).exists()


def visible_workout_or_404(user, day_id: int) -> WorkoutDay:
    return get_object_or_404(visible_days(user), pk=day_id)


def notify(recipient, actor, kind, workout=None, comment=None):
    if recipient.id == actor.id:
        return None
    return SocialNotification.objects.create(
        recipient=recipient,
        actor=actor,
        kind=kind,
        workout_day=workout,
        comment=comment,
    )


def tonnage(workout: WorkoutDay) -> float:
    total = Decimal("0")
    for item in workout.set_logs.all():
        if item.actual_weight is not None and item.actual_reps is not None:
            total += item.actual_weight * item.actual_reps
    return float(total)


def workout_names(workout: WorkoutDay):
    folder = ProgramFolder.objects.filter(id__in=workout.source_folder_ids).first()
    template = DayTemplate.objects.filter(id__in=workout.source_template_ids).first()
    if not template:
        first_log = workout.set_logs.select_related(
            "template_exercise__template__folder"
        ).first()
        if first_log and first_log.template_exercise:
            template = first_log.template_exercise.template
            folder = template.folder
    return (folder.name if folder else None, template.name if template else None)


def workout_muscles(workout: WorkoutDay):
    names = set()
    logs = workout.set_logs.select_related(
        "template_exercise__exercise"
    ).prefetch_related("template_exercise__exercise__muscles")
    for log in logs:
        if log.template_exercise and log.template_exercise.exercise:
            for muscle in log.template_exercise.exercise.muscles.all():
                names.add(muscle.name_ru or muscle.name_en)
    return sorted(names)


def exercise_name(item):
    movement = item.template_exercise
    if not movement:
        return None
    if movement.custom_exercise:
        return movement.custom_exercise.name
    return str(movement.exercise) if movement.exercise else None


def workout_card(workout: WorkoutDay, context, include_sets=False):
    request = context["request"]
    own = request.user.pk == workout.user_id
    post = getattr(workout, "publication", None)
    if post is None:
        prefs = getattr(workout.user, "profile", None)
        post = Publication(show_weights=bool(prefs and prefs.show_weights), show_tonnage=bool(prefs and prefs.show_tonnage))
    expected, recorded = active_set_progress(workout)
    percent = (
        round(100 * len(recorded) / len(expected))
        if expected
        else (100 if workout.status == WorkoutDay.Status.COMPLETED else 0)
    )
    exercises = {
        log.template_exercise_id
        for log in workout.set_logs.all()
        if log.template_exercise_id
    }
    program_name, day_name = workout_names(workout)
    data = {
        "id": workout.id,
        "owner": SocialUserSerializer(workout.user, context=context).data,
        "date": workout.date,
        "program_name": program_name,
        "day_name": day_name,
        "completion_percent": percent,
        "exercise_count": len(exercises),
        "set_count": workout.set_logs.count(),
        **PublicationSerializer(post).data,
        "published": post.published,
        "duration_minutes": None,
        "tonnage": tonnage(workout) if own or post.show_tonnage else None,
        "muscles": workout_muscles(workout),
        "like_count": workout.social_likes.exclude(user_id__in=blocked_ids(request.user)).count(),
        "comment_count": workout.social_comments.exclude(user_id__in=blocked_ids(request.user)).count(),
        "liked_by_me": workout.social_likes.filter(user=request.user).exists(),
    }
    if include_sets:
        data["sets"] = [
            {
                "id": item.id,
                "set_index": item.set_index,
                "actual_reps": item.actual_reps,
                "actual_weight": (
                    float(item.actual_weight)
                    if (own or post.show_weights) and item.actual_weight is not None
                    else None
                ),
                "actual_time": item.actual_time,
                "exercise_name": exercise_name(item),
            }
            for item in workout.set_logs.select_related(
                "template_exercise__exercise", "template_exercise__custom_exercise"
            )
        ]
    return data


class SocialListView(generics.ListAPIView):
    user_id_field = "pk"

    def get_serializer(self, *args, **kwargs):
        if args and kwargs.get("many"):
            ids = (getattr(item, self.user_id_field) for item in args[0])
            kwargs["context"] = social_context(self.request, ids)
        return super().get_serializer(*args, **kwargs)


class UserSearchView(SocialListView):
    serializer_class = SocialUserSerializer
    pagination_class = SocialCursorPagination

    def get_queryset(self):
        query = self.request.query_params.get("q", "").strip()
        if len(query) < 3:
            return User.objects.none()
        return (
            User.objects.filter(
                Q(profile__display_name__icontains=query)
                | Q(profile__nickname__icontains=query),
                is_active=True,
            )
            .exclude(profile__display_name__contains="@")
            .exclude(id=self.request.user.id)
            .exclude(pk__in=blocked_ids(self.request.user))
            .select_related("profile")
            .order_by("-id")
        )

    def list(self, request, *args, **kwargs):
        if len(request.query_params.get("q", "").strip()) < 3:
            return Response(
                {"detail": "q must contain at least 3 characters"}, status=400
            )
        return super().list(request, *args, **kwargs)


class ProfileDetailView(APIView):
    def get(self, request, user_id):
        user = social_user_or_404(request.user, user_id)
        data = SocialUserSerializer(
            user, context=social_context(request, [user.pk])
        ).data
        data["workout_visibility"] = user.profile.workout_visibility
        completed = visible_days(request.user).filter(user=user)
        own = request.user.pk == user.pk
        if own or completed.exists() or (data["is_following"] and (
            data["workout_visibility"] == "followers" or
            (data["workout_visibility"] == "friends" and data["follows_me"]))):
            data["stats"] = self.stats(user, completed, own, request.user)
        return Response(data)

    def stats(self, user, completed, own, viewer):
        today = timezone.localdate()
        days = list(completed.prefetch_related("set_logs"))
        def volume(period):
            recent = [day for day in days if day.date >= today - timedelta(days=period-1)]
            if not own and (not recent or any(not day.publication.show_tonnage for day in recent)):
                return None
            return sum(tonnage(day) for day in recent)
        dates = {day.date for day in days}
        streak = 0
        latest = max(dates) if dates else None
        cursor = latest if latest in {today, today - timedelta(days=1)} else None
        while cursor and cursor in dates:
            streak += 1
            cursor -= timedelta(days=1)
        return {
            "workouts_count": len(days),
            "streak": streak,
            "current_streak": streak,
            "followers_count": Follow.objects.filter(
                following=user, status=Follow.Status.ACCEPTED
            ).count(),
            "following_count": Follow.objects.filter(
                follower=user, status=Follow.Status.ACCEPTED
            ).count(),
            "likes_received": WorkoutLike.objects.filter(
                workout_day__in=completed
            ).exclude(user_id__in=blocked_ids(viewer)).count(),
            "tonnage_7d": volume(7),
            "tonnage_30d": volume(30),
        }


def notify_friendship(link):
    if link.status == Follow.Status.ACCEPTED and accepted_follow(link.following, link.follower):
        notify(link.follower, link.following, SocialNotification.Kind.FRIEND)
        notify(link.following, link.follower, SocialNotification.Kind.FRIEND)


class FollowView(APIView):
    @transaction.atomic
    def post(self, request, user_id):
        lock_pair(request.user, user_id)
        target = social_user_or_404(request.user, user_id)
        if target.id == request.user.id:
            return Response({"detail": "Users cannot follow themselves."}, status=400)
        desired = (
            Follow.Status.ACCEPTED
            if target.profile.follow_policy == UserProfile.FollowPolicy.OPEN
            else Follow.Status.PENDING
        )
        follow, created = Follow.objects.get_or_create(
            follower=request.user, following=target, defaults={"status": desired}
        )
        if created:
            notify(target, request.user, SocialNotification.Kind.FOLLOW)
            notify_friendship(follow)
        return Response({"id": follow.id, "status": follow.status})

    def delete(self, request, user_id):
        follow = get_object_or_404(Follow, follower=request.user, following_id=user_id)
        follow.delete()
        return Response(status=status.HTTP_204_NO_CONTENT)


class FollowListView(SocialListView):
    serializer_class = SocialUserSerializer
    pagination_class = SocialCursorPagination
    direction = "followers"

    def get_queryset(self):
        if self.direction == "followers":
            ids = Follow.objects.filter(
                following=self.request.user, status=Follow.Status.ACCEPTED
            ).values("follower_id")
        else:
            ids = Follow.objects.filter(
                follower=self.request.user, status=Follow.Status.ACCEPTED
            ).values("following_id")
        return User.objects.filter(id__in=ids).select_related("profile").order_by("-id")


class FriendsView(FollowListView):
    def get_queryset(self):
        return super().get_queryset().filter(follower_links__follower=self.request.user, follower_links__status=Follow.Status.ACCEPTED)


class RemoveFollowerView(APIView):
    def delete(self, request, user_id):
        get_object_or_404(Follow, following=request.user, follower_id=user_id, status=Follow.Status.ACCEPTED).delete()
        return Response(status=204)


class FollowingListView(FollowListView):
    direction = "following"


class FollowRequestListView(SocialListView):
    user_id_field = "follower_id"
    serializer_class = FollowSerializer
    pagination_class = SocialCursorPagination

    def get_queryset(self):
        return (
            Follow.objects.filter(
                following=self.request.user, status=Follow.Status.PENDING
            )
            .select_related("follower", "follower__profile")
            .order_by("-id")
        )


class FollowRequestActionView(APIView):
    action = "accept"

    @transaction.atomic
    def post(self, request, follow_id):
        follow = get_object_or_404(
            Follow.objects.select_for_update(),
            id=follow_id,
            following=request.user,
            status=Follow.Status.PENDING,
        )
        if self.action == "reject":
            follow.delete()
            return Response(status=status.HTTP_204_NO_CONTENT)
        follow.status = Follow.Status.ACCEPTED
        follow.save(update_fields=["status", "updated_at"])
        notify_friendship(follow)
        notify(follow.follower, request.user, SocialNotification.Kind.REQUEST_ACCEPTED)
        return Response({"id": follow.id, "status": follow.status})


class FollowRequestRejectView(FollowRequestActionView):
    action = "reject"


class FeedView(APIView):
    mine = False
    pagination_class = FeedCursorPagination

    def get(self, request):
        queryset = visible_days(request.user)
        if self.mine:
            queryset = queryset.filter(user=request.user, publication__published=True)
        else:
            queryset = queryset.exclude(user=request.user)
        queryset = queryset.prefetch_related("set_logs", "social_likes", "social_comments").order_by("-date", "-id")
        paginator = self.pagination_class()
        page = paginator.paginate_queryset(queryset, request, view=self)
        context = social_context(request, (day.user_id for day in page))
        return paginator.get_paginated_response(
            [workout_card(item, context) for item in page]
        )


class WorkoutDetailView(APIView):
    def get(self, request, day_id):
        day = visible_workout_or_404(request.user, day_id)
        return Response(workout_card(day, social_context(request, [day.user_id]), True))


class WorkoutLikeView(APIView):
    def post(self, request, day_id):
        workout = visible_workout_or_404(request.user, day_id)
        if workout.user_id == request.user.id:
            return Response(
                {"detail": "Users cannot like their own workout."}, status=400
            )
        like, created = WorkoutLike.objects.get_or_create(
            user=request.user, workout_day=workout
        )
        if created:
            notify(
                workout.user,
                request.user,
                SocialNotification.Kind.LIKE,
                workout=workout,
            )
        return Response({"liked": True}, status=201 if created else 200)

    def delete(self, request, day_id):
        workout = visible_workout_or_404(request.user, day_id)
        get_object_or_404(WorkoutLike, user=request.user, workout_day=workout).delete()
        return Response(status=status.HTTP_204_NO_CONTENT)


def require_comments(day):
    post = getattr(day, "publication", None)
    if not post or not post.published or not post.comments_enabled:
        raise PermissionDenied("Комментарии отключены.")


class WorkoutCommentListCreateView(APIView):
    pagination_class = ChronologicalCursorPagination

    def get(self, request, day_id):
        workout = visible_workout_or_404(request.user, day_id)
        queryset = workout.social_comments.exclude(user_id__in=blocked_ids(request.user)).select_related(
            "user", "user__profile"
        ).order_by("created_at", "id")
        paginator = self.pagination_class()
        page = paginator.paginate_queryset(queryset, request, view=self)
        return paginator.get_paginated_response(
            CommentSerializer(
                page,
                many=True,
                context=social_context(request, (c.user_id for c in page)),
            ).data
        )

    def post(self, request, day_id):
        workout = visible_workout_or_404(request.user, day_id)
        require_comments(workout)
        serializer = CommentSerializer(data=request.data, context={"request": request})
        serializer.is_valid(raise_exception=True)
        comment = serializer.save(user=request.user, workout_day=workout)
        notify(
            workout.user,
            request.user,
            SocialNotification.Kind.COMMENT,
            workout=workout,
            comment=comment,
        )
        return Response(
            CommentSerializer(
                comment, context=social_context(request, [request.user.pk])
            ).data,
            status=201,
        )


class CommentDeleteView(APIView):
    def comment(self, request, comment_id, moderate=False):
        allowed = Q(user=request.user)
        if moderate:
            allowed |= Q(workout_day__user=request.user)
        return get_object_or_404(
            WorkoutComment.objects.select_related("workout_day__publication").exclude(user_id__in=blocked_ids(request.user)),
            allowed, workout_day__in=visible_days(request.user), pk=comment_id,
        )

    def patch(self, request, comment_id):
        comment = self.comment(request, comment_id)
        require_comments(comment.workout_day)
        serializer = CommentSerializer(comment, data=request.data, context=social_context(request, [comment.user_id]))
        serializer.is_valid(raise_exception=True)
        serializer.save()
        return Response(serializer.data)

    def delete(self, request, comment_id):
        self.comment(request, comment_id, moderate=True).delete()
        return Response(status=204)


def visible_notifications(user):
    return SocialNotification.objects.filter(recipient=user).exclude(actor_id__in=blocked_ids(user)).filter(
        ~Q(kind="workout") | Q(actor_id__in=friend_ids(user.pk), workout_day__in=visible_days(user))
    )


class NotificationListView(APIView):
    def get(self, request):
        queryset = visible_notifications(request.user).select_related("actor", "actor__profile").exclude(kind="like", workout_day__isnull=True)
        likes = queryset.filter(kind="like").order_by("-id")
        grouped = {}
        for row in likes:
            grouped.setdefault(row.workout_day_id, row)
        rows = list(grouped.values()) + list(queryset.exclude(kind="like").order_by("-id"))
        rows.sort(key=lambda row: row.id, reverse=True)
        cursor = SocialCursorPagination()
        page_size = cursor.get_page_size(request)
        offset = request.query_params.get("cursor")
        if offset:
            try:
                rows = [row for row in rows if row.id < int(offset)]
            except (TypeError, ValueError):
                rows = []
        page = rows[:page_size]
        for row in page:
            if row.kind == "like":
                members = likes.filter(workout_day_id=row.workout_day_id)
                row.group_count = members.count()
                row.is_read = not members.filter(is_read=False).exists()
        from rest_framework.response import Response
        data = NotificationSerializer(page, many=True, context=social_context(request, (n.actor_id for n in page))).data
        next_cursor = str(page[-1].id) if len(rows) > page_size and page else None
        response = Response({"next": (request.build_absolute_uri(f"?cursor={next_cursor}") if next_cursor else None), "previous": None, "results": list(data)})
        response.data["unread_count"] = sum(1 for _ in rows_unread(visible_notifications(request.user)))
        return response


class NotificationReadView(APIView):
    def post(self, request):
        queryset = visible_notifications(request.user)
        if request.data.get("all") is True:
            queryset.update(is_read=True)
        else:
            ids = request.data.get("ids")
            if not isinstance(ids, list):
                return Response({"detail": "ids or all=true is required"}, status=400)
            likes = Q(kind="like", workout_day__isnull=False)
            see_groups = Q(kind="like", workout_day_id__in=queryset.filter(likes, id__in=ids).values("workout_day_id"))
            queryset.filter(see_groups | Q(id__in=ids)).update(is_read=True)
        return Response({"unread_count": sum(1 for row in rows_unread(visible_notifications(request.user)))})


def rows_unread(queryset):
    like_days = set()
    for row in queryset.filter(is_read=False).order_by("-id"):
        if row.kind == "like":
            if row.workout_day_id in like_days:
                continue
            like_days.add(row.workout_day_id)
        yield row


class AvatarView(APIView):
    def post(self, request):
        serializer = AvatarUploadSerializer(data=request.data)
        serializer.is_valid(raise_exception=True)
        avatar = serializer.validated_data["avatar"]
        profile = own_profile_or_404(request)
        if profile.avatar:
            profile.avatar.delete(save=False)
        profile.avatar = avatar
        profile.save(update_fields=["avatar"])
        return Response({"avatar_url": avatar_url(request.user, request)})

    def delete(self, request):
        profile = own_profile_or_404(request)
        if profile.avatar:
            profile.avatar.delete(save=False)
            profile.avatar = None
            profile.save(update_fields=["avatar"])
        return Response(status=status.HTTP_204_NO_CONTENT)


class AvatarDetailView(APIView):
    def get(self, request, user_id):
        user = social_user_or_404(request.user, user_id)
        if not user.profile.avatar:
            raise Http404
        content_type = (
            mimetypes.guess_type(user.profile.avatar.name)[0]
            or "application/octet-stream"
        )
        response = FileResponse(user.profile.avatar.open("rb"), content_type=content_type)
        response["Cache-Control"] = "private, no-store"
        return response


class PrivacyView(APIView):
    def get(self, request):
        return Response(PrivacySerializer(get_object_or_404(UserProfile, user=request.user)).data)

    @transaction.atomic
    def patch(self, request):
        serializer = PrivacySerializer(
            get_object_or_404(UserProfile.objects.select_for_update(), user=request.user), data=request.data, partial=True
        )
        serializer.is_valid(raise_exception=True)
        request.user.profile = serializer.save()
        return Response(serializer.data)

class PublicationsView(FeedView):
    mine = True


class PublicationView(APIView):
    def day(self, request, day_date, lock=False):
        try:
            target = date.fromisoformat(day_date)
        except ValueError:
            raise Http404
        if target.isoformat() != day_date:
            raise Http404
        days = WorkoutDay.objects.filter(user=request.user, status__in=WorkoutDay.FINISHED_STATUSES)
        if lock:
            days = days.select_for_update()
        return get_object_or_404(days, date=target)

    def get(self, request, day_date):
        day = self.day(request, day_date)
        return Response(workout_card(day, social_context(request, [day.user_id]), True))

    @transaction.atomic
    def put(self, request, day_date):
        day = self.day(request, day_date, lock=True)
        get_object_or_404(UserProfile.objects.select_for_update(), user=request.user)
        serializer = PublicationSerializer(data=request.data)
        serializer.is_valid(raise_exception=True)
        values = serializer.validated_data
        was_shared = Publication.objects.filter(workout_day=day, published=True).exists()
        post, _ = Publication.objects.update_or_create(workout_day=day, defaults={**values, "legacy": False, "published": values["audience"] != "nobody"})
        if post.published and not was_shared:
            notify_publication(day)
        return self.get(request, day_date)

    @transaction.atomic
    def delete(self, request, day_date):
        day = self.day(request, day_date, lock=True)
        Publication.objects.filter(workout_day=day).update(published=False)
        return Response(status=204)

class BlockedView(SocialListView):
    serializer_class = SocialUserSerializer
    pagination_class = SocialCursorPagination

    def get_queryset(self):
        return User.objects.filter(blocked_by__owner=self.request.user).select_related("profile")


class BlockView(APIView):
    @transaction.atomic
    def post(self, request, user_id):
        if request.user.pk == user_id:
            return Response({"detail":"Нельзя заблокировать себя."}, status=400)
        lock_pair(request.user, user_id)
        target = get_object_or_404(User, pk=user_id, is_active=True, profile__isnull=False)
        Block.objects.get_or_create(owner=request.user, target=target)
        Follow.objects.filter(Q(follower=request.user, following=target) | Q(follower=target, following=request.user)).delete()
        return Response(status=204)

    def delete(self, request, user_id):
        Block.objects.filter(owner=request.user, target_id=user_id).delete()
        return Response(status=204)
