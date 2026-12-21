from __future__ import annotations

from collections import defaultdict
from io import BytesIO
from pathlib import Path
from typing import Any

from PIL import Image, ImageDraw, ImageFont

from analytics.services import _compute_load
from workouts.models import WorkoutDay
from workouts.recommendations import generate_recommendations_for_day, source_key


WIDTH = 1080
ASSET_DIR = Path(__file__).with_name("assets")
REGULAR_FONT = ASSET_DIR / "DejaVuSans.ttf"
BOLD_FONT = ASSET_DIR / "DejaVuSans-Bold.ttf"
MONTHS = {
    1: "января",
    2: "февраля",
    3: "марта",
    4: "апреля",
    5: "мая",
    6: "июня",
    7: "июля",
    8: "августа",
    9: "сентября",
    10: "октября",
    11: "ноября",
    12: "декабря",
}


def _active_exercises(snapshot: dict[str, Any]) -> list[dict[str, Any]]:
    result = []
    for folder in snapshot.get("folders", []):
        for template in folder.get("templates", []):
            for exercise in template.get("exercises", []):
                if not exercise.get("is_active", True):
                    continue
                source = exercise.get("source") or {}
                result.append(
                    {
                        "id": int(exercise["template_exercise_id"]),
                        "name": source.get("name") or "Упражнение",
                        "source_key": source_key(source),
                        "sets": exercise.get("sets") or [],
                        "template_name": template.get("name") or "Тренировка",
                    }
                )
    return result


def _logs_by_exercise(day: WorkoutDay) -> dict[int, list[Any]]:
    grouped: dict[int, list[Any]] = defaultdict(list)
    for log in day.set_logs.all():
        if log.template_exercise_id:
            grouped[int(log.template_exercise_id)].append(log)
    for logs in grouped.values():
        logs.sort(key=lambda item: item.set_index)
    return grouped


def _completed_lineup(exercises, logs):
    return {
        item["id"]: item["source_key"]
        for item in exercises
        if item["sets"]
        and {s["set_index"] for s in item["sets"]}
        == {log.set_index for log in logs.get(item["id"], [])}
    }


def _find_previous_matching_day(day, exercises, logs):
    completed = _completed_lineup(exercises, logs)
    if not completed:
        return None, {}
    candidates = (
        WorkoutDay.objects.filter(
            user=day.user,
            date__lt=day.date,
            status__in=WorkoutDay.FINISHED_STATUSES,
        )
        .prefetch_related("set_logs")
        .order_by("-date")
    )
    for candidate in candidates:
        previous = _active_exercises(candidate.plan_snapshot)
        prior_logs = _logs_by_exercise(candidate)
        prior = _completed_lineup(previous, prior_logs)
        common = {
            key
            for key, source in completed.items()
            if key in prior and prior[key] == source
        }
        if not common:
            continue
        # Keep the identical-lineup rule for ordinary completed workouts.
        if WorkoutDay.Status.COMPLETED_EARLY not in (day.status, candidate.status):
            if len(common) != len(exercises) or len(common) != len(previous):
                continue
        return candidate, {key: prior_logs[key] for key in common}
    return None, {}


def _shape(logs: list[Any]) -> str:
    if not logs:
        return "—"
    weights = [
        float(log.actual_weight) for log in logs if log.actual_weight is not None
    ]
    uniform_weight = (
        bool(weights) and len(weights) == len(logs) and len(set(weights)) == 1
    )
    parts = []
    for log in logs:
        if log.actual_time is not None and log.actual_reps is None:
            parts.append(f"{log.actual_time}с")
            continue
        reps = "—" if log.actual_reps is None else str(log.actual_reps)
        if log.actual_weight is not None and not uniform_weight:
            parts.append(f"{reps}×{float(log.actual_weight):g}")
        else:
            parts.append(reps)
    result = " · ".join(parts)
    if uniform_weight:
        result += f" @ {weights[0]:g} кг"
    return result


def _planned_sets(exercises: list[dict[str, Any]]) -> int:
    return sum(len(exercise["sets"]) for exercise in exercises)


def _load(day: WorkoutDay) -> float:
    return round(sum(_compute_load(log) for log in day.set_logs.all()), 2)


def _logging_window(day: WorkoutDay) -> int | None:
    timestamps = [log.created_at for log in day.set_logs.all() if log.created_at]
    if len(timestamps) < 2:
        return None
    return max(1, round((max(timestamps) - min(timestamps)).total_seconds() / 60))


def _recommendation_text(item: dict[str, Any]) -> str:
    name = item.get("exercise_name") or "Упражнение"
    weight = item.get("suggested_weight")
    reps = item.get("suggested_reps")
    if weight is not None and reps is not None:
        target = f"{float(weight):g} кг × {reps}"
    elif weight is not None:
        target = f"{float(weight):g} кг"
    elif reps is not None:
        target = f"цель {reps} повт."
    else:
        target = "сохранить текущую схему и технику"
    return f"{name}: {target}."


