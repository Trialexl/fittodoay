from datetime import date, timedelta

import pytest
from django.contrib.auth import get_user_model
from rest_framework.test import APIClient

from workouts.models import WorkoutDay
from workouts.tests import _build_day_with_logs

FINISH = "/api/workouts/finish-early/"
RESUME = "/api/workouts/resume/"


@pytest.fixture
def partial(db):
    user = get_user_model().objects.create_user(email="early@example.com")
    day, te = _build_day_with_logs(user, actual_reps=[12])
    day.date = date.today()
    day.save()
    client = APIClient()
    client.force_authenticate(user)
    return client, day, te


def test_finish_persists_snapshot_and_full_plan(partial):
    client, day, te = partial
    body = {"date": day.date.isoformat(), "reason": "pain"}
    response = client.post(FINISH, body, format="json")
    assert response.status_code == 200
    plan = response.json()
    assert (plan["status"], plan["finish_reason"]) == ("completed_early", "pain")
    assert plan["plan_snapshot"] == day.plan_snapshot
    assert len(plan["set_logs"]) == 1 and "weigh_in" in plan
    assert client.post(FINISH, body, format="json").json() == plan
    te.refresh_from_db()
    assert te.set_override == 3 and te.is_active
    te.template.folder.is_active = False
    te.template.folder.save()
    assert client.get("/api/workouts/plan/", {"date": body["date"]}).json() == plan


@pytest.mark.parametrize("case", ["empty", "inactive", "extra", "full"])
def test_only_partial_active_plan_can_finish(partial, case):
    client, day, te = partial
    if case == "empty":
        day.set_logs.all().delete()
    elif case == "extra":
        day.set_logs.update(set_index=99)
    elif case == "inactive":
        day.plan_snapshot["folders"][0]["templates"][0]["exercises"][0][
            "is_active"
        ] = False
        day.save()
    else:
        for i in [2, 3]:
            day.set_logs.create(template_exercise=te, set_index=i, actual_reps=10)
    assert client.post(FINISH, {"date": day.date}).status_code == 400
    day.refresh_from_db()
    assert day.status == "pending"


def test_private_and_validated(partial):
    client, day, _ = partial
    body = {"date": day.date.isoformat()}
    assert client.post(FINISH, {**body, "reason": "unknown"}).status_code == 400
    assert client.post(FINISH, {}).status_code == 400
    assert APIClient().post(FINISH, body).status_code in (401, 403)
    client.force_authenticate(
        get_user_model().objects.create_user(email="other@example.com")
    )
    assert client.post(FINISH, body).status_code == 404
    assert WorkoutDay.objects.count() == 1


def test_resume_clears_reason_and_is_repeatable(partial):
    client, day, _ = partial
    body = {"date": day.date.isoformat()}
    client.post(FINISH, {**body, "reason": "time"})
    response = client.post(RESUME, body)
    assert response.status_code == 200
    plan = response.json()
    assert (plan["status"], plan["finish_reason"]) == ("pending", "")
    assert len(plan["set_logs"]) == 1 and "weigh_in" in plan
    assert client.post(RESUME, body).json() == plan
    day.refresh_from_db()
    assert day.status == "pending" and day.finish_reason == ""


def test_widget_displays_active_percentage_and_actual_tonnage(partial, monkeypatch):
    from PIL import ImageDraw
    from workouts.widget import build_workout_widget_data

    client, day, te = partial
    day.set_logs.create(template_exercise=te, set_index=99, actual_time=60)
    client.post(FINISH, {"date": day.date, "reason": "pain"})
    day.refresh_from_db()
    drawn = []
    original = ImageDraw.ImageDraw.text

    def capture(self, xy, text, *args, **kwargs):
        drawn.append(str(text))
        return original(self, xy, text, *args, **kwargs)

    monkeypatch.setattr(ImageDraw.ImageDraw, "text", capture)
    response = client.get("/api/workouts/widget/", {"date": day.date})
    assert response.status_code == 200 and response.content.startswith(b"\x89PNG")
    assert "33%" in drawn and "288 кг" in drawn and "pain" not in str(drawn)
    data = build_workout_widget_data(day)
    assert data["completed_sets"] == 1 and data["planned_sets"] == 3
    assert not data["recommendations"]


