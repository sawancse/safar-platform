"""Enquiries in the free helper: the questions, what is sent, and what must never be kept or sent."""

import asyncio
import json
import re
from datetime import datetime, timedelta

import httpx
import pytest

from assistant.basic import Need, understand
from assistant.engine import IST
from assistant.enquiry import ASK, LABEL, EnquiryAssistant
from tests.test_assistant import VENDOR

TODAY = datetime.now(IST).date()
SOON, LATER = TODAY + timedelta(days=20), TODAY + timedelta(days=22)
APPLIANCE = ["Send an enquiry", "automatic juice dispenser", "Rent", "1", SOON.isoformat(), "2", "Powai, Mumbai 400076",
             "Rahul Events", "+91 98765 43210", "Rahul@Example.com"]


def chat(*messages, vendors=(), post=None):
    """Runs a chat against a fake site. Returns every answer, what was sent, and the saved history."""
    sent, answers = [], []

    def site(request):
        if request.method == "POST":
            sent.append((request.url.path, json.loads(request.content)))
            return post() if post else httpx.Response(200, json={"ok": True})
        return httpx.Response(200, json={"results": list(vendors), "total": len(vendors), "location": {"lat": 1, "lng": 1}})

    async def go():
        history = []
        async with httpx.AsyncClient(base_url="http://site", transport=httpx.MockTransport(site)) as http:
            for m in messages:
                a = await EnquiryAssistant(http).answer(history, m, "/services/appliances")
                history = json.loads(json.dumps(a.history)) if a.history is not None else history
                answers.append(a)
        return history
    return answers, sent, asyncio.run(go())


def test_a_whole_appliance_enquiry():
    answers, sent, history = chat(*APPLIANCE, "Send")
    assert "What do you need?" in answers[0].reply
    # "juice dispenser" is already the item, so it goes straight to rent or buy
    assert answers[1].suggestions[:2] == ["Rent", "Buy"]
    check = answers[-2].reply
    assert not sent[:-1] and "• Rent or buy: Rent" in check and "• Days: 2" in check and "• Mobile: 9876543210" in check
    path, body = sent[0]
    assert path == "/api/v1/services/enquiries"
    assert body == {"name": "Rahul Events", "phone": "9876543210", "email": "rahul@example.com", "city": "Powai, Mumbai 400076",
                    "serviceType": "APPLIANCE_RENTAL", "eventDate": SOON.isoformat(), "page": "/services/appliances", "utmSource": "chat",
                    "message": "Need: appliance rentals. Item: automatic juice dispenser. Rent or buy: Rent. Quantity: 1. Days: 2"}
    assert "9876543210" in answers[-1].reply and "sent" in answers[-1].reply
    kept = json.dumps(history)
    assert "form" not in history[-1] and "Rahul" not in kept and "9876543210" not in kept


def test_nothing_is_sent_before_the_customer_says_so():
    _, sent, _ = chat(*APPLIANCE)
    assert not sent


def test_buying_does_not_ask_for_days():
    answers, _, _ = chat("enquiry for juice dispenser in Pune", "juice dispenser", "buy", "2", "Not decided yet")
    assert answers[-1].reply == ASK["name"][0]          # the city was in the first message


def test_a_hotel_enquiry_with_nights():
    answers, sent, _ = chat("hotel in Goa", "Send an enquiry", f"{SOON:%d/%m/%Y}", "2 nights", "4 people", "Asha", "9876543210", "Skip", "yes")
    assert answers[0].suggestions[0] == "Send an enquiry"
    body = sent[0][1]
    assert (body["serviceType"], body["city"], body["eventDate"]) == ("STAY", "Goa", SOON.isoformat())
    assert f"Check-out: {LATER.day} {LATER:%b %Y}. People: 4" in body["message"] and "email" not in body


def test_check_out_must_be_later_and_dates_cannot_be_past():
    a, _, _ = chat("Send an enquiry", "hotel", "Goa", "1/1/2020", SOON.isoformat(), TODAY.isoformat(), LATER.isoformat())
    assert a[2].reply == a[3].reply == ASK["bad_date"][0]
    assert a[5].reply == ASK["bad_checkout"][0] and a[6].reply == ASK["guests"][0]


