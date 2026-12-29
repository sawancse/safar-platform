"""
Enquiries in the free helper: one short question at a time, a summary, then the same public form the website uses
(POST /api/v1/services/enquiries), so requests land in admin -> Customer Requests.

The answers live in the chat's saved history under "form", only until the enquiry is sent or cancelled.
What the customer types during an enquiry (name, phone) is not kept as chat text.
"""

import logging
import re
import unicodedata
from datetime import date, datetime, timedelta
from typing import Any, Optional

import httpx

from .basic import MONTHLY, BasicAssistant, Need, _date, _has, _kind, _norm, _PRIVATE, _said, understand
from .basic_words import SERVICES, STAY_NAMES
from .engine import IST, Answer
from .tools import rupees

log = logging.getLogger(__name__)

# key -> (English, Hinglish, Hindi)
ASK: dict[str, tuple[str, str, str]] = {
    "start": ("I'll take your enquiry and our team will call you. It's free.",
              "Main aapki enquiry le leta hoon, hamari team aapko call karegi. Iska koi paisa nahi lagta.",
              "मैं आपकी पूछताछ ले लेता हूँ, हमारी टीम आपको कॉल करेगी। इसका कोई पैसा नहीं लगता।"),
    "offer": ("You can also send an enquiry, and our team will look for you and call you back.",
              "Aap enquiry bhi bhej sakte hain, hamari team dhoondhkar aapko call karegi.",
              "आप पूछताछ भी भेज सकते हैं, हमारी टीम ढूँढकर आपको कॉल करेगी।"),
    "need": ("What do you need?", "Aapko kya chahiye?", "आपको क्या चाहिए?"),
    "item": ("Which appliance or machine do you need?", "Kaunsi machine ya appliance chahiye?", "कौन सी मशीन या उपकरण चाहिए?"),
    "mode": ("Do you want to rent it or buy it?", "Kiraye par chahiye ya kharidna hai?", "किराए पर चाहिए या खरीदना है?"),
    "qty": ("How many do you need?", "Kitne chahiye?", "कितने चाहिए?"),
    "days": ("For how many days?", "Kitne din ke liye?", "कितने दिन के लिए?"),
    "date": ("On which date do you need it? For example 15 Jan.", "Kis date ko chahiye? Jaise 15 Jan.",
             "किस तारीख को चाहिए? जैसे 15 जनवरी।"),
    "checkin": ("What is your check-in date? For example 15 Jan.", "Check-in kis date ko hai? Jaise 15 Jan.",
                "चेक-इन किस तारीख को है? जैसे 15 जनवरी।"),
    "movein": ("When do you want to move in? For example 15 Jan.", "Kab se rehna hai? Jaise 15 Jan.",
               "कब से रहना है? जैसे 15 जनवरी।"),
    "checkout": ("What is your check-out date? You can also say 2 nights.", "Check-out kis date ko hai? Aap 2 raat bhi likh sakte hain.",
                 "चेक-आउट किस तारीख को है? आप 2 रात भी लिख सकते हैं।"),
    "guests": ("How many people?", "Kitne log hain?", "कितने लोग हैं?"),
    "details": ("Anything we should know? For example the occasion, time or number of guests.",
                "Aur kuch batana hai? Jaise kaunsa function, time ya kitne mehmaan.",
                "और कुछ बताना है? जैसे कौन सा कार्यक्रम, समय या कितने मेहमान।"),
    "place": ("Which city or area? You can add the PIN code.", "Kis city ya area mein? PIN code bhi likh sakte hain.",
              "किस शहर या इलाके में? पिन कोड भी लिख सकते हैं।"),
    "name": ("What is your name?", "Aapka naam kya hai?", "आपका नाम क्या है?"),
    "phone": ("Your 10-digit mobile number? We use it only to contact you about this request.",
              "Aapka 10 digit ka mobile number? Isse sirf isi kaam ke liye contact karenge.",
              "आपका 10 अंकों का मोबाइल नंबर? इससे सिर्फ इसी काम के लिए संपर्क करेंगे।"),
    "email": ("Your email? You can skip this.", "Aapka email? Ise chhod bhi sakte hain.", "आपका ईमेल? इसे छोड़ भी सकते हैं।"),
    "bad_date": ("Please send a date from today onwards, for example 15 Jan.", "Aaj ya aage ki date bhejiye, jaise 15 Jan.",
                 "आज या आगे की तारीख भेजिए, जैसे 15 जनवरी।"),
    "bad_checkout": ("Check-out must be after check-in. Please send the date again.",
                     "Check-out, check-in ke baad hona chahiye. Date phir se bhejiye.",
                     "चेक-आउट, चेक-इन के बाद होना चाहिए। तारीख फिर से भेजिए।"),
    "bad_number": ("Please send a number, for example 2.", "Ek number bhejiye, jaise 2.", "एक संख्या भेजिए, जैसे 2।"),
    "bad_mode": ("Please choose rent or buy.", "Rent ya buy chuniye.", "किराया या खरीदना चुनिए।"),
    "bad_phone": ("That doesn't look right. Please send a 10-digit Indian mobile number.",
                  "Ye number sahi nahi lag raha. 10 digit ka Indian mobile number bhejiye.",
                  "यह नंबर सही नहीं लग रहा। 10 अंकों का भारतीय मोबाइल नंबर भेजिए।"),
    "bad_email": ("That email doesn't look right. Send it again, or skip it.", "Ye email sahi nahi lag raha. Phir se bhejiye ya chhod dijiye.",
                  "यह ईमेल सही नहीं लग रहा। फिर से भेजिए या छोड़ दीजिए।"),
    "bad_text": ("Please type a short answer.", "Chhota sa jawab likhiye.", "छोटा सा जवाब लिखिए।"),
    "check": ("Please check your enquiry:\n{summary}\n\nShall I send it to our team?",
              "Apni enquiry dekh lijiye:\n{summary}\n\nKya main ise team ko bhej doon?",
              "अपनी पूछताछ देख लीजिए:\n{summary}\n\nक्या मैं इसे टीम को भेज दूँ?"),
    "what_change": ("What do you want to change?", "Kya badalna hai?", "क्या बदलना है?"),
    "sent": ("Thank you, your enquiry is sent. Our team will call or WhatsApp you on {phone}. You don't pay anything for this.",
             "Dhanyawad, aapki enquiry mil gayi. Hamari team {phone} par call ya WhatsApp karegi. Iska koi paisa nahi lagta.",
             "धन्यवाद, आपकी पूछताछ मिल गई। हमारी टीम {phone} पर कॉल या WhatsApp करेगी। इसका कोई पैसा नहीं लगता।"),
    "not_sent": ("Sorry, I couldn't send it just now. Please tap Send again in a minute.",
                 "Maaf kijiye, abhi bhej nahi paaya. Ek minute baad phir Bhejein dabaiye.",
                 "माफ़ कीजिए, अभी भेज नहीं पाया। एक मिनट बाद फिर भेजें दबाइए।"),
    "refused": ("I couldn't send it: {why}", "Bhej nahi paaya: {why}", "भेज नहीं पाया: {why}"),
    "stopped": ("OK, I've cancelled the enquiry. Nothing was sent.", "Theek hai, enquiry cancel kar di. Kuch nahi bheja gaya.",
                "ठीक है, पूछताछ रद्द कर दी। कुछ नहीं भेजा गया।"),
    # Buttons. What they say is what comes back as the customer's message.
    "b_start": ("Send an enquiry", "Enquiry bhejein", "पूछताछ भेजें"),
    "b_send": ("Send", "Bhejein", "भेजें"),
    "b_change": ("Change something", "Kuch badlein", "कुछ बदलें"),
    "b_cancel": ("Cancel enquiry", "Enquiry cancel karein", "पूछताछ रद्द करें"),
    "b_skip": ("Skip", "Chhodein", "छोड़ें"),
    "b_later": ("Not decided yet", "Abhi tay nahi", "अभी तय नहीं"),
    "b_rent": ("Rent", "Kiraye par", "किराए पर"),
    "b_buy": ("Buy", "Kharidna hai", "खरीदना है"),
}
LABEL: dict[str, tuple[str, str, str]] = {
    "kind": ("Need", "Zaroorat", "ज़रूरत"), "need": ("Request", "Zaroorat", "ज़रूरत"), "item": ("Item", "Saamaan", "सामान"),
    "mode": ("Rent or buy", "Rent ya buy", "किराया या खरीद"), "qty": ("Quantity", "Kitne", "संख्या"),
    "days": ("Days", "Din", "दिन"), "date": ("Date", "Date", "तारीख"), "checkin": ("Check-in", "Check-in", "चेक-इन"),
    "movein": ("Move-in", "Kab se", "कब से"), "checkout": ("Check-out", "Check-out", "चेक-आउट"),
    "guests": ("People", "Log", "लोग"), "details": ("Details", "Jaankari", "जानकारी"), "place": ("Place", "Jagah", "जगह"),
    "name": ("Name", "Naam", "नाम"), "phone": ("Mobile", "Mobile", "मोबाइल"), "email": ("Email", "Email", "ईमेल"),
}
_START = ("enquiry, inquiry, enquiries, enquire, inquire, call me back, call back, callback, get a quote, need a quote, "
          "want a quote, quotation, enquiry bhejein, पूछताछ, इन्क्वायरी, कॉल बैक")
