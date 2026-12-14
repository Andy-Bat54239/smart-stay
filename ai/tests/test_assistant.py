"""The assistant loop against a fake Claude and a fake Spring: no network, no key."""

from __future__ import annotations

import asyncio
import json
from types import SimpleNamespace
from typing import Any

import httpx2
from fastapi.testclient import TestClient

import main
from assistant.loop import MAX_ROUNDS, history, run_turn
from assistant.schemas import TurnRequest
from assistant.spring import SpringTools, ToolOutcome
from assistant.tools import names, tools_for


def msg(*content: dict[str, Any], stop: str = "end_turn") -> SimpleNamespace:
    return SimpleNamespace(content=list(content), stop_reason=stop, model="claude-opus-5-5",
                           usage=SimpleNamespace(input_tokens=100, output_tokens=20, cache_read_input_tokens=80,
                                                 cache_creation_input_tokens=0))


def text(t: str) -> dict[str, Any]:
    return {"type": "text", "text": t}


def tool_use(name: str, args: dict[str, Any], id_: str = "tu_1") -> dict[str, Any]:
    return {"type": "tool_use", "id": id_, "name": name, "input": args}


class FakeStream:
    def __init__(self, message: SimpleNamespace) -> None:
        self.message = message

    async def __aenter__(self) -> "FakeStream":
        return self

    async def __aexit__(self, *exc: Any) -> bool:
        return False

    async def _events(self):
        for b in self.message.content:
            if b["type"] == "text":
                yield SimpleNamespace(type="text", text=b["text"])

    def __aiter__(self):
        return self._events()

    async def get_final_message(self) -> SimpleNamespace:
        return self.message


class FakeClaude:
    """Replays scripted replies and records each request."""

    def __init__(self, *replies: SimpleNamespace) -> None:
        self.replies = list(replies)
        self.requests: list[dict[str, Any]] = []
        self.beta = SimpleNamespace(messages=SimpleNamespace(stream=self.stream))

    def stream(self, **params: Any) -> FakeStream:
        self.requests.append(json.loads(json.dumps(params)))
        return FakeStream(self.replies.pop(0))


class FakeSpring:
    def __init__(self, **outcomes: ToolOutcome) -> None:
        self.outcomes = outcomes
        self.calls: list[tuple[str, dict[str, Any], str]] = []

    async def call(self, name: str, args: dict[str, Any], token: str) -> ToolOutcome:
        self.calls.append((name, args, token))
        return self.outcomes.get(name, ToolOutcome(True, {"ok": True}))


def req(**over: Any) -> TurnRequest:
    base = dict(conversationId="c1", audience="guest", role="guest", lang="fr", today="2026-12-09", firstName="Awa",
                faq=[{"questionEn": "Check-in time?", "answerEn": "From 14:00."}], history=[], message="Une chambre ?",
                toolToken="tok")
    return TurnRequest.model_validate({**base, **over})


def run(r: TurnRequest, claude: Any, spring: Any) -> list[dict[str, Any]]:
    async def collect():
        return [e async for e in run_turn(r, claude, spring)]
    return asyncio.run(collect())


STAY = {"checkIn": "2026-12-12", "checkOut": "2026-12-14", "adults": 2}


def test_tools_per_audience():
    assert names(tools_for("visitor", [])) == {"check_availability", "quote", "packages_and_add_ons", "escalate_to_staff", "note_unanswered"}
    guest = names(tools_for("guest", ["reservations"]))
    assert {"my_bookings", "propose_booking", "propose_cancellation"} <= guest
    assert "find_guest" not in guest
    housekeeper = names(tools_for("staff", ["rooms", "housekeeping"]))
    assert housekeeper == {"check_availability", "quote", "packages_and_add_ons", "rooms_status", "housekeeping_tasks"}
    assert "propose_booking" not in names(tools_for("staff", ["reservations", "rooms", "guests", "billing", "forecasting"]))
    for tool in tools_for("staff", ["reservations", "rooms", "guests", "billing", "housekeeping", "forecasting"]):
        assert tool["strict"] is True and tool["input_schema"]["additionalProperties"] is False


