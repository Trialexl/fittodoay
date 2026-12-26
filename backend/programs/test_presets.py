import json
from pathlib import Path
from uuid import uuid4

import pytest
from django.contrib.auth import get_user_model
from rest_framework.test import APIClient

from programs.models import ProgramFolder
from workouts.models import Exercise_DB

URL = "/api/programs/presets/"
pytestmark = pytest.mark.django_db


@pytest.fixture
def api():
    client = APIClient()
    client.user = get_user_model().objects.create_user(email="preset@example.org")
    client.force_authenticate(client.user)
    return client


def test_catalog(api):
    response = api.get(URL)
    assert response.status_code == 200
    assert APIClient().get(URL).status_code in (401, 403)
    assert response.json() == json.loads(
        Path(__file__).with_name("presets.json").read_text()
    )
    items = response.json()["results"]
    assert len(items) == len({x["slug"] for x in items}) == 12
    for item in items:
        assert 2 <= len(item["days"]) <= 4
        for day in item["days"]:
            assert len(day["exercises"]) >= 3
            for move in day["exercises"]:
                assert move["weight"] is None and move["alternatives"] and move["tip"]
                assert bool(move["reps"]) != bool(move["seconds"])


@pytest.fixture
def plan(api):
    presets = api.get(URL).json()["results"]
    rows = {}
    for preset in presets:
        for day in preset["days"]:
            for move in day["exercises"]:
                for choice in [move, *move["alternatives"]]:
                    key = choice["exercise_id"]
                    rows[key] = Exercise_DB(
                        id=key,
                        name_ru=choice["name"],
                        has_time=bool(move["seconds"]),
                        has_weight=not move["seconds"],
                    )
    Exercise_DB.objects.bulk_create(rows.values())
    return presets[0]


def test_publication(api, plan):
    from django.contrib import admin
    from django.core.exceptions import ValidationError

    from programs.models import ProgramPreset

    row = ProgramPreset.objects.get(slug=plan["slug"])
    assert admin.site.is_registered(ProgramPreset)
    row.published = False
    row.save()
    assert len(api.get(URL).json()["results"]) == 11
    row.content["title"] = "Новый старт"
    row.published = True
    row.save()
    latest = api.get(URL).json()["results"][0]
    assert latest["version"] > plan["version"] and latest["title"] == "Новый старт"
    move = row.content["days"][0]["exercises"][0]
    for key, value in [
        ("exercise_id", "bad"),
        ("weight", 42),
        ("seconds", 20),
        ("rest", -1),
    ]:
        previous = move[key]
        move[key] = value
        with pytest.raises(ValidationError):
            row.full_clean()
        move[key] = previous


def post(api, plan, **changes):
    body = dict(
        version=plan["version"], request_id=str(uuid4()), mode="base", days=plan["days"]
    )
    return api.post(URL + plan["slug"] + "/copy/", {**body, **changes}, format="json")


def test_copy(api, plan):
    original = api.get(URL).json()
    first = plan["days"][0]
    first["weekday"] = 1
    move = first["exercises"][0]
    alt = move["alternatives"][0]["exercise_id"]
    move.update(
        exercise_id=alt, name="fake", sets=2, reps=7, weight=12.25, rest=80, tip="fake"
    )
    key = str(uuid4())
    result = post(api, plan, request_id=key)
    assert result.status_code == 201
    assert post(api, plan, request_id=key).json() == result.json()
    assert post(api, plan, request_id=key, action="replace").status_code == 409
    folder = api.user.program_folders.get(pk=result.json()["folder_id"])
    assert result.json() == dict(
        name=plan["title"], folder_id=folder.pk, is_active=False, calibration=True
    )
    assert not folder.is_active and api.user.program_folders.count() == 2
    for day, expected in zip(folder.templates.all(), plan["days"], strict=True):
        assert day.schedule_type == "weekly" and day.schedule_config == {
            "days_of_week": [expected["weekday"]]
        }
        for entry, target in zip(
            day.template_exercises.all(), expected["exercises"], strict=True
        ):
            assert entry.exercise_id == target["exercise_id"] and entry.note != "fake"
            assert (
                entry.rep_override,
                entry.set_override,
                entry.time_override,
                entry.rest_override,
                entry.weight_override,
            ) == (
                target["reps"],
                target["sets"],
                target["seconds"],
                target["rest"],
                target["weight"],
            )
    assert api.get(URL).json() == original
    assert post(api, plan, action="combine").status_code == 201
    assert api.user.program_folders.filter(is_active=True).count() == 2
    other = get_user_model().objects.create_user(email="other@example.org")
    assert post(api, plan, action="replace").status_code == 201
    assert api.user.program_folders.filter(is_active=True).count() == 1
    assert (
        api.user.program_folders.count() == 4 and other.program_folders.get().is_active
    )


def test_invalid_copy(api, plan):
    assert post(APIClient(), plan).status_code in (401, 403)
    assert post(api, plan, version=9).status_code == 409
    for override in [
        dict(request_id="bad"),
        dict(days=[]),
        dict(action="delete"),
        dict(mode="x"),
    ]:
        assert post(api, plan, **override).status_code == 400
    move = plan["days"][0]["exercises"][0]
    for key, bad in [
        ("sets", True),
        ("sets", 0),
        ("reps", None),
        ("seconds", 1),
        ("weight", -1),
        ("weight", 10.321),
        ("exercise_id", "Plank"),
        ("exercise_id", "Seated_Cable_Rows"),
    ]:
        before = move[key]
        move[key] = bad
        response = post(api, plan, action="replace")
        assert response.status_code == 400 and isinstance(
            response.json()["detail"], str
        )
        move[key] = before
    assert api.user.program_folders.get().is_active


