"""One assistant turn: the Messages API tool loop, streamed back to Spring as events.

Events (one JSON object per line):
  {"type": "text", "text": "…"}                     a piece of Philo's reply
  {"type": "tool", "name": "quote", "state": "running" | "done" | "error"}
  {"type": "card", "card": {…}}                     a proposal (guest) or a "Book a stay" button (visitor)
  {"type": "escalate"}                              the reception was called
  {"type": "reset"}                                 drop the text streamed so far (a refused reply)
  {"type": "done", "text", "messages", "cards", "tools", "usage", "model"}
  {"type": "error", "code": "assistant-offline" | "assistant-failed"}

"messages" are the Claude messages this turn added after the person's message (assistant turns, with their
thinking blocks, and the tool results), which Spring stores and sends back as history next time."""

from __future__ import annotations

import json
import logging
import os
from dataclasses import dataclass, field
from typing import Any, AsyncIterator

import anthropic

from . import prompt
from .schemas import TurnRequest
from .spring import ToolCaller
from .tools import names, tools_for

log = logging.getLogger("assistant")

MAX_ROUNDS = 6  # model calls per turn; the last one may not use tools, so it has to answer
FALLBACK_BETA = "server-side-fallback-2026-07-01"

REFUSAL = {
    "en": "Sorry, I can't help with that here. Would you like me to put you in touch with the reception?",
    "fr": "Désolé, je ne peux pas vous aider sur ce point ici. Voulez-vous que je vous mette en relation avec la réception ?",
}
TRUNCATED = {
    "en": "Sorry, my answer was cut short. Could you ask again, a little more precisely?",
    "fr": "Désolé, ma réponse a été coupée. Pouvez-vous reformuler un peu plus précisément ?",
}


@dataclass
class Settings:
    model: str = field(default_factory=lambda: os.getenv("ASSISTANT_MODEL", "claude-opus-5-5"))
    effort: str = field(default_factory=lambda: os.getenv("ASSISTANT_EFFORT", "low"))
    max_tokens: int = 4096


@dataclass
class Usage:
    input: int = 0
    output: int = 0
    cache_read: int = 0
    cache_write: int = 0

    def add(self, u: Any) -> None:
        self.input += getattr(u, "input_tokens", 0) or 0
        self.output += getattr(u, "output_tokens", 0) or 0
        self.cache_read += getattr(u, "cache_read_input_tokens", 0) or 0
        self.cache_write += getattr(u, "cache_creation_input_tokens", 0) or 0


def _dump(block: Any) -> dict[str, Any]:
    if isinstance(block, dict):
        return block
    return block.model_dump(mode="json", exclude_none=True)


def history(stored: list[dict[str, Any]], message: str) -> list[dict[str, Any]]:
    """The stored messages plus the new one, merged so roles alternate and starting with the person."""
    out: list[dict[str, Any]] = []
    for m in [*stored, {"role": "user", "content": [{"type": "text", "text": message}]}]:
        content = m["content"] if isinstance(m["content"], list) else [{"type": "text", "text": m["content"]}]
        if not out and m["role"] != "user":
            continue  # a cut history may start in the middle; the API wants the person first
        if out and out[-1]["role"] == m["role"]:
            out[-1] = {"role": m["role"], "content": [*out[-1]["content"], *content]}
        else:
            out.append({"role": m["role"], "content": list(content)})
    return out


def _book_card(calls: list[tuple[str, dict[str, Any]]]) -> dict[str, Any] | None:
    """For visitors: a "Book a stay" button for the last stay they asked about."""
    for name, args in reversed(calls):
        if name in ("quote", "check_availability"):
            card = {"kind": "book", "checkIn": args.get("checkIn"), "checkOut": args.get("checkOut"), "adults": args.get("adults")}
            if args.get("roomType"):
                card["roomType"] = args["roomType"]
            return card
    return None


