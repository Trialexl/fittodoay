from collections import defaultdict
from datetime import timedelta
from fractions import Fraction

from django.db import transaction
from django.db.models import Prefetch, Q
from django.shortcuts import get_object_or_404
from django.http import Http404
from django.utils import timezone
from rest_framework import serializers
from rest_framework.response import Response
from rest_framework.views import APIView

from accounts.models import User
from programs.models import DayTemplate
from workouts.models import WorkoutDay
from workouts.services import template_matches_date
from .models import Block, Challenge, ChallengeInvite, Follow, RankingParticipant
from .records import best_sets
from .serializers import avatar_url, display_name
from .services import blocked_ids, friend_ids
from .views import lock_pair, own_profile_or_404


class ExplicitBoolean(serializers.Field):
    def to_internal_value(self, data):
        if not isinstance(data, bool):
            raise serializers.ValidationError("Требуется true или false.")
        return data


class Consent(serializers.Serializer):
    joined = ExplicitBoolean()


class RankingView(APIView):
    def post(self, request):
        own_profile_or_404(request)
        consent = Consent(data=request.data)
        consent.is_valid(raise_exception=True)
        joined = consent.validated_data["joined"]
        if joined:
            RankingParticipant.objects.get_or_create(user=request.user)
        else:
            RankingParticipant.objects.filter(user=request.user).delete()
        return Response({"joined": joined})


def friends_of(user):
    return User.objects.filter(
        pk__in=friend_ids(user.pk), is_active=True, profile__isnull=False
    ).exclude(pk__in=blocked_ids(user))


def finished():
    return WorkoutDay.objects.filter(
        status__in=WorkoutDay.FINISHED_STATUSES, set_logs__isnull=False
    ).distinct()


def planned_dates(ids, dates, today):
    # Never generate a plan here: that mutates WorkoutDay and can change its status.
    planned = defaultdict(set)
    templates = (
        DayTemplate.objects.filter(
            folder__user_id__in=ids,
            folder__is_active=True,
            is_active=True,
            template_exercises__is_active=True,
        )
        .select_related("folder")
        .distinct()
    )
    for template in templates:
        for day in dates:
            try:
                if template_matches_date(template, day):
                    planned[template.folder.user_id].add(day)
            except (ValueError, TypeError, AttributeError, ZeroDivisionError, OverflowError):
                # Malformed legacy schedule must not break friends' boards.
                continue
    # Preserve materialized past plans across template edits. Future dates stay live.
    saved = WorkoutDay.objects.filter(user_id__in=ids, date__in=dates, date__lte=today)
    for uid, day, sets in saved.values_list("user_id", "date", "plan_snapshot__total_sets"):
        if sets is not None:
            if sets:
                planned[uid].add(day)
            else:
                planned[uid].discard(day)
    return planned


def weekly_scores(ids, start, today):
    dates = [start + timedelta(days=i) for i in range(7)]
    planned = planned_dates(ids, dates, today)
    done = defaultdict(set)
    for uid, day in (
        finished()
        .filter(user_id__in=ids, date__in=dates, date__lte=today)
        .values_list("user_id", "date")
    ):
        done[uid].add(day)
    return {
        uid: {"done": len(planned[uid] & done[uid]), "planned": len(planned[uid])} for uid in ids
    }


def board(request, start, today):
    user = request.user
    joined = RankingParticipant.objects.filter(user=user).exists()
    people = {user.pk: user}
    if joined:
        people.update(
            friends_of(user)
            .filter(rankingparticipant__isnull=False)
            .select_related("profile")
            .in_bulk()
        )
    scores = weekly_scores(people.keys(), start, today)
    rows = []
    if joined:
        fractions = {
            uid: Fraction(s["done"], s["planned"]) for uid, s in scores.items() if s["planned"]
        }
        previous = None
        for i, uid in enumerate(sorted(fractions, key=lambda uid: (-fractions[uid], uid)), 1):
            value = fractions[uid]
            if previous != value:
                rank = i
                previous = value
            rows.append(
                {
                    **scores[uid],
                    "id": uid,
                    "name": display_name(people[uid]),
                    "avatar_url": avatar_url(people[uid], request),
                    "rank": rank,
                    "percent": round(100 * value),
                }
            )
    return {"joined": joined, "week_start": start, "me": scores[user.pk], "ranking": rows}


