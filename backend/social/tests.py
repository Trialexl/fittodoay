from __future__ import annotations

from datetime import date, timedelta
from io import BytesIO

import pytest
from django.contrib.auth import get_user_model
from django.core.exceptions import ValidationError
from django.core.files.uploadedfile import SimpleUploadedFile
from django.db import IntegrityError, transaction
from PIL import Image
from rest_framework.test import APIClient

from accounts.models import UserProfile
from programs.models import DayTemplate, ProgramFolder, TemplateExercise
from social.models import Publication, Follow, SocialNotification, WorkoutComment, WorkoutLike
from workouts.models import Exercise_DB, WorkoutDay, WorkoutSetLog

User = get_user_model()
pytestmark = pytest.mark.django_db


def make_user(email: str, first_name: str = "", last_name: str = ""):
    user = User.objects.create_user(
        email=email, password="password123", first_name=first_name, last_name=last_name
    )
    UserProfile.objects.create(
        user=user,
        goal=UserProfile.Goal.STRENGTH,
        gender=UserProfile.Gender.OTHER,
        age=30,
        weight_kg=75,
        height_cm=175,
        level=UserProfile.Level.INTERMEDIATE,
        equipment="gym",
    )
    return user


def client_for(user):
    client = APIClient()
    client.force_authenticate(user)
    return client


def make_workout(user, workout_date=None, status=WorkoutDay.Status.COMPLETED):
    workout_date = workout_date or date.today()
    folder = ProgramFolder.objects.create(user=user, name=f"Program {workout_date}")
    template = DayTemplate.objects.create(
        folder=folder,
        name=f"Day {workout_date}",
        schedule_type=DayTemplate.ScheduleType.WEEKLY,
    )
    exercise = Exercise_DB.objects.create(
        id=f"exercise-{user.id}-{workout_date}",
        name_en="Squat",
        name_ru="Присед",
        force_en="push",
        force_ru="жим",
        level_en="beginner",
        level_ru="новичок",
        equipment_en="barbell",
        equipment_ru="штанга",
        category_en="strength",
        category_ru="силовое",
    )
    template_exercise = TemplateExercise.objects.create(
        template=template, exercise=exercise
    )
    workout = WorkoutDay.objects.create(
        user=user,
        date=workout_date,
        status=status,
        source_folder_ids=[folder.id],
        source_template_ids=[template.id],
    )
    WorkoutSetLog.objects.create(
        workout_day=workout,
        template_exercise=template_exercise,
        set_index=1,
        actual_reps=10,
        actual_weight=50,
    )
    return workout


def png_upload(name="avatar.png"):
    output = BytesIO()
    Image.new("RGB", (8, 8), "red").save(output, format="PNG")
    return SimpleUploadedFile(name, output.getvalue(), content_type="image/png")


def test_social_models_enforce_unique_pairs_and_no_self_relationships():
    alice = make_user("alice@example.com")
    bob = make_user("bob@example.com")
    workout = make_workout(alice)

    Follow.objects.create(follower=bob, following=alice)
    with pytest.raises(IntegrityError), transaction.atomic():
        Follow.objects.create(follower=bob, following=alice)
    with pytest.raises(ValidationError):
        Follow(follower=alice, following=alice).full_clean()

    WorkoutLike.objects.create(user=bob, workout_day=workout)
    with pytest.raises(IntegrityError), transaction.atomic():
        WorkoutLike.objects.create(user=bob, workout_day=workout)
    with pytest.raises(ValidationError):
        WorkoutLike(user=alice, workout_day=workout).full_clean()
    with pytest.raises(ValidationError):
        WorkoutLike.objects.create(user=alice, workout_day=workout)


def test_profile_social_defaults_and_avatar_upload_path():
    user = make_user("profile@example.com")
    profile = user.profile
    assert profile.workout_visibility == "nobody"
    assert profile.follow_policy == "open"
    profile.avatar = png_upload("Photo.PNG")
    profile.save()
    assert profile.avatar.name.startswith(f"social/avatars/{user.id}/")
    assert profile.avatar.name.endswith(".png")


