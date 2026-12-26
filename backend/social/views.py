from __future__ import annotations

import mimetypes
from datetime import date, timedelta
from decimal import Decimal

from django.db import transaction
from django.db.models import Count, F, Prefetch, Q, Sum, prefetch_related_objects
from django.http import FileResponse, Http404, HttpResponse
from django.shortcuts import get_object_or_404
from django.urls import reverse
from django.utils import timezone
from rest_framework import generics, status
from rest_framework.exceptions import PermissionDenied
from rest_framework.response import Response
from rest_framework.views import APIView

from accounts.models import User, UserProfile
from programs.models import DayTemplate, ProgramFolder
from workouts.models import WorkoutDay, WorkoutSetLog
from workouts.services import active_set_progress
from .models import (
    Block, Follow, Publication, PublicationPhoto, SocialNotification, WorkoutComment,
    WorkoutFire, WorkoutLike,
)
from .records import best_sets, record_data
from .widget import exercise_name, owner_recommendations, previous_sessions, social_widget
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


def workout_names(days):
    folders = list(ProgramFolder.objects.filter(
        pk__in={pk for d in days for pk in d.source_folder_ids}
    ).values_list("pk", "user_id", "name"))
    templates = list(DayTemplate.objects.filter(
        pk__in={pk for d in days for pk in d.source_template_ids}
    ).values_list("pk", "folder__user_id", "name"))
    result = {}
    for day in days:
        folder = next((name for pk, uid, name in folders
                       if uid == day.user_id and pk in day.source_folder_ids), None)
        template = next((name for pk, uid, name in templates
                         if uid == day.user_id and pk in day.source_template_ids), None)
        result[day.pk] = (folder, template)
    missing = {day.pk: day.user_id for day in days if not result[day.pk][1]}
    fallback = WorkoutSetLog.objects.filter(workout_day_id__in=missing).values_list(
        "workout_day_id", "template_exercise__template__folder__user_id",
        "template_exercise__template__folder__name", "template_exercise__template__name",
    )
    for pk, uid, folder, template in fallback:
        if missing.pop(pk, None) == uid and uid is not None:
            result[pk] = (folder, template)
    return result


def workout_muscles(workout: WorkoutDay):
    names = set()
    for log in workout.set_logs.all():
        if log.template_exercise and log.template_exercise.exercise:
            for muscle in log.template_exercise.exercise.muscles.all():
                names.add(muscle.name_ru or muscle.name_en)
    return sorted(names)


def ordered_set_logs(workout: WorkoutDay):
    """Keep recorded sets in the exercise order of that workout's saved plan."""
    logs = list(workout.set_logs.all())
    plan_order = {}
    for folder in (workout.plan_snapshot or {}).get("folders", []):
        for template in folder.get("templates", []):
            for exercise in template.get("exercises", []):
                teid = exercise.get("template_exercise_id")
                if teid is not None and teid not in plan_order:
                    plan_order[teid] = len(plan_order)

    def position(item):
        teid = item.template_exercise_id
        if teid in plan_order:
            return (0, plan_order[teid], 0, 0, item.set_index, item.pk)
        movement = item.template_exercise
        # Older days without a snapshot retain their template ordering; logs
        # for exercises no longer present in the plan come last.
        return (
            1,
            getattr(movement, "sort_order", 0) or 0,
            getattr(movement, "template_id", 0) or 0,
            teid or 0,
            item.set_index,
            item.pk,
        )

    return sorted(logs, key=position)


