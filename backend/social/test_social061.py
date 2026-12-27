from datetime import date, timedelta

import pytest
from social.tests import client_for, make_user, make_workout, png_upload
from social.models import Follow
from workouts.models import WorkoutDay

pytestmark = pytest.mark.django_db
P = "/api/social/"
PRIVACY = P + "privacy/"
NOTES = P + "notifications/"


def pair():
    owner, viewer = make_user("owner@example.com"), make_user("viewer@example.com")
    return owner, viewer, client_for(owner), client_for(viewer)


def test_mutual_follows_and_privacy():
    owner, viewer, a, b = pair()
    defaults = a.get(PRIVACY).json()
    flags = ("show_weights", "show_tonnage", "notify_workouts", "auto_publish")
    assert all(defaults.get(k) is False for k in flags)
    b.post(P + f"users/{owner.id}/follow/")
    assert a.get(P + "friends/").json()["results"] == []
    a.post(P + f"users/{viewer.id}/follow/")
    settings = dict.fromkeys(flags, True)
    settings.update(workout_visibility="friends", follow_policy="approval")
    assert a.patch(PRIVACY, settings, format="json").status_code == 200
    client_for(make_user("other@example.com")).post(P + f"users/{owner.id}/follow/")
    saved = a.get(PRIVACY).json()
    assert settings.items() <= saved.items()
    assert [saved[k + "_count"] for k in ("friends", "followers", "following", "requests")] == [1]*4
    assert a.get(P + "friends/").json()["results"][0]["id"] == viewer.pk
    assert all("friend" in {n["kind"] for n in client.get(NOTES).json()["results"]} for client in (a,b))
    assert a.delete(P + f"followers/{viewer.id}/").status_code == 204
    assert not b.get(P + "friends/").json()["results"]
    assert a.get(PRIVACY).json()["following_count"] == 1

def publication(day):
    return P + f"publications/{day.date}/"


def share(client, day, audience="followers", **settings):
    return client.put(publication(day), {"audience": audience, **settings}, format="json")


def test_manual_share_redacts_metrics_and_scopes_stats():
    owner, viewer, a, b = pair()
    day = make_workout(owner)
    private = make_workout(owner, date.today()-timedelta(days=1))
    pending = make_workout(owner, date.today()-timedelta(days=2), WorkoutDay.Status.PENDING)
    b.post(P + f"users/{owner.pk}/follow/")
    url = P + f"workouts/{day.id}/"
    profile = P + f"profile/{owner.pk}/"
    assert a.get(publication(day)).status_code == 200
    draft = a.get(publication(day)).json()
    assert draft["audience"] == "friends" and not draft["published"] and draft["duration_minutes"] is None
    assert draft["sets"][0]["actual_weight"] == 50 and draft["tonnage"] == 500
    for client, target in ((b, day), (a, pending)):
        assert client.get(publication(target)).status_code == share(client,target).status_code == client.delete(publication(target)).status_code == 404
    assert share(a, day, "friends", caption="hello").json()["published"]
    assert b.get(url).status_code == 404 and not b.get(P+"feed/").json()["results"]
    a.post(P + f"users/{viewer.id}/follow/")
    card = b.get(url).json()
    assert card["sets"][0]["actual_weight"] is card["tonnage"] is None
    assert card["caption"] == "hello" and card["comments_enabled"]
    assert b.get(P+"feed/").json()["results"][0]["tonnage"] is None
    stats = b.get(profile).json()["stats"]
    assert stats["workouts_count"] == 1 and stats["tonnage_7d"] is stats["tonnage_30d"] is None
    assert [x["id"] for x in a.get(P+"publications/").json()["results"]] == [day.pk]
    assert share(a,day,show_weights=True).json()["show_weights"]
    assert b.get(url).json()["sets"][0]["actual_weight"] == 50 and b.get(url).json()["tonnage"] is None
    assert share(a,day,show_weights=False,show_tonnage=True).status_code == 200
    assert b.get(url).json()["sets"][0]["actual_weight"] is None
    assert b.get(profile).json()["stats"]["tonnage_7d"] == 500
    for invalid in ({}, {"audience":"public"}, {"audience":"followers","caption":"a"*1001}):
        assert a.put(publication(private),invalid,format="json").status_code == 400
    assert a.delete(publication(day)).status_code == 204 and b.get(url).status_code == 404
    assert not share(a,day,"nobody").json()["published"]
    a.patch(PRIVACY,{"workout_visibility":"followers", "auto_publish":True},format="json")
    assert not b.get(P+"feed/").json()["results"]
    share(a,day)
    assert not a.patch(PRIVACY,{"workout_visibility":"nobody"}).json()["auto_publish"]
    a.patch(PRIVACY,{"workout_visibility":"followers"})
    assert not a.get(P+"publications/").json()["results"] and b.get(url).status_code == 404

