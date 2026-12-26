from datetime import date
from hashlib import sha256

from django.contrib.auth import get_user_model
from django.db import transaction
from django.shortcuts import get_object_or_404
from rest_framework.exceptions import APIException, ParseError
from rest_framework.permissions import IsAuthenticated
from rest_framework.response import Response
from rest_framework.views import APIView

from workouts.models import Exercise_DB, WorkoutDay

from .models import (
    DayTemplate,
    PresetCopy,
    ProgramFolder,
    ProgramPreset,
    TemplateExercise,
)
from .preset_ai import suggest
from .preset_schema import Choice, Content, CopyRequest, PreviewRequest


class Conflict(APIException):
    status_code = 409


class PresetList(APIView):
    permission_classes = [IsAuthenticated]

    def get(self, request):
        rows = ProgramPreset.objects.filter(published=True).order_by("pk")
        return Response({"results": [row.as_dict() for row in rows]})


def parse(schema, payload):
    try:
        return schema.model_validate(payload)
    except ValueError as exc:
        raise ParseError("Проверьте дни, упражнения и параметры программы.") from exc


def validated_week(slug, payload, *, lock=False):
    rows = ProgramPreset.objects.filter(published=True)
    row = get_object_or_404(rows.select_for_update() if lock else rows, slug=slug)
    if row.version != payload.version:
        raise Conflict("Программа обновлена. Откройте её заново.")
    content = Content.model_validate(row.content)
    catalog = Exercise_DB.objects.in_bulk(
        {m.exercise_id for d in payload.days for m in d.exercises}
    )
    invalid = "Состав программы не соответствует шаблону."
    if len(payload.days) != len(content.days):
        raise ParseError(invalid)
    for day, original in zip(payload.days, content.days):
        if len(day.exercises) != len(original.exercises):
            raise ParseError(invalid)
        day.name = original.name
        for move, base in zip(day.exercises, original.exercises):
            if move.exercise_id not in {
                c.exercise_id for c in [base, *base.alternatives]
            }:
                raise ParseError(invalid)
            source = catalog.get(move.exercise_id)
            if not source:
                raise Conflict("Упражнение недоступно. Обновите каталог.")
            if source.has_time != bool(move.seconds) or (
                not source.has_weight and move.weight not in (None, 0)
            ):
                raise ParseError(invalid)
            move.name = source.name
            move.tip = base.tip
            move.alternatives = [
                c for c in base.alternatives if c.exercise_id != move.exercise_id
            ]
            if move.exercise_id != base.exercise_id:
                move.alternatives.append(
                    Choice(exercise_id=base.exercise_id, name=base.name)
                )
    return content, catalog


def create_folder(user, content, payload, catalog):
    folders = ProgramFolder.objects.filter(user=user)
    existing = dict(folders.values_list("name", "sort_order"))
    name = content.title
    number = 1
    while name in existing:
        number += 1
        suffix = f" ({number})"
        name = content.title[: 120 - len(suffix)] + suffix
    if payload.action == "replace":
        folders.filter(is_active=True).update(is_active=False)
    folder = ProgramFolder.objects.create(
        user=user,
        name=name,
        comment=content.description,
        sort_order=max(existing.values(), default=-1) + 1,
        is_active=payload.action != "inactive",
    )
    entries = []
    calibration = False
    for order, day in enumerate(payload.days):
        template = DayTemplate.objects.create(
            folder=folder,
            name=day.name,
            sort_order=order,
            schedule_type=DayTemplate.ScheduleType.WEEKLY,
            schedule_config={"days_of_week": [day.weekday]},
        )
        for rank, move in enumerate(day.exercises):
            source = catalog[move.exercise_id]
            # resolve_defaults falls back to the catalog when an override is null.
            weight = 0 if move.weight is None and source.default_weight else move.weight
            if source.has_weight and not move.weight:
                calibration = True
            entries.append(
                TemplateExercise(
                    template=template,
                    exercise_id=move.exercise_id,
                    sort_order=rank,
                    weight_override=weight,
                    rep_override=move.reps,
                    time_override=move.seconds,
                    set_override=move.sets,
                    rest_override=move.rest,
                    note=move.tip,
                )
            )
    TemplateExercise.objects.bulk_create(entries)
    return dict(
        folder_id=folder.pk,
        name=name,
        is_active=folder.is_active,
        calibration=calibration,
    )


