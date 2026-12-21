from __future__ import annotations

import mimetypes
from datetime import timedelta
from decimal import Decimal

from django.db import transaction
from django.db.models import Q
from django.http import FileResponse, Http404
from django.shortcuts import get_object_or_404
from django.utils import timezone
from rest_framework import generics, status
from rest_framework.response import Response
from rest_framework.views import APIView

from accounts.models import User, UserProfile
from programs.models import DayTemplate, ProgramFolder
from workouts.models import WorkoutDay
from workouts.services import active_set_progress
from .models import Follow, SocialNotification, WorkoutComment, WorkoutLike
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
    SocialUserSerializer,
    avatar_url,
    social_context,
)


def social_user_or_404(user_id):
    return get_object_or_404(
        User.objects.select_related("profile"),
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


def can_view_workout(user, workout: WorkoutDay) -> bool:
    if workout.user_id == user.id:
        return True
    return (
        workout.user.is_active
        and hasattr(workout.user, "profile")
        and workout.user.profile.workout_visibility
        == UserProfile.WorkoutVisibility.FOLLOWERS
        and accepted_follow(user, workout.user)
    )


def visible_workout_or_404(user, day_id: int) -> WorkoutDay:
    workout = get_object_or_404(
        WorkoutDay.objects.select_related("user", "user__profile"),
        id=day_id,
        status__in=WorkoutDay.FINISHED_STATUSES,
    )
    if not can_view_workout(user, workout):
        raise Http404
    return workout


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
        "tonnage": tonnage(workout),
        "muscles": workout_muscles(workout),
        "like_count": workout.social_likes.count(),
        "comment_count": workout.social_comments.count(),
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
                    if item.actual_weight is not None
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
        user = social_user_or_404(user_id)
        data = SocialUserSerializer(
            user, context=social_context(request, [user.pk])
        ).data
        data["workout_visibility"] = user.profile.workout_visibility
        if request.user.pk == user.pk or (
            data["is_following"]
            and user.profile.workout_visibility
            == UserProfile.WorkoutVisibility.FOLLOWERS
        ):
            data["stats"] = self.stats(user)
        return Response(data)

    def stats(self, user):
        completed = WorkoutDay.objects.filter(
            user=user, status__in=WorkoutDay.FINISHED_STATUSES
        )
        today = timezone.localdate()
        dates = set(completed.values_list("date", flat=True))
        streak = 0
        latest = max(dates) if dates else None
        cursor = latest if latest in {today, today - timedelta(days=1)} else None
        while cursor and cursor in dates:
            streak += 1
            cursor -= timedelta(days=1)
        return {
            "workouts_count": completed.count(),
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
            ).count(),
            "tonnage_7d": sum(
                tonnage(day)
                for day in completed.filter(date__gte=today - timedelta(days=6))
            ),
            "tonnage_30d": sum(
                tonnage(day)
                for day in completed.filter(date__gte=today - timedelta(days=29))
            ),
        }


class FollowView(APIView):
    @transaction.atomic
    def post(self, request, user_id):
        target = social_user_or_404(user_id)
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
        notify(follow.follower, request.user, SocialNotification.Kind.REQUEST_ACCEPTED)
        return Response({"id": follow.id, "status": follow.status})


class FollowRequestRejectView(FollowRequestActionView):
    action = "reject"


class FeedView(APIView):
    pagination_class = FeedCursorPagination

    def get(self, request):
        followed_ids = Follow.objects.filter(
            follower=request.user, status=Follow.Status.ACCEPTED
        ).values_list("following_id", flat=True)
        queryset = (
            WorkoutDay.objects.filter(
                user__is_active=True,
                user_id__in=followed_ids,
                user__profile__workout_visibility=UserProfile.WorkoutVisibility.FOLLOWERS,
                status__in=WorkoutDay.FINISHED_STATUSES,
            )
            .select_related("user", "user__profile")
            .prefetch_related("set_logs", "social_likes", "social_comments")
            .order_by("-date", "-id")
        )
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


class WorkoutCommentListCreateView(APIView):
    pagination_class = ChronologicalCursorPagination

    def get(self, request, day_id):
        workout = visible_workout_or_404(request.user, day_id)
        queryset = workout.social_comments.select_related(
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
    def delete(self, request, comment_id):
        comment = get_object_or_404(
            WorkoutComment.objects.select_related("workout_day"),
            Q(user=request.user) | Q(workout_day__user=request.user),
            id=comment_id,
        )
        comment.delete()
        return Response(status=status.HTTP_204_NO_CONTENT)


class NotificationListView(APIView):
    pagination_class = SocialCursorPagination

    def get(self, request):
        queryset = (
            SocialNotification.objects.filter(recipient=request.user)
            .select_related("actor", "actor__profile")
            .order_by("-created_at", "-id")
        )
        paginator = self.pagination_class()
        page = paginator.paginate_queryset(queryset, request, view=self)
        response = paginator.get_paginated_response(
            NotificationSerializer(
                page,
                many=True,
                context=social_context(request, (n.actor_id for n in page)),
            ).data
        )
        response.data["unread_count"] = queryset.filter(is_read=False).count()
        return response


class NotificationReadView(APIView):
    def post(self, request):
        queryset = SocialNotification.objects.filter(recipient=request.user)
        if request.data.get("all") is True:
            queryset.update(is_read=True)
        else:
            ids = request.data.get("ids")
            if not isinstance(ids, list):
                return Response({"detail": "ids or all=true is required"}, status=400)
            queryset.filter(id__in=ids).update(is_read=True)
        return Response({"unread_count": queryset.filter(is_read=False).count()})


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
        user = social_user_or_404(user_id)
        if not user.profile.avatar:
            raise Http404
        content_type = (
            mimetypes.guess_type(user.profile.avatar.name)[0]
            or "application/octet-stream"
        )
        return FileResponse(user.profile.avatar.open("rb"), content_type=content_type)


class PrivacyView(APIView):
    def get(self, request):
        return Response(PrivacySerializer(own_profile_or_404(request)).data)

    def patch(self, request):
        serializer = PrivacySerializer(
            own_profile_or_404(request), data=request.data, partial=True
        )
        serializer.is_valid(raise_exception=True)
        serializer.save()
        return Response(serializer.data)