def build_workout_widget_data(day: WorkoutDay) -> dict[str, Any]:
    exercises = _active_exercises(day.plan_snapshot)
    current_logs = _logs_by_exercise(day)
    previous, previous_logs = _find_previous_matching_day(day, exercises, current_logs)
    current_load = _load(day)
    load_delta = None
    if previous:
        previous_load = sum(
            _compute_load(log) for logs in previous_logs.values() for log in logs
        )
        comparable = sum(
            _compute_load(log) for key in previous_logs for log in current_logs[key]
        )
        if previous_load:
            load_delta = round((comparable - previous_load) / previous_load * 100, 1)

    rows = []
    for exercise in exercises:
        current = current_logs.get(exercise["id"], [])
        old = previous_logs.get(exercise["id"], [])
        current_reps = sum(log.actual_reps or 0 for log in current)
        old_reps = sum(log.actual_reps or 0 for log in old)
        current_weights = [
            float(log.actual_weight) for log in current if log.actual_weight
        ]
        old_weights = [float(log.actual_weight) for log in old if log.actual_weight]
        if not old:
            badge, tone = "—", "muted"
        elif (
            current_weights and old_weights and max(current_weights) > max(old_weights)
        ):
            badge, tone = "вес ↑", "blue"
        elif (
            current_weights and old_weights and max(current_weights) < max(old_weights)
        ):
            badge, tone = "вес ↓", "orange"
        elif previous and current_reps > old_reps:
            badge, tone = f"+{current_reps - old_reps}", "green"
        elif previous and current_reps < old_reps:
            badge, tone = f"−{old_reps - current_reps}", "orange"
        else:
            badge, tone = "=", "muted"
        rows.append(
            {
                "name": exercise["name"],
                "current": _shape(current),
                "previous": _shape(old),
                "badge": badge,
                "tone": tone,
            }
        )

    recommendations = []
    for folder in generate_recommendations_for_day(day):
        for item in folder.get("recommendations", []):
            recommendations.append(_recommendation_text(item))
    if not recommendations and day.status != WorkoutDay.Status.COMPLETED_EARLY:
        recommendations = [
            f"{row['name']}: сохранить текущую схему."
            for row in rows[: min(5, len(rows))]
        ]

    completed_sets = sum(
        len(
            {s["set_index"] for s in item["sets"]}
            & {log.set_index for log in current_logs.get(item["id"], [])}
        )
        for item in exercises
    )
    planned_sets = _planned_sets(exercises)
    complete = planned_sets > 0 and completed_sets >= planned_sets
    partial_comparison = previous and WorkoutDay.Status.COMPLETED_EARLY in (
        day.status,
        previous.status,
    )
    if partial_comparison and load_delta is not None:
        verdict = (
            f"Нагрузка по общим полностью выполненным упражнениям: {load_delta:+g}%."
        )
    elif load_delta is None:
        verdict = "Тренировка завершена. Сопоставимой сессии с тем же составом упражнений пока нет."
    elif load_delta >= 0:
        verdict = f"{'Полная сессия' if complete else 'Сессия записана'}; нагрузка FitTODOay выросла на {load_delta:g}%."
    else:
        verdict = f"Нагрузка FitTODOay ниже на {abs(load_delta):g}%; это не означает автоматическое снижение рабочих весов."

    template_name = exercises[0]["template_name"] if exercises else "Тренировка"
    title = (
        template_name.split("—", 1)[-1].strip()
        if "—" in template_name
        else template_name
    )
    return {
        "date": day.date,
        "title": title,
        "load": current_load,
        "tonnage": sum(
            (log.actual_weight or 0) * (log.actual_reps or 0)
            for log in day.set_logs.all()
        ),
        "completion_percent": (
            round(100 * completed_sets / planned_sets) if planned_sets else 0
        ),
        "load_delta": load_delta,
        "partial_comparison": bool(partial_comparison),
        "completed_sets": completed_sets,
        "planned_sets": planned_sets,
        "logging_window": _logging_window(day),
        "previous_date": previous.date if previous else None,
        "gap_days": (day.date - previous.date).days if previous else None,
        "verdict": verdict,
        "rows": rows,
        "recommendations": recommendations[:6],
    }


