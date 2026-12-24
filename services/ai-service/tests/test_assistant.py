"""The assistant, with fake AI replies and fake BhramanKaro APIs. No network, no API key."""

import asyncio
import json
from datetime import date, timedelta

import anthropic
import httpx
import httpx2
import pytest
from fastapi.testclient import TestClient
from redis.exceptions import ConnectionError as RedisConnectionError

from assistant import api
from assistant.config import Settings
from assistant.engine import Assistant, AssistantUnavailable
from assistant.store import MemoryStore
from assistant.tools import TOOLS, ToolBox, rupees
from main import app

VENDOR = {
    "id": "5828bb14-cf54-49ac-9809-6eb14b96f3b4", "vendorSlug": "gunja-makeup", "serviceType": "MAKEUP_ARTIST",
    "businessName": "Gunja makeup academy", "tagline": "Makeup on top", "homeCity": "Triveniganj",
    "heroImageUrl": "https://api.bhramankaro.com/a.jpeg", "avgRating": None, "ratingCount": 0,
    "fromPricePaise": 200000, "priceUnit": None,
}
STAY = {
    "id": "7dc68950-5771-4b2a-a93c-d73d73027f00", "title": "Star PG", "type": "PG", "city": "Hyderabad",
    "basePricePaise": 1000000, "pricingUnit": "MONTH", "avgRating": 5.0, "reviewCount": 2,
    "primaryPhotoUrl": "http://insecure.example/x.jpg",
}


def run(coro):
    return asyncio.run(coro)


def site(handler):
    return httpx.AsyncClient(base_url="http://site", transport=httpx.MockTransport(handler))


def site_ok(request):
    path = request.url.path
    if path == "/api/v1/services/listings/search":
        return httpx.Response(200, json={"results": [VENDOR, {**VENDOR, "serviceType": "VENUE"}], "total": 2})
    if path == "/api/v1/search/listings":
        return httpx.Response(200, json={"listings": [STAY], "totalHits": 1})
    if path.endswith("/availability") and "/services/" in path:
        return httpx.Response(200, json=[{"date": "2030-01-02", "session": "FULL_DAY", "status": "BOOKED",
                                          "bookingId": "secret-booking", "notes": "secret note"}])
    return httpx.Response(404)


def message(content, stop="end_turn"):
    return {"id": "msg_1", "type": "message", "role": "assistant", "model": "claude-opus-5-5", "content": content,
            "stop_reason": stop, "stop_sequence": None, "usage": {"input_tokens": 10, "output_tokens": 5}}


def text(value):
    return {"type": "text", "text": value}


def tool(name, args, id="toolu_1"):
    return {"type": "tool_use", "id": id, "name": name, "input": args}


class FakeAI:
    """Real SDK, fake server: checks the requests are ones the SDK can build and parse."""

    def __init__(self, *replies):
        self.replies, self.requests = list(replies), []

    def __call__(self, request):
        self.requests.append((json.loads(request.content), request.headers))
        reply = self.replies.pop(0)
        return reply if isinstance(reply, httpx2.Response) else httpx2.Response(200, json=reply)

    def client(self):
        return anthropic.AsyncAnthropic(api_key="test", max_retries=0, http_client=httpx2.AsyncClient(
            transport=httpx2.MockTransport(self)))


def assistant(ai, handler=site_ok, **settings):
    return Assistant(Settings(enabled=True, **settings), ai.client(), site(handler))


# ── Tools ────────────────────────────────────────────────

@pytest.mark.parametrize("paise,expected", [(200000, "₹2,000"), (20000000, "₹2,00,000"), (1234567800, "₹1,23,45,678"),
                                            (9900, "₹99"), (0, None), (None, None)])
def test_rupees(paise, expected):
    assert rupees(paise) == expected


def test_service_search_builds_cards_from_live_data():
    box = ToolBox(site(site_ok), date(2030, 1, 1))
    out, failed = run(box.run("search_services", {"service_type": "MAKEUP_ARTIST", "where": "Triveniganj"}))
    assert not failed and json.loads(out)["total_found"] == 2
    card, venue = box.cards["service"]
    assert (card.price, card.href) == ("From ₹2,000", "/services/storefront/gunja-makeup")
    assert venue.href == "/services/venues/gunja-makeup"


def test_stay_search_sends_paise_and_drops_insecure_images():
    seen = {}

    def handler(request):
        seen.update(request.url.params)
        return site_ok(request)

    box = ToolBox(site(handler), date(2030, 1, 1))
    run(box.run("search_stays", {"city": "Hyderabad", "stay_type": "PG", "max_price_rupees": 12000}))
    assert seen["priceMax"] == "1200000" and "query" not in seen
    card = box.cards["stay"][0]
    assert (card.price, card.imageUrl, card.subtitle) == ("₹10,000 / month", None, "PG · Hyderabad")


