"""The free helper: understanding, live searches (fake site) and what it must never do."""

import asyncio
from datetime import date

import httpx
import pytest
from fastapi.testclient import TestClient

from assistant import api
from assistant.basic import SAY, BasicAssistant, Need, understand
from assistant.basic_words import SERVICES, STAYS
from assistant.config import Settings
from assistant.store import MemoryStore
from assistant.tools import ServiceType, StayType
from main import app
from tests.test_assistant import STAY, VENDOR

TODAY = date(2026, 12, 25)   # a Friday
HERE = {"lat": 17.4, "lng": 78.4}


@pytest.mark.parametrize("message,kind,city,rupees,on", [
    ("PG in Hyderabad under ₹12,000", "PG", "Hyderabad", 12000, None),
    ("pg in bangalore below 9k", "PG", "Bengaluru", 9000, None),
    ("Bangalore mein PG chahiye 8000 tak", "PG", "Bengaluru", 8000, None),
    ("12 hazar tak ka pg hyderabad me", "PG", "Hyderabad", 12000, None),
    ("हैदराबाद में पीजी चाहिए 10 हजार तक", "PG", "Hyderabad", 10000, None),
    ("2 bhk flat in Gachibowli within 1.5 lakh", "APARTMENT", "Hyderabad", 150000, None),
    ("I need a room in goa", "STAY", "Goa", None, None),
    ("hotel in Mumbai with free cancellation", "HOTEL", "Mumbai", None, None),
    ("पूजा के लिए पंडित चाहिए", "PANDIT", None, None, None),
    ("puja ke liye pandit chahiye patna mein 28 december ko", "PANDIT", "Patna", None, date(2026, 12, 28)),
    ("cook for a puja in Pune tomorrow", "COOK", "Pune", None, date(2026, 12, 26)),
    ("griha pravesh in Lucknow on 5 Jan", "PANDIT", "Lucknow", None, date(2027, 1, 5)),
    ("wedding decoration near Supaul 14/02/2027", "DECORATOR", "Supaul", None, date(2027, 2, 14)),
    ("tent house in triveniganj on sunday", "TENT_HOUSE", "Triveniganj", None, date(2026, 12, 27)),
    ("Makeup artist for a wedding", "MAKEUP_ARTIST", None, None, None),
    ("driver in Forbesganj", "DRIVER_HIRE", "Forbesganj", None, None),
    ("driver in hyderabd", "DRIVER_HIRE", "Hyderabad", None, None),
    ("carpenter 560095", "CARPENTER", "560095", None, None),
    ("banquet hall near me", "VENUE", None, None, None),
    ("room decoration in Delhi", "DECORATOR", "Delhi", None, None),
    ("decorator for party in the evening", "DECORATOR", None, None, None),
    ("cake for 25 people in Mumbai", "CAKE_DESIGNER", "Mumbai", None, None),
])
def test_understands(message, kind, city, rupees, on):
    n = understand(message, TODAY)
    assert (n.intent, n.kind, n.city, n.max_rupees, n.on) == ("search", kind, city, rupees, on)


@pytest.mark.parametrize("message,intent", [
    ("How do refunds work?", "refund"), ("cancel my pandit booking", "refund"), ("रिफंड कब मिलेगा", "refund"),
    ("my refund not received", "human"), ("paise kat gaye", "human"), ("I want to complain", "human"),
    ("call an ambulance", "emergency"), ("can I pay by UPI?", "payment"), ("booking kaise kare", "how_to_book"),
    ("where is my booking", "my_booking"), ("I want to list my PG", "join"), ("vendor phone number please", "phone"),
    ("hi", "hello"), ("thank you", "thanks"), ("write me a poem", "unclear"), ("ok", "unclear"), ("tell me a joke", "unclear"), ("are you human?", "about"), ("???", "unclear"),
    ("my otp is 483920", "private"), ("1234 5678 9012 is my aadhaar", "private"), ("4111 1111 1111 1111", "private"),
    ("ABCDE1234F", "private"),
])
def test_intents(message, intent):
    assert understand(message, TODAY).intent == intent


def test_a_phone_number_or_pin_is_not_treated_as_a_card():
    assert understand("pandit in 852139", TODAY).city == "852139"
    assert understand("call me on 9876543210", TODAY).intent != "private"


def test_answers_build_on_each_other_and_a_new_request_drops_old_limits():
    n = Need()
    for m in ("PG chahiye", "Hyderabad", "12000 tak"):
        n = understand(m, TODAY, n)
    assert (n.lang, n.kind, n.city, n.max_rupees) == (1, "PG", "Hyderabad", 12000)
    n = understand("now a pandit", TODAY, n)
    assert (n.kind, n.city, n.max_rupees) == ("PANDIT", "Hyderabad", None)


