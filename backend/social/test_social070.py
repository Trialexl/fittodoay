import base64
from datetime import timedelta
from io import BytesIO
from urllib.parse import urlsplit

from PIL import Image

import pytest
from django.utils import timezone
from rest_framework.test import APIClient

from exercises.models import Exercise_DB
from programs.models import TemplateExercise
from social.test_social061 import P, pair, publication, share
from social.tests import client_for, make_user, make_workout
from workouts.models import WorkoutDay, WorkoutSetLog

pytestmark = pytest.mark.django_db


def test_workout_sets_follow_plan_order_not_exercise_ids():
    owner, _viewer, a, _b = pair()
    day = make_workout(owner)
    first = day.set_logs.get()
    movement = first.template_exercise
    later = []
    for name in ("Жим", "Тяга"):
        exercise = Exercise_DB.objects.create(
            id=f"order-{name}", name_en=name, name_ru=name,
            force_en="push", force_ru="жим", level_en="beginner", level_ru="новичок",
            equipment_en="barbell", equipment_ru="штанга", category_en="strength", category_ru="силовое",
        )
        later.append(TemplateExercise.objects.create(template=movement.template, exercise=exercise))
    for offset, item in enumerate(later, 1):
        item.sort_order = offset
        item.save(update_fields=["sort_order"])
        WorkoutSetLog.objects.create(workout_day=day, template_exercise=item, set_index=2, actual_reps=5)
        WorkoutSetLog.objects.create(workout_day=day, template_exercise=item, set_index=1, actual_reps=8)
    WorkoutSetLog.objects.create(
        workout_day=day, template_exercise=movement, set_index=2, actual_reps=8
    )
    day.plan_snapshot = {
        "folders": [{"templates": [{"exercises": [
            {"template_exercise_id": later[1].id},
            {"template_exercise_id": movement.id},
            {"template_exercise_id": later[0].id},
        ]}]}]
    }
    day.save(update_fields=["plan_snapshot"])
    expected = [("Тяга", 1), ("Тяга", 2), ("Присед", 1), ("Присед", 2), ("Жим", 1), ("Жим", 2)]
    for url in (publication(day), P + f"workouts/{day.id}/"):
        rows = a.get(url).json()["sets"]
        assert [(row["exercise_name"], row["set_index"]) for row in rows] == expected
    day.plan_snapshot = {}
    day.save(update_fields=["plan_snapshot"])
    rows = a.get(P + f"workouts/{day.id}/").json()["sets"]
    assert [(row["exercise_name"], row["set_index"]) for row in rows] == [
        ("Присед", 1), ("Присед", 2), ("Жим", 1), ("Жим", 2), ("Тяга", 1), ("Тяга", 2)
    ]


def test_shareable_finished_only_owner_cursor():
    owner, viewer, a, b = pair()
    today = timezone.localdate()
    draft = make_workout(owner, today)
    shared = make_workout(owner, today - timedelta(days=1))
    share(a, shared)
    make_workout(owner, today - timedelta(days=2), WorkoutDay.Status.PENDING)
    make_workout(viewer, today)
    url = P + "shareable/"
    assert APIClient().get(url).status_code in (401, 403)
    page = a.get(url + "?limit=1").json()
    assert page["results"] == [dict(id=draft.id, date=str(today), day_name=f"Day {today}",
                                    program_name=f"Program {today}", published=False)]
    last = a.get(page["next"]).json()
    assert not last["next"] and last["results"][0]["published"]
    assert last["results"][0]["id"] == shared.id


def test_profile_posts_filter_archive_audience_and_blocks():
    owner, viewer, a, b = pair()
    today = timezone.localdate()
    day, friends, archive, draft = [make_workout(owner, today - timedelta(days=i)) for i in range(4)]
    share(a, day)
    share(a, friends, "friends")
    share(a, archive)
    archive.publication.legacy = True
    archive.publication.save()
    mine = make_workout(viewer)
    share(b, mine)
    make_workout(viewer, today - timedelta(days=1))
    url = P + f"profile/{owner.pk}/workouts/"
    assert [row["id"] for row in a.get(url).json()["results"]] == [day.id, friends.id, archive.id]
    assert not b.get(url).json()["results"]
    b.post(P + f"users/{owner.pk}/follow/")
    assert [item["id"] for item in b.get(P + "feed/").json()["results"]] == [mine.id, day.id]
    assert [row["id"] for row in b.get(url).json()["results"]] == [day.pk]
    a.post(P + f"users/{viewer.pk}/block/")
    assert b.get(url).status_code == 404


def test_photo_private_sanitized_and_revocable():
    owner, viewer, a, b = pair()
    day = make_workout(owner)
    buf = BytesIO()
    exif = Image.Exif()
    exif[270] = "private GPS"
    Image.new("RGB", (40, 50)).save(buf, "JPEG", exif=exif)
    encoded = base64.b64encode(buf.getvalue()).decode()
    assert a.get(publication(day)).json()["photo_url"] is None
    response = share(a, day, photo_base64=encoded).json()
    path = P + f"workouts/{day.id}/photo/"
    assert urlsplit(response["photo_url"]).path == path and "photo_base64" not in response
    assert APIClient().get(path).status_code in (401, 403)
    assert b.get(path).status_code == 404
    b.post(P + f"users/{owner.pk}/follow/")
    assert b.get(P + "feed/").json()["results"][0]["photo_url"] == response["photo_url"]
    photo = b.get(path)
    assert photo["Content-Type"] == "image/jpeg" and "no-store" in photo["Cache-Control"]
    data = b"".join(photo) if photo.streaming else photo.content
    assert not Image.open(BytesIO(data)).getexif() and b"private GPS" not in data
    for invalid in ["", "!", "data:image/jpeg;base64," + encoded, encoded[:40],
                    base64.b64encode(b"\x89PNG").decode(), "a" * (4 * 1024**2 + 4)]:
        assert share(a, day, photo_base64=invalid).status_code == 400
    assert share(a, day, caption="edited").json()["photo_url"] == response["photo_url"]
    a.delete(publication(day))
    assert b.get(path).status_code == 404 and a.get(path).status_code == 200
    share(a, day)
    b.post(P + f"users/{owner.pk}/block/")
    assert b.get(path).status_code == 404
    assert share(a, day, photo_base64=None).json()["photo_url"] is None
    assert a.get(path).status_code == 404


