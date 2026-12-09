"""The JSON contract with the Spring backend (camelCase, dates as ISO days in hotel time)."""

from __future__ import annotations

from datetime import date
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, model_validator
from pydantic.alias_generators import to_camel


class Camel(BaseModel):
    model_config = ConfigDict(alias_generator=to_camel, populate_by_name=True)


class StayIn(Camel):
    type: str
    check_in: date
    check_out: date
    created: date
    status: Literal["pending", "confirmed", "checked-in", "checked-out", "cancelled"]


class EventIn(Camel):
    start: date
    end: date
    points: float = Field(ge=-40, le=40)

    @model_validator(mode="after")
    def ordered(self) -> EventIn:
        if self.end < self.start:
            raise ValueError("an event ends on or after its start")
        return self


class ForecastRequest(Camel):
    today: date
    horizon: int = Field(default=90, ge=1, le=120)
    rooms: dict[str, int] = Field(min_length=1)
    stays: list[StayIn] = []
    events: list[EventIn] = []

    @model_validator(mode="after")
    def rooms_exist(self) -> ForecastRequest:
        if any(n <= 0 for n in self.rooms.values()):
            raise ValueError("each room type has at least one room")
        return self


class CellOut(Camel):
    expected: float
    occupancy: float
    low: float
    high: float
    on_books: int
    capacity: int


class HolidayOut(Camel):
    date: date
    en: str
    fr: str


class DayOut(Camel):
    date: date
    lead: int
    holiday: HolidayOut | None
    event_points: float
    total: CellOut
    types: dict[str, CellOut]


class WeekOut(Camel):
    start: date
    end: date
    mape: float | None


class RecentOut(Camel):
    date: date
    predicted: float
    actual: float


class BacktestOut(Camel):
    mape: float | None
    accuracy: float | None
    weeks: list[WeekOut]
    recent: list[RecentOut]


class FactorsOut(Camel):
    weekday: list[float]
    month: list[float]
    holiday_points: float


class ForecastResponse(Camel):
    method: str
    history_days: int
    stays: int
    days: list[DayOut]
    holidays: list[HolidayOut]
    backtest: BacktestOut
    factors: FactorsOut