@pytest.mark.django_db(transaction=True)
def test_migration_locks_history_to_continuous_follow():
    from django.db import connection
    from django.db.migrations.executor import MigrationExecutor
    from accounts.models import User
    executor = MigrationExecutor(connection)
    latest = executor.loader.graph.leaf_nodes()
    targets = [("social", "0001_initial"), ("accounts", "0009_social_identity"), ("workouts", "0024_early_completion")]
    try:
        executor.migrate(targets)
        # Reconstruct the exact pre-publication schema across all three branches.
        apps = executor.loader.project_state(targets).apps
        users = [apps.get_model("accounts.User").objects.create(email=f"old{i}@example.com") for i in range(4)]
        owner, viewer, pending, hidden = users
        for user in users:
            apps.get_model("accounts.UserProfile").objects.create(user=user, age=25, height_cm=175, weight_kg=72,
                workout_visibility="followers" if user == owner else "nobody")
        for src,dst,state in [(viewer,owner,"accepted"),(pending,owner,"pending"),(viewer,hidden,"accepted")]:
            apps.get_model("social.Follow").objects.create(follower=src, following=dst,status=state)
        days = apps.get_model("workouts.WorkoutDay").objects
        day = days.create(user=owner, date=date.today(),status="completed_early", finish_reason="pain")
        days.create(user=hidden,date=date.today(),status="completed")
        days.create(user=owner,date=date.today()-timedelta(days=1),status="pending")
        apps.get_model("social.WorkoutComment").objects.create(user=viewer, workout_day=day,text="saved")
        apps.get_model("social.WorkoutLike").objects.create(user=viewer, workout_day=day)
    finally:
        MigrationExecutor(connection).migrate(latest)
    a,b,c = [client_for(User.objects.get(pk=u.pk)) for u in users[:3]]
    url = P+f"workouts/{day.id}/"
    assert b.get(url).status_code == 200
    data = b.get(url).json()
    from social.models import Publication
    legacy = Publication.objects.get(workout_day_id=day.id)
    assert legacy.show_weights and legacy.show_tonnage
    assert data["liked_by_me"] and data["comment_count"] == 1 and data["tonnage"] == 0 and "pain" not in str(data)
    assert not a.get(PRIVACY).json()["auto_publish"] and len(b.get(P+"feed/").json()["results"]) == 1
    req = a.get(P+"follow-requests/").json()["results"][0]
    a.post(P+f"follow-requests/{req['id']}/accept/")
    follow = P+f"users/{owner.pk}/follow/"
    new = client_for(make_user("late@example.com"))
    new.post(follow)
    b.delete(follow)
    b.post(follow)
    for client in (b,c,new):
        assert client.get(url).status_code == 404
        assert not client.get(P+"feed/").json()["results"]
        assert client.get(P+f"profile/{owner.pk}/").json()["stats"]["workouts_count"] == 0
    assert share(a,day).status_code == 200 and new.get(url).status_code == 200

