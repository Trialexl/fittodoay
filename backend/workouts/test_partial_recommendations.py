from datetime import timedelta

import pytest
from django.contrib.auth import get_user_model
from rest_framework.test import APIClient

from agents.models import LLMProgramThread
from agents.services import LLMProgramChatService
from programs.models import TemplateExercise
from workouts.models import WorkoutDay, WorkoutSetLog
from workouts.services import generate_daily_plan, update_workout_status
from workouts.tests import TEST_DATE, _build_exercise, _build_template_exercise
from workouts.widget import build_workout_widget_data


@pytest.fixture(params=["unchanged", "new_id", "same_id"])
def workouts(request, db):
    user = get_user_model().objects.create_user(email="partial@example.com")
    a = _build_template_exercise(user, rep_override=10, weight_override=20)
    template = a.template

    def source(name):
        item = _build_exercise()
        item.name_ru = item.name_en = name
        item.save()
        return item

    def complete(date, exercises):
        day = generate_daily_plan(user, target_date=date)
        for entry in exercises:
            for index in range(1, 4):
                WorkoutSetLog.objects.create(
                    workout_day=day,
                    template_exercise=entry,
                    set_index=index,
                    actual_reps=10,
                    actual_weight=20,
                )
        update_workout_status(day)
        assert day.status == WorkoutDay.Status.COMPLETED
        return day

    b = TemplateExercise.objects.create(
        template=template, exercise=source("B"), sort_order=1
    )
    c = TemplateExercise.objects.create(
        template=template, exercise=source("C"), sort_order=2
    )
    previous = complete(TEST_DATE - timedelta(days=7), [a, b, c])
    expected = {a.pk, c.pk}
    if request.param == "new_id":
        b.delete()
        b = TemplateExercise.objects.create(
            template=template, exercise=source("D"), sort_order=1
        )
    elif request.param == "same_id":
        b.exercise = source("D")
        b.save()
    else:
        expected.add(b.pk)
    current = complete(TEST_DATE, [a, b, c])
    client = APIClient()
    client.force_authenticate(user=user)
    return client, previous, current, expected, b


def test_recommendations_apply_only_confirmed_entries(workouts):
    client, previous, current, expected, middle = workouts
    response = client.get("/api/workouts/recommendations/", {"date": TEST_DATE})
    assert response.status_code == 200
    recs = response.json()["folders"][0]["recommendations"]
    assert {rec["template_exercise_id"] for rec in recs} == expected
    items = [
        {
            "template_exercise_id": rec["template_exercise_id"],
            "rep_override": rec["suggested_reps"],
        }
        for rec in recs
    ]
    applied = client.post(
        "/api/workouts/recommendations/apply/", {"items": items}, format="json"
    )
    assert applied.json() == {"updated": len(expected)}
    reopened = client.get(
        "/api/workouts/plan/", {"date": TEST_DATE + timedelta(days=7)}
    )
    entries = reopened.json()["plan_snapshot"]["folders"][0]["templates"][0][
        "exercises"
    ]
    assert {
        entry["template_exercise_id"]
        for entry in entries
        if entry["defaults"]["reps"] == 11
    } == expected
    if middle.pk not in expected:
        middle.refresh_from_db()
        assert middle.rep_override is None and middle.weight_override is None


def test_review_does_not_attribute_old_sets_to_replacement(workouts):
    _, previous, current, expected, middle = workouts
    thread = LLMProgramThread.objects.create(
        user=current.user, program=middle.template.folder
    )
    progress = LLMProgramChatService(thread)._build_post_workout_context(
        workout_date=current.date
    )
    assert {
        action["template_exercise_id"] for action in progress["validated_actions"]
    } == expected
    trend = {
        entry["template_exercise_id"]: entry for entry in progress["exercise_trend"]
    }
    assert trend[middle.pk]["logged_sets"] == (6 if middle.pk in expected else 3)
    if middle.pk not in expected:
        decision = next(
            item
            for item in progress["policy_decisions"]
            if item["template_exercise_id"] == middle.pk
        )
        assert decision["mode"] == "FIRST_SESSION"
        snapshot = progress["workout_analysis_snapshot"]["exercises"]
        entry = next(
            item for item in snapshot if item["template_exercise_id"] == middle.pk
        )
        assert not entry["previous_sessions"]


def test_widget_compares_only_identical_lineups_but_keeps_recommendations(workouts):
    client, previous, current, expected, middle = workouts
    data = build_workout_widget_data(current)
    if middle.pk in expected:
        assert data["previous_date"] == previous.date
        assert data["load_delta"] == 0
    else:
        assert data["previous_date"] is None
        assert data["load_delta"] is None
        assert "%" not in data["verdict"]
    names = {
        te.exercise.name for te in TemplateExercise.objects.filter(pk__in=expected)
    }
    assert {line.split(":")[0] for line in data["recommendations"]} == names
    response = client.get("/api/workouts/widget/", {"date": current.date})
    assert response.status_code == 200
    assert response.content.startswith(b"\x89PNG\r\n\x1a\n")


def test_skipped_entry_keeps_its_own_earlier_history(workouts):
    client, previous, current, expected, middle = workouts
    earlier = generate_daily_plan(
        current.user, target_date=previous.date - timedelta(days=7)
    )
    entry_id = min(expected)
    for index in range(1, 4):
        WorkoutSetLog.objects.create(
            workout_day=earlier,
            template_exercise_id=entry_id,
            set_index=index,
            actual_reps=10,
            actual_weight=20,
        )
    previous.set_logs.filter(template_exercise_id=entry_id).delete()
    response = client.get("/api/workouts/recommendations/", {"date": TEST_DATE})
    recs = response.json()["folders"][0]["recommendations"]
    assert {rec["template_exercise_id"] for rec in recs} == expected
