from __future__ import annotations

from django.db import IntegrityError, transaction
from django.db.models import Q
from django.urls import reverse
from rest_framework import serializers

from accounts.models import User, UserProfile
from .models import Follow, SocialNotification, WorkoutComment


def display_name(user: User) -> str:
    name = getattr(getattr(user, "profile", None), "display_name", "").strip()
    return name if name and "@" not in name else f"Спортсмен #{user.id}"


def avatar_url(user: User, request=None):
    if not hasattr(user, "profile") or not user.profile.avatar:
        return None
    path = reverse("social:avatar-detail", kwargs={"user_id": user.id})
    return request.build_absolute_uri(path) if request else path


def social_context(request, user_ids):
    ids = set(user_ids)
    viewer = request.user.pk
    links = Follow.objects.filter(
        Q(follower_id=viewer, following_id__in=ids)
        | Q(following_id=viewer, follower_id__in=ids, status=Follow.Status.ACCEPTED)
    ).values_list("follower_id", "following_id", "status")
    return {
        "request": request,
        "links": {(src, dst): state for src, dst, state in links},
    }


class SocialUserSerializer(serializers.ModelSerializer):
    display_name = serializers.SerializerMethodField()
    nickname = serializers.CharField(
        source="profile.nickname", read_only=True, default=None
    )
    avatar_url = serializers.SerializerMethodField()

    class Meta:
        model = User
        fields = ["id", "display_name", "nickname", "avatar_url"]

    def to_representation(self, instance):
        data = super().to_representation(instance)
        viewer = self.context["request"].user.pk
        links = self.context["links"]
        state = links.get((viewer, instance.pk))
        data.update(
            follow_status=state,
            is_following=state == Follow.Status.ACCEPTED,
            follows_me=links.get((instance.pk, viewer)) == Follow.Status.ACCEPTED,
        )
        return data

    def get_display_name(self, obj):
        return display_name(obj)

    def get_avatar_url(self, obj):
        return avatar_url(obj, self.context.get("request"))


class FollowSerializer(serializers.ModelSerializer):
    user = serializers.SerializerMethodField()

    class Meta:
        model = Follow
        fields = ["id", "status", "user", "created_at", "updated_at"]

    def get_user(self, obj):
        side = self.context.get("side", "follower")
        return SocialUserSerializer(getattr(obj, side), context=self.context).data


class CommentSerializer(serializers.ModelSerializer):
    user = SocialUserSerializer(read_only=True)

    can_delete = serializers.SerializerMethodField()

    def get_can_delete(self, obj):
        return self.context["request"].user.pk in (obj.user_id, obj.workout_day.user_id)

    class Meta:
        model = WorkoutComment
        fields = ["id", "user", "text", "created_at", "can_delete"]
        read_only_fields = ["id", "user", "created_at"]


class NotificationSerializer(serializers.ModelSerializer):
    actor = SocialUserSerializer(read_only=True)
    workout_day_id = serializers.IntegerField(read_only=True)
    comment_id = serializers.IntegerField(read_only=True)

    message = serializers.SerializerMethodField()

    def get_message(self, obj):
        kind = SocialNotification.Kind
        return {
            kind.FOLLOW: "Новая подписка или заявка на подписку",
            kind.REQUEST_ACCEPTED: "Ваша заявка на подписку принята",
            kind.LIKE: "Ваша тренировка понравилась спортсмену",
            kind.COMMENT: "Новый комментарий к вашей тренировке",
        }[obj.kind]

    class Meta:
        model = SocialNotification
        fields = [
            "id",
            "actor",
            "message",
            "kind",
            "workout_day_id",
            "comment_id",
            "is_read",
            "created_at",
        ]


class PrivacySerializer(serializers.ModelSerializer):
    class Meta:
        model = UserProfile
        fields = ["workout_visibility", "follow_policy", "display_name", "nickname"]

    nickname = serializers.RegexField(
        r"\A[A-Za-z0-9_]{3,30}\Z", required=False, allow_blank=True, allow_null=True
    )

    def validate_display_name(self, value):
        if "@" in value:
            raise serializers.ValidationError("Не указывайте email в публичном имени.")
        return value

    def validate_nickname(self, value):
        if not value:
            return None
        if (
            UserProfile.objects.exclude(pk=self.instance.pk)
            .filter(nickname__iexact=value)
            .exists()
        ):
            raise serializers.ValidationError("Никнейм занят.")
        return value

    def update(self, instance, validated_data):
        for field, value in validated_data.items():
            setattr(instance, field, value)
        try:
            with transaction.atomic():
                instance.save(update_fields=[*validated_data, "updated_at"])
        except IntegrityError:
            if not validated_data.get("nickname"):
                raise
            raise serializers.ValidationError({"nickname": "Никнейм занят."})
        return instance


class AvatarUploadSerializer(serializers.Serializer):
    avatar = serializers.ImageField()
