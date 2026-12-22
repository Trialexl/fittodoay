from __future__ import annotations

import base64
import binascii
from io import BytesIO

from PIL import Image, ImageOps
from django.db import IntegrityError, transaction
from django.db.models import Q
from django.urls import reverse
from rest_framework import serializers

from accounts.models import User, UserProfile
from .models import Follow, Publication, SocialNotification, WorkoutComment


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

    count = serializers.SerializerMethodField()
    message = serializers.SerializerMethodField()

    def get_count(self, obj):
        if obj.kind != "like":
            return 1
        return self._count(obj)

    def _count(self, obj):
        request = self.context["request"]
        from .services import blocked_ids
        return SocialNotification.objects.filter(
            recipient=request.user, kind="like", workout_day_id=obj.workout_day_id
        ).exclude(actor_id__in=blocked_ids(request.user)).count()

    def get_message(self, obj):
        kind = SocialNotification.Kind
        return {
            kind.WORKOUT: "Друг поделился тренировкой",
            kind.FRIEND: "Теперь вы друзья",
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
            "count",
        "is_read",
            "created_at",
        ]


class PrivacySerializer(serializers.ModelSerializer):
    class Meta:
        model = UserProfile
        fields = ["workout_visibility", "follow_policy", "display_name", "nickname", "auto_publish", "show_weights", "show_tonnage", "notify_workouts"]

    def to_representation(self, instance):
        data = super().to_representation(instance)
        incoming = Follow.objects.filter(following_id=instance.user_id)
        followers = incoming.filter(status=Follow.Status.ACCEPTED)
        following = Follow.objects.filter(follower_id=instance.user_id, status=Follow.Status.ACCEPTED)
        data.update(followers_count=followers.count(), following_count=following.count(),
                    requests_count=incoming.filter(status=Follow.Status.PENDING).count(),
                    friends_count=followers.filter(follower_id__in=following.values("following_id")).count())
        return data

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
        visibility = validated_data.get("workout_visibility", instance.workout_visibility)
        if visibility == UserProfile.WorkoutVisibility.NOBODY:
            validated_data["auto_publish"] = False
            if "workout_visibility" in validated_data:
                Publication.objects.filter(workout_day__user_id=instance.user_id).update(published=False)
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


class JPEGField(serializers.Field):
    def to_internal_value(self, value):
        if not isinstance(value, str) or len(value) > 4 * 1024**2:
            raise serializers.ValidationError("Нужен JPEG до 3 МиБ.")
        try:
            raw = base64.b64decode(value, validate=True)
            with Image.open(BytesIO(raw), formats=["JPEG"]) as image:
                if image.format != "JPEG" or image.width * image.height > 16_000_000:
                    raise ValueError
                image.thumbnail((2048, 2048))
                clean = ImageOps.exif_transpose(image).convert("RGB")
                output = BytesIO()
                clean.save(output, "JPEG", quality=85)
                return output.getvalue()
        except (ValueError, binascii.Error, OSError, Image.DecompressionBombError, SyntaxError):
            raise serializers.ValidationError("Некорректное изображение JPEG.")


class PublicationSerializer(serializers.ModelSerializer):
    photo_base64 = JPEGField(write_only=True, required=False, allow_null=True)

    class Meta:
        model = Publication
        fields = ["photo_base64", "audience", "caption", "show_weights", "show_tonnage", "comments_enabled"]
        extra_kwargs = {"audience": {"required": True}}