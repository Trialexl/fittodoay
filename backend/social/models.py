from __future__ import annotations

from django.conf import settings
from django.core.exceptions import ValidationError
from django.db import models
from django.db.models import F, Q

from workouts.models import WorkoutDay


class Follow(models.Model):
    class Status(models.TextChoices):
        PENDING = "pending", "Pending"
        ACCEPTED = "accepted", "Accepted"

    follower = models.ForeignKey(
        settings.AUTH_USER_MODEL,
        on_delete=models.CASCADE,
        related_name="following_links",
    )
    following = models.ForeignKey(
        settings.AUTH_USER_MODEL,
        on_delete=models.CASCADE,
        related_name="follower_links",
    )
    status = models.CharField(
        max_length=16, choices=Status.choices, default=Status.PENDING
    )
    created_at = models.DateTimeField(auto_now_add=True)
    updated_at = models.DateTimeField(auto_now=True)

    class Meta:
        constraints = [
            models.UniqueConstraint(
                fields=["follower", "following"], name="unique_follow_pair"
            ),
            models.CheckConstraint(
                condition=~Q(follower=F("following")), name="no_self_follow"
            ),
        ]

    def clean(self):
        if self.follower_id == self.following_id:
            raise ValidationError("Users cannot follow themselves.")


class WorkoutLike(models.Model):
    user = models.ForeignKey(
        settings.AUTH_USER_MODEL, on_delete=models.CASCADE, related_name="workout_likes"
    )
    workout_day = models.ForeignKey(
        WorkoutDay, on_delete=models.CASCADE, related_name="social_likes"
    )
    created_at = models.DateTimeField(auto_now_add=True)

    class Meta:
        constraints = [
            models.UniqueConstraint(
                fields=["user", "workout_day"], name="unique_workout_like"
            )
        ]

    def clean(self):
        if self.workout_day_id and self.user_id == self.workout_day.user_id:
            raise ValidationError("Users cannot like their own workout.")

    def save(self, *args, **kwargs):
        self.clean()
        return super().save(*args, **kwargs)


class WorkoutComment(models.Model):
    user = models.ForeignKey(
        settings.AUTH_USER_MODEL,
        on_delete=models.CASCADE,
        related_name="workout_comments",
    )
    workout_day = models.ForeignKey(
        WorkoutDay, on_delete=models.CASCADE, related_name="social_comments"
    )
    text = models.CharField(max_length=1000)
    created_at = models.DateTimeField(auto_now_add=True)

    class Meta:
        ordering = ["created_at", "id"]


class SocialNotification(models.Model):
    class Kind(models.TextChoices):
        FOLLOW = "follow", "Follow"
        REQUEST_ACCEPTED = "request_accepted", "Request accepted"
        LIKE = "like", "Like"
        COMMENT = "comment", "Comment"

    recipient = models.ForeignKey(
        settings.AUTH_USER_MODEL,
        on_delete=models.CASCADE,
        related_name="social_notifications",
    )
    actor = models.ForeignKey(
        settings.AUTH_USER_MODEL,
        on_delete=models.SET_NULL,
        null=True,
        blank=True,
        related_name="social_actions",
    )
    kind = models.CharField(max_length=32, choices=Kind.choices)
    workout_day = models.ForeignKey(
        WorkoutDay,
        on_delete=models.CASCADE,
        null=True,
        blank=True,
        related_name="social_notifications",
    )
    comment = models.ForeignKey(
        WorkoutComment,
        on_delete=models.SET_NULL,
        null=True,
        blank=True,
        related_name="notifications",
    )
    is_read = models.BooleanField(default=False)
    created_at = models.DateTimeField(auto_now_add=True)

    class Meta:
        ordering = ["-created_at", "-id"]
