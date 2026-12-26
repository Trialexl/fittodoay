import base64
from datetime import date, timedelta
from io import BytesIO

from PIL import Image

import pytest

from social.test_social061 import P, PRIVACY, pair, publication, share, started, workout_notes
from social.tests import make_workout
from workouts.models import WorkoutDay, WorkoutSetLog

pytestmark = pytest.mark.django_db


def test_normal_finish_publishes_one_redacted_widget_even_after_log_retry():
    owner, viewer, a, b = pair()
    b.post(P + f"users/{owner.pk}/follow/")
    a.post(P + f"users/{viewer.pk}/follow/")
    b.patch(PRIVACY, {"notify_workouts": True}, format="json")
    a.patch(PRIVACY, {"workout_visibility": "friends", "auto_publish": True}, format="json")
    day, payload = started(owner, 1)
    logs = "/api/workouts/logs/"
    assert a.post(logs, payload).status_code == 201
    assert a.post(logs, payload).status_code == 400
    assert workout_notes(b) == [day.pk]
    widget = dict(planned_sets=2, completed_sets=2, total_reps=20, comparison=None,
                  rows=[], recommendations=[])
    for client in (a, b):
        for path in ("feed/", f"profile/{owner.pk}/workouts/"):
            card, = client.get(P + path).json()["results"]
            assert card["id"] == day.pk and card["widget"] == widget
            assert card["tonnage"] is card["record"] is None
        detail = client.get(P + f"workouts/{day.pk}/").json()
        assert all(item["actual_weight"] is None for item in detail["sets"])
        assert detail["widget"]["rows"] == [dict(name="Присед", current="10 · 10", previous=None, badge=None)]
        assert "secret" not in str(detail)
    assert a.get(publication(day)).json()["widget"] == detail["widget"]


def sessions(owner):
    current = make_workout(owner)
    movement = current.set_logs.get().template_exercise
    movement.rep_override = 10
    movement.weight_override = 50
    movement.save()
    entry = {"template_exercise_id": movement.pk, "sets": [{"set_index": 1}],
             "source": {"type": "system", "id": movement.exercise_id, "name": "Присед"}}
    current.plan_snapshot = {"folders": [{"id": movement.template.folder_id, "templates": [
        {"id": movement.template_id, "exercises": [entry]}]}]}
    current.save()
    prior = WorkoutDay.objects.create(user=owner, date=date.today() - timedelta(days=1),
                                      status=WorkoutDay.Status.COMPLETED, plan_snapshot=current.plan_snapshot)
    WorkoutSetLog.objects.create(workout_day=prior, template_exercise=movement, set_index=1,
                                 actual_weight=40, actual_reps=7)
    return current, prior


FULL = dict(show_weights=True, show_tonnage=True)


def test_visible_completed_comparison_and_permission_changes():
    owner, _, a, b = pair()
    b.post(P + f"users/{owner.pk}/follow/")
    day, prior = sessions(owner)
    url = P + f"workouts/{day.pk}/"
    share(a, day, **FULL)
    share(a, prior, **FULL)
    comparison = dict(previous_date=str(prior.date), current_load=500, previous_load=280,
                      delta_percent=78.6, partial=False)
    assert b.get(P + "feed/").json()["results"][0]["widget"]["comparison"] == comparison
    widget = b.get(url).json()["widget"]
    assert widget["comparison"] == comparison and not widget["recommendations"]
    assert widget["rows"] == [dict(name="Присед", current="10 @ 50 кг", previous="7 @ 40 кг", badge="вес ↑")]
    for target in (prior, day):
        for flag in FULL:
            share(a, target, **{**FULL, flag: False})
            for client in (a, b):
                widget = client.get(url).json()["widget"]
                assert widget["comparison"] is None
                row = widget["rows"][0]
                if flag == "show_weights":
                    assert row["badge"] == "+3 повт."
                    assert "кг" not in row["previous" if target == prior else "current"]
            share(a, target, **FULL)
    share(a, prior, "friends", **FULL)
    assert b.get(url).json()["widget"]["rows"][0]["previous"] is None
    a.delete(publication(prior))
    for client in (a, b):
        widget = client.get(url).json()["widget"]
        assert widget["comparison"] is widget["rows"][0]["previous"] is widget["rows"][0]["badge"] is None


