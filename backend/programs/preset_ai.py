import json

from rest_framework.exceptions import APIException

from agents.services import LLMInvalidResponse, LLMUnavailableError, OpenRouterClient

from .preset_schema import Move, Suggestion


class Unavailable(APIException):
    status_code = 503
    default_detail = "Сервис ИИ недоступен. Попробуйте позже."


class InvalidSuggestion(APIException):
    status_code = 502
    default_detail = "Не удалось проверить ответ ИИ. Программа не изменена."


PROMPT = """Адаптируй первую неделю под цель и уровень. Верни только JSON:
{"changes":[{"day":0,"index":0,"exercise_id":"ID","sets":2,"reps":8,"seconds":null,"rest":90}],
"notes":["Краткое объяснение на русском"]}. day и index с нуля, ID из соответствующей позиции.
Перечисли только изменённые позиции, не меняй тип нагрузки (повторы или секунды).
Только снижать объём, отдых не сокращать. Не предлагай вес. Если изменения не нужны,
верни пустой changes и объясни почему. Не выдумывай историю."""


def suggest(user, content, days, weights):
    profile = getattr(user, "profile", None)
    context = {
        "goal": profile.goal if profile else content.goal,
        "level": profile.level if profile else content.level,
        "program": content.title,
        "days": [],
    }
    for i, day in enumerate(days):
        entries = []
        for j, move in enumerate(day.exercises):
            record = move.model_dump(exclude={"alternatives", "tip"})
            record.update(
                day=i,
                index=j,
                history_weight=weights.get((move.exercise_id, move.reps)),
            )
            entries.append(record)
        context["days"].append({"weekday": day.weekday, "exercises": entries})
    try:
        raw = OpenRouterClient().create_chat_completion(
            [
                {"role": "system", "content": PROMPT},
                {"role": "user", "content": json.dumps(context, ensure_ascii=False)},
            ]
        )
        proposal = Suggestion.model_validate_json(raw)
        seen = set()
        for change in proposal.changes:
            pos = change.day, change.index
            entries = days[change.day].exercises
            move = entries[change.index]
            if pos in seen or move.exercise_id != change.exercise_id:
                raise InvalidSuggestion()
            seen.add(pos)
            adjusted = Move.model_validate(
                {**move.model_dump(), **change.model_dump(exclude={"day", "index"})}
            )
            if (
                bool(adjusted.seconds) != bool(move.seconds)
                or adjusted.sets > move.sets
                or (adjusted.reps or adjusted.seconds) > (move.reps or move.seconds)
                or adjusted.rest < move.rest
            ):
                raise InvalidSuggestion()
            entries[change.index] = adjusted
        return proposal.notes
    except LLMUnavailableError as exc:
        raise Unavailable() from exc
    except (LLMInvalidResponse, ValueError, IndexError) as exc:
        raise InvalidSuggestion() from exc