def test_block_is_bidirectional_and_filters_third_party_content(settings,tmp_path):
    settings.MEDIA_ROOT = tmp_path
    owner, viewer, a, b = pair()
    host = make_user("host@example.com")
    shared = make_workout(host)
    day = make_workout(owner)
    share(a,day)
    share(client_for(host),shared)
    thread = P+f"workouts/{shared.id}/"
    for client,name in ((a,"alpha"),(b,"bravo")):
        client.patch(PRIVACY,{"display_name":name})
        client.post(P+"avatar/",{"avatar":png_upload()},format="multipart")
        client.post(P+f"users/{host.pk}/follow/")
        client.post(thread+"comments/",{"text":name})
        client.post(thread+"like/")
    b.post(P+f"users/{owner.pk}/follow/")
    detail = P+f"workouts/{day.id}/"
    assert b.post(detail+"like/").status_code == 201
    b.patch(PRIVACY,{"follow_policy":"approval"})
    req = a.post(P+f"users/{viewer.pk}/follow/").json()["id"]
    block = P+f"users/{viewer.pk}/block/"
    assert a.post(block).status_code in (200,201,204)
    assert b.post(P+f"follow-requests/{req}/accept/").status_code == 404
    assert not Follow.objects.filter(follower__in=[owner,viewer], following__in=[owner,viewer]).exists()
    assert a.get(P+"blocked/").json()["results"][0]["id"] == viewer.pk
    assert not b.get(P+"blocked/").json()["results"]
    for client,user,name in ((a,viewer,"bravo"),(b,owner,"alpha")):
        for path in ("profile", "avatar"):
            assert client.get(P+f"{path}/{user.pk}/").status_code == 404
        assert not client.get(P+"users/?q="+name).json()["results"]
        assert client.post(P+f"users/{user.pk}/follow/").status_code == 404
        assert client.get(NOTES).json()["unread_count"] == client.post(NOTES+"read/",{"all":True},format="json").json()["unread_count"] == 0
        assert client.get(thread).json()["like_count"] == client.get(thread).json()["comment_count"] == 1
        assert name not in str(client.get(thread+"comments/").json())
    assert b.get(detail).status_code == b.post(detail+"like/").status_code == b.post(detail+"comments/",{"text":"no"}).status_code == 404
    assert a.delete(block).status_code == 204 and b.get(detail).status_code == 404
    assert not a.get(P+"blocked/").json()["results"]

def test_comment_author_edit_moderation_and_revocation():
    owner, viewer, a, b = pair()
    day = make_workout(owner)
    share(a,day)
    b.post(P+f"users/{owner.pk}/follow/")
    thread = P+f"workouts/{day.id}/comments/"
    url = P+"comments/%s/" % b.post(thread,{"text":"one"}).json()["id"]
    assert b.patch(url,{"text":"two"}).status_code == 200
    assert a.get(thread).json()["results"][0]["text"] == "two"
    assert a.patch(url,{"text":"bad"}).status_code == 404
    assert b.patch(url,{"text":" "}).status_code == 400
    share(a,day,comments_enabled=False)
    assert b.post(thread,{"text":"no"}).status_code == b.patch(url,{"text":"no"}).status_code == 403
    share(a,day,comments_enabled=True)
    a.delete(publication(day))
    assert b.patch(url,{"text":"no"}).status_code == b.delete(url).status_code == 404
    share(a,day)
    assert a.delete(url).status_code == 204
    url = P+"comments/%s/" % b.post(thread,{"text":"again"}).json()["id"]
    a.post(P+f"users/{viewer.pk}/block/")
    assert b.delete(url).status_code == a.delete(url).status_code == 404

def started(owner, offset):
    day = make_workout(owner, date.today()-timedelta(days=offset), WorkoutDay.Status.PENDING)
    movement = day.set_logs.get().template_exercise_id
    entry = {"template_exercise_id": movement,"sets":[{"set_index":1},{"set_index":2}],"note":"secret"}
    day.plan_snapshot = {"folders":[{"templates":[{"exercises":[entry]}]}]}
    day.save()
    return day, {"workout_day":day.pk,"template_exercise":movement,"set_index":2,"actual_weight":"40.00","actual_reps":10}


def workout_notes(client):
    return [n["workout_day_id"] for n in client.get(NOTES).json()["results"] if n["kind"] == "workout"]

