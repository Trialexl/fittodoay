from datetime import date
from uuid import UUID

from django.db import transaction
from django.db.models import F
from django.shortcuts import get_object_or_404
from django.utils.decorators import method_decorator
from django.views.decorators.cache import never_cache
from rest_framework.exceptions import ValidationError
from rest_framework.parsers import JSONParser
from rest_framework.permissions import IsAuthenticated
from rest_framework.response import Response
from rest_framework.views import APIView

from workouts.models import WorkoutDay, WorkoutPulse
from workouts.services import active_set_progress

FIELDS = ("ts", "bpm", "phase", "template_exercise_id", "set_index")


def positive_id(value):
    return type(value) is int and 0 < value < 2**63


def parse_sample(item):
    if not isinstance(item, dict) or item.keys() != {"id", *FIELDS}:
        raise ValidationError("Неверные поля измерения.")
    try:
        sample_id = UUID(str(item["id"]))
    except ValueError:
        raise ValidationError("Неверный UUID.") from None
    if not isinstance(item["id"], str) or str(sample_id) != item["id"].lower():
        raise ValidationError("Неверный UUID.")
    if not (
        type(item["ts"]) is int
        and 0 <= item["ts"] <= 253_402_300_799_999  # Last millisecond of year 9999.
        and type(item["bpm"]) is int
        and 1 <= item["bpm"] <= 300
        and item["phase"] in ("work", "rest")
    ):
        raise ValidationError("Неверные данные измерения.")
    return sample_id, {k: item[k] for k in FIELDS}


@method_decorator(never_cache, name="dispatch")
class WorkoutPulseView(APIView):
    permission_classes = [IsAuthenticated]
    parser_classes = [JSONParser]

    def get(self, request):
        raw = request.query_params.get("date", "")
        try:
            target = date.fromisoformat(raw)
        except ValueError:
            raise ValidationError("Укажите дату ГГГГ-ММ-ДД.") from None
        if raw != target.isoformat():
            raise ValidationError("Укажите дату ГГГГ-ММ-ДД.")
        samples = list(
            WorkoutPulse.objects.filter(
                workout_day__user=request.user, workout_day__date=target
            )
            .order_by("ts", "sample_id")
            .values(*FIELDS)
            .annotate(id=F("sample_id"))
        )
        rates = [sample["bpm"] for sample in samples]
        return Response(
            {
                "samples": samples,
                "summary": {
                    "count": len(rates),
                    "avg": sum(rates) / len(rates) if rates else None,
                    "max": max(rates, default=None),
                },
            }
        )

    @transaction.atomic
    def post(self, request):
        body = request.data
        if not (
            isinstance(body, dict)
            and body.keys() == {"workout_day", "samples"}
            and positive_id(body["workout_day"])
            and isinstance(body["samples"], list)
            and 1 <= len(body["samples"]) <= 100
        ):
            raise ValidationError("Укажите тренировку и от 1 до 100 измерений.")
        day = get_object_or_404(
            WorkoutDay.objects.select_for_update(),
            user=request.user,
            pk=body["workout_day"],
        )
        samples = [parse_sample(item) for item in body["samples"]]
        # Locking the day serializes retries. A saved UUID stays valid after plan edits.
        known = {
            row.pop("sample_id"): row
            for row in WorkoutPulse.objects.filter(
                workout_day=day, sample_id__in=[key for key, _ in samples]
            ).values("sample_id", *FIELDS)
        }
        slots, _ = active_set_progress(day, recorded=set())
        pending = []
        for key, values in samples:
            slot = values["template_exercise_id"], values["set_index"]
            if slot != (None, None) and not all(map(positive_id, slot)):
                raise ValidationError("Неверный подход.")
            if key in known:
                if known[key] != values:
                    return Response({"detail": "Конфликт измерений."}, status=409)
                continue
            if slot != (None, None) and slot not in slots:
                raise ValidationError("Подход не найден в плане.")
            known[key] = values
            pending.append(WorkoutPulse(workout_day=day, sample_id=key, **values))
        WorkoutPulse.objects.bulk_create(pending)
        return Response({"accepted": len(samples)})