def card_context(request, days, *, feed=False):
    comments = WorkoutComment.objects.exclude(user_id__in=blocked_ids(request.user)).select_related(
        "user__profile"
    ).order_by("-created_at", "-id")
    logs = WorkoutSetLog.objects.select_related(
        "template_exercise__exercise", "template_exercise__custom_exercise"
    ).defer("template_exercise__exercise__embedding").prefetch_related("template_exercise__exercise__muscles")
    prefetch_related_objects(
        days, Prefetch("social_comments", queryset=comments[:1], to_attr="latest"),
        Prefetch("set_logs", queryset=logs),
    )
    ids = {day.user_id for day in days}
    ids.update(comment.user_id for day in days for comment in day.latest)
    context = social_context(request, ids)
    records = {}
    visible = visible_days(request.user).filter(user_id__in={d.user_id for d in days})
    record_days = visible
    if feed or (days and getattr(days[0], "publication", None) and days[0].publication.published):
        record_days = visible.filter(publication__published=True, publication__show_weights=True)
    for row in best_sets(record_days, request.user, [d.pk for d in days]):
        records.setdefault(row["workout_day_id"], record_data(row))
    context["records"] = records
    context["names"] = workout_names(days)
    day_ids = [d.pk for d in days]
    context["photos"] = set(PublicationPhoto.objects.filter(
        publication__workout_day_id__in=day_ids
    ).values_list("publication__workout_day_id", flat=True))
    # Compact cards need history only when comparison bars can be displayed.
    candidates = days if not feed else [
        day for day in days if day.pk not in context["photos"]
        and day.publication.show_weights and day.publication.show_tonnage
    ]
    context["previous"] = previous_sessions(candidates, visible)
    for key, model in (("likes", WorkoutLike), ("fires", WorkoutFire), ("comments", WorkoutComment)):
        totals = model.objects.filter(workout_day_id__in=day_ids).exclude(
            user_id__in=blocked_ids(request.user)
        ).values("workout_day_id").annotate(
            total=Count("pk"), mine=Count("pk", filter=Q(user=request.user)),
        ).order_by()
        context[key] = {row["workout_day_id"]: (row["total"], bool(row["mine"])) for row in totals}
    return context


