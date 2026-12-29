"""POST /api/v1/ai/assistant/chat - public, so every request is limited and nothing private is logged."""

import hashlib
import logging
import re
import secrets
from datetime import datetime
from functools import lru_cache
from typing import Optional, Union

import anthropic
import httpx
from fastapi import APIRouter, Depends, HTTPException, Request
from pydantic import BaseModel, Field

from .basic import BasicAssistant
from .config import Settings
from .engine import IST, Action, Assistant, AssistantUnavailable, Section
from .enquiry import EnquiryAssistant
from .store import MemoryStore, RedisStore, Store
from .tools import Card

log = logging.getLogger(__name__)
router = APIRouter(prefix="/api/v1/ai/assistant", tags=["Customer assistant"])

BUSY = "The assistant is busy right now. Please try again in a moment."


class ChatRequest(BaseModel):
    message: str = Field(min_length=1, max_length=1000)
    conversationId: Optional[str] = Field(None, pattern=r"^[A-Za-z0-9_-]{32}$")
    page: Optional[str] = Field(None, max_length=200)


class ChatResponse(BaseModel):
    conversationId: str
    reply: str
    cards: list[Card] = []
    humanHelp: bool = False
    suggestions: list[str] = []
    actions: list[Action] = []
    sections: list[Section] = []


@lru_cache
def get_settings() -> Settings:
    return Settings.load()


@lru_cache
def _store() -> Store:
    url = get_settings().redis_url
    if not url:
        log.warning("assistant: REDIS_URL not set; chats are kept in memory and work with one worker only")
    return RedisStore(url) if url else MemoryStore()


@lru_cache
def _assistant() -> Union[Assistant, BasicAssistant]:
    s = get_settings()
    http = httpx.AsyncClient(base_url=s.api_base, timeout=8.0)
    if s.mode == "basic":
        return EnquiryAssistant(http)
    return Assistant(s, anthropic.AsyncAnthropic(timeout=25.0, max_retries=1), http)


# Built on first use, so a switched-off assistant needs no API key and no Redis.
def get_store() -> Store:
    return _store()


def get_assistant(settings: Settings = Depends(get_settings)) -> Union[Assistant, BasicAssistant]:
    if not settings.enabled:
        raise HTTPException(503, "The assistant is not available.")
    return _assistant()


def _visitor(request: Request) -> str:
    """Cloudflare sets CF-Connecting-IP; behind the tunnel every socket address is localhost."""
    ip = request.headers.get("cf-connecting-ip") or (request.client.host if request.client else "unknown")
    return hashlib.sha256(ip.encode()).hexdigest()[:24]


def _turns(history: list[dict]) -> int:
    """Customer messages so far (tool results are also sent with the 'user' role)."""
    return sum(1 for m in history if m["role"] == "user" and m["content"][0]["type"] == "text")


@router.post("/chat", response_model=ChatResponse)
async def chat(
    body: ChatRequest,
    request: Request,
    settings: Settings = Depends(get_settings),
    assistant: Union[Assistant, BasicAssistant] = Depends(get_assistant),
    store: Store = Depends(get_store),
) -> ChatResponse:
    text = body.message.strip()
    if not text:
        raise HTTPException(422, "Please type a message.")
    if await store.hit("visitor:" + _visitor(request), 600) > settings.messages_per_visitor:
        raise HTTPException(429, "You've sent a lot of messages. Please wait a few minutes and try again.")

    chat_id = body.conversationId or secrets.token_urlsafe(24)
    if not await store.lock(chat_id):
        raise HTTPException(429, "Please wait for the last reply first.")
    locked = chat_id
    try:
        history = await store.history(chat_id)
        if history is None:
            # Unknown or expired: start again under an id issued here, never one the caller made up.
            chat_id, history = secrets.token_urlsafe(24), []
        if _turns(history) >= settings.turns_per_chat:
            raise HTTPException(409, "This chat has reached its limit. Please start a new chat.")
        if await store.hit(f"day:{datetime.now(IST):%Y-%m-%d}", 2 * 86400) > settings.messages_per_day:
            log.error("assistant: daily message limit reached")
            raise HTTPException(503, BUSY)
        page = body.page if body.page and re.fullmatch(r"/[A-Za-z0-9/_-]*", body.page) else None
        answer = await assistant.answer(history, text, page)
        if answer.history is not None:
            await store.save(chat_id, answer.history)
    except AssistantUnavailable:
        raise HTTPException(503, BUSY)
    finally:
        await store.unlock(locked)
    return ChatResponse(conversationId=chat_id, reply=answer.reply, cards=answer.cards,
                        humanHelp=answer.human_help, suggestions=answer.suggestions,
                        actions=answer.actions, sections=answer.sections)