def test_fire_idempotent_and_viewer_scoped():
    owner, viewer, a, b = pair()
    other = make_user("other@example.com")
    c = client_for(other)
    day = make_workout(owner)
    url = P + f"workouts/{day.id}/fire/"
    assert share(a, day).json()["fire_count"] == 0
    assert a.post(url).status_code == 400 and b.post(url).status_code == 404
    for n, client in enumerate((b, c), 1):
        client.post(P + f"users/{owner.pk}/follow/")
        for _ in range(2):
            assert client.post(url).json() == {"fired": True, "fire_count": n}
    assert not a.get(publication(day)).json()["fired_by_me"]
    c.post(P + f"users/{viewer.pk}/block/")
    card = b.get(P + "feed/").json()["results"][0]
    assert card["fired_by_me"] and card["fire_count"] == 1 and not card["liked_by_me"]
    assert b.delete(url).json() == {"fired": False, "fire_count": 0}
    assert a.get(publication(day)).json()["fire_count"] == 1
    a.delete(publication(day))
    assert c.delete(url).status_code == c.post(url).status_code == 404


def test_latest_comment_uses_both_block_directions():
    owner, viewer, a, b = pair()
    day = make_workout(owner)
    assert share(a, day).json()["latest_comment"] is None
    url = P + f"workouts/{day.id}/"
    b.post(P + f"users/{owner.pk}/follow/")
    seen = b.post(url + "comments/", {"text": "visible"}).json()
    for i in range(2):
        other = make_user(f"third{i}@example.com")
        c = client_for(other)
        c.post(P + f"users/{owner.pk}/follow/")
        latest = c.post(url + "comments/", {"text": f"hidden{i}"}).json()
        assert b.get(url).json()["latest_comment"]["id"] == latest["id"]
        blocker, target = (b, other) if i else (c, viewer)
        blocker.post(P + f"users/{target.pk}/block/")
        card = b.get(P + "feed/").json()["results"][0]
        assert card["latest_comment"] == seen and card["comment_count"] == 1
    assert a.get(publication(day)).json()["latest_comment"]["can_delete"]


def test_activity_and_weekly_streak_respect_visibility():
    owner, viewer, a, b = pair()
    today = timezone.localdate()
    monday = today - timedelta(days=today.weekday())
    dates = [today - timedelta(days=84), today - timedelta(days=83),
             monday - timedelta(days=8), monday - timedelta(days=1)]
    for d in dates:
        share(a, make_workout(owner, d))
    current = make_workout(owner, today)
    b.post(P + f"users/{owner.pk}/follow/")
    url = P + f"profile/{owner.pk}/"
    stats = b.get(url).json()["stats"]
    assert stats["activity"] == [{"date": str(d), "set_count": 1} for d in dates[1:]]
    assert stats["weekly_streak"] == 2
    assert a.get(url).json()["stats"]["weekly_streak"] == 3
    share(a, current)
    assert b.get(url).json()["stats"]["weekly_streak"] == 3


def test_records_only_best_visible_weight_per_exercise():
    owner, viewer, a, b = pair()
    b.post(P + f"users/{owner.pk}/follow/")
    today = timezone.localdate()
    days = [make_workout(owner, today - timedelta(days=i)) for i in range(7)]
    movement = days[0].set_logs.get().template_exercise
    for i, day in enumerate(days):
        if i < 4:
            day.set_logs.update(template_exercise=movement)
        day.set_logs.update(actual_weight=[100, 90, 80, 120, 60, 50, 40][i])
        share(a, day, show_weights=i != 0)
    a.delete(publication(days[3]))
    url = P + f"profile/{owner.pk}/"
    expected = dict(exercise_name="Присед", weight=90, reps=10)
    records = b.get(url).json()["stats"]["records"]
    assert [r["weight"] for r in records] == [90, 60, 50]
    assert records[0] == dict(expected, date=str(days[1].date))
    assert a.get(url).json()["stats"]["records"][0]["weight"] == 120
    feed = b.get(P + "feed/").json()["results"]
    assert [row["record"] for row in feed[:3]] == [None, expected, None]
    assert b.get(P + f"workouts/{days[1].pk}/").json()["record"] == expected
    assert a.get(publication(days[3])).json()["record"]["weight"] == 120


def test_card_queries_do_not_scale_per_day(django_assert_max_num_queries):
    owner, viewer, a, b = pair()
    b.post(P + f"users/{owner.pk}/follow/")
    for i in range(6):
        day = make_workout(owner, timezone.localdate() - timedelta(days=i))
        share(a, day, show_weights=True)
        b.post(P + f"workouts/{day.pk}/comments/", {"text": "hello"})
    with django_assert_max_num_queries(14):
        cards = b.get(P + "feed/").json()["results"]
    assert len(cards) == 6 and all(c["latest_comment"] for c in cards)
    with django_assert_max_num_queries(5):
        assert len(a.get(P + "shareable/").json()["results"]) == 6