def test_auto_on_normal_finish_only_and_resume_requires_manual_republish():
    owner, viewer, a, b = pair()
    b.post(P+f"users/{owner.pk}/follow/")
    a.post(P+f"users/{viewer.pk}/follow/")
    b.patch(PRIVACY,{"notify_workouts":True},format="json")
    day, payload = started(owner,4)
    logs = "/api/workouts/logs/"
    assert a.post(logs,payload).status_code == 201
    assert not a.get(publication(day)).json()["published"]
    a.patch(PRIVACY,{"workout_visibility":"friends","auto_publish":True,"show_weights":True},format="json")
    normal, payload = started(owner,3)
    saved = a.post(logs,payload)
    assert saved.status_code == 201
    assert a.get(publication(normal)).json()["published"]
    card = b.get(P+"feed/").json()["results"][0]
    assert card["show_weights"] and card["tonnage"] is None and card["audience"] == "friends"
    assert workout_notes(b) == [normal.pk]
    assert a.delete(logs+str(saved.json()["id"])+"/").status_code == 204
    assert not workout_notes(b)
    assert a.post(logs,payload).status_code == 201
    assert not a.get(publication(normal)).json()["published"]
    early,payload = started(owner,2)
    data = {"date":str(early.date),"reason":"pain"}
    assert a.post("/api/workouts/finish-early/",data).status_code == 200
    assert not a.get(publication(early)).json()["published"] and not workout_notes(b)
    share(a,early)
    detail = P+f"workouts/{early.pk}/"
    assert "pain" not in str(b.get(detail).json()) and "secret" not in str(b.get(detail).json())
    assert b.post(detail+"like/").status_code == 201
    assert a.post("/api/workouts/resume/",data).status_code == 200
    assert b.get(detail).status_code == 404
    assert a.post(logs,payload).status_code == 201
    assert not a.get(publication(early)).json()["published"]
    share(a,early)
    assert b.get(detail).json()["liked_by_me"] and workout_notes(b)==[early.pk]

def test_like_groups_filter_before_pagination_and_read():
    owner, viewer, a, b = pair()
    other = make_user("second@example.com")
    c = client_for(other)
    day = make_workout(owner)
    for client in (b,c):
        client.post(P+f"users/{owner.pk}/follow/")
    a.post(P+f"users/{viewer.pk}/follow/")
    c.patch(PRIVACY,{"notify_workouts":True},format="json")
    share(a,day)
    assert not workout_notes(b) and not workout_notes(c)
    a.post(NOTES+"read/",{"all":True},format="json")
    for client in (b,c):
        client.post(P+f"workouts/{day.id}/like/")
    notes = a.get(NOTES+"?limit=1").json()
    assert notes["unread_count"] == 1
    group = notes["results"][0]
    assert group["count"] == 2 and group["actor"]["id"] == other.pk
    assert a.post(NOTES+"read/",{"ids":[group["id"]]},format="json").json()["unread_count"] == 0
    a.post(P+f"users/{other.pk}/block/")
    group = a.get(NOTES).json()["results"][0]
    assert group["count"] == 1 and group["actor"]["id"] == viewer.pk and group["is_read"]
    a.delete(P+f"users/{other.pk}/block/")
    assert a.get(NOTES).json()["results"][0]["count"] == 2
    c.post(P+f"users/{owner.pk}/block/")
    assert a.get(NOTES).json()["results"][0]["count"] == 1

def test_unread_like_groups_are_deduplicated_across_interleaved_activity():
    owner, viewer, a, b = pair()
    other = make_user("third@example.com"); c = client_for(other)
    today = date.today()
    first, second = make_workout(owner, today), make_workout(owner, today-timedelta(days=1))
    for client in (b, c):
        client.post(P+f"users/{owner.pk}/follow/")
    share(a, first); share(a, second)
    a.post(NOTES+"read/", {"all": True}, format="json")
    b.post(P+f"workouts/{first.id}/like/")
    b.post(P+f"workouts/{second.id}/like/")
    c.post(P+f"workouts/{first.id}/like/")
    data = a.get(NOTES+"?limit=100").json()
    assert data["unread_count"] == 2
    assert sorted(row["count"] for row in data["results"] if row["kind"] == "like") == [1, 2]

def test_mcp_upsert_triggers_normal_completion_autopublish():
    from mcp_gateway.domain_tools import _upsert_workout_set
    owner, viewer, a, b = pair()
    a.patch(PRIVACY, {"workout_visibility": "friends", "auto_publish": True})
    b.post(P + f"users/{owner.pk}/follow/")
    a.post(P + f"users/{viewer.pk}/follow/")
    day, payload = started(owner, 5)
    _upsert_workout_set(user_id=owner.pk, workout_date=day.date, template_exercise_id=payload["template_exercise"],
                        set_index=2, actual_reps=10, actual_weight="40.00", actual_time=None)
    day.refresh_from_db()
    assert day.status == WorkoutDay.Status.COMPLETED
    assert a.get(publication(day)).json()["published"]
    assert b.get(P + f"workouts/{day.pk}/").status_code == 200