def test_calendar_never_passes_on_private_notes():
    box = ToolBox(site(site_ok), date(2030, 1, 1))
    out, failed = run(box.run("check_dates", {"kind": "service", "id": VENDOR["id"],
                                              "from_date": "2030-01-01", "to_date": "2030-01-05"}))
    assert not failed and "secret" not in out
    assert json.loads(out)["marked_dates"] == [{"date": "2030-01-02", "session": "FULL_DAY", "status": "BOOKED"}]


@pytest.mark.parametrize("name,args", [
    ("search_services", {"service_type": "HACKER"}),
    ("search_services", {"available_on": "2029-12-31"}),
    ("check_dates", {"kind": "stay", "id": "../../admin", "from_date": "2030-01-01", "to_date": "2030-01-02"}),
    ("check_dates", {"kind": "stay", "id": VENDOR["id"], "from_date": "2030-01-01", "to_date": "2031-01-01"}),
    ("cancel_booking", {}),
])
def test_bad_tool_input_is_refused_without_calling_the_site(name, args):
    def handler(request):
        raise AssertionError("must not be called")

    _, failed = run(ToolBox(site(handler), date(2030, 1, 1)).run(name, args))
    assert failed


def test_site_failure_is_reported_not_raised():
    out, failed = run(ToolBox(site(lambda r: httpx.Response(500)), date(2030, 1, 1)).run("search_stays", {"city": "Goa"}))
    assert failed and "don't guess" in out


# ── Conversation ─────────────────────────────────────────

def test_search_then_reply():
    ai = FakeAI(message([{"type": "thinking", "thinking": "", "signature": "sig"},
                         tool("search_stays", {"city": "Hyderabad"}),
                         tool("search_services", {"service_type": "COOK"}, "toolu_2")], "tool_use"),
                message([text("Star PG looks good.")]))
    answer = run(assistant(ai).answer([], "PG in Hyderabad", "/search"))
    assert answer.reply == "Star PG looks good." and [c.kind for c in answer.cards] == ["stay", "service", "service"]

    first, headers = ai.requests[0]
    assert first["model"] == "claude-opus-5-5" and first["fallbacks"] == "default"
    assert "server-side-fallback-2026-07-01" in headers["anthropic-beta"]
    assert "temperature" not in first and first["tools"] == TOOLS
    second = ai.requests[1][0]["messages"]
    assert second[:1] == first["messages"]                       # history only ever grows
    assert second[1]["content"][0]["signature"] == "sig"         # thinking goes back unchanged
    assert [b["tool_use_id"] for b in second[2]["content"]] == ["toolu_1", "toolu_2"]


def test_refusal_gives_a_plain_answer_and_is_not_kept():
    answer = run(assistant(FakeAI(message([], "refusal"))).answer([], "something"))
    assert answer.human_help and answer.history is None


def test_fallback_drops_the_stopped_models_tool_calls():
    ai = FakeAI(message([tool("search_stays", {"city": "Goa"}, "old"),
                         {"type": "fallback", "from": {"model": "claude-opus-5-5"}, "to": {"model": "claude-opus-4-8"}},
                         tool("offer_human_help", {}, "new")], "tool_use"),
                message([text("Please email us.")]))
    answer = run(assistant(ai).answer([], "refund problem"))
    sent = ai.requests[1][0]["messages"]
    assert [b["type"] for b in sent[1]["content"]] == ["fallback", "tool_use"]
    assert [b["tool_use_id"] for b in sent[2]["content"]] == ["new"]
    assert answer.human_help and answer.cards == []


def test_tools_are_switched_off_on_the_last_step():
    loop = message([tool("search_stays", {"city": "Goa"})], "tool_use")
    ai = FakeAI(*[loop] * 5, message([text("Here you go.")]))
    assert run(assistant(ai).answer([], "Goa")).reply == "Here you go."
    assert [r[0]["tool_choice"]["type"] for r in ai.requests] == ["auto"] * 5 + ["none"]


def test_haiku_is_called_without_fallbacks():
    ai = FakeAI(message([text("Hi")]))
    run(assistant(ai, model="claude-haiku-5-5").answer([], "hi"))
    assert "fallbacks" not in ai.requests[0][0]


@pytest.mark.parametrize("status", [401, 429, 500])
def test_ai_errors_become_unavailable(status):
    error = httpx2.Response(status, json={"type": "error", "error": {"type": "api_error", "message": "x"}})
    with pytest.raises(AssistantUnavailable):
        run(assistant(FakeAI(error)).answer([], "hi"))


# ── HTTP ─────────────────────────────────────────────────