_CANCEL = {_norm(w) for w in ("cancel", "stop", "exit", "cancel it", "cancel enquiry", "cancel karo", "band karo", "rehne do",
                              "रद्द करें", "रद्द", "बंद करो", "कैंसिल", "रहने दो", *ASK["b_cancel"])}
_SEND = {_norm(w) for w in ("yes", "ok", "okay", "send it", "yes send", "haan", "han", "ha", "bhej do", "bhejo", "हाँ", "हां", "भेज दो",
                            "भेजो", *ASK["b_send"])}
_CHANGE = {_norm(w) for w in ("change", "edit", "no", "nahi", "badlo", "नहीं", "बदलो", *ASK["b_change"])}
_SKIP = {_norm(w) for w in ("no", "none", "nothing", "nahi", "not sure", "don't know", "dont know", "pata nahi", "no email", "na",
                            "नहीं", "पता नहीं", "कुछ नहीं", *ASK["b_skip"], *ASK["b_later"])}
_RENT, _BUY = "rent, rental, hire, kiraya, kiraye, bhada, bhade, किराया, किराए, किराये, भाड़ा", "buy, purchase, kharidna, kharid, खरीदना, खरीद"
_REQUEST = "i need, i want, need a, need an, looking for, find me, show me, chahiye, chaiye, चाहिए"
_WORD_NUMBERS = {w: n for n, words in enumerate(("one ek एक", "two do दो", "three teen तीन", "four char चार", "five paanch पांच पाँच"), 1)
                 for w in words.split()}