def test_started_workout_and_rollback(api, plan, monkeypatch):
    from datetime import date

    from programs.models import TemplateExercise
    from workouts.models import WorkoutDay, WorkoutSetLog

    post(api, plan, action="combine")
    day = WorkoutDay.objects.create(
        user=api.user, date=date.today(), plan_snapshot={"folders": []}
    )
    WorkoutSetLog.objects.create(
        workout_day=day,
        template_exercise=TemplateExercise.objects.first(),
        set_index=1,
        actual_reps=3,
    )
    for action in ("replace", "combine"):
        assert post(api, plan, action=action).status_code == 409
    assert post(api, plan).status_code == 201
    day.refresh_from_db()
    assert day.plan_snapshot == {"folders": []} and day.set_logs.count() == 1
    day.status = WorkoutDay.Status.COMPLETED
    day.save()

    def fail(*args, **kwargs):
        raise RuntimeError("write failed")

    monkeypatch.setattr(TemplateExercise.objects, "bulk_create", fail)
    with pytest.raises(RuntimeError, match="write failed"):
        post(api, plan, action="replace")
    assert ProgramFolder.objects.filter(user=api.user, is_active=True).count() == 2
    assert api.user.program_folders.count() == 3


def preview(api, plan, mode="history", **changes):
    body = dict(version=plan["version"], mode=mode, days=plan["days"])
    return api.post(
        URL + plan["slug"] + "/preview/", {**body, **changes}, format="json"
    )


def test_history(api, plan):
    from datetime import date, timedelta

    from programs.models import TemplateExercise
    from workouts.models import WorkoutDay, WorkoutSetLog

    assert preview(APIClient(), plan).status_code in (401, 403)
    assert preview(api, plan, version=2).status_code == 409
    assert preview(api, plan, days=[]).status_code == 400
    assert preview(api, plan).json()["days"] == plan["days"]
    post(api, plan)
    slot = TemplateExercise.objects.filter(exercise_id="Leg_Press").first()
    other = get_user_model().objects.create_user(email="another@example.org")
    for age, owner, kind, key, kg in [
        (5, api.user, "system", "Leg_Press", 35),
        (4, api.user, "system", "Leg_Press", 40),
        (3, api.user, "custom", "Leg_Press", 60),
        (2, api.user, "system", "unrelated", 65),
        (1, other, "system", "Leg_Press", 90),
    ]:
        entry = dict(template_exercise_id=slot.pk, source=dict(type=kind, id=key))
        day = WorkoutDay.objects.create(
            user=owner,
            date=date.today() - timedelta(days=age),
            status="completed",
            plan_snapshot={"folders": [{"templates": [{"exercises": [entry]}]}]},
        )
        WorkoutSetLog.objects.create(
            workout_day=day,
            template_exercise=slot,
            set_index=1,
            actual_reps=10,
            actual_weight=kg,
        )
    plan["days"][0]["exercises"][0]["name"] = "forged"
    result = preview(api, plan).json()
    first, second = result["days"][0]["exercises"][:2]
    assert first["weight"] == 40 and first["name"] == "Жим ногами"
    assert second["weight"] is None and result["notes"]
    assert slot.weight_override is None and api.user.program_folders.count() == 2


def test_ai(api, plan, monkeypatch):
    import httpx

    monkeypatch.delenv("OPENROUTER_API_KEY", raising=False)
    assert preview(api, plan, "ai").status_code == 503
    monkeypatch.setenv("OPENROUTER_API_KEY", "isolated-test")
    monkeypatch.setenv("OPENROUTER_MODEL", "configured-model")
    change = dict(
        day=0, index=0, exercise_id="Leg_Press", sets=2, reps=8, seconds=None, rest=100
    )
    answer = dict(changes=[change], notes=["Меньше подходов в начале."])

    def transport(url, **kwargs):
        payload = kwargs["json"]
        assert payload["model"] == "configured-model"
        assert "Leg_Press" in str(payload) and api.user.email not in str(payload)
        return httpx.Response(
            200,
            request=httpx.Request("POST", url),
            json={"choices": [{"message": {"content": json.dumps(answer)}}]},
        )

    monkeypatch.setattr(httpx, "post", transport)
    response = preview(api, plan, "ai")
    assert response.status_code == 200
    result = response.json()
    plan["days"][0]["exercises"][0].update(sets=2, reps=8, rest=100)
    assert result == {"days": plan["days"], "notes": answer["notes"]}
    for invalid in [
        dict(exercise_id="Plank"),
        dict(sets=200),
        dict(weight=100),
        dict(day=-1),
        dict(index=99),
        dict(reps=None, seconds=100),
    ]:
        answer["changes"] = [{**change, **invalid}]
        response = preview(api, plan, "ai")
        assert response.status_code == 502 and "detail" in response.json()
    assert api.user.program_folders.count() == 1


def test_no_universal_weight_on_reload(api, plan):
    from workouts.services import resolve_defaults

    Exercise_DB.objects.filter(pk="Leg_Press").update(default_weight=100)
    result = post(api, plan).json()
    entry = (
        api.user.program_folders.get(pk=result["folder_id"])
        .templates.first()
        .template_exercises.first()
    )
    assert result["calibration"] and resolve_defaults(entry)["weight"] == 0
