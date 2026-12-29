"""Settings, all from the environment. The assistant stays off until ASSISTANT_ENABLED=true."""

import logging
import os
from dataclasses import dataclass

log = logging.getLogger(__name__)


def _int(name: str, default: int) -> int:
    return int(os.getenv(name) or default)


@dataclass(frozen=True)
class Settings:
    enabled: bool = False
    mode: str = "ai"                          # "ai" (Claude, needs a key) or "basic" (free, by rules)
    model: str = "claude-opus-5-5"
    effort: str = "low"
    api_base: str = "http://localhost:8080"   # public gateway: the assistant sees only what any visitor can see
    redis_url: str = ""                       # needed when more than one worker runs
    turns_per_chat: int = 25
    messages_per_visitor: int = 15            # per 10 minutes
    messages_per_day: int = 500               # whole site; caps the AI bill

    @staticmethod
    def load() -> "Settings":
        enabled = os.getenv("ASSISTANT_ENABLED", "false").lower() == "true"
        mode = (os.getenv("ASSISTANT_MODE") or Settings.mode).lower()
        if mode not in ("ai", "basic"):
            log.error("assistant: ASSISTANT_MODE must be ai or basic; staying off")
            enabled = False
        if enabled and mode == "ai" and not os.getenv("ANTHROPIC_API_KEY"):
            log.error("assistant: ASSISTANT_ENABLED is true but ANTHROPIC_API_KEY is empty; staying off")
            enabled = False
        return Settings(
            enabled=enabled,
            mode=mode,
            model=os.getenv("ASSISTANT_MODEL") or Settings.model,
            effort=os.getenv("ASSISTANT_EFFORT") or Settings.effort,
            api_base=(os.getenv("ASSISTANT_API_BASE") or Settings.api_base).rstrip("/"),
            redis_url=os.getenv("REDIS_URL", ""),
            turns_per_chat=_int("ASSISTANT_TURNS_PER_CHAT", 50 if mode == "basic" else Settings.turns_per_chat),
            messages_per_visitor=_int("ASSISTANT_MESSAGES_PER_VISITOR", Settings.messages_per_visitor),
            messages_per_day=_int("ASSISTANT_MESSAGES_PER_DAY", Settings.messages_per_day),
        )
