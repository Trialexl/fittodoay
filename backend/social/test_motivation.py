from datetime import date, timedelta

import pytest
from django.utils import timezone

from programs.models import DayTemplate
from social.models import Block, Follow
from social.tests import client_for, make_user, make_workout
from workouts.models import WorkoutDay

pytestmark = pytest.mark.django_db
URL = "/api/social/motivation/"
MON = date(2026, 12, 21)


@pytest.fixture(autouse=True)
def sunday(monkeypatch):
    monkeypatch.setattr(timezone, "localdate", lambda: MON + timedelta(days=6))


def friends(a, b):
    for x, y in ((a, b), (b, a)):
        Follow.objects.create(follower=x, following=y, status="accepted")


def schedule(user, planned, done):
    for i in done:
        day = make_workout(user, MON + timedelta(days=i))
    DayTemplate.objects.filter(folder__user=user).update(
        schedule_type="custom",
        schedule_config={
            "specific_dates": [(MON + timedelta(days=i)).isoformat() for i in planned]
        },
    )
    return day


def join(user, value=True):
    return client_for(user).post(URL + "ranking/", {"joined": value}, format="json")


def test_weekly_plan_and_consent():
    a, b, c, d = [make_user(f"{i}@example.org") for i in range(4)]
    friends(a, b)
    friends(c, a)
    Follow.objects.create(follower=a, following=d, status="accepted")
    schedule(a, [-7, -6, 0, 1], [-7, 0, 1, 4])
    schedule(b, range(3), range(3))
    schedule(c, range(4), range(3))
    schedule(d, [0], [0])
    client = client_for(a)
    assert client_for(None).get(URL).status_code in (401, 403)
    assert client.get(URL).status_code == 200
    assert client.get(URL).json()["ranking"] == []
    assert client.get(URL + "?week=2").status_code == 400
    for u in (a, b, c, d):
        assert join(u).status_code == 200
    data = client.get(URL).json()
    assert data["joined"] and data["week_start"] == MON.isoformat()
    assert [
        (x["id"], x["rank"], x["done"], x["planned"], x["percent"]) for x in data["ranking"]
    ] == [(a.id, 1, 2, 2, 100), (b.id, 1, 3, 3, 100), (c.id, 3, 3, 4, 75)]
    assert "@" not in str(data) and "Присед" not in str(data)
    previous = client.get(URL + "?week=1").json()
    assert previous["week_start"] == "2026-12-14"
    assert previous["me"]["done"] == 1 and previous["me"]["planned"] == 2
    assert [row["id"] for row in previous["ranking"]] == [a.pk]
    join(b, False)
    Block.objects.create(owner=c, target=a)
    assert [row["id"] for row in client.get(URL).json()["ranking"]] == [a.pk]


GAMES = URL + "challenges/"


def create(user, kind, goal, *others):
    return client_for(user).post(
        GAMES,
        {"title": "Спорт", "goal": goal, "kind": kind, "friend_ids": [u.pk for u in others]},
        format="json",
    )


def games(user):
    resp = client_for(user).get(URL)
    assert resp.status_code == 200
    return resp.json()["challenges"]


def respond(user, pk, accept):
    return client_for(user).post(f"{GAMES}{pk}/respond/", {"accept": accept}, format="json")


def test_team_consent_progress_and_block():
    a, b, c, other = [make_user(f"{i}@example.org") for i in range(4)]
    friends(a, b)
    friends(a, c)
    assert create(a, "team", 10, b, c).status_code == 200
    pk = games(a)[0]["id"]
    day = make_workout(b, MON + timedelta(days=6))
    make_workout(b, MON + timedelta(days=5))
    make_workout(b, MON + timedelta(days=7))
    assert games(a)[0]["pending"] == 2
    assert [m["id"] for m in games(a)[0]["members"]] == [a.pk]
    assert games(b)[0]["status"] == "invited" and not games(b)[0]["members"]
    assert not games(other) and respond(other, pk, True).status_code == 404
    assert respond(c, pk, False).status_code == 200 and not games(c)
    assert respond(c, pk, True).status_code == 404
    assert respond(b, pk, True).status_code == 200
    game = games(a)[0]
    assert game["status"] == "active" and game["pending"] == 0
    assert (game["start"], game["end"]) == ("2026-12-27", "2027-01-02")
    assert sum(m["done"] for m in game["members"]) == 1
    day.status = WorkoutDay.Status.PENDING
    day.save()
    assert sum(m["done"] for m in games(a)[0]["members"]) == 0
    Block.objects.create(owner=b, target=a)
    assert not games(b) and [m["id"] for m in games(a)[0]["members"]] == [a.pk]