@pytest.mark.parametrize("common", [True, False])
def test_compare_only_fully_logged_common_exercises(partial, common):
    from workouts.widget import build_workout_widget_data
    from workouts.tests import _build_template_exercise
    from workouts.services import generate_daily_plan

    client, day, te = partial
    second = _build_template_exercise(day.user, rep_override=10, set_override=1)
    other = generate_daily_plan(day.user, date(2024, 6, 10))
    day.plan_snapshot = other.plan_snapshot
    day.save()
    previous = WorkoutDay.objects.create(
        date=day.date - timedelta(days=7),
        user=day.user,
        plan_snapshot=day.plan_snapshot,
        status="completed",
    )
    for i in [1, 2, 3]:
        previous.set_logs.create(
            template_exercise=te, set_index=i, actual_reps=10, actual_weight=24
        )
    previous.set_logs.create(
        template_exercise=second, set_index=1, actual_reps=10, actual_weight=20
    )
    if common:
        day.set_logs.create(
            template_exercise=second, set_index=1, actual_reps=12, actual_weight=20
        )
    client.post(FINISH, {"date": day.date})
    day.refresh_from_db()
    data = build_workout_widget_data(day)
    assert data["load_delta"] == (20 if common else None)
    assert data["previous_date"] == (previous.date if common else None)
    assert data["load"] == (528 if common else 288)
    assert all(row["badge"] == "—" for row in data["rows"] if row["previous"] == "—")


def test_assistant_gets_private_reason_but_no_partial_actions(partial):
    from agents.models import LLMProgramThread
    from agents.services import LLMProgramChatService
    from workouts.recommendations import generate_recommendations_for_day

    client, day, te = partial
    client.post(FINISH, {"date": day.date, "reason": "fatigue"})
    thread = LLMProgramThread.objects.create(user=day.user, program=te.template.folder)
    context = LLMProgramChatService(thread)._build_post_workout_context(
        workout_date=day.date
    )
    summary = context["latest_workout_summary"]
    assert summary["status"] == "completed_early"
    assert summary.get("finish_reason") == "fatigue"
    assert summary["completion_percent"] == 33
    assert not context["validated_actions"]
    day.refresh_from_db()
    assert not generate_recommendations_for_day(day)


@pytest.mark.parametrize("method", ["post", "patch", "delete", "mcp"])
def test_closed_day_requires_resume_before_log_mutation(partial, method):
    client, day, te = partial
    client.post(FINISH, {"date": day.date})
    log = day.set_logs.get()
    if method == "mcp":
        from mcp_gateway.domain_tools import _upsert_workout_set

        with pytest.raises(ValueError):
            _upsert_workout_set(
                user_id=day.user_id,
                workout_date=day.date,
                template_exercise_id=te.pk,
                set_index=2,
                actual_reps=10,
                actual_weight="24",
                actual_time=None,
            )
    else:
        url = "/api/workouts/logs/"
        if method != "post":
            url += f"{log.pk}/"
        body = {
            "workout_day": day.pk,
            "template_exercise": te.pk,
            "set_index": 2,
            "actual_reps": 10,
        }
        assert getattr(client, method)(url, body, format="json").status_code == 400
    day.refresh_from_db()
    assert day.status == "completed_early" and day.set_logs.get().actual_reps == 12


def test_social_shares_actual_totals_not_reason(partial):
    from accounts.models import UserProfile
    from social.models import Follow
    from social.tests import client_for, make_user

    client, day, _ = partial
    owner = day.user
    UserProfile.objects.create(
        user=owner,
        workout_visibility=UserProfile.WorkoutVisibility.FOLLOWERS,
        goal=UserProfile.Goal.STRENGTH,
        gender=UserProfile.Gender.OTHER,
        age=30,
        weight_kg=75,
        height_cm=175,
        level=UserProfile.Level.INTERMEDIATE,
    )
    viewer = make_user("follower@example.com")
    Follow.objects.create(
        follower=viewer, following=owner, status=Follow.Status.ACCEPTED
    )
    from social.models import Publication
    Publication.objects.create(
        workout_day=day, audience="followers", published=True, show_tonnage=True
    )
    client.post(FINISH, {"date": day.date, "reason": "pain"})
    follower = client_for(viewer)
    detail = follower.get(f"/api/social/workouts/{day.id}/")
    assert detail.status_code == 200
    for payload in [
        detail.json(),
        follower.get("/api/social/feed/").json()["results"][0],
    ]:
        assert payload["completion_percent"] == 33 and payload["exercise_count"] == 1
        assert payload["tonnage"] == 288 and payload["set_count"] == 1
        assert "finish_reason" not in payload and "pain" not in str(payload)
