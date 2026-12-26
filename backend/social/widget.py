"""Social workout summaries, built only from viewer-visible publication history."""
from collections import defaultdict
from itertools import groupby

from workouts.recommendations import generate_recommendations_for_day
from workouts.widget import _active_exercises, _completed_lineup, _logs_by_exercise, _recommendation_text, _shape


def owner_recommendations(day):
    return [
        _recommendation_text(item)
        for folder in generate_recommendations_for_day(day)
        for item in folder["recommendations"]
    ]


def exercise_name(item):
    movement = item.template_exercise
    if not movement:
        return None
    if movement.custom_exercise:
        return movement.custom_exercise.name
    return str(movement.exercise) if movement.exercise else None


def completed_sources(day, logs):
    exercises = _active_exercises(day.plan_snapshot or {})
    # Unknown legacy sources cannot establish that two slots are the same movement.
    return {key: source for key, source in _completed_lineup(exercises, logs).items()
            if source and source[0] in ("system", "custom")}


def previous_sessions(days, visible):
    """Resolve the nearest comparable publication for each card in a page together."""
    pending = defaultdict(dict)
    for day in days:
        sources = completed_sources(day, _logs_by_exercise(day))
        if sources:
            pending[day.user_id][day] = sources
    if not pending:
        return {}
    candidates = visible.filter(
        user_id__in=list(pending), date__lt=max(day.date for day in days), publication__published=True,
    ).select_related(None).select_related("publication").prefetch_related("set_logs").order_by("-date")
    result = {}
    for prior in candidates.iterator(chunk_size=100):
        waiting = pending.get(prior.user_id)
        if not waiting:
            continue
        logs = _logs_by_exercise(prior)
        sources = completed_sources(prior, logs)
        for day, current in list(waiting.items()):
            if prior.date >= day.date:
                continue
            common = {key: logs[key] for key, source in current.items() if sources.get(key) == source}
            if common:
                result[day.pk] = prior, common
                del waiting[day]
        if not waiting:
            del pending[prior.user_id]
        if not pending:
            break
    return result


def comparison(day, post, previous):
    if not previous or not (post.show_weights and post.show_tonnage):
        return None
    prior, common = previous
    if not (prior.publication.show_weights and prior.publication.show_tonnage):
        return None
    current = _logs_by_exercise(day)

    def load(groups):
        logs = [log for key in common for log in groups[key]]
        if any(log.actual_reps is None or log.actual_weight is None for log in logs):
            return None
        return float(sum(log.actual_reps * log.actual_weight for log in logs))

    new, old = load(current), load(common)
    if not old or new is None:
        return None
    return {
        "previous_date": prior.date.isoformat(), "current_load": new, "previous_load": old,
        "delta_percent": round((new - old) / old * 100, 1),
        "partial": any(len(common) != len(_active_exercises(item.plan_snapshot)) for item in (day, prior)),
    }


def badge(items, old, weights):
    if not old:
        return None
    if weights and all(log.actual_weight is not None for log in items + old):
        delta = max(log.actual_weight for log in items) - max(log.actual_weight for log in old)
        if delta:
            return "вес ↑" if delta > 0 else "вес ↓"
    if all(log.actual_reps is not None for log in items + old):
        delta = sum(log.actual_reps for log in items) - sum(log.actual_reps for log in old)
        if delta:
            return f"{delta:+d} повт."
    return None


def shape(logs, weights):
    if weights:
        return _shape(logs)
    return " · ".join(
        str(log.actual_reps) if log.actual_reps is not None else
        f"{log.actual_time}с" if log.actual_time is not None else "—"
        for log in logs
    )


def social_widget(day, logs, expected, recorded, post, detail, previous):
    rows = []
    if detail:
        old_weights = bool(previous and previous[0].publication.show_weights)
        names = {item["id"]: item["name"] for item in _active_exercises(day.plan_snapshot or {})}
        for key, group in groupby(logs, key=lambda log: log.template_exercise_id):
            items = list(group)
            old = previous[1].get(key) if previous else None
            name = names.get(key)
            if not name or name == "Упражнение":
                name = exercise_name(items[0]) or "Упражнение"
            rows.append({
                "name": name, "current": shape(items, post.show_weights),
                "previous": shape(old, old_weights) if old else None,
                "badge": badge(items, old, post.show_weights and old_weights),
            })
    return {
        "planned_sets": len(expected) or None,
        "completed_sets": len(recorded) if expected else len(logs),
        "total_reps": sum(log.actual_reps or 0 for log in logs),
        "comparison": comparison(day, post, previous), "rows": rows, "recommendations": [],
    }