_EMAIL = re.compile(r"[a-z0-9._%+-]+@[a-z0-9-]+(?:\.[a-z0-9-]+)*\.[a-z]{2,}", re.I)
_PHONE = re.compile(r"(?<!\d)(?:\+?\s*91[\s-]*|0)?([6-9](?:[\s-]?\d){9})(?!\d)")
_OPTIONAL = {"date", "checkin", "movein", "checkout", "days", "guests", "details", "email"}
_DATES = {"date", "checkin", "movein", "checkout"}
_FREE = {"need", "item", "details"}            # any words are a fair answer
_SIDE = {"refund", "human", "emergency", "my_booking", "join", "phone", "payment", "how_to_book", "about"}


def _fields(kind: Optional[str]) -> list[str]:
    if kind is None:
        return ["need"]
    if kind == "APPLIANCE_RENTAL":
        ask = ["item", "mode", "qty", "date", "days"]
    elif kind in MONTHLY:
        ask = ["movein", "guests"]
    elif kind in STAY_NAMES:
        ask = ["checkin", "checkout", "guests"]
    else:
        ask = ["date", "details"]
    return [*ask, "place", "name", "phone", "email"]


def _wanted(form: dict[str, Any]) -> list[str]:
    a = form["answers"]
    skip = {"days"} if a.get("mode") == "Buy" else set()
    if "checkin" in a and not a["checkin"]:
        skip.add("checkout")                   # no dates yet, so don't ask for the second one
    return [f for f in _fields(form["kind"]) if f not in skip]