def test_tool_loop_runs_tools_and_streams():
    claude = FakeClaude(
        msg(text("Je regarde."), tool_use("check_availability", STAY), stop="tool_use"),
        msg(text("Il reste 2 chambres Duo.")),
    )
    spring = FakeSpring(check_availability=ToolOutcome(True, {"Duo": {"free": 2, "price": 69995}}))
    events = run(req(), claude, spring)

    assert spring.calls == [("check_availability", STAY, "tok")]
    assert [e["type"] for e in events] == ["text", "tool", "tool", "text", "done"]
    done = events[-1]
    assert done["text"] == "Je regarde.\n\nIl reste 2 chambres Duo."
    assert done["tools"] == ["check_availability"]
    assert [m["role"] for m in done["messages"]] == ["assistant", "user", "assistant"]
    assert done["messages"][1]["content"][0] == {"type": "tool_result", "tool_use_id": "tu_1", "content": '{"Duo": {"free": 2, "price": 69995}}'}
    assert done["usage"] == {"input": 200, "output": 40, "cacheRead": 160, "cacheWrite": 0}

    # the second request carries the first reply and the tool result
    second = claude.requests[1]
    assert [m["role"] for m in second["messages"]] == ["user", "assistant", "user"]
    assert second["fallbacks"] == "default" and second["betas"] == ["server-side-fallback-2026-07-01"]
    assert second["output_config"] == {"effort": "low"} and second["thinking"] == {"type": "adaptive"}
    assert second["system"][0]["cache_control"] == {"type": "ephemeral"}
    assert "Today is Wednesday 2026-12-09" in second["system"][1]["text"]


def test_tool_error_goes_back_to_the_model():
    claude = FakeClaude(msg(tool_use("propose_cancellation", {"ref": "LP-1"}), stop="tool_use"), msg(text("Introuvable.")))
    spring = FakeSpring(propose_cancellation=ToolOutcome(False, "No booking LP-1 for you."))
    events = run(req(), claude, spring)
    result = events[-1]["messages"][1]["content"][0]
    assert result["is_error"] is True and result["content"] == "No booking LP-1 for you."
    assert {"type": "tool", "name": "propose_cancellation", "state": "error"} in events
    assert events[-1]["tools"] == []


def test_a_tool_not_offered_is_refused_without_calling_spring():
    claude = FakeClaude(msg(tool_use("find_guest", {"name": "Jean"}), stop="tool_use"), msg(text("Je ne peux pas.")))
    spring = FakeSpring()
    events = run(req(), claude, spring)
    assert spring.calls == []
    assert events[-1]["messages"][1]["content"][0]["is_error"] is True


def test_cards_and_escalation_are_streamed():
    card = {"kind": "booking", "id": "p1", "total": 153990}
    claude = FakeClaude(
        msg(tool_use("propose_booking", {**STAY, "roomType": "Duo", "addOns": [], "note": ""}), tool_use("escalate_to_staff", {"reason": "x"}, "tu_2"), stop="tool_use"),
        msg(text("Confirmez ci-dessous.")),
    )
    spring = FakeSpring(propose_booking=ToolOutcome(True, {"proposal": "p1"}, card=card), escalate_to_staff=ToolOutcome(True, {"ok": True}, escalated=True))
    events = run(req(), claude, spring)
    assert {"type": "card", "card": card} in events
    assert {"type": "escalate"} in events
    assert events[-1]["cards"] == [card]
    assert len(events[-1]["messages"][1]["content"]) == 2  # both results in one user message


