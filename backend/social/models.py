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

    legacy_access = models.BooleanField(default=False)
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


class WorkoutFire(models.Model):
    user = models.ForeignKey(settings.AUTH_USER_MODEL, on_delete=models.CASCADE)
    workout_day = models.ForeignKey(WorkoutDay, on_delete=models.CASCADE, related_name="social_fires")

    class Meta:
        constraints = [models.UniqueConstraint(fields=["user", "workout_day"], name="unique_workout_fire")]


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
        WORKOUT = "workout", "Новая тренировка"
        FRIEND = "friend", "Новый друг"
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

class Publication(models.Model):
    workout_day = models.OneToOneField(WorkoutDay, related_name="publication", on_delete=models.CASCADE)
    audience = models.CharField(max_length=16, default="friends", choices=[("friends", "Друзья"), ("followers", "Подписчики"), ("nobody", "Никто")])
    legacy = models.BooleanField(default=False)
    published = models.BooleanField(default=False)
    caption = models.CharField(max_length=1000, blank=True)
    show_weights = models.BooleanField(default=False)
    show_tonnage = models.BooleanField(default=False)
    comments_enabled = models.BooleanField(default=True)


class PublicationPhoto(models.Model):
    # Separate from card queries and public storage; removed with the publication.
    publication = models.OneToOneField(Publication, on_delete=models.CASCADE, primary_key=True)
    jpeg = models.BinaryField()


class Block(models.Model):
    owner = models.ForeignKey(settings.AUTH_USER_MODEL, on_delete=models.CASCADE, related_name="blocks")
    target = models.ForeignKey(settings.AUTH_USER_MODEL, on_delete=models.CASCADE, related_name="blocked_by")

    class Meta:
        constraints = [
            models.UniqueConstraint(fields=["owner", "target"], name="unique_block_pair"),
            models.CheckConstraint(condition=~Q(owner=F("target")), name="no_self_block"),
        ]


class RankingParticipant(models.Model):
    user = models.OneToOneField(settings.AUTH_USER_MODEL, on_delete=models.CASCADE)


class Challenge(models.Model):
    class Kind(models.TextChoices):
        PERSONAL = "personal", "Личный"
        RACE = "race", "Соревновательный"
        TEAM = "team", "Командный"

    owner = models.ForeignKey(settings.AUTH_USER_MODEL, on_delete=models.CASCADE)
    title = models.CharField(max_length=44)
    kind = models.CharField(max_length=8, choices=Kind.choices)
    goal = models.PositiveSmallIntegerField()
    start = models.DateField()


class ChallengeInvite(models.Model):
    challenge = models.ForeignKey(Challenge, related_name="invites", on_delete=models.CASCADE)
    user = models.ForeignKey(settings.AUTH_USER_MODEL, on_delete=models.CASCADE)
    # Losing either follow revokes access permanently, even after re-following.
    outgoing = models.ForeignKey(Follow, related_name="+", on_delete=models.CASCADE)
    incoming = models.ForeignKey(Follow, related_name="+", on_delete=models.CASCADE)
    accepted_on = models.DateField(null=True)

    class Meta:
        constraints = [
            models.UniqueConstraint(fields=["challenge", "user"], name="unique_challenge_invite")
        ]