async def run_turn(req: TurnRequest, client: Any, caller: ToolCaller, settings: Settings | None = None) -> AsyncIterator[dict[str, Any]]:
    if client is None:
        yield {"type": "error", "code": "assistant-offline"}
        return
    settings = settings or Settings()
    tools = tools_for(req.audience, req.modules)
    allowed = names(tools)
    system = prompt.system(req)
    messages = history(req.history, req.message)
    added: list[dict[str, Any]] = []
    cards: list[dict[str, Any]] = []
    calls: list[tuple[str, dict[str, Any]]] = []  # successful tool calls, in order
    used: list[str] = []
    usage = Usage()
    text = ""  # what the person saw
    model = settings.model

    for round_ in range(MAX_ROUNDS):
        params: dict[str, Any] = {
            "model": settings.model,
            "max_tokens": settings.max_tokens,
            "system": system,
            "tools": tools,
            "messages": [*messages, *added],
            "thinking": {"type": "adaptive"},
            "output_config": {"effort": settings.effort},
            "cache_control": {"type": "ephemeral"},  # caches the conversation so far for the next round
            "betas": [FALLBACK_BETA],
            "fallbacks": "default",  # a declined request is retried server-side on Anthropic's fallback model
        }
        if round_ == MAX_ROUNDS - 1:
            params["tool_choice"] = {"type": "none"}
        gap = bool(text)  # separate the text of two rounds
        try:
            async with client.beta.messages.stream(**params) as stream:
                async for event in stream:
                    if event.type == "text" and event.text:
                        piece = ("\n\n" + event.text) if gap else event.text
                        gap = False
                        text += piece
                        yield {"type": "text", "text": piece}
                final = await stream.get_final_message()
        except anthropic.APIError as e:
            log.warning("Claude call failed: %s", e)
            yield {"type": "error", "code": "assistant-failed"}
            return
        except ValueError as e:  # a tool input the SDK couldn't parse at all
            log.warning("unparseable reply: %s", e)
            yield {"type": "error", "code": "assistant-failed"}
            return

        usage.add(final.usage)
        model = getattr(final, "model", None) or model
        content = [_dump(b) for b in final.content]
        stop = final.stop_reason

        if stop == "refusal":
            # the whole fallback chain declined: drop whatever was streamed and answer politely
            yield {"type": "reset"}
            text = REFUSAL[req.lang]
            yield {"type": "text", "text": text}
            added.append({"role": "assistant", "content": [{"type": "text", "text": text}]})
            break

        tool_uses = [b for b in content if b.get("type") == "tool_use"]
        if stop == "max_tokens":
            # a cut tool input parses as a partial object: never run it
            content = [b for b in content if b.get("type") != "tool_use"]
            tool_uses = []
            if not any(b.get("type") == "text" and b.get("text") for b in content):
                note = TRUNCATED[req.lang]
                content.append({"type": "text", "text": note})
                piece = ("\n\n" + note) if text else note
                text += piece
                yield {"type": "text", "text": piece}

        added.append({"role": "assistant", "content": content})
        if stop == "pause_turn":
            continue
        if not tool_uses:
            break

        results = []
        for block in tool_uses:
            name, args = block["name"], block.get("input") or {}
            yield {"type": "tool", "name": name, "state": "running"}
            if name not in allowed or not isinstance(args, dict):
                ok, result, card, escalated = False, "This tool isn't available here.", None, False
            else:
                outcome = await caller.call(name, args, req.tool_token)
                ok, result, card, escalated = outcome.ok, outcome.result, outcome.card, outcome.escalated
            yield {"type": "tool", "name": name, "state": "done" if ok else "error"}
            if ok:
                used.append(name)
                calls.append((name, args))
            if card:
                cards.append(card)
                yield {"type": "card", "card": card}
            if escalated:
                yield {"type": "escalate"}
            results.append({
                "type": "tool_result",
                "tool_use_id": block["id"],
                "content": json.dumps(result, ensure_ascii=False) if not isinstance(result, str) else result,
                **({} if ok else {"is_error": True}),
            })
        added.append({"role": "user", "content": results})

    if req.audience == "visitor":
        card = _book_card(calls)
        if card:
            cards.append(card)
            yield {"type": "card", "card": card}

    yield {
        "type": "done",
        "text": text,
        "messages": added,
        "cards": cards,
        "tools": used,
        "model": model,
        "usage": {"input": usage.input, "output": usage.output, "cacheRead": usage.cache_read, "cacheWrite": usage.cache_write},
    }