class CopyView(APIView):
    permission_classes = [IsAuthenticated]

    @transaction.atomic
    def post(self, request, slug):
        payload = parse(CopyRequest, request.data)
        fingerprint = sha256(f"{slug}:{payload.model_dump_json()}".encode()).hexdigest()
        # Serialize retries and competing activation/name decisions for this owner.
        user = get_user_model().objects.select_for_update().get(pk=request.user.pk)
        receipt = PresetCopy.objects.filter(
            user=user, request_id=payload.request_id
        ).first()
        if receipt:
            if receipt.fingerprint != fingerprint:
                raise Conflict(
                    "Этот идентификатор уже использован для другого запроса."
                )
            return Response(receipt.result)
        content, catalog = validated_week(slug, payload, lock=True)
        if payload.action != "inactive":
            today = (
                WorkoutDay.objects.select_for_update()
                .filter(user=user, date=date.today(), status=WorkoutDay.Status.PENDING)
                .first()
            )
            if today and today.set_logs.exists():
                raise Conflict(
                    "Сначала завершите тренировку или сохраните программу неактивной."
                )
        result = create_folder(user, content, payload, catalog)
        PresetCopy.objects.create(
            user=user,
            request_id=payload.request_id,
            fingerprint=fingerprint,
            result=result,
        )
        return Response(result, status=201)


def history_weights(user, days, catalog):
    # Match the saved source, never the current FK of a potentially repurposed slot.
    pending = {
        (m.exercise_id, m.reps)
        for day in days
        for m in day.exercises
        if m.reps and catalog[m.exercise_id].has_weight
    }
    found = {}
    workouts = (
        WorkoutDay.objects.filter(
            user=user,
            date__lte=date.today(),
            status=WorkoutDay.Status.COMPLETED,
            set_logs__actual_weight__gt=0,
        )
        .distinct()
        .prefetch_related("set_logs")
        .order_by("-date")
    )
    for workout in workouts.iterator(chunk_size=20):
        if not pending:
            break
        sources = {
            entry.get("template_exercise_id"): entry["source"].get("id")
            for folder in workout.plan_snapshot.get("folders", [])
            for template in folder.get("templates", [])
            for entry in template.get("exercises", [])
            if entry.get("is_active", True)
            and (entry.get("source") or {}).get("type") == "system"
        }
        for log in workout.set_logs.all():
            if (
                not log.template_exercise_id
                or not log.actual_weight
                or log.actual_weight <= 0
            ):
                continue
            for key, reps in pending:
                if (
                    sources.get(log.template_exercise_id) == key
                    and (log.actual_reps or 0) >= reps
                ):
                    weight = float(log.actual_weight)
                    found[key, reps] = min(weight, found.get((key, reps), weight))
        pending.difference_update(found)
    return found


class PreviewView(APIView):
    permission_classes = [IsAuthenticated]

    def post(self, request, slug):
        payload = parse(PreviewRequest, request.data)
        content, catalog = validated_week(slug, payload)
        weights = history_weights(request.user, payload.days, catalog)
        if payload.mode == "ai":
            notes = suggest(request.user, content, payload.days, weights)
            return Response(
                {"days": [d.model_dump() for d in payload.days], "notes": notes}
            )
        applied = 0
        for day in payload.days:
            for move in day.exercises:
                weight = weights.get((move.exercise_id, move.reps))
                if weight and move.weight is None:
                    move.weight = weight
                    applied += 1
        note = (
            f"Вес из последних сопоставимых тренировок: {applied} позиций."
            if applied
            else "Нет сопоставимых данных для незаполненных весов. Подберите нагрузку на тренировке."
        )
        return Response(
            {"days": [d.model_dump() for d in payload.days], "notes": [note]}
        )