def workout_card(workout: WorkoutDay, context, include_sets=False):
    request = context["request"]
    own = request.user.pk == workout.user_id
    post = getattr(workout, "publication", None)
    if post is None:
        prefs = getattr(workout.user, "profile", None)
        post = Publication(show_weights=bool(prefs and prefs.show_weights), show_tonnage=bool(prefs and prefs.show_tonnage))
    draft = own and not post.published
    weights = draft or post.show_weights
    logs = ordered_set_logs(workout) if include_sets else list(workout.set_logs.all())
    expected, recorded = active_set_progress(
        workout, recorded={(log.template_exercise_id, log.set_index) for log in logs}
    )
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
    program_name, day_name = context["names"][workout.pk]
    likes, liked = context["likes"].get(workout.pk, (0, False))
    fires, fired = context["fires"].get(workout.pk, (0, False))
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
        "photo_url": request.build_absolute_uri(reverse("social:workout-photo", args=[workout.pk]))
        if workout.pk in context["photos"] else None,
        "record": context["records"].get(workout.pk) if weights else None,
        "widget": None if not include_sets and workout.pk in context["photos"] else social_widget(
            workout, logs, expected, recorded, post, include_sets, context["previous"].get(workout.pk),
        ),
        "duration_minutes": None,
        "tonnage": tonnage(workout) if draft or post.show_tonnage else None,
        "muscles": workout_muscles(workout),
        "fire_count": fires,
        "fired_by_me": fired,
        "like_count": likes,
        "latest_comment": CommentSerializer(workout.latest[0], context=context).data if workout.latest else None,
        "comment_count": context["comments"].get(workout.pk, (0, False))[0],
        "liked_by_me": liked,
    }
    if include_sets:
        data["sets"] = [
            {
                "id": item.id,
                "set_index": item.set_index,
                "actual_reps": item.actual_reps,
                "actual_weight": (
                    float(item.actual_weight)
                    if weights and item.actual_weight is not None
                    else None
                ),
                "actual_time": item.actual_time,
                "exercise_name": exercise_name(item),
            }
            for item in logs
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
        days = list(completed.values("date", "publication__show_tonnage").annotate(
            set_count=Count("set_logs"),
            volume=Sum(F("set_logs__actual_weight") * F("set_logs__actual_reps")),
        ).order_by("date"))

        def volume(period):
            recent = [day for day in days if day["date"] >= today - timedelta(days=period-1)]
            if not own and (not recent or any(not day["publication__show_tonnage"] for day in recent)):
                return None
            return sum(float(day["volume"] or 0) for day in recent)

        dates = {day["date"] for day in days}
        weeks = {d - timedelta(days=d.weekday()) for d in dates if d <= today}
        week = today - timedelta(days=today.weekday())
        if week not in weeks:
            week -= timedelta(weeks=1)
        weekly_streak = 0
        while week in weeks:
            weekly_streak += 1
            week -= timedelta(weeks=1)
        streak = 0
        latest = max(dates) if dates else None
        cursor = latest if latest in {today, today - timedelta(days=1)} else None
        while cursor and cursor in dates:
            streak += 1
            cursor -= timedelta(days=1)
        return {
            "activity": [
                {"date": day["date"], "set_count": day["set_count"]}
                for day in days if today - timedelta(days=83) <= day["date"] <= today
            ],
            "records": [
                {**record_data(row), "date": row["workout_day__date"]}
                for row in best_sets(completed, viewer)[:3]
            ],
            "weekly_streak": weekly_streak,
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


class ShareableView(APIView):
    def get(self, request):
        days = WorkoutDay.objects.filter(
            user=request.user, status__in=WorkoutDay.FINISHED_STATUSES
        ).select_related("publication")
        paginator = FeedCursorPagination()
        page = paginator.paginate_queryset(days, request, view=self)
        rows = []
        names = workout_names(page)
        for day in page:
            program, name = names[day.pk]
            rows.append({
                "id": day.pk, "date": day.date, "day_name": name, "program_name": program,
                "published": bool(hasattr(day, "publication") and day.publication.published),
            })
        return paginator.get_paginated_response(rows)


class FeedView(APIView):
    mine = False
    pagination_class = FeedCursorPagination

    def get(self, request, user_id=None):
        queryset = visible_days(request.user).filter(publication__published=True)
        if user_id is not None:
            owner = social_user_or_404(request.user, user_id)
            queryset = queryset.filter(user=owner)
        elif self.mine:
            queryset = queryset.filter(user=request.user)
        queryset = queryset.order_by("-date", "-id")
        paginator = self.pagination_class()
        page = paginator.paginate_queryset(queryset, request, view=self)
        context = card_context(request, page, feed=True)
        return paginator.get_paginated_response(
            [workout_card(item, context) for item in page]
        )


class WorkoutPhotoView(APIView):
    def get(self, request, day_id):
        photo = get_object_or_404(
            PublicationPhoto, publication__workout_day__in=visible_days(request.user).filter(pk=day_id)
        )
        response = HttpResponse(bytes(photo.jpeg), content_type="image/jpeg")
        response["Cache-Control"] = "private, no-store"
        return response


class WorkoutDetailView(APIView):
    def get(self, request, day_id):
        day = visible_workout_or_404(request.user, day_id)
        card = workout_card(day, card_context(request, [day]), True)
        if day.user_id == request.user.pk and card["show_weights"]:
            card["widget"]["recommendations"] = owner_recommendations(day)
        return Response(card)


class WorkoutFireView(APIView):
    def post(self, request, day_id):
        return self.react(request, day_id, True)

    def delete(self, request, day_id):
        return self.react(request, day_id, False)

    def react(self, request, day_id, fired):
        day = visible_workout_or_404(request.user, day_id)
        if day.user_id == request.user.pk:
            return Response({"detail": "Нельзя оценить свою тренировку."}, status=400)
        created = False
        if fired:
            _, created = WorkoutFire.objects.get_or_create(user=request.user, workout_day=day)
        else:
            day.social_fires.filter(user=request.user).delete()
        count = day.social_fires.exclude(user_id__in=blocked_ids(request.user)).count()
        return Response({"fired": fired, "fire_count": count}, status=201 if created else 200)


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
        return Response(workout_card(day, card_context(request, [day]), True))

    @transaction.atomic
    def put(self, request, day_date):
        day = self.day(request, day_date, lock=True)
        get_object_or_404(UserProfile.objects.select_for_update(), user=request.user)
        serializer = PublicationSerializer(data=request.data)
        serializer.is_valid(raise_exception=True)
        values = serializer.validated_data.copy()
        photo = values.pop("photo_base64", None)
        was_shared = Publication.objects.filter(workout_day=day, published=True).exists()
        post, _ = Publication.objects.update_or_create(workout_day=day, defaults={**values, "legacy": False, "published": values["audience"] != "nobody"})
        if "photo_base64" in serializer.validated_data:
            if photo is None:
                PublicationPhoto.objects.filter(publication=post).delete()
            else:
                PublicationPhoto.objects.update_or_create(publication=post, defaults={"jpeg": photo})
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