def render_workout_widget(day: WorkoutDay) -> bytes:
    data = build_workout_widget_data(day)
    row_height = 82
    rows_height = max(1, len(data["rows"])) * row_height
    recommendation_lines = max(1, len(data["recommendations"]))
    recommendation_height = 90 + recommendation_lines * 54
    panel_y = 625 + rows_height
    height = panel_y + recommendation_height + 86

    bg = "#08111f"
    panel = "#111d31"
    panel2 = "#0d182a"
    text = "#eff5ff"
    muted = "#94a6c0"
    green = "#38d69f"
    blue = "#69a9ff"
    orange = "#ffb454"
    line = "#26364e"
    tones = {"green": green, "blue": blue, "orange": orange, "muted": muted}

    image = Image.new("RGB", (WIDTH, height), bg)
    draw = ImageDraw.Draw(image)

    def font(size: int, bold: bool = False):
        return ImageFont.truetype(str(BOLD_FONT if bold else REGULAR_FONT), size)

    def put(xy, value, size, fill=text, bold=False, anchor=None):
        draw.text(xy, str(value), font=font(size, bold), fill=fill, anchor=anchor)

    def rounded(box, radius=22, fill=panel, outline=None, width=1):
        draw.rounded_rectangle(
            box, radius=radius, fill=fill, outline=outline, width=width
        )

    def wrapped(value: str, max_width: int, size: int, bold=False):
        lines, current = [], ""
        for word in value.split():
            candidate = (current + " " + word).strip()
            if draw.textlength(candidate, font=font(size, bold)) <= max_width:
                current = candidate
            else:
                if current:
                    lines.append(current)
                current = word
        if current:
            lines.append(current)
        return lines

    date_text = f"{data['date'].day} {MONTHS[data['date'].month]} {data['date'].year}"
    if data["previous_date"]:
        comparison = f"сравнение с {data['previous_date'].day} {MONTHS[data['previous_date'].month]}"
    else:
        comparison = "без сопоставимой тренировки"
    put((64, 54), "FITTODOAY · РАЗБОР", 24, blue, True)
    put((64, 96), data["title"], 43, text, True)
    put((64, 154), f"{date_text}  •  {comparison}", 23, muted)
    rounded((790, 48, 1016, 180), 30, "#14352f", "#216b57", 2)
    put(
        (903, 89),
        f"{data['completion_percent']}%",
        34,
        green,
        True,
        "mm",
    )
    label = (
        "досрочно" if day.status == WorkoutDay.Status.COMPLETED_EARLY else "выполнено"
    )
    put((903, 142), label, 18, "#b8f4dc", False, "mm")

    delta = (
        "—"
        if data["load_delta"] is None
        else f"{data['load_delta']:+g}%".replace("-", "−")
    )
    cards = [
        ("НАГРУЗКА", f"{data['load']:,.0f}".replace(",", " "), delta),
        ("ВЫПОЛНЕНО", f"{data['completed_sets']} / {data['planned_sets']}", "подходов"),
        ("ОКНО ЛОГОВ", f"{data['logging_window'] or '—'} мин", "первая–последняя"),
        (
            "ИНТЕРВАЛ",
            f"{data['gap_days'] or '—'} дней",
            "общие упражнения" if data["partial_comparison"] else "тот же состав",
        ),
    ]
    if day.status == WorkoutDay.Status.COMPLETED_EARLY:
        cards[2] = (
            "ТОННАЖ",
            f"{data['tonnage']:,.0f} кг".replace(",", " "),
            "по факту",
        )
    for index, (label, value, sub) in enumerate(cards):
        x = 64 + index * 244
        rounded((x, 218, x + 224, 350), 20, panel, line)
        put((x + 17, 238), label, 16, muted, True)
        put((x + 17, 274), value, 28, text, True)
        put(
            (x + 17, 316),
            sub,
            16,
            green if sub.startswith("+") else muted,
            sub.startswith("+"),
        )

    rounded((64, 386, 1016, 515), 24, "#10233a", "#294a6b", 2)
    put((88, 408), "ВЫВОД", 17, blue, True)
    y = 444
    for value in wrapped(data["verdict"], 870, 22, True):
        put((88, y), value, 22, text, True)
        y += 29

    heading = "СЕЙЧАС"
    if data["gap_days"]:
        heading += f"  /  {data['gap_days']} ДНЕЙ НАЗАД"
    put((64, 558), heading, 21, text, True)
    start = 600
    for index, row in enumerate(data["rows"]):
        y = start + index * row_height
        if index % 2 == 0:
            draw.rounded_rectangle((64, y - 7, 1016, y + 64), radius=14, fill=panel2)
        name = row["name"]
        if draw.textlength(name, font=font(19, True)) > 760:
            while name and draw.textlength(name + "…", font=font(19, True)) > 760:
                name = name[:-1]
            name += "…"
        put((84, y), name, 19, text, True)
        put((84, y + 31), f"{row['current']}   /   {row['previous']}", 17, muted)
        color = tones[row["tone"]]
        rounded((887, y + 3, 998, y + 49), 15, panel, color, 2)
        put((942, y + 26), row["badge"], 16, color, True, "mm")

    rounded((64, panel_y, 1016, panel_y + recommendation_height), 24, panel, line)
    put((90, panel_y + 22), "СЛЕДУЮЩИЙ РАЗ", 20, blue, True)
    y = panel_y + 67
    if not data["recommendations"]:
        put((94, y), "Нет рекомендаций по выполненным упражнениям.", 17, muted)
    for index, recommendation in enumerate(data["recommendations"], start=1):
        put((94, y), index, 17, green, True)
        lines = wrapped(recommendation, 840, 17)
        for line_index, value in enumerate(lines[:2]):
            put(
                (124, y + line_index * 22),
                value,
                17,
                text if line_index == 0 else muted,
            )
        y += 54

    put(
        (64, height - 40),
        "Источник: фактические подходы FitTODOay  •  боль, RPE и RIR не записаны",
        16,
        muted,
    )
    output = BytesIO()
    image.save(output, format="PNG", optimize=True)
    return output.getvalue()
