from decimal import Decimal
from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field, model_validator

from workouts.models import Exercise_DB

Name = Annotated[str, Field(min_length=1, max_length=120)]


class Strict(BaseModel):
    model_config = ConfigDict(
        strict=True,
        extra="forbid",
        str_strip_whitespace=True,
        str_min_length=1,
        str_max_length=255,
        allow_inf_nan=False,
    )


class Choice(Strict):
    exercise_id: Name
    name: str


class Move(Choice):
    sets: int = Field(ge=1, le=10)
    reps: int | None = Field(ge=1, le=100)
    seconds: int | None = Field(ge=1, le=3600)
    rest: int = Field(ge=1, le=900)
    weight: float | None = Field(ge=0, le=9999.99)
    alternatives: list[Choice] = Field(max_length=10)
    tip: str

    @model_validator(mode="after")
    def targets(self):
        if (self.reps is None) == (self.seconds is None):
            raise ValueError("Укажите повторы или время")
        if (
            self.weight is not None
            and Decimal(str(self.weight)).as_tuple().exponent < -2
        ):
            raise ValueError("Точность веса до 0,01 кг")
        return self


class Day(Strict):
    name: Name
    weekday: int = Field(ge=0, le=6)
    exercises: list[Move] = Field(min_length=1, max_length=20)


class Week(Strict):
    days: list[Day] = Field(min_length=1, max_length=7)

    @model_validator(mode="after")
    def distinct_days(self):
        if len({d.name for d in self.days}) != len(self.days) or len(
            {d.weekday for d in self.days}
        ) != len(self.days):
            raise ValueError("Дни не должны повторяться")
        return self


class Content(Week):
    title: Name
    description: str
    goal: str
    level: str
    place: Literal["Дом", "Зал"]
    equipment: str
    minutes: int = Field(ge=1, le=300)
    weeks: int = Field(ge=1, le=52)

    def check_catalog(self):
        moves = [m for day in self.days for m in day.exercises]
        catalog = Exercise_DB.objects.in_bulk(
            {c.exercise_id for m in moves for c in [m, *m.alternatives]}
        )
        for move in moves:
            if move.weight is not None:
                raise ValueError("В опубликованной программе вес должен быть пустым")
            for choice in [move, *move.alternatives]:
                source = catalog.get(choice.exercise_id)
                if (
                    not source
                    or source.name != choice.name
                    or source.has_time != bool(move.seconds)
                ):
                    raise ValueError(
                        f"Проверьте упражнение {choice.exercise_id} и тип нагрузки"
                    )


class CopyRequest(Week):
    version: int = Field(ge=1)
    request_id: str = Field(
        pattern=r"^[0-9a-fA-F]{8}-(?:[0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}$"
    )
    mode: Literal["base", "history", "ai"]
    action: Literal["inactive", "replace", "combine"] = "inactive"


class PreviewRequest(Week):
    version: int = Field(ge=1)
    mode: Literal["history", "ai"]


class Change(Strict):
    day: int = Field(ge=0)
    index: int = Field(ge=0)
    exercise_id: Name
    sets: int
    reps: int | None
    seconds: int | None
    rest: int


class Suggestion(Strict):
    changes: list[Change] = Field(max_length=140)
    notes: list[str] = Field(min_length=1, max_length=10)