def test_user_search_requires_three_chars_excludes_self_and_matches_public_identity_only():
    alice = make_user("alice@example.com", "Alice", "Able")
    bob = make_user("bob@example.com", "Bobby", "Baker")
    client = client_for(alice)

    assert client.get("/api/social/users/?q=bo").status_code == 400
    for query in ("bob", "Baker", "example.com"):
        assert client.get("/api/social/users/", {"q": query}).data["results"] == []
    profile = client.get(f"/api/social/profile/{bob.id}/")
    assert profile.data["display_name"] == f"Спортсмен #{bob.id}"
    privacy = "/api/social/privacy/"
    owner = client_for(bob)
    for payload in (
        {"display_name": bob.email},
        {"nickname": "xy"},
        {"nickname": "bad-name"},
        {"nickname": "аБв"},
        {"nickname": "x" * 31},
        {"workout_visibility": "public"},
    ):
        assert owner.patch(privacy, payload, format="json").status_code == 400
    saved = owner.patch(
        privacy, {"display_name": "Bobby Baker", "nickname": "Gym_123"}, format="json"
    )
    assert saved.status_code == 200 and saved.data == owner.get(privacy).data
    assert (
        client.patch(privacy, {"nickname": "gym_123"}, format="json").status_code == 400
    )
    with pytest.raises(IntegrityError), transaction.atomic():
        UserProfile.objects.filter(user=alice).update(nickname="GYM_123")
    assert (
        client.get("/api/social/users/?q=gym").data["results"][0]["nickname"]
        == "Gym_123"
    )
    response = client.get("/api/social/users/?q=bob")
    assert response.status_code == 200
    assert [item["id"] for item in response.data["results"]] == [bob.id]
    assert response.data["results"][0]["display_name"] == "Bobby Baker"


def test_follow_open_and_approval_flows_are_idempotent_and_manage_requests():
    follower = make_user("follower@example.com")
    open_user = make_user("open@example.com")
    approval_user = make_user("approval@example.com")
    approval_user.profile.follow_policy = UserProfile.FollowPolicy.APPROVAL
    approval_user.profile.save()
    client = client_for(follower)

    accepted = client.post(f"/api/social/users/{open_user.id}/follow/")
    assert accepted.status_code == 200
    assert accepted.data["status"] == "accepted"
    assert (
        client.post(f"/api/social/users/{open_user.id}/follow/").data["id"]
        == accepted.data["id"]
    )

    pending = client.post(f"/api/social/users/{approval_user.id}/follow/")
    assert pending.status_code == 200
    assert pending.data["status"] == "pending"
    request_client = client_for(approval_user)
    listed = request_client.get("/api/social/follow-requests/")
    assert listed.status_code == 200
    assert listed.data["results"][0]["id"] == pending.data["id"]
    assert (
        request_client.post(
            f"/api/social/follow-requests/{pending.data['id']}/accept/"
        ).status_code
        == 200
    )
    assert Follow.objects.get(id=pending.data["id"]).status == Follow.Status.ACCEPTED

    assert client.delete(f"/api/social/users/{open_user.id}/follow/").status_code == 204
    assert (
        request_client.post(
            f"/api/social/follow-requests/{pending.data['id']}/reject/"
        ).status_code
        == 404
    )
    assert client.post(f"/api/social/users/{follower.id}/follow/").status_code == 400


def test_missing_profile_denies_social_access_without_server_errors():
    user = User.objects.create_user(email="no-profile@example.com")
    viewer = client_for(make_user("other@example.com"))
    assert viewer.get(f"/api/social/profile/{user.id}/").status_code == 404
    assert viewer.post(f"/api/social/users/{user.id}/follow/").status_code == 404
    assert viewer.get(f"/api/social/avatar/{user.id}/").status_code == 404
    assert client_for(user).get("/api/social/privacy/").status_code == 404