def _next(form: dict[str, Any]) -> Optional[str]:
    return next((f for f in _wanted(form) if f not in form["answers"]), None)


def _tidy(text: str, limit: int) -> str:
    return " ".join(re.sub(r"[<>\x00-\x1f]", " ", unicodedata.normalize("NFKC", text)).split())[:limit].strip()


def _number(text: str, most: int) -> Optional[int]:
    m = re.search(r"(?<!\d)\d{1,4}(?!\d)", unicodedata.normalize("NFKC", text))
    n = int(m[0]) if m else next((_WORD_NUMBERS[w] for w in _norm(text).split() if w in _WORD_NUMBERS), 0)
    return n if 1 <= n <= most else None


def _day(iso: str) -> str:
    d = date.fromisoformat(iso)
    return f"{d.day} {d:%b %Y}"


def _read(field: str, text: str, form: dict[str, Any], today: date) -> Optional[str]:
    """Puts the answer in the form. Returns the key of what to say when the answer can't be used."""
    a, t = form["answers"], _norm(text)
    if field in _OPTIONAL and t in _SKIP:
        a[field] = None
        return None
    if field in _DATES:
        found, _ = _date(unicodedata.normalize("NFKC", text).lower(), t, today)
        nights = re.search(r"(\d{1,2})\s*(?:nights?|days?|raat|din|रात|दिन)", text.lower())
        if field == "checkout" and a.get("checkin"):
            start = date.fromisoformat(a["checkin"])
            if not found and nights:
                found = start + timedelta(days=int(nights[1]))
            if found and found <= start:
                return "bad_checkout"
        if not found or not today <= found <= today + timedelta(days=700):
            return "bad_date"
        a[field] = found.isoformat()
        if field == "checkin" and a.get("checkout") and a["checkout"] <= a[field]:
            del a["checkout"]                  # check-in was changed to a later day: ask again
    elif field == "mode":
        rent, buy = _has(t, _RENT), _has(t, _BUY)
        if rent == buy:
            return "bad_mode"
        a[field] = "Rent" if rent else "Buy"
    elif field in ("qty", "days", "guests"):
        n = _number(text, 365 if field == "days" else 5000)
        if not n:
            return "bad_number"
        a[field] = str(n)
    elif field == "phone":
        m = _PHONE.search(text)
        if not m:
            return "bad_phone"
        a[field] = re.sub(r"\D", "", m[1])
    elif field == "email":
        m = _EMAIL.search(text)
        if not m or len(m[0]) > 160:
            return "bad_email"
        a[field] = m[0].lower()
    elif field == "name":
        # "Rahul 98765 43210" answers two questions at once.
        phone, email = _PHONE.search(text), _EMAIL.search(text)
        rest = _EMAIL.sub(" ", _PHONE.sub(" ", text))
        rest = re.sub(r"(?i)^\s*(?:my name is|i am|i'm|this is|mera naam)\s+|\s+(?:hai|hoon)\s*$", "", rest)
        name = _tidy(rest, 120).strip(" ,.;:-")
        if len(name) < 2 or not any(c.isalpha() for c in name):
            return "bad_text"
        a["name"] = name
        if phone:
            a["phone"] = re.sub(r"\D", "", phone[1])
        if email and len(email[0]) <= 160:
            a["email"] = email[0].lower()
    elif field == "place":
        place = _tidy(re.sub(r"(?i)^\s*(?:in|at|near)\s+", "", text), 80)
        if len(place) < 2 or not (any(c.isalpha() for c in place) or re.fullmatch(r"[1-9]\d{5}", place)):
            return "bad_text"
        a["place"] = place
    else:                                      # need, item, details
        words = _tidy(text, 200)
        if len(words) < 2:
            return "bad_text"
        a[field] = words
        if field == "need":
            form["kind"] = _kind(t) or "OTHER"
            if form["kind"] == "APPLIANCE_RENTAL":
                a["item"] = words
            place = understand(text, today).place
            if place:
                a.setdefault("place", place)
    return None


def _kind_name(kind: str, lang: int) -> str:
    names = STAY_NAMES.get(kind) or SERVICES.get(kind)
    return "" if not names else names[1] if lang == 2 else names[0]


