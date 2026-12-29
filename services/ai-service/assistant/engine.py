"""One customer message in, one reply out."""

import asyncio
import logging
from dataclasses import dataclass, field
from datetime import datetime
from typing import Any, Literal, Optional
from zoneinfo import ZoneInfo

import anthropic
import httpx
from pydantic import BaseModel

from .config import Settings
from .prompt import SYSTEM
from .tools import TOOLS, Card, ToolBox

log = logging.getLogger(__name__)

IST = ZoneInfo("Asia/Kolkata")
MAX_MODEL_CALLS = 6      # per customer message
MAX_TOKENS = 8000
REPLY_TIMEOUT = 50       # seconds; the gateway route gives up at 60

SORRY = "Sorry, I can't help with that here. You can write to our team at support@bhramankaro.com."


class AssistantUnavailable(Exception):
    """The AI service could not answer. Safe to retry."""


class Action(BaseModel):
    """A next step. With a link it opens a page; otherwise it offers replies to tap."""

    kind: Literal["city", "budget", "link"]
    label: str
    options: list[str] = []
    href: Optional[str] = None


class Section(BaseModel):
    """Part of a long answer, shown closed under its title."""

    title: str
    text: str


@dataclass
class Answer:
    reply: str
    cards: list[Card] = field(default_factory=list)
    human_help: bool = False
    history: Optional[list[dict[str, Any]]] = None   # None: don't keep this turn
    suggestions: list[str] = field(default_factory=list)   # things to tap next
    actions: list[Action] = field(default_factory=list)
    sections: list[Section] = field(default_factory=list)


def _usable(content: list[Any]) -> list[Any]:
    """
    Content to act on and send back. If a fallback model took over part-way, the thinking and tool calls
    of the model that stopped must go, but the fallback marker must stay where it is.
    """
    last = max((i for i, b in enumerate(content) if b.type == "fallback"), default=0)
    return [b for i, b in enumerate(content) if i >= last or b.type in ("text", "fallback")]


class Assistant:
    def __init__(self, settings: Settings, client: anthropic.AsyncAnthropic, http: httpx.AsyncClient) -> None:
        self.settings = settings
        self.client = client
        self.http = http

    async def _call(self, messages: list[dict[str, Any]], allow_tools: bool) -> Any:
        extra: dict[str, Any] = {}
        # A declined request is retried on another model by the API. Haiku has no such fallback.
        if "haiku" not in self.settings.model:
            extra = {"betas": ["server-side-fallback-2026-07-01"], "fallbacks": "default"}
        try:
            response = await self.client.beta.messages.create(
                model=self.settings.model,
                max_tokens=MAX_TOKENS,
                system=SYSTEM,
                tools=TOOLS,
                tool_choice={"type": "auto" if allow_tools else "none"},
                output_config={"effort": self.settings.effort},
                cache_control={"type": "ephemeral"},
                messages=messages,
                **extra,
            )
        except anthropic.RateLimitError as e:
            log.warning("assistant: AI rate limit")
            raise AssistantUnavailable from e
        except anthropic.APIStatusError as e:
            # 400/401/402/403 mean our setup is wrong (key, credits, request), so make them easy to find.
            log.error("assistant: AI error status=%s type=%s request=%s", e.status_code, e.type, e.request_id)
            raise AssistantUnavailable from e
        except anthropic.APIConnectionError as e:
            log.warning("assistant: AI connection failed")
            raise AssistantUnavailable from e
        u = response.usage
        log.info("assistant: model=%s stop=%s in=%s cached=%s out=%s", response.model, response.stop_reason,
                 u.input_tokens, u.cache_read_input_tokens, u.output_tokens)
        return response

    async def answer(self, history: list[dict[str, Any]], text: str, page: Optional[str] = None) -> Answer:
        try:
            return await asyncio.wait_for(self._answer(history, text, page), REPLY_TIMEOUT)
        except asyncio.TimeoutError as e:
            log.warning("assistant: reply took too long")
            raise AssistantUnavailable from e

    async def _answer(self, history: list[dict[str, Any]], text: str, page: Optional[str]) -> Answer:
        now = datetime.now(IST)
        box = ToolBox(self.http, now.date())
        # The date travels with the message, so the fixed instructions stay cached.
        context = f"<context>Today is {now:%A, %Y-%m-%d} in India.{f' Page open: {page}' if page else ''}</context>"
        messages: list[dict[str, Any]] = [*({"role": m["role"], "content": m["content"]} for m in history), {"role": "user", "content": [
            {"type": "text", "text": context}, {"type": "text", "text": text},
        ]}]

        for call in range(MAX_MODEL_CALLS):
            response = await self._call(messages, allow_tools=call < MAX_MODEL_CALLS - 1)
            if response.stop_reason == "refusal":
                return Answer(SORRY, human_help=True)
            content = _usable(response.content)
            messages.append({"role": "assistant", "content": [b.to_dict() for b in content]})

            if response.stop_reason == "tool_use":
                uses = [b for b in content if b.type == "tool_use"]
                results = await asyncio.gather(*(box.run(b.name, b.input) for b in uses))
                messages.append({"role": "user", "content": [
                    {"type": "tool_result", "tool_use_id": b.id, "content": out, "is_error": failed}
                    for b, (out, failed) in zip(uses, results)
                ]})
                continue

            reply = "\n".join(b.text.strip() for b in content if b.type == "text" and b.text.strip())
            if not reply:
                raise AssistantUnavailable(f"empty reply, stop_reason={response.stop_reason}")
            return Answer(
                reply,
                cards=[c for group in box.cards.values() for c in group],
                human_help=box.human_help,
                history=messages if response.stop_reason == "end_turn" else None,
            )
        raise AssistantUnavailable("too many steps")