@pytest.fixture
def web():
    def start(ai, **settings):
        s = Settings(enabled=True, **settings)
        store = MemoryStore()
        app.dependency_overrides = {
            api.get_settings: lambda: s,
            api.get_assistant: lambda: Assistant(s, ai.client(), site(site_ok)),
            api.get_store: lambda: store,
        }
        return TestClient(app)

    yield start
    app.dependency_overrides = {}


URL = "/api/v1/ai/assistant/chat"


def test_off_by_default():
    assert TestClient(app).post(URL, json={"message": "hi"}).status_code == 503


def test_chat_continues_with_its_id(web):
    ai = FakeAI(message([text("Hello")]), message([text("Again")]))
    client = web(ai)
    first = client.post(URL, json={"message": "hi"}).json()
    second = client.post(URL, json={"message": "more", "conversationId": first["conversationId"]}).json()
    assert second["conversationId"] == first["conversationId"] and second["reply"] == "Again"
    assert [m["role"] for m in ai.requests[1][0]["messages"]] == ["user", "assistant", "user"]


def test_made_up_id_gets_a_new_chat(web):
    made_up = "a" * 32
    body = web(FakeAI(message([text("Hello")]))).post(URL, json={"message": "hi", "conversationId": made_up}).json()
    assert body["conversationId"] != made_up


def test_failed_reply_is_503_and_the_chat_can_go_on(web):
    ai = FakeAI(message([text("Hello")]), httpx2.Response(500, json={}), message([text("Back")]))
    client = web(ai)
    chat = client.post(URL, json={"message": "hi"}).json()["conversationId"]
    assert client.post(URL, json={"message": "x", "conversationId": chat}).status_code == 503
    assert client.post(URL, json={"message": "y", "conversationId": chat}).json()["reply"] == "Back"


def test_limits(web):
    ok = [message([text("ok")])] * 3
    per_visitor = web(FakeAI(*ok), messages_per_visitor=1)
    assert [per_visitor.post(URL, json={"message": "hi"}, headers={"CF-Connecting-IP": ip}).status_code
            for ip in ("1.1.1.1", "1.1.1.1", "2.2.2.2")] == [200, 429, 200]
    per_day = web(FakeAI(*ok), messages_per_day=1)
    assert [per_day.post(URL, json={"message": "hi"}).status_code for _ in range(2)] == [200, 503]
    per_chat = web(FakeAI(*ok), turns_per_chat=1)
    chat = per_chat.post(URL, json={"message": "hi"}).json()["conversationId"]
    assert per_chat.post(URL, json={"message": "hi", "conversationId": chat}).status_code == 409


def test_bad_requests(web):
    client = web(FakeAI())
    for body in ({"message": ""}, {"message": "   "}, {"message": "x" * 1001},
                 {"message": "hi", "conversationId": "../x"}):
        assert client.post(URL, json=body).status_code == 422


def test_store_counter_restarts_after_its_window():
    store = MemoryStore()

    async def go():
        a = [await store.hit("k", 60), await store.hit("k", 60)]
        return a + [await store.hit("expired", 0), await store.hit("expired", 0)]

    assert run(go()) == [1, 2, 1, 1]


def test_today_is_sent_with_the_message_not_the_instructions():
    ai = FakeAI(message([text("Hi")]))
    run(assistant(ai).answer([], "hi"))
    body = ai.requests[0][0]
    year = str((date.today() + timedelta(days=0)).year)
    assert year in body["messages"][0]["content"][0]["text"] and year not in json.dumps(body["system"])


# ── Going live safely ────────────────────────────────────

def test_enabled_without_a_key_stays_off(monkeypatch):
    monkeypatch.setenv("ASSISTANT_ENABLED", "true")
    monkeypatch.delenv("ANTHROPIC_API_KEY", raising=False)
    assert not Settings.load().enabled
    monkeypatch.setenv("ANTHROPIC_API_KEY", "test")
    assert Settings.load().enabled


def test_redis_down_is_a_polite_503(web):
    client = web(FakeAI())

    class Down(MemoryStore):
        async def hit(self, key, ttl):
            raise RedisConnectionError("down")

    app.dependency_overrides[api.get_store] = Down
    r = client.post(URL, json={"message": "hi"})
    assert (r.status_code, r.json()["detail"]) == (503, api.BUSY)


@pytest.mark.parametrize("path", ["scout/generate-leads?city=Goa", "pricing/analytics/x?base_price_paise=1000&city=Goa",
                                  "calendar/insights/x"])
def test_made_up_figures_are_not_served(path):
    client = TestClient(app)
    assert {client.get("/api/v1/ai/" + path).status_code, client.post("/api/v1/ai/" + path).status_code} == {404}