def _lines(form: dict[str, Any], lang: int) -> list[tuple[str, str]]:
    a, out = form["answers"], []
    kind = _kind_name(form["kind"], lang)
    if kind:
        out.append((LABEL["kind"][lang], kind))
    order = ["need", *_wanted(form)]
    if a.get("need") and a.get("need") == a.get("item"):
        order.remove("need")
    for f in order:
        v = a.get(f)
        if v:
            if f == "mode":
                v = ASK["b_rent" if v == "Rent" else "b_buy"][lang]
            out.append((LABEL[f][lang], _day(v) if f in _DATES else v))
    if form.get("budget"):
        out.append((("Budget", "Budget", "बजट")[lang], rupees(form["budget"] * 100) or ""))
    return out


def _payload(form: dict[str, Any], page: Optional[str]) -> dict[str, Any]:
    a = form["answers"]
    own = {LABEL[f][0] for f in ("place", "name", "phone", "email", "date")}    # these have their own columns
    message = ". ".join(f"{k}: {v}" for k, v in _lines(form, 0) if k not in own)
    body = {
        "name": a["name"], "phone": a["phone"], "email": a.get("email"), "city": a["place"],
        "serviceType": "STAY" if form["kind"] in STAY_NAMES else form["kind"],
        "eventDate": a.get("date") or a.get("checkin") or a.get("movein"),
        "message": message[:500], "page": page or "/", "utmSource": "chat",
    }
    return {k: v for k, v in body.items() if v}


