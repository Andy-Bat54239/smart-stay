"""What Spring sends for one assistant turn (camelCase on the wire)."""

from __future__ import annotations

from typing import Any, Literal

from pydantic import BaseModel, ConfigDict, Field
from pydantic.alias_generators import to_camel


class Wire(BaseModel):
    model_config = ConfigDict(alias_generator=to_camel, populate_by_name=True)


class FaqItem(Wire):
    question_en: str
    answer_en: str


class TurnRequest(Wire):
    conversation_id: str
    audience: Literal["visitor", "guest", "staff"]
    role: str = "visitor"
    modules: list[str] = Field(default_factory=list)  # modules the role can view (staff only)
    lang: Literal["en", "fr"] = "en"
    today: str  # YYYY-MM-DD, hotel time
    first_name: str = ""
    faq: list[FaqItem] = Field(default_factory=list)
    history: list[dict[str, Any]] = Field(default_factory=list)  # stored Claude messages, oldest first
    message: str = Field(min_length=1, max_length=4000)
    tool_token: str
