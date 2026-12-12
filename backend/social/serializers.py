from __future__ import annotations

from django.urls import reverse
from rest_framework import serializers

from accounts.models import User, UserProfile
from .models import Follow, SocialNotification, WorkoutComment


def display_name(user: User) -> str:
    return f"{user.first_name} {user.last_name}".strip() or user.email


def avatar_url(user: User, request=None):
    if not hasattr(user, "profile") or not user.profile.avatar:
        return None
    path = reverse("social:avatar-detail", kwargs={"user_id": user.id})
    return request.build_absolute_uri(path) if request else path


class SocialUserSerializer(serializers.ModelSerializer):
    display_name = serializers.SerializerMethodField()
    avatar_url = serializers.SerializerMethodField()

    class Meta:
        model = User
        fields = ["id", "display_name", "avatar_url"]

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

    class Meta:
        model = WorkoutComment
        fields = ["id", "user", "text", "created_at"]
        read_only_fields = ["id", "user", "created_at"]


class NotificationSerializer(serializers.ModelSerializer):
    actor = SocialUserSerializer(read_only=True)
    workout_day_id = serializers.IntegerField(read_only=True)
    comment_id = serializers.IntegerField(read_only=True)

    class Meta:
        model = SocialNotification
        fields = [
            "id",
            "actor",
            "kind",
            "workout_day_id",
            "comment_id",
            "is_read",
            "created_at",
        ]


class PrivacySerializer(serializers.ModelSerializer):
    class Meta:
        model = UserProfile
        fields = ["workout_visibility", "follow_policy"]


class AvatarUploadSerializer(serializers.Serializer):
    avatar = serializers.ImageField()