def test_visitor_gets_a_book_button_for_the_stay_they_asked_about():
    claude = FakeClaude(msg(tool_use("quote", {**STAY, "roomType": "VIP", "addOns": []}), stop="tool_use"), msg(text("153 990 FCFA.")))
    events = run(req(audience="visitor", role="visitor", firstName=""), claude, FakeSpring())
    assert events[-1]["cards"] == [{"kind": "book", **STAY, "roomType": "VIP"}]


def test_round_limit_forces_an_answer():
    replies = [msg(tool_use("check_availability", STAY, f"tu_{i}"), stop="tool_use") for i in range(MAX_ROUNDS - 1)]
    claude = FakeClaude(*replies, msg(text("Voilà.")))
    events = run(req(), claude, FakeSpring())
    assert len(claude.requests) == MAX_ROUNDS
    assert "tool_choice" not in claude.requests[0]
    assert claude.requests[-1]["tool_choice"] == {"type": "none"}
    assert events[-1]["text"].endswith("Voilà.")


def test_refusal_resets_the_reply():
    claude = FakeClaude(msg(text("Bien sûr, voici"), stop="refusal"))
    events = run(req(), claude, FakeSpring())
    assert {"type": "reset"} in events
    assert events[-1]["text"].startswith("Désolé")
    assert events[-1]["messages"] == [{"role": "assistant", "content": [{"type": "text", "text": events[-1]["text"]}]}]


def test_a_cut_tool_call_is_not_run():
    claude = FakeClaude(msg(tool_use("propose_booking", {"roomType": "Duo"}), stop="max_tokens"))
    spring = FakeSpring()
    events = run(req(lang="en"), claude, spring)
    assert spring.calls == []
    assert events[-1]["messages"][0]["content"] == [{"type": "text", "text": "Sorry, my answer was cut short. Could you ask again, a little more precisely?"}]


def test_offline_without_a_client():
    assert run(req(), None, FakeSpring()) == [{"type": "error", "code": "assistant-offline"}]


def test_history_merges_and_starts_with_the_person():
    stored = [
        {"role": "assistant", "content": [text("orphan")]},
        {"role": "user", "content": [text("a")]},
        {"role": "assistant", "content": [text("b")]},
        {"role": "user", "content": [text("(note) staff replied")]},
    ]
    h = history(stored, "c")
    assert [m["role"] for m in h] == ["user", "assistant", "user"]
    assert h[-1]["content"] == [text("(note) staff replied"), text("c")]


def test_spring_tools_sends_the_token_and_reads_problems():
    seen: list[httpx2.Request] = []

    def handler(request: httpx2.Request) -> httpx2.Response:
        seen.append(request)
        if request.url.path.endswith("/quote"):
            return httpx2.Response(200, json={"result": {"total": 1}, "card": None})
        return httpx2.Response(403, json={"code": "forbidden", "detail": "Not for your role."})

    tools = SpringTools("http://api", httpx2.AsyncClient(base_url="http://api", transport=httpx2.MockTransport(handler)))
    ok = asyncio.run(tools.call("quote", {"a": 1}, "tok"))
    bad = asyncio.run(tools.call("find_guest", {}, "tok"))
    assert ok == ToolOutcome(True, {"total": 1}, None, False)
    assert bad == ToolOutcome(False, "Not for your role.")
    assert seen[0].headers["X-Assistant-Token"] == "tok"
    assert seen[0].url.path == "/internal/assistant/tools/quote"


def test_turn_endpoint_streams_ndjson(monkeypatch):
    monkeypatch.setattr(main, "claude", FakeClaude(msg(text("Bonjour !"))))
    client = TestClient(main.app)
    body = req().model_dump(by_alias=True)
    res = client.post("/assistant/turn", json=body)
    assert res.headers["content-type"].startswith("application/x-ndjson")
    lines = [json.loads(line) for line in res.text.splitlines()]
    assert lines[0] == {"type": "text", "text": "Bonjour !"}
    assert lines[-1]["type"] == "done"
    assert client.get("/assistant/status").json()["model"] == "claude-opus-5-5"