class MotivationView(APIView):
    def get(self, request):
        own_profile_or_404(request)
        week = request.query_params.get("week", "0")
        if week not in ("0", "1"):
            raise serializers.ValidationError({"week": "0 или 1"})
        today = timezone.localdate()
        start = today - timedelta(days=today.weekday(), weeks=int(week))
        data = board(request, start, today)
        data["challenges"] = challenges(request.user, today)
        days = finished().filter(user=request.user, date__lte=today)
        history = set(days.values_list("date", flat=True))
        streak, longest = streaks(request.user.pk, history, today, start)
        data["me"]["streak"] = streak
        data["awards"] = awards(request.user, days, len(history), longest, data["challenges"])
        return Response(data, headers={"Cache-Control": "private, no-store"})


class ChallengeInput(serializers.Serializer):
    title = serializers.CharField(max_length=44)
    goal = serializers.IntegerField(min_value=1, max_value=147)
    kind = serializers.ChoiceField(choices=Challenge.Kind.choices)
    friend_ids = serializers.ListField(
        child=serializers.IntegerField(min_value=1, max_value=2**63 - 1), max_length=20
    )

    def validate(self, attrs):
        ids = attrs["friend_ids"]
        if len(set(ids)) != len(ids) or bool(ids) == (attrs["kind"] == Challenge.Kind.PERSONAL):
            raise serializers.ValidationError("Проверьте список друзей.")
        size = len(ids) + 1 if attrs["kind"] == Challenge.Kind.TEAM else 1
        if attrs["goal"] > size * 7:
            raise serializers.ValidationError("Цель недостижима за семь дней.")
        return attrs


class ChallengeView(APIView):
    @transaction.atomic
    def post(self, request):
        own_profile_or_404(request)
        form = ChallengeInput(data=request.data)
        form.is_valid(raise_exception=True)
        data = form.validated_data
        ids = data.pop("friend_ids")
        owner = request.user
        list(User.objects.select_for_update().filter(pk__in=[owner.pk, *ids]).order_by("pk"))
        if friends_of(owner).filter(pk__in=ids).count() != len(ids):
            raise serializers.ValidationError("Можно пригласить только друзей.")
        links = (
            Follow.objects.select_for_update()
            .filter(
                Q(follower=owner, following_id__in=ids) | Q(following=owner, follower_id__in=ids),
                status=Follow.Status.ACCEPTED,
            )
            .order_by("pk")
        )
        edges = {(link.follower_id, link.following_id): link for link in links}
        if len(edges) != 2 * len(ids):
            raise serializers.ValidationError("Проверьте список друзей.")
        challenge = Challenge.objects.create(owner=owner, start=timezone.localdate(), **data)
        ChallengeInvite.objects.bulk_create(
            [
                ChallengeInvite(
                    challenge=challenge,
                    user_id=uid,
                    outgoing=edges[owner.pk, uid],
                    incoming=edges[uid, owner.pk],
                )
                for uid in ids
            ]
        )
        return Response({"id": challenge.pk})


def valid_invites():
    return ChallengeInvite.objects.filter(
        user__is_active=True,
        user__profile__isnull=False,
        outgoing__status=Follow.Status.ACCEPTED,
        incoming__status=Follow.Status.ACCEPTED,
    )


class Decision(serializers.Serializer):
    accept = ExplicitBoolean()


class RespondView(APIView):
    @transaction.atomic
    def post(self, request, pk):
        own_profile_or_404(request)
        form = Decision(data=request.data)
        form.is_valid(raise_exception=True)
        today = timezone.localdate()
        user = request.user
        invitation = get_object_or_404(
            valid_invites().select_related("challenge"),
            user=user,
            challenge_id=pk,
            challenge__owner__in=friends_of(user),
            accepted_on=None,
            challenge__start__range=(today - timedelta(days=6), today),
        )
        lock_pair(user, invitation.challenge.owner_id)
        game = get_object_or_404(Challenge.objects.filter(owner__in=friends_of(user)), pk=pk)
        if challenge_result(game, today, game_people(game), user)["status"] == "finished":
            raise Http404
        invitation = get_object_or_404(
            ChallengeInvite.objects.select_for_update(), pk=invitation.pk, accepted_on=None
        )
        if form.validated_data["accept"]:
            invitation.accepted_on = today
            invitation.save(update_fields=["accepted_on"])
        else:
            invitation.delete()
        return Response({"id": pk})


def game_people(game):
    people = {game.owner: game.start}
    for i in (
        valid_invites()
        .filter(challenge=game, accepted_on__isnull=False)
        .exclude(user_id__in=blocked_ids(game.owner))
        .select_related("user__profile")
    ):
        people[i.user] = i.accepted_on
    return people