def test_a_bare_unknown_place_answers_the_question():
    n = understand("Forbesganj", TODAY, understand("pandit", TODAY))
    assert (n.kind, n.city) == ("PANDIT", "Forbesganj")
    assert understand("ok", TODAY, understand("pandit", TODAY)).intent == "unclear"


@pytest.mark.parametrize("message,lang", [("pandit in Pune", 0), ("pandit chahiye", 1), ("पंडित चाहिए", 2)])
def test_language(message, lang):
    assert understand(message, TODAY).lang == lang


def test_kinds_and_wording_are_complete():
    assert set(SERVICES) == set(ServiceType.__args__) and set(STAYS) <= set(StayType.__args__)
    for key, texts in SAY.items():
        fields = [sorted(set(__import__("re").findall(r"{(\w+)}", t))) for t in texts]
        assert len(texts) == 3 and all(texts) and fields[0] == fields[1] == fields[2], key


def ask(handler, *messages):
    seen = []

    def site(request):
        seen.append((request.url.path, dict(request.url.params)))
        return handler(request.url.path, dict(request.url.params))

    async def go():
        history, answer = [], None
        async with httpx.AsyncClient(base_url="http://site", transport=httpx.MockTransport(site)) as http:
            for m in messages:
                answer = await BasicAssistant(http).answer(history, m)
                history = answer.history if answer.history is not None else history
        return answer
    return asyncio.run(go()), seen


def services(results, location=HERE):
    return httpx.Response(200, json={"results": results, "total": len(results), "location": location})


def stays(results):
    return httpx.Response(200, json={"listings": results, "totalHits": len(results)})


def test_stay_search():
    a, seen = ask(lambda p, q: stays([STAY]), "PG in Bangalore under 12000")
    assert seen == [("/api/v1/search/listings", {"city": "Bengaluru", "type": "PG", "size": "6", "priceMax": "1200000"})]
    assert a.reply.startswith("PGs in Bengaluru under ₹12,000: 1 found.") and a.cards[0].title == "Star PG"


def test_no_vendor_nearby_shows_others_and_says_so():
    a, seen = ask(lambda p, q: services([] if q.get("where") else [VENDOR]), "makeup artist in Lucknow")
    assert "no makeup artists in Lucknow" in a.reply and "based in other places" in a.reply and len(a.cards) == 1
    assert len(seen) == 2


def test_over_budget_stays_are_called_out():
    a, _ = ask(lambda p, q: stays([] if "priceMax" in q else [STAY]), "PG in Hyderabad under 5000")
    assert "above your budget" in a.reply and a.cards


def test_unknown_place_never_shows_random_vendors():
    travels = {**VENDOR, "match": "ON_REQUEST"}
    a, _ = ask(lambda p, q: services([travels], {"lat": None}), "driver in xyzqq")
    assert "couldn't find the place" in a.reply and not a.cards


def test_vendors_who_travel_are_called_out():
    a, _ = ask(lambda p, q: services([{**VENDOR, "match": "ON_REQUEST"}]), "makeup artist in Patna")
    assert "another place on request" in a.reply and a.cards


def test_nothing_anywhere():
    a, _ = ask(lambda p, q: services([]), "DJ in Pune")
    assert a.reply.startswith("I found no DJs in Pune yet") and not a.cards


def test_asks_for_the_place_then_searches():
    a, seen = ask(lambda p, q: services([VENDOR]), "pandit chahiye", "anywhere")
    assert len(seen) == 1 and "where" not in seen[0][1] and a.cards


def test_private_numbers_are_not_kept():
    a, seen = ask(lambda p, q: services([]), "my otp is 483920")
    assert a.history is None and "OTP" in a.reply and not seen


def test_refund_answer_matches_what_was_asked():
    both, _ = ask(None, "How do refunds work?")
    stay, _ = ask(None, "hotel cancel karna hai")
    assert "5 to 10 business days" in both.reply and len(both.sections) == 2
    assert "Strict" in both.sections[0].text and "12 hours" in both.sections[1].text
    assert [x.title for x in stay.sections] == ["Stay ka refund"] and "Strict" in stay.sections[0].text


@pytest.mark.parametrize("message", ["PG in Hyderabad", "Hyderabad mein PG chahiye", "हैदराबाद में पीजी चाहिए",
                                     "makeup artist in Patna", "Patna mein makeup artist chahiye"])
def test_every_next_step_is_understood_and_keeps_the_request(message):
    handler = lambda p, q: stays([STAY]) if "search/listings" in p else services([VENDOR])
    a, _ = ask(handler, message)
    before = understand(message, TODAY)
    kinds = [x.kind for x in a.actions]
    assert kinds == (["city", "budget"] if before.is_stay else ["city"])
    for action in a.actions:
        assert before.city not in action.options
        for option in action.options:
            n = understand(option, TODAY, before)
            assert (n.intent, n.kind, n.lang) == ("search", before.kind, before.lang), option
            if action.kind == "budget":
                assert n.city == before.city and n.max_rupees
            else:
                assert n.anywhere if option == "Anywhere" else n.city == option