def test_offered_when_there_is_no_vendor():
    a, _, _ = chat("DJ in Pune", "Send an enquiry", "Skip", "wedding, 200 guests", "Asha 9876543210", "no")
    assert ASK["offer"][0] in a[0].reply and a[0].suggestions[0] == "Send an enquiry"
    assert a[1].reply.endswith(ASK["date"][0])
    assert a[4].reply == ASK["email"][0]                # name and number together
    assert "• Place: Pune" in a[5].reply
    found, _, _ = chat("makeup artist in Patna", vendors=[VENDOR])
    assert ASK["offer"][0] not in found[0].reply and found[0].suggestions == ["Send an enquiry"]
    odd, _, _ = chat("xyz qwerty blah blah")
    assert odd[0].suggestions[0] == "Send an enquiry"


def test_change_one_answer_from_the_summary():
    a, sent, _ = chat(*APPLIANCE, "Change something", "Quantity", "3", "Send")
    assert "Quantity" in a[-4].suggestions and a[-3].reply == ASK["qty"][0] and "• Quantity: 3" in a[-2].reply
    assert "Quantity: 3" in sent[0][1]["message"]


@pytest.mark.parametrize("word", ["cancel", "Cancel enquiry", "stop", "रद्द करें"])
def test_cancel_drops_everything(word):
    a, sent, history = chat(*APPLIANCE, word)
    assert a[-1].reply in ASK["stopped"] and not sent and "form" not in history[-1] and "98765" not in json.dumps(history)


def test_questions_and_new_requests_during_an_enquiry():
    a, _, _ = chat("Send an enquiry", "decorator in Pune", "how do refunds work", "Skip", "any?", "Skip")
    assert "5 to 10 business days" in a[2].reply and a[2].reply.endswith(ASK["date"][0]) and a[2].sections
    a, sent, history = chat("Send an enquiry", "decorator in Pune", "Skip", "Skip", "I need a pandit in Patna", vendors=[VENDOR])
    assert a[-1].cards and "form" not in history[-1] and not sent


def test_wrong_answers_are_asked_again():
    a, _, _ = chat(*APPLIANCE[:2], "maybe", "Rent", "many", "1", "Skip", "2", "Pune", "Asha", "12345", "my mobile number is 9876543210", "asha@")
    assert a[2].reply == ASK["bad_mode"][0] and a[4].reply == ASK["bad_number"][0]
    assert a[10].reply == ASK["bad_phone"][0] and a[11].reply == ASK["email"][0] and a[12].reply == ASK["bad_email"][0]


def test_an_otp_or_card_is_refused_and_not_kept():
    a, _, history = chat(*APPLIANCE[:8], "4111 1111 1111 1111")
    assert "OTP" in a[-1].reply and a[-1].reply.endswith(ASK["phone"][0]) and "4111" not in json.dumps(history)


@pytest.mark.parametrize("post,expected", [
    (lambda: httpx.Response(409, json={"detail": "We already have your requests and will call you soon."}), "We already have your requests"),
    (lambda: httpx.Response(500), ASK["not_sent"][0]), (lambda: httpx.Response(400, text="x"), ASK["not_sent"][0]),
])
def test_a_failed_send_never_says_it_was_sent_and_can_be_repeated(post, expected):
    a, sent, history = chat(*APPLIANCE, "Send", "Send", post=post)
    assert expected in a[-1].reply and "Send" in a[-1].suggestions and len(sent) == 2 and history[-1]["form"]


@pytest.mark.parametrize("lang,messages", [
    (1, ["Patna mein pandit chahiye", "Enquiry bhejein", "Abhi tay nahi", "Chhodein", "Asha", "9876543210", "Chhodein", "Bhejein"]),
    (2, ["पटना में पंडित चाहिए", "पूछताछ भेजें", "अभी तय नहीं", "छोड़ें", "आशा", "9876543210", "छोड़ें", "भेजें"]),
])
def test_hindi_and_hinglish(lang, messages):
    a, sent, _ = chat(*messages)
    assert a[4].reply == ASK["phone"][lang] and a[-1].reply == ASK["sent"][lang].format(phone="9876543210")
    assert sent[0][1]["serviceType"] == "PANDIT" and sent[0][1]["city"] == "Patna"


def test_a_pin_code_is_a_place_but_a_pin_is_private():
    assert understand("pandit pin code 400076", TODAY).city == "400076"
    assert understand("my pin is 4821", TODAY, Need()).intent == "private"


def test_wording_is_complete():
    for key, texts in [*ASK.items(), *LABEL.items()]:
        fields = [sorted(re.findall(r"{(\w+)}", t)) for t in texts]
        assert len(texts) == 3 and all(texts) and fields[0] == fields[1] == fields[2], key
