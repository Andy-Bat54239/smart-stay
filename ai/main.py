"""SmartStay AI service: called by the Spring backend only, never by the browser."""

from __future__ import annotations

import json
import os
from typing import Any, AsyncIterator

import anthropic
from fastapi import FastAPI
from fastapi.responses import StreamingResponse

from assistant.loop import Settings, run_turn
from assistant.schemas import TurnRequest
from assistant.spring import SpringTools

from forecast import model
from forecast.schemas import (
    BacktestOut,
    CellOut,
    DayOut,
    FactorsOut,
    ForecastRequest,
    ForecastResponse,
    HolidayOut,
    RecentOut,
    WeekOut,
)

app = FastAPI(title="SmartStay AI", version="0.2.0", description="Occupancy forecasting and the Philo assistant for Auberge Le Philo")

# Claude is only reachable with a key; without one the assistant answers "offline" and the rest still works
claude: Any = anthropic.AsyncAnthropic() if os.getenv("ANTHROPIC_API_KEY") else None
spring = SpringTools(os.getenv("SMARTSTAY_API_URL", "http://localhost:8088"))
settings = Settings()


@app.get("/health")
def health() -> dict[str, str]:
    return {"status": "UP"}


def _cell(c: model.Cell) -> CellOut:
    return CellOut(expected=c.expected, occupancy=round(c.occupancy, 1), low=c.low, high=c.high, on_books=c.on_books, capacity=c.capacity)


def _holiday(h: model.Holiday | None) -> HolidayOut | None:
    return None if h is None else HolidayOut(date=h.date, en=h.en, fr=h.fr)


@app.post("/forecast", response_model=ForecastResponse)
def forecast(req: ForecastRequest) -> ForecastResponse:
    stays = [model.Stay(s.type, s.check_in, s.check_out, s.created, s.status) for s in req.stays]
    events = [model.Event(e.start, e.end, e.points) for e in req.events]
    f = model.forecast(req.today, req.horizon, req.rooms, stays, events)
    return ForecastResponse(
        method=f.method,
        history_days=f.history_days,
        stays=f.stays,
        days=[
            DayOut(date=d.date, lead=d.lead, holiday=_holiday(d.holiday), event_points=d.event_points, total=_cell(d.total),
                   types={t: _cell(c) for t, c in d.types.items()})
            for d in f.days
        ],
        holidays=[HolidayOut(date=h.date, en=h.en, fr=h.fr) for h in f.holidays],
        backtest=BacktestOut(
            mape=f.backtest.mape,
            accuracy=f.backtest.accuracy,
            weeks=[WeekOut(start=w.start, end=w.end, mape=w.mape) for w in f.backtest.weeks],
            recent=[RecentOut(date=r.date, predicted=r.predicted, actual=r.actual) for r in f.backtest.recent],
        ),
        factors=FactorsOut(weekday=f.factors.weekday, month=f.factors.month, holiday_points=f.factors.holiday_points),
    )


@app.get("/assistant/status")
def assistant_status() -> dict[str, Any]:
    return {"ready": claude is not None, "model": settings.model, "effort": settings.effort}


@app.post("/assistant/turn")
async def assistant_turn(req: TurnRequest) -> StreamingResponse:
    async def lines() -> AsyncIterator[str]:
        async for event in run_turn(req, claude, spring, settings):
            yield json.dumps(event, ensure_ascii=False) + "\n"

    return StreamingResponse(lines(), media_type="application/x-ndjson")