def test_a_typed_new_city_replaces_the_old_one():
    n = understand("in Forbesganj", TODAY, understand("pandit in Patna", TODAY))
    assert (n.kind, n.city) == ("PANDIT", "Forbesganj")


def test_see_all_opens_the_same_search():
    many = [{**STAY, "id": f"s{i}"} for i in range(6)]
    reply = httpx.Response(200, json={"listings": many, "totalHits": 14})
    a, _ = ask(lambda p, q: reply, "PG in Hyderabad under 12000")
    assert a.actions[0].label == "See all 14"
    assert a.actions[0].href == "/search?city=Hyderabad&maxPrice=12000&type=PG"
    few, _ = ask(lambda p, q: stays([STAY]), "PG in Hyderabad")
    assert all(x.kind != "link" for x in few.actions)


def driver_site(offer=None, rates=None):
    driver = {**VENDOR, "serviceType": "DRIVER_HIRE", "fromPricePaise": None}
    card = rates or {"cars": [{"pricing": "PER_KM", "perKmPaise": 1200}, {"pricing": "PER_KM", "perKmPaise": 1000}]}

    def handler(path, q):
        if path.endswith("/search"):
            return services([driver])
        return httpx.Response(200, json=[{"id": driver["id"], "driverRates": {**card, **({"offer": offer} if offer else {})}}])
    return handler


def test_drivers_show_their_rate_and_running_offer():
    from datetime import timedelta
    from datetime import datetime
    from assistant.engine import IST
    today = datetime.now(IST).date()
    on = {"title": "Wedding", "percentOff": 10, "from": str(today - timedelta(1)), "to": str(today + timedelta(9))}
    a, _ = ask(driver_site(on), "driver in Supaul")
    assert a.cards[0].price == "From ₹10 / km" and a.cards[0].offer.startswith("10% off trips until ")
    a, _ = ask(driver_site({**on, "to": str(today - timedelta(1))}), "driver in Supaul")
    assert a.cards[0].offer is None
    a, _ = ask(driver_site(rates={"cars": [{"pricing": "DAILY", "dailyRentPaise": 450000}]}), "driver in Supaul")
    assert a.cards[0].price == "From ₹4,500 / day"
    a, _ = ask(driver_site(rates={"cars": [], "driverOnly": {"hourlyBasePaise": 49900, "baseHours": 4}}), "driver in Supaul")
    assert a.cards[0].price == "Driver only, ₹499 for 4 hrs"


def test_drivers_still_show_when_rates_fail():
    ok = driver_site()
    a, _ = ask(lambda p, q: ok(p, q) if p.endswith("/search") else httpx.Response(500), "driver in Supaul")
    assert a.cards and a.cards[0].price is None


def test_works_over_http_without_a_key(monkeypatch):
    monkeypatch.setenv("ASSISTANT_ENABLED", "true")
    monkeypatch.setenv("ASSISTANT_MODE", "basic")
    monkeypatch.delenv("ANTHROPIC_API_KEY", raising=False)
    settings = Settings.load()
    assert settings.enabled and settings.mode == "basic"
    store = MemoryStore()
    http = httpx.AsyncClient(base_url="http://site", transport=httpx.MockTransport(lambda r: stays([STAY])))
    app.dependency_overrides = {api.get_settings: lambda: settings, api.get_store: lambda: store,
                                api.get_assistant: lambda: BasicAssistant(http)}
    try:
        client = TestClient(app)
        first = client.post("/api/v1/ai/assistant/chat", json={"message": "PG"}).json()
        assert first["suggestions"] and not first["cards"]
        second = client.post("/api/v1/ai/assistant/chat",
                             json={"message": "Hyderabad", "conversationId": first["conversationId"]}).json()
        assert second["conversationId"] == first["conversationId"] and second["cards"][0]["title"] == "Star PG"
        monkeypatch.setenv("ASSISTANT_MODE", "typo")
        assert not Settings.load().enabled
    finally:
        app.dependency_overrides = {}


def test_site_down_is_a_polite_503():
    http = httpx.AsyncClient(base_url="http://site", transport=httpx.MockTransport(lambda r: httpx.Response(500)))
    app.dependency_overrides = {api.get_settings: lambda: Settings(enabled=True, mode="basic"),
                                api.get_store: MemoryStore, api.get_assistant: lambda: BasicAssistant(http)}
    try:
        r = TestClient(app).post("/api/v1/ai/assistant/chat", json={"message": "PG in Pune"})
        assert (r.status_code, r.json()["detail"]) == (503, api.BUSY)
    finally:
        app.dependency_overrides = {}