def challenge_result(game, today, people, viewer, dates=None):
    end = game.start + timedelta(days=6)
    if dates is None:
        dates = defaultdict(set)
        for uid, day in (
            finished()
            .filter(user__in=people, date__range=(game.start, min(today, end)))
            .values_list("user_id", "date")
        ):
            dates[uid].add(day)
    scores = {p: 0 for p in people}
    reached = False
    # Freeze all scores at the first successful date; same-day winners tie.
    for i in range(7):
        day = game.start + timedelta(days=i)
        if day > today:
            break
        for player, joined in people.items():
            if joined <= day and day in dates[player.pk]:
                scores[player] += 1
        total = max(scores.values()) if game.kind == Challenge.Kind.RACE else sum(scores.values())
        if total >= game.goal:
            reached = True
            break
    return {
        "status": "finished" if reached or today > end else "active",
        "members": [{"id": p.pk, "name": display_name(p), "done": n} for p, n in scores.items()]
        if viewer in people
        else [],
    }


def challenges(user, today):
    invites = (
        valid_invites()
        .exclude(user_id__in=blocked_ids(user))
        .select_related("user__profile")
        .order_by("pk")
    )
    games = list(
        Challenge.objects.filter(
            Q(owner=user)
            | Q(pk__in=invites.filter(user=user).values("challenge_id"), owner__in=friends_of(user))
        )
        .select_related("owner__profile")
        .prefetch_related(Prefetch("invites", queryset=invites))
        .order_by("-id")
    )
    if not games:
        return []
    owners = {g.owner_id for g in games}
    players = {i.user_id for g in games for i in g.invites.all() if i.accepted_on}
    blocks = set(
        Block.objects.filter(Q(owner_id__in=owners) | Q(target_id__in=owners)).values_list(
            "owner_id", "target_id"
        )
    )
    dates = defaultdict(set)
    for uid, day in (
        finished()
        .filter(user_id__in=owners | players, date__range=(min(g.start for g in games), today))
        .values_list("user_id", "date")
    ):
        dates[uid].add(day)
    result = []
    for g in games:
        end = g.start + timedelta(days=6)
        people = {g.owner: g.start}
        pending = 0
        for invite in g.invites.all():
            if (invite.user_id, g.owner_id) in blocks or (g.owner_id, invite.user_id) in blocks:
                continue
            if invite.accepted_on:
                people[invite.user] = invite.accepted_on
            else:
                pending += 1
        row = {
            "id": g.pk,
            "title": g.title,
            "kind": g.kind,
            "goal": g.goal,
            "start": g.start,
            "end": end,
        }
        outcome = challenge_result(g, today, people, user, dates)
        closed = outcome["status"] == "finished"
        if user not in people:
            if not closed:
                result.append({**row, "status": "invited", "members": [], "pending": 0})
            continue
        result.append({**row, **outcome, "pending": 0 if closed else pending})
    return result


def streaks(uid, history, today, selected):
    # An unfinished current week does not break the streak. A missed past week does.
    if not history:
        return 0, 0
    weeks = {d - timedelta(days=d.weekday()) for d in history}
    dates = {week + timedelta(days=i) for week in weeks for i in range(7)}
    planned = planned_dates([uid], dates, today)[uid]
    current = today - timedelta(days=today.weekday())
    runs = defaultdict(int)
    for week in sorted(weeks):
        scheduled = {week + timedelta(days=i) for i in range(7)} & planned
        if scheduled and scheduled <= history:
            runs[week] = 1 + runs[week - timedelta(weeks=1)]
    if selected == current and not runs[selected]:
        selected -= timedelta(weeks=1)
    return runs[selected], max(runs.values())


def awards(user, days, count, longest, games):
    win = any(
        g["kind"] == Challenge.Kind.RACE
        and len(g["members"]) > 1
        and any(m["id"] == user.pk and m["done"] >= g["goal"] for m in g["members"])
        for g in games
    )
    milestones = [
        ("Первая тренировка", "Завершить первую тренировку", count >= 1),
        ("Первые десять", "Завершить 10 тренировок", count >= 10),
        ("Первая сотня", "Завершить 100 тренировок", count >= 100),
        ("Без пропусков", "Выполнить план шесть недель подряд", longest >= 6),
        (
            "Личный рекорд",
            "Зафиксировать личный максимум в упражнении с весом",
            best_sets(days, user).exists(),
        ),
        ("Первая победа", "Первым достичь цели в соревновании с друзьями", win),
    ]
    return [
        {"title": title, "description": desc, "earned": earned}
        for title, desc, earned in milestones
    ]