def test_relationships_and_stats_follow_privacy_changes():
    owner = make_user("private@example.com")
    viewer = make_user("viewer@example.com")
    profile = f"/api/social/profile/{owner.id}/"
    follow = f"/api/social/users/{owner.id}/follow/"
    owner_client, client = client_for(owner), client_for(viewer)
    assert APIClient().get(profile).status_code in (401, 403)
    owner_client.patch("/api/social/privacy/", {"follow_policy": "approval"})
    assert client.get(profile).data["follow_status"] is None
    pending = client.post(follow).data
    assert client.get(profile).data["follow_status"] == "pending"
    assert "stats" not in client.get(profile).data
    request = owner_client.get("/api/social/follow-requests/").data["results"][0]
    assert not request["user"]["follows_me"]
    assert client.delete(follow).status_code == 204
    assert (
        owner_client.post(
            f"/api/social/follow-requests/{pending['id']}/accept/"
        ).status_code
        == 404
    )
    pending = client.post(follow).data
    owner_client.post(f"/api/social/follow-requests/{pending['id']}/accept/")
    assert "stats" not in client.get(profile).data
    follower = owner_client.get("/api/social/followers/").data["results"][0]
    assert follower["follows_me"] and not follower["is_following"]
    owner_client.patch("/api/social/privacy/", {"workout_visibility": "followers"})
    data = client.get(profile).data
    assert data["is_following"] and data["follow_status"] == "accepted"
    assert data["stats"]["streak"] == 0 and data["nickname"] is None
    assert not data["follows_me"] and owner.email not in str(data)
    assert client.delete(follow).status_code == 204
    assert "stats" not in client.get(profile).data


def test_follow_lists_are_owner_scoped_and_notifications_are_created():
    alice = make_user("alice-list@example.com")
    bob = make_user("bob-list@example.com")
    Follow.objects.create(follower=alice, following=bob, status=Follow.Status.ACCEPTED)
    client = client_for(alice)

    following = client.get("/api/social/following/")
    followers = client_for(bob).get("/api/social/followers/")
    assert following.data["results"][0]["id"] == bob.id
    assert followers.data["results"][0]["id"] == alice.id

    third = make_user("third-list@example.com")
    response = client.post(f"/api/social/users/{third.id}/follow/")
    assert SocialNotification.objects.filter(
        recipient=third, actor=alice, kind="follow"
    ).exists()
    assert response.data["status"] == "accepted"


def test_profile_stats_visibility_and_counts():
    owner = make_user("owner-profile@example.com", "Owner", "One")
    follower = make_user("follower-profile@example.com")
    stranger = make_user("stranger-profile@example.com")
    owner.profile.workout_visibility = UserProfile.WorkoutVisibility.FOLLOWERS
    owner.profile.save()
    Follow.objects.create(
        follower=follower, following=owner, status=Follow.Status.ACCEPTED
    )
    workout = make_workout(owner)
    Publication.objects.create(workout_day=workout, published=True, audience="followers", show_tonnage=True)
    WorkoutLike.objects.create(user=follower, workout_day=workout)

    visible = client_for(follower).get(f"/api/social/profile/{owner.id}/")
    hidden = client_for(stranger).get(f"/api/social/profile/{owner.id}/")
    own = client_for(owner).get(f"/api/social/profile/{owner.id}/")
    assert visible.status_code == 200
    assert visible.data["stats"]["workouts_count"] == 1
    assert visible.data["stats"]["likes_received"] == 1
    assert visible.data["stats"]["tonnage_7d"] == 500.0
    assert "stats" not in hidden.data
    assert own.data["stats"]["followers_count"] == 1


def test_profile_current_streak_is_zero_when_latest_workout_is_stale():
    owner = make_user("stale-streak@example.com")
    make_workout(owner, date.today() - timedelta(days=3))
    response = client_for(owner).get(f"/api/social/profile/{owner.id}/")
    assert response.data["stats"]["current_streak"] == 0