class EnquiryAssistant(BasicAssistant):
    """The free helper, plus enquiries."""

    async def answer(self, history: list[dict[str, Any]], text: str, page: Optional[str] = None) -> Answer:
        today = datetime.now(IST).date()
        form = history[-1].get("form") if history else None
        before = Need()
        for earlier in _said(history):
            before = understand(earlier, today, before)
        if form:
            answer = await self._step(form, history, text, page, today)
            if answer:
                return answer
            history = _closed(history)         # they asked for something else: leave the enquiry
        need = understand(text, today, before)
        if _has(_norm(text), _START) and need.intent not in ("private", "emergency", "human", "refund"):
            return self._begin(need, history, today)

        answer = await super().answer(history, text, page)
        searched = need.intent == "search" and need.kind and (need.city or need.anywhere) and not (need.on and need.on < today)
        if searched or need.intent == "unclear":
            answer.suggestions = [ASK["b_start"][need.lang], *answer.suggestions]
        if searched and not answer.cards and ASK["offer"][need.lang] not in answer.reply:
            answer.reply += " " + ASK["offer"][need.lang]
        return answer

    def _instead(self, need: Need, box: Any, say: Any, why: str, **values: Any) -> Answer:
        answer = super()._instead(need, box, say, why, **values)
        answer.reply += " " + ASK["offer"][need.lang]
        return answer

    def _begin(self, need: Need, history: list[dict[str, Any]], today: date) -> Answer:
        form: dict[str, Any] = {"kind": need.kind, "lang": need.lang, "budget": need.max_rupees, "answers": {}}
        if need.place:
            form["answers"]["place"] = need.place
        if need.on and need.on >= today and need.kind:
            first_date = next((f for f in _fields(need.kind) if f in _DATES), None)
            if first_date:
                form["answers"][first_date] = need.on.isoformat()
        return self._ask(form, history, ASK["start"][need.lang])

    async def _step(self, form: dict[str, Any], history: list[dict[str, Any]], text: str, page: Optional[str],
                    today: date) -> Optional[Answer]:
        """The customer's next message during an enquiry. None: it was about something else."""
        form = {**form, "answers": dict(form["answers"])}
        if re.search(r"[\u0900-\u097F]", text):
            form["lang"] = 2
        lang, t = form["lang"], _norm(text)
        if t in _CANCEL:
            return self._end(history, ASK["stopped"][lang])
        field = _next(form)
        # A phone number written with +91 has 12 digits, like an Aadhaar number.
        if _PRIVATE.search(_PHONE.sub(" ", text) if field in ("phone", "name") else text):
            private = await super().answer([], text, page)
            return self._ask(form, history, private.reply)

        # Any words can be a name, a place or a detail, so there only a "?" marks a question. Elsewhere, try it as an answer first.
        open_answer = field in _FREE | {"name", "place"}
        answered = {**form, "answers": dict(form["answers"])}
        problem = _read(field, text, answered, today) if field else None
        asks = "?" in text if open_answer or not field else bool(problem)
        intent = understand(text, today, Need(lang=lang)).intent
        if intent in _SIDE and (asks or intent == "emergency"):
            side = await super().answer([], text, page)
            again = self._ask(form, history, side.reply)
            again.sections, again.human_help = side.sections, side.human_help
            return again
        if field not in _FREE and _has(t, _REQUEST) and _kind(t):
            return None                        # "I need a pandit" is a new request, not a name

        if field is None:                      # the summary is on screen
            if form.pop("changing", False):
                for f in _wanted(form):
                    if t in {_norm(x) for x in LABEL[f]}:
                        del form["answers"][f]
                        return self._ask(form, history)
                return self._ask(form, history)
            if t in _SEND:
                return await self._send(form, history, page)
            if t in _CHANGE:
                form["changing"] = True
                return self._keep(form, history, Answer(
                    ASK["what_change"][lang], suggestions=[LABEL[f][lang] for f in _wanted(form)]))
            return self._ask(form, history)
        return self._ask(form, history, ASK[problem][lang], problem=True) if problem else self._ask(answered, history)

    def _ask(self, form: dict[str, Any], history: list[dict[str, Any]], lead: str = "", problem: bool = False) -> Answer:
        lang, field = form["lang"], _next(form)
        b = lambda *keys: [ASK["b_" + k][lang] for k in keys]                      # noqa: E731
        if field is None:
            summary = "\n".join(f"• {k}: {v}" for k, v in _lines(form, lang))
            text, buttons = ASK["check"][lang].format(summary=summary), b("send", "change", "cancel")
        else:
            text = "" if problem else ASK[field][lang]
            buttons = {"mode": b("rent", "buy"), "qty": ["1", "2", "3"], "days": ["1", "2", "3"], "guests": ["1", "2", "3", "4"],
                       "details": b("skip"), "email": b("skip")}.get(field, [])
            if field in _DATES:
                buttons = b("later")
            buttons = [*buttons, *b("cancel")]
        return self._keep(form, history, Answer("\n\n".join(x for x in (lead, text) if x), suggestions=buttons))

    async def _send(self, form: dict[str, Any], history: list[dict[str, Any]], page: Optional[str]) -> Answer:
        lang = form["lang"]
        try:
            r = await self.http.post("/api/v1/services/enquiries", json=_payload(form, page))
        except httpx.HTTPError as e:
            log.error("assistant: enquiry not sent: %s", type(e).__name__)
            r = None
        if r is not None and r.is_success:
            return self._end(history, ASK["sent"][lang].format(phone=form["answers"]["phone"]))
        text = ASK["not_sent"][lang]
        if r is not None:
            log.error("assistant: enquiry refused with status %s", r.status_code)
            if 400 <= r.status_code < 500:
                try:
                    why = r.json().get("detail")
                except (ValueError, AttributeError):
                    why = None
                if isinstance(why, str) and why:
                    text = ASK["refused"][lang].format(why=why[:200])
        return self._keep(form, history, Answer(text, suggestions=[ASK["b_" + k][lang] for k in ("send", "change", "cancel")]))

    @staticmethod
    def _keep(form: dict[str, Any], history: list[dict[str, Any]], answer: Answer) -> Answer:
        answer.history = [*_closed(history), _turn("user"), {**_turn("assistant"), "form": form}]
        return answer

    @staticmethod
    def _end(history: list[dict[str, Any]], text: str) -> Answer:
        return Answer(text, history=[*_closed(history), _turn("user"), _turn("assistant")])


def _turn(role: str) -> dict[str, Any]:
    """A place holder, so the turn still counts but no name or number is kept as chat text."""
    return {"role": role, "content": [{"type": "text", "text": "(enquiry)"}], "enquiry": True}


def _closed(history: list[dict[str, Any]]) -> list[dict[str, Any]]:
    return [{k: v for k, v in m.items() if k != "form"} for m in history]
