"""Runs Philo's tools in Spring, as the person in the chat. The token Spring put in the turn request is the only
credential: it is tied to one conversation and one user and lasts a few minutes."""

from __future__ import annotations

from dataclasses import dataclass
from typing import Any, Protocol

import httpx2


@dataclass
class ToolOutcome:
    ok: bool
    result: Any  # JSON for the model; on failure a short explanation
    card: dict[str, Any] | None = None  # a proposal for the chat (booking or cancellation)
    escalated: bool = False


class ToolCaller(Protocol):
    async def call(self, name: str, args: dict[str, Any], token: str) -> ToolOutcome: ...


class SpringTools:
    def __init__(self, base_url: str, client: httpx2.AsyncClient | None = None) -> None:
        self.client = client or httpx2.AsyncClient(base_url=base_url, timeout=httpx2.Timeout(15.0))

    async def call(self, name: str, args: dict[str, Any], token: str) -> ToolOutcome:
        try:
            res = await self.client.post(f"/internal/assistant/tools/{name}", json=args,
                                         headers={"X-Assistant-Token": token})
        except httpx2.HTTPError:
            return ToolOutcome(False, "The hotel system can't be reached right now.")
        try:
            body = res.json()
        except ValueError:
            body = {}
        if res.status_code == 200:
            return ToolOutcome(True, body.get("result"), body.get("card"), bool(body.get("escalated")))
        # an RFC 9457 problem: its detail is written for a person, so the model can explain it
        return ToolOutcome(False, body.get("detail") or body.get("code") or f"HTTP {res.status_code}")