def test_feed_and_workout_detail_only_show_completed_visible_followed_workouts():
    viewer = make_user("viewer-feed@example.com")
    owner = make_user("owner-feed@example.com")
    hidden_owner = make_user("hidden-feed@example.com")
    owner.profile.workout_visibility = UserProfile.WorkoutVisibility.FOLLOWERS
    owner.profile.save()
    Follow.objects.create(
        follower=viewer, following=owner, status=Follow.Status.ACCEPTED
    )
    Follow.objects.create(
        follower=viewer, following=hidden_owner, status=Follow.Status.ACCEPTED
    )
    visible = make_workout(owner)
    Publication.objects.create(workout_day=visible, published=True, audience="followers", show_tonnage=True)
    hidden = make_workout(hidden_owner)
    make_workout(owner, date.today() - timedelta(days=1), WorkoutDay.Status.PENDING)

    feed = client_for(viewer).get("/api/social/feed/")
    assert feed.status_code == 200
    assert [item["id"] for item in feed.data["results"]] == [visible.id]
    card = feed.data["results"][0]
    assert card["owner"]["id"] == owner.id
    assert card["completion_percent"] == 100 and card["exercise_count"] == 1
    assert card["owner"]["is_following"] and owner.email not in str(card)
    assert card["set_count"] == 1
    assert card["tonnage"] == 500.0
    assert card["program_name"].startswith("Program")
    assert card["day_name"].startswith("Day")
    detail = client_for(viewer).get(f"/api/social/workouts/{visible.id}/")
    assert detail.status_code == 200
    assert detail.data["sets"][0]["actual_reps"] == 10
    assert (
        client_for(viewer).get(f"/api/social/workouts/{hidden.id}/").status_code == 404
    )

    client_for(owner).patch("/api/social/privacy/", {"workout_visibility":"nobody"})
    assert (
        client_for(viewer).get(f"/api/social/workouts/{visible.id}/").status_code == 404
    )
    assert client_for(viewer).get("/api/social/feed/").data["results"] == []


def test_custom_exercise_detail_never_serializes_account_email():
    from exercises.models import CustomExercise

    owner = make_user("custom-private@example.com")
    workout = make_workout(owner)
    custom = CustomExercise.objects.create(user=owner, name="Squats")
    item = workout.set_logs.get().template_exercise
    item.exercise = None
    item.custom_exercise = custom
    item.save()
    detail = client_for(owner).get(f"/api/social/workouts/{workout.pk}/").json()
    assert detail["sets"][0]["exercise_name"] == custom.name
    assert owner.email not in str(detail)


def test_like_comment_delete_permissions_and_notifications_preserve_on_privacy_change():
    owner = make_user("owner-engagement@example.com")
    follower = make_user("follower-engagement@example.com")
    other = make_user("other-engagement@example.com")
    owner.profile.workout_visibility = UserProfile.WorkoutVisibility.FOLLOWERS
    owner.profile.save()
    Follow.objects.create(
        follower=follower, following=owner, status=Follow.Status.ACCEPTED
    )
    workout = make_workout(owner)
    Publication.objects.create(workout_day=workout, published=True, audience="followers")
    client = client_for(follower)

    liked = client.post(f"/api/social/workouts/{workout.id}/like/")
    assert liked.status_code == 201
    assert liked.data["liked"] is True
    assert client.delete(f"/api/social/workouts/{workout.id}/like/").status_code == 204
    assert (
        client_for(owner).post(f"/api/social/workouts/{workout.id}/like/").status_code
        == 400
    )

    comment = client.post(
        f"/api/social/workouts/{workout.id}/comments/",
        {"text": "Strong work"},
        format="json",
    )
    assert comment.data["can_delete"] is True
    url = f"/api/social/workouts/{workout.id}/comments/"
    Follow.objects.create(
        follower=other, following=owner, status=Follow.Status.ACCEPTED
    )
    assert client_for(owner).get(url).data["results"][0]["can_delete"] is True
    assert client_for(other).get(url).data["results"][0]["can_delete"] is False
    notes = client_for(owner).get("/api/social/notifications/").data["results"]
    assert {n["kind"] for n in notes} == {"like", "comment"}
    for note in notes:
        assert note["message"] and note["workout_day_id"] == workout.pk
        assert note["actor"]["follows_me"] and follower.email not in str(note)
    assert comment.status_code == 201
    comments = client.get(f"/api/social/workouts/{workout.id}/comments/")
    assert comments.data["results"][0]["text"] == "Strong work"
    assert (
        client_for(other)
        .delete(f"/api/social/comments/{comment.data['id']}/")
        .status_code
        == 404
    )
    assert (
        client_for(owner)
        .delete(f"/api/social/comments/{comment.data['id']}/")
        .status_code
        == 204
    )
    assert SocialNotification.objects.filter(recipient=owner, kind="comment").exists()

    comment2 = client.post(
        f"/api/social/workouts/{workout.id}/comments/", {"text": "Saved"}, format="json"
    )
    client_for(owner).patch("/api/social/privacy/", {"workout_visibility":"nobody"})
    assert WorkoutComment.objects.filter(id=comment2.data["id"]).exists()