def test_only_common_completed_saved_sources_count_and_keep_plan_order():
    owner, _, a, b = pair()
    b.post(P + f"users/{owner.pk}/follow/")
    day, prior = sessions(owner)
    other = make_workout(owner, date.today() - timedelta(days=3)).set_logs.get().template_exercise
    for session in (day, prior):
        session.refresh_from_db()
        entries = session.plan_snapshot["folders"][0]["templates"][0]["exercises"]
        entries.insert(0, {"template_exercise_id": other.pk, "sets": [{"set_index": 1}],
                           "source": {"name": "Тяга", "type": "system", "id": other.exercise_id}})
        WorkoutSetLog.objects.create(workout_day=session, template_exercise=other, set_index=1,
                                     actual_weight=99, actual_reps=5)
        if session == prior:
            entries[0]["source"]["type"] = "custom"
        session.save()
        share(a, session, **FULL)
    url = P + f"workouts/{day.pk}/"
    widget = b.get(url).json()["widget"]
    assert [row["name"] for row in widget["rows"]] == ["Тяга", "Присед"]
    assert widget["rows"][0]["previous"] is None
    assert widget["comparison"]["partial"] and widget["comparison"]["current_load"] == 500
    entries[1]["sets"].append({"set_index": 2})
    prior.status = WorkoutDay.Status.COMPLETED_EARLY
    prior.save()
    widget = b.get(url).json()["widget"]
    assert widget["comparison"] is None and all(row["previous"] is None for row in widget["rows"])


def test_only_owner_workout_detail_gets_recommendations_not_share_preview():
    owner, _, a, b = pair()
    b.post(P + f"users/{owner.pk}/follow/")
    day, prior = sessions(owner)
    share(a, prior, **FULL)
    share(a, day, **FULL)
    url = P + f"workouts/{day.pk}/"
    assert a.get(url).json()["widget"]["recommendations"]
    for client, path in ((a, publication(day)), (b, url)):
        assert client.get(path).json()["widget"]["recommendations"] == []
    assert a.get(P + "feed/").json()["results"][0]["widget"]["recommendations"] == []
    share(a, day, show_weights=False)
    assert a.get(url).json()["widget"]["recommendations"] == []


def test_photo_replaces_feed_widget_without_replacing_post():
    owner, _, a, b = pair()
    b.post(P + f"users/{owner.pk}/follow/")
    day = make_workout(owner)
    share(a, day)
    url = P + f"workouts/{day.pk}/"
    for action in ("like/", "fire/"):
        assert a.post(url + action).status_code == 400
        assert b.post(url + action).status_code in (200, 201)
    comment = b.post(url + "comments/", {"text": "Класс"}).json()
    image = BytesIO()
    Image.new("RGB", (40, 50)).save(image, "JPEG")
    for photo in (base64.b64encode(image.getvalue()).decode(), None):
        assert share(a, day, photo_base64=photo).status_code == 200
        for client in (a, b):
            card, = client.get(P + "feed/").json()["results"]
            assert card["id"] == day.pk and card["latest_comment"]["id"] == comment["id"]
            assert card["like_count"] == card["fire_count"] == 1
            assert bool(card["photo_url"]) == bool(photo)
            if photo:
                assert card["widget"] is None
            else:
                assert card["widget"]["planned_sets"] is None
                assert card["widget"]["completed_sets"] == 1
                assert client.get(url + "photo/").status_code == 404


def test_private_and_early_finishes_stay_out_of_both_feeds_until_explicit_share():
    owner, _, a, b = pair()
    b.post(P + f"users/{owner.pk}/follow/")
    prefs = a.patch(PRIVACY, {"workout_visibility": "nobody", "auto_publish": True}, format="json")
    assert prefs.json()["auto_publish"] is False
    private, payload = started(owner, 2)
    assert a.post("/api/workouts/logs/", payload).status_code == 201
    assert not a.get(publication(private)).json()["published"]
    a.patch(PRIVACY, {"workout_visibility": "followers", "auto_publish": True}, format="json")
    early, _ = started(owner, 1)
    result = a.post("/api/workouts/finish-early/", {"date": str(early.date), "reason": "pain"})
    assert result.status_code == 200
    for client in (a, b):
        assert client.get(P + "feed/").json()["results"] == []
    share(a, early)
    card, = b.get(P + "feed/").json()["results"]
    assert card["id"] == early.pk and card["completion_percent"] == 50
    assert card["widget"] == dict(planned_sets=2, completed_sets=1, total_reps=10,
                                  rows=[], recommendations=[], comparison=None)
    assert "pain" not in str(card)