def test_private_goal_validation_and_expiry(monkeypatch):
    a, b = make_user("a@example.org"), make_user("b@example.org")
    assert create(a, "race", 3, b).status_code == 400
    friends(a, b)
    for kind, goal, participants in [
        ("personal", 2, [b]),
        ("race", 8, [b]),
        ("race", 2, []),
        ("team", 0, [b]),
        ("race", 3, [b, b]),
        ("team", 2, [a]),
    ]:
        assert create(a, kind, goal, *participants).status_code == 400
    assert create(a, "personal", 1).status_code == 200
    make_workout(a, MON + timedelta(days=6), WorkoutDay.Status.COMPLETED_EARLY)
    assert not games(b) and games(a)[0]["status"] == "finished"
    assert create(a, "race", 2, b).status_code == 200
    pk = games(b)[0]["id"]
    monkeypatch.setattr(timezone, "localdate", lambda: MON + timedelta(days=13))
    assert not games(b) and respond(b, pk, True).status_code == 404
    assert all(g["status"] == "finished" for g in games(a))


def earned(user):
    return {row["title"] for row in client_for(user).get(URL).json()["awards"] if row["earned"]}


def test_race_first_to_goal_and_closed_invites(monkeypatch):
    a, b, c = [make_user(f"{i}@example.org") for i in range(3)]
    friends(a, b)
    friends(a, c)
    assert create(a, "race", 2, b, c).status_code == 200
    pk = games(b)[0]["id"]
    assert respond(b, pk, True).status_code == 200
    for u, i in [(a, 6), (b, 6), (b, 7), (a, 8), (a, 9)]:
        make_workout(u, MON + timedelta(days=i))
    monkeypatch.setattr(timezone, "localdate", lambda: MON + timedelta(days=9))
    assert not games(c)
    assert respond(c, pk, True).status_code == 404
    assert games(a)[0]["status"] == "finished"
    assert {m["id"]: m["done"] for m in games(a)[0]["members"]} == {a.pk: 1, b.pk: 2}
    assert "Первая победа" in earned(b) and "Первая победа" not in earned(a)
    Follow.objects.filter(follower=a, following=b).delete()
    Follow.objects.create(follower=a, following=b, status="accepted")
    assert not games(b)


def test_streak_milestones_and_records_private():
    a, b = make_user("a@example.org"), make_user("b@example.org")
    assert not earned(b)
    days = [-7 * i for i in range(6)]
    schedule(a, days, days)
    assert client_for(a).get(URL).json()["me"]["streak"] == 6
    assert {"Без пропусков", "Личный рекорд", "Первая тренировка"} <= earned(a)
    assert "Первая сотня" not in earned(a)
    assert not earned(b)
    WorkoutDay.objects.filter(user=a, date=MON - timedelta(days=7)).update(status="pending")
    assert client_for(a).get(URL).json()["me"]["streak"] == 1


def test_snapshots_and_unlogged_days():
    a = make_user("a@example.org")
    day = schedule(a, [0, 1], [0])
    day.plan_snapshot = {"total_sets": 1}
    day.save()
    DayTemplate.objects.filter(folder__user=a).update(is_active=False)
    WorkoutDay.objects.create(
        user=a, date=MON + timedelta(days=1), plan_snapshot={"total_sets": 2}, status="completed"
    )
    assert client_for(a).get(URL).json()["me"] == {"done": 1, "planned": 2, "streak": 0}


def test_explicit_consent_only():
    a, b = make_user("a@example.org"), make_user("b@example.org")
    friends(a, b)
    assert join(a, "yes").status_code == 400
    assert create(a, "race", 3, b).status_code == 200
    pk = games(b)[0]["id"]
    assert respond(b, pk, 1).status_code == 400
    assert games(b)[0]["status"] == "invited"


def test_team_goal_counts_each_day_once_after_acceptance(monkeypatch):
    a, b, c = [make_user(f"{i}@example.org") for i in range(3)]
    friends(a, b)
    friends(a, c)
    assert create(a, "team", 2, b, c).status_code == 200
    pk = games(b)[0]["id"]
    make_workout(b, MON + timedelta(days=6))
    day = make_workout(a, MON + timedelta(days=6))
    log = day.set_logs.get()
    log.pk = None
    log.set_index = 2
    log.save()
    monkeypatch.setattr(timezone, "localdate", lambda: MON + timedelta(days=7))
    assert respond(b, pk, True).status_code == 200
    assert respond(c, pk, True).status_code == 200
    assert games(a)[0]["status"] == "active"
    make_workout(b, MON + timedelta(days=7))
    assert games(a)[0]["status"] == "finished"
    Block.objects.create(owner=b, target=c)
    for viewer, hidden in ((b, c), (c, b)):
        assert hidden.id not in {m["id"] for m in games(viewer)[0]["members"]}