def test_notifications_read_api_and_acceptance_notification():
    requester = make_user("requester-note@example.com")
    owner = make_user("owner-note@example.com")
    owner.profile.follow_policy = UserProfile.FollowPolicy.APPROVAL
    owner.profile.save()
    follow = client_for(requester).post(f"/api/social/users/{owner.id}/follow/")
    owner_client = client_for(owner)
    owner_client.post(f"/api/social/follow-requests/{follow.data['id']}/accept/")

    requester_notes = client_for(requester).get("/api/social/notifications/")
    assert requester_notes.data["unread_count"] == 1
    assert requester_notes.data["results"][0]["message"]
    notification_id = requester_notes.data["results"][0]["id"]
    marked = client_for(requester).post(
        "/api/social/notifications/read/", {"ids": [notification_id]}, format="json"
    )
    assert marked.data["unread_count"] == 0
    assert (
        owner_client.post(
            "/api/social/notifications/read/", {"all": True}, format="json"
        ).data["unread_count"]
        == 0
    )


def test_avatar_authenticated_file_response_delete_and_privacy_settings(
    tmp_path, settings
):
    settings.MEDIA_ROOT = tmp_path
    user = make_user("avatar@example.com")
    viewer = make_user("avatar-viewer@example.com")
    client = client_for(user)

    invalid = client.post(
        "/api/social/avatar/",
        {
            "avatar": SimpleUploadedFile(
                "bad.txt", b"not-an-image", content_type="text/plain"
            )
        },
        format="multipart",
    )
    assert invalid.status_code == 400

    uploaded = client.post(
        "/api/social/avatar/", {"avatar": png_upload()}, format="multipart"
    )
    assert uploaded.status_code == 200
    assert uploaded.data["avatar_url"].endswith(f"/api/social/avatar/{user.id}/")
    image = client_for(viewer).get(f"/api/social/avatar/{user.id}/")
    assert image.status_code == 200
    assert image["Content-Type"] == "image/png"
    assert APIClient().get(f"/api/social/avatar/{user.id}/").status_code in (401, 403)

    privacy = client.patch(
        "/api/social/privacy/",
        {"workout_visibility": "followers", "follow_policy": "approval"},
        format="json",
    )
    assert privacy.data == {
        "workout_visibility": "followers",
        "follow_policy": "approval",
        "display_name": "",
        "nickname": None,
        "friends_count": 0, "followers_count": 0, "following_count": 0, "requests_count": 0,
        "auto_publish": False, "show_weights": False, "show_tonnage": False, "notify_workouts": False,
    }
    profile = client.get("/api/profile/")
    assert profile.data["workout_visibility"] == "followers"
    assert profile.data["follow_policy"] == "approval"
    assert profile.data["avatar_url"].endswith(f"/api/social/avatar/{user.id}/")
    assert client.delete("/api/social/avatar/").status_code == 204
    assert client_for(viewer).get(f"/api/social/avatar/{user.id}/").status_code == 404


def test_account_user_serializer_exposes_social_profile_fields():
    user = make_user("account-social@example.com")
    user.profile.workout_visibility = UserProfile.WorkoutVisibility.FOLLOWERS
    user.profile.follow_policy = UserProfile.FollowPolicy.APPROVAL
    user.profile.save()
    response = APIClient().post(
        "/api/auth/login/",
        {"email": user.email, "password": "password123"},
        format="json",
    )
    assert response.status_code == 200
    assert response.data["user"]["avatar_url"] is None
    assert response.data["user"]["workout_visibility"] == "followers"
    assert response.data["user"]["follow_policy"] == "approval"