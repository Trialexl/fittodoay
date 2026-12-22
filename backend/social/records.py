from django.db.models import F, Q, Window
from django.db.models.functions import RowNumber

from workouts.models import WorkoutSetLog


def best_sets(days, viewer, page_ids=None):
    """Rank only permitted sets, then restrict winners to the requested page."""
    weighted = days.filter(Q(user=viewer) | Q(publication__show_weights=True))
    winners = WorkoutSetLog.objects.filter(
        Q(template_exercise__exercise__isnull=False) | Q(template_exercise__custom_exercise__isnull=False),
        workout_day__in=weighted, actual_weight__gt=0, actual_reps__gt=0,
    ).annotate(position=Window(
        expression=RowNumber(),
        partition_by=["workout_day__user_id", "template_exercise__exercise_id",
                      "template_exercise__custom_exercise_id"],
        order_by=[F("actual_weight").desc(), "workout_day__date", F("actual_reps").desc(), "pk"],
    )).filter(position=1).order_by().values("pk")
    logs = WorkoutSetLog.objects.filter(pk__in=winners)
    if page_ids is not None:
        logs = logs.filter(workout_day_id__in=page_ids)
    return logs.order_by("-actual_weight", "-actual_reps", "pk").values(
        "workout_day_id", "workout_day__date", "actual_weight", "actual_reps",
        "template_exercise__custom_exercise__name", "template_exercise__exercise__name_ru",
        "template_exercise__exercise__name_en",
    )


def record_data(row):
    return {
        "exercise_name": (row["template_exercise__custom_exercise__name"]
                          or row["template_exercise__exercise__name_ru"]
                          or row["template_exercise__exercise__name_en"]),
        "weight": float(row["actual_weight"]),
        "reps": row["actual_reps"],
    }
