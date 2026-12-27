from datetime import timedelta
from uuid import uuid4

import pytest
from django.contrib.auth import get_user_model
from rest_framework.test import APIClient

from agents.models import LLMProgramThread
from agents.services import LLMProgramChatService
from social.models import Publication
from workouts.models import WorkoutDay
from workouts.tests import _build_day_with_logs
from workouts.widget import build_workout_widget_data

URL = "/api/workouts/pulse/"
EMPTY = {"samples": [], "summary": {"count": 0, "avg": None, "max": None}}


@pytest.fixture
def session(db):
    user = get_user_model().objects.create_user(email="pulse@example.invalid")
    day, exercise = _build_day_with_logs(user)
    day.status = WorkoutDay.Status.COMPLETED
    day.save()
    client = APIClient()
    client.force_authenticate(user)
    sample = {
        "id": str(uuid4()),
        "ts": 1700000000000,
        "bpm": 130,
        "phase": "rest",
        "template_exercise_id": exercise.pk,
        "set_index": 1,
    }
    return client, day, sample


def post(client, day, *samples):
    return client.post(URL, {"workout_day": day.pk, "samples": samples}, format="json")


def test_delayed_sync_private_history(session):
    client, day, rest = session
    work = dict(
        rest,
        id=str(uuid4()),
        phase="work",
        ts=rest["ts"] - 1000,
        bpm=151,
        template_exercise_id=None,
        set_index=None,
    )
    for _ in range(2):
        response = post(client, day, rest, work)
        assert response.status_code == 200
        assert response.json() == {"accepted": 2}
    result = client.get(URL, {"date": day.date})
    assert result.json() == {
        "samples": [work, rest],
        "summary": {"count": 2, "avg": 140.5, "max": 151},
    }
    assert "no-store" in result["Cache-Control"]
    assert client.get(URL, {"date": day.date + timedelta(days=1)}).json() == EMPTY
    client.force_authenticate(
        get_user_model().objects.create_user(email="other@example.invalid")
    )
    assert client.get(URL, {"date": day.date}).json() == EMPTY
    assert post(client, day, rest).status_code == 404
    client.force_authenticate(None)
    assert client.get(URL, {"date": day.date}).status_code in (401, 403)
    assert post(client, day, rest).status_code in (401, 403)


def test_batch_validation_is_atomic(session):
    client, day, sample = session
    good = dict(sample, id=str(uuid4()))
    for change in (
        {"bpm": 0},
        {"bpm": 301},
        {"bpm": True},
        {"bpm": "120"},
        {"ts": 2.5},
        {"ts": -1},
        {"phase": "other"},
        {"id": "bad"},
        {"extra": 1},
        {"template_exercise_id": None},
        {"set_index": None},
        {"set_index": True},
        {"set_index": 4},
        {"template_exercise_id": 987654},
    ):
        assert post(client, day, good, dict(sample, **change)).status_code == 400
    assert post(client, day).status_code == 400
    assert post(client, day, *([sample] * 101)).status_code == 400
    assert post(client, day, {}).status_code == 400
    assert client.post(URL, {}, format="json").status_code == 400
    assert client.get(URL, {"date": day.date}).json() == EMPTY
    for invalid in ("", "2026-02-31", "20261201"):
        assert client.get(URL, {"date": invalid}).status_code == 400


def test_conflicting_uuid_does_not_replace_or_partially_insert(session):
    client, day, sample = session
    changed = dict(sample, bpm=100)
    assert post(client, day, sample, changed).status_code == 409
    assert client.get(URL, {"date": day.date}).json() == EMPTY
    assert post(client, day, sample, sample).json() == {"accepted": 2}
    assert post(client, day, dict(sample, id=str(uuid4())), changed).status_code == 409
    assert client.get(URL, {"date": day.date}).json()["samples"] == [sample]


def test_pulse_is_not_shared_or_given_to_review(session):
    client, day, sample = session
    Publication.objects.create(workout_day=day, published=True)
    thread = LLMProgramThread(user=day.user, program_id=day.source_folder_ids[0])

    def outputs():
        review = LLMProgramChatService(thread)._build_post_workout_context(
            workout_date=day.date
        )
        assert review["latest_workout_summary"]
        feed = client.get("/api/social/feed/").json()["results"]
        assert feed[0]["id"] == day.pk
        detail = client.get(f"/api/social/workouts/{day.pk}/").json()
        assert detail["sets"]
        return feed, detail, build_workout_widget_data(day), review

    before = outputs()
    assert post(client, day, sample).status_code == 200
    day.refresh_from_db()
    assert outputs() == before


def test_saved_slots_not_live_program_and_retry_after_plan_change(session):
    client, day, sample = session
    day.status = WorkoutDay.Status.COMPLETED_EARLY
    entry = day.plan_snapshot["folders"][0]["templates"][0]["exercises"][0]
    entry["sets"] = [{"set_index": 2}]
    day.save()
    assert post(client, day, sample).status_code == 400
    saved = dict(sample, set_index=2)
    assert post(client, day, saved).json() == {"accepted": 1}
    entry["is_active"] = False
    day.save()
    assert post(client, day, saved).json() == {"accepted": 1}
    assert post(client, day, dict(saved, id=str(uuid4()))).status_code == 400
    day.refresh_from_db()
    assert day.status == WorkoutDay.Status.COMPLETED_EARLY
