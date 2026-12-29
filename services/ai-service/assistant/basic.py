"""
The free helper: answers by rules, not AI, so it needs no API key and has no cost per message.

It understands what (a service or stay), where, a budget and a date, runs the same live searches as the AI
assistant, and answers set questions. It never guesses: if it doesn't understand, it says so.
Refund rules here must match prompt.py and the booking code.
"""

import difflib
import json
import re
import unicodedata
from dataclasses import dataclass, replace
from datetime import date, datetime, timedelta
from typing import Any, Optional
from urllib.parse import urlencode

import httpx

from .basic_words import (ANY_STAY, AREAS, CITIES, HINGLISH, NOT_PLACE, SERVICES, STAY_NAMES, STAYS, WEAK)
from .engine import IST, Action, Answer, AssistantUnavailable, Section
from .tools import MAX_RESULTS, ToolBox, rupees

EXAMPLES = ["PG in Hyderabad under ₹12,000", "Makeup artist for a wedding", "पूजा के लिए पंडित चाहिए", "How do refunds work?"]
STAY_CITIES = ["Hyderabad", "Bengaluru", "Mumbai", "Delhi"]
SERVICE_CITIES = ["Hyderabad", "Bengaluru", "Patna", "Supaul"]
# Monthly rent for these, a nightly price for the rest.
MONTHLY = {"PG", "COLIVING", "HOSTEL", "APARTMENT"}
MONTHLY_BUDGETS, NIGHTLY_BUDGETS = (8000, 12000, 20000), (1500, 3000, 6000)

# key -> (English, Hinglish, Hindi)
SAY: dict[str, tuple[str, str, str]] = {
    "hello": ("Namaste! Tell me what you need and the city, for example: pandit in Hyderabad.",
              "Namaste! Aapko kya chahiye aur kis city mein? Jaise: Hyderabad mein pandit.",
              "नमस्ते! आपको क्या चाहिए और किस शहर में? जैसे: हैदराबाद में पंडित।"),
    "about": ("I'm an automatic helper, not a person. I can find stays and event services, and answer questions on booking, "
              "payment and refunds.",
              "Main ek automatic helper hoon, insaan nahi. Main stay aur event services dhoondh sakta hoon, aur booking, payment "
              "aur refund ke sawaalon ke jawab de sakta hoon.",
              "मैं एक ऑटोमैटिक हेल्पर हूँ, इंसान नहीं। मैं रहने की जगह और इवेंट सर्विस ढूंढ सकता हूँ, और बुकिंग, पेमेंट और रिफंड के "
              "सवालों के जवाब दे सकता हूँ।"),
    "thanks": ("You're welcome! Tell me if you need anything else.", "Aapka swagat hai! Aur kuch chahiye to bataiye.",
               "आपका स्वागत है! और कुछ चाहिए तो बताइए।"),
    "unclear": ("Sorry, I didn't understand that. I can find stays and event services, and answer questions on booking, "
                "payment and refunds. Try one of these, or email our team.",
                "Maaf kijiye, main samajh nahi paaya. Main stay aur event services dhoondh sakta hoon, aur booking, payment "
                "aur refund ke sawaalon ke jawab de sakta hoon. Neeche se chuniye ya hamari team ko email kijiye.",
                "माफ़ कीजिए, मैं समझ नहीं पाया। मैं रहने की जगह और इवेंट सर्विस ढूंढ सकता हूँ, और बुकिंग, पेमेंट और रिफंड के "
                "सवालों के जवाब दे सकता हूँ। नीचे से चुनिए या हमारी टीम को ईमेल कीजिए।"),
    "ask_place": ("Which city or area? You can also send a PIN code.", "Kis city ya area mein? PIN code bhi bhej sakte hain.",
                  "किस शहर या इलाके में? पिन कोड भी भेज सकते हैं।"),
    "ask_city": ("Which city do you want to stay in?", "Kis city mein rehna hai?", "किस शहर में रहना है?"),
    "ask_kind": ("What do you need in {place}? For example a PG, a pandit or a decorator.",
                 "{place} mein kya chahiye? Jaise PG, pandit ya decorator.",
                 "{place} में क्या चाहिए? जैसे पीजी, पंडित या डेकोरेटर।"),
    "found": ("{what}{where}{limits}: {n} found. Open a card for details and booking.",
              "{what}{where}{limits}: {n} result mile. Details aur booking ke liye card kholiye.",
              "{what}{where}{limits}: {n} नतीजे मिले। जानकारी और बुकिंग के लिए कार्ड खोलिए।"),
    "more": ("Showing the first {n}.", "Pehle {n} dikha raha hoon.", "पहले {n} दिखा रहा हूँ।"),
    "none": ("I found no {what}{where}{limits} yet. Try another city or a different search.",
             "{what}{where}{limits}: abhi kuch nahi mila. Doosri city ya kuch aur try kijiye.",
             "{what}{where}{limits}: अभी कुछ नहीं मिला। दूसरा शहर या कुछ और खोजिए।"),
    "near_miss": ("I found no {what}{where}{limits}, but these may help:", "{what}{where}{limits}: kuch nahi mila, par ye dekhiye:",
                  "{what}{where}{limits}: कुछ नहीं मिला, पर ये देखिए:"),
    "no_budget": ("prices may be above your budget.", "price aapke budget se zyada ho sakta hai.",
                  "कीमत आपके बजट से ज़्यादा हो सकती है।"),
    "no_date": ("they may not be free on your date.", "ho sakta hai ye aapki date par free na hon.",
                "हो सकता है ये आपकी तारीख पर खाली न हों।"),
    "other_types": ("other stays in {place}.", "{place} mein doosri rehne ki jagah.", "{place} में रहने की दूसरी जगहें।"),
    "elsewhere": ("they are based in other places, so check with them if they serve your area before you book.",
                  "ye doosri jagah ke hain, book karne se pehle pooch lijiye ki aapke area mein aate hain ya nahi.",
                  "ये दूसरी जगहों के हैं, बुक करने से पहले पूछ लीजिए कि आपके इलाके में आते हैं या नहीं।"),
    "travels": ("Some of them come from another place on request, so confirm that before you book.",
                "Inmein se kuch doosri jagah se request par aate hain, book karne se pehle pakka kar lijiye.",
                "इनमें से कुछ दूसरी जगह से अनुरोध पर आते हैं, बुक करने से पहले पक्का कर लीजिए।"),
    "bad_place": ("I couldn't find the place \"{place}\". Please send the city name or PIN code.",
                  "Mujhe \"{place}\" jagah nahi mili. City ka naam ya PIN code bhejiye.",
                  "मुझे \"{place}\" जगह नहीं मिली। शहर का नाम या पिन कोड भेजिए।"),
    "stay_dates": ("Choose your dates on the listing page to see if they are free.",
                   "Date khaali hai ya nahi, ye listing page par date chunkar dekhiye.",
                   "तारीख खाली है या नहीं, यह लिस्टिंग पेज पर तारीख चुनकर देखिए।"),
    "service_budget": ("I can't filter services by budget, so please check the price on each page.",
                       "Services ko budget se filter nahi kar sakta, price har page par dekh lijiye.",
                       "मैं सर्विस को बजट से नहीं छाँट सकता, कीमत हर पेज पर देख लीजिए।"),
    "past_date": ("That date has passed. Please send a future date.", "Ye date nikal chuki hai. Aage ki date bhejiye.",
                  "यह तारीख निकल चुकी है। आगे की तारीख भेजिए।"),
    "change_city": ("Change city", "City badlein", "शहर बदलें"),
    "set_budget": ("Set a budget", "Budget chunein", "बजट चुनें"),
    "budget": ("Under {amount}", "{amount} tak", "{amount} तक"),
    "see_all": ("See all {n}", "Sabhi {n} dekhein", "सभी {n} देखें"),
    "title_stay": ("Refund for a stay", "Stay ka refund", "स्टे का रिफंड"),
    "title_service": ("Refund for a service", "Service ka refund", "सर्विस का रिफंड"),
    "refund_stay": ("If you cancel a stay before check-in, the refund depends on the listing's policy:\n"
                    "• Free: 100% more than 48 hours before, otherwise 50%\n"
                    "• Moderate: 100% more than 48 hours before, 50% from 24 to 48 hours, then nothing\n"
                    "• Strict: 50% more than 48 hours before, otherwise nothing\n"
                    "Non-refundable prices get nothing back. A paid security deposit is returned. "
                    "If the host cancels before check-in, you get everything back.",
                    "Check-in se pehle stay cancel karne par refund listing ki policy se hota hai:\n"
                    "• Free: 48 ghante se pehle 100%, uske baad 50%\n"
                    "• Moderate: 48 ghante se pehle 100%, 24 se 48 ghante mein 50%, uske baad kuch nahi\n"
                    "• Strict: 48 ghante se pehle 50%, uske baad kuch nahi\n"
                    "Non-refundable price par refund nahi milta. Security deposit wapas milta hai. "
                    "Host check-in se pehle cancel kare to poora paisa wapas.",
                    "चेक-इन से पहले स्टे कैंसिल करने पर रिफंड लिस्टिंग की पॉलिसी से होता है:\n"
                    "• Free: 48 घंटे से पहले 100%, उसके बाद 50%\n"
                    "• Moderate: 48 घंटे से पहले 100%, 24 से 48 घंटे में 50%, उसके बाद कुछ नहीं\n"
                    "• Strict: 48 घंटे से पहले 50%, उसके बाद कुछ नहीं\n"
                    "नॉन-रिफंडेबल कीमत पर रिफंड नहीं मिलता। सिक्योरिटी डिपॉज़िट वापस मिलता है। "
                    "होस्ट चेक-इन से पहले कैंसिल करे तो पूरा पैसा वापस।"),
    "refund_service": ("If you cancel a service, you get everything back if the vendor hasn't accepted yet, or within 12 hours "
                       "of booking (6 hours for cakes). After that the advance is kept and any balance you paid comes back. "
                       "Once the service time has come or the job has started, there is no automatic refund. "
                       "If the vendor cancels, you get everything back.",
                       "Service cancel karne par poora paisa wapas milta hai agar vendor ne accept nahi kiya, ya booking ke 12 "
                       "ghante ke andar (cake ke liye 6 ghante). Uske baad advance nahi milta, diya hua balance wapas milta hai. "
                       "Service ka time aane ya kaam shuru hone ke baad automatic refund nahi hota. "
                       "Vendor cancel kare to poora paisa wapas.",
                       "सर्विस कैंसिल करने पर पूरा पैसा वापस मिलता है अगर वेंडर ने स्वीकार नहीं किया, या बुकिंग के 12 घंटे के अंदर "
                       "(केक के लिए 6 घंटे)। उसके बाद एडवांस नहीं मिलता, दिया हुआ बैलेंस वापस मिलता है। सर्विस का समय आने या काम "
                       "शुरू होने के बाद ऑटोमैटिक रिफंड नहीं होता। वेंडर कैंसिल करे तो पूरा पैसा वापस।"),
    "refund_how": ("To cancel: Dashboard, Bookings, choose the booking, then Cancel. It shows your exact refund before you "
                   "confirm. Refunds take 5 to 10 business days.",
                   "Cancel karne ke liye: Dashboard, Bookings, booking chuniye, phir Cancel. Confirm karne se pehle sahi refund "
                   "dikhega. Refund mein 5 se 10 working days lagte hain.",
                   "कैंसिल करने के लिए: Dashboard, Bookings, बुकिंग चुनिए, फिर Cancel। पक्का करने से पहले सही रिफंड दिखेगा। "
                   "रिफंड में 5 से 10 कामकाजी दिन लगते हैं।"),
    "payment": ("You can pay by UPI, card, net banking or wallet through Razorpay. Some services take only an advance when you "
                "book; the booking page shows the amount.",
                "UPI, card, net banking ya wallet se Razorpay par pay kar sakte hain. Kuch services mein booking par sirf advance "
                "lagta hai; amount booking page par dikhta hai.",
                "UPI, कार्ड, नेट बैंकिंग या वॉलेट से Razorpay पर पेमेंट कर सकते हैं। कुछ सर्विस में बुकिंग पर सिर्फ एडवांस लगता है; "
                "रकम बुकिंग पेज पर दिखती है।"),
    "how_to_book": ("Tell me what you need and the city, then open a card, choose the date and pay online. Vendors without a "
                    "published price send you a quote first.",
                    "Bataiye kya chahiye aur kis city mein, phir card kholiye, date chuniye aur online pay kijiye. Jin vendors ka "
                    "price nahi dikhta, wo pehle quote bhejte hain.",
                    "बताइए क्या चाहिए और किस शहर में, फिर कार्ड खोलिए, तारीख चुनिए और ऑनलाइन पेमेंट कीजिए। जिन वेंडर की कीमत नहीं "
                    "दिखती, वे पहले कोटेशन भेजते हैं।"),
    "my_booking": ("I can't see your account. Please sign in and open Dashboard, then Bookings.",
                   "Main aapka account nahi dekh sakta. Sign in karke Dashboard, phir Bookings kholiye.",
                   "मैं आपका अकाउंट नहीं देख सकता। साइन इन करके Dashboard, फिर Bookings खोलिए।"),
    "join": ("To list a property, open the Host section. To offer a service, open Become a partner. Our team checks every "
             "listing before it goes live.",
             "Property list karne ke liye Host section kholiye. Service dene ke liye Become a partner kholiye. Live hone se pehle "
             "hamari team har listing check karti hai.",
             "प्रॉपर्टी लिस्ट करने के लिए Host सेक्शन खोलिए। सर्विस देने के लिए Become a partner खोलिए। लाइव होने से पहले हमारी टीम "
             "हर लिस्टिंग जाँचती है।"),
    "phone": ("Phone numbers of hosts and vendors are shown after payment.", "Host aur vendor ka number payment ke baad dikhta hai.",
              "होस्ट और वेंडर का नंबर पेमेंट के बाद दिखता है।"),
    "human": ("I'm sorry about the trouble. Please email our team with your booking number and they will look into it.",
              "Pareshani ke liye maaf kijiye. Booking number ke saath hamari team ko email kijiye, wo dekhenge.",
              "परेशानी के लिए माफ़ कीजिए। बुकिंग नंबर के साथ हमारी टीम को ईमेल कीजिए, वे देखेंगे।"),
    "emergency": ("In an emergency, call 112 now. For help with a booking, email our team.",
                  "Emergency mein abhi 112 par call kijiye. Booking ki madad ke liye hamari team ko email kijiye.",
                  "आपात स्थिति में अभी 112 पर कॉल कीजिए। बुकिंग की मदद के लिए हमारी टीम को ईमेल कीजिए।"),
    "private": ("Please don't share an OTP, card, Aadhaar or PAN number here. Nobody at BhramanKaro needs it in chat.",
                "Yahan OTP, card, Aadhaar ya PAN number mat bhejiye. BhramanKaro chat mein ye kabhi nahi maangta.",
                "यहाँ OTP, कार्ड, आधार या पैन नंबर न भेजें। BhramanKaro चैट में ये कभी नहीं माँगता।"),
}


def _norm(text: str) -> str:
    """Lower case, punctuation gone, one space around every word, so ' pg ' never matches inside another word."""
    text = unicodedata.normalize("NFKC", text).lower()
    return " " + " ".join("".join(c if c.isalnum() or unicodedata.category(c)[0] == "M" else " " for c in text).split()) + " "


def _has(text: str, phrases: str) -> bool:
    return any(_norm(p) in text for p in phrases.split(","))


def _index(groups: dict[str, str]) -> list[tuple[str, str]]:
    return [(_norm(w), kind) for kind, words in groups.items() for w in words.split(",") if w.strip()]


_STRONG = _index({**{k: v[2] for k, v in SERVICES.items()}, **{k: v[2] for k, v in STAYS.items()}})
_WEAK = _index(WEAK)
_KIND_WORDS = {w for phrase, _ in [*_STRONG, *_WEAK] for w in phrase.split()}
_CITY = dict([(_norm(w), c) for c, other in CITIES.items() for w in [c, *other.split(",")] if w.strip()])
_AREA = {_norm(a): (a.strip(), city) for city, areas in AREAS.items() for a in areas.split(",")}

INTENTS: list[tuple[str, str]] = [   # first match wins
    ("emergency", "emergency, ambulance, police, accident, पुलिस, एम्बुलेंस, इमरजेंसी, आपातकाल"),
    ("about", "are you human, are you a human, are you real, are you a bot, are you a robot, are you ai, who are you, "
              "what can you do, insaan ho, insaan hai, aap kaun, tum kaun, kya kar sakte ho, आप कौन, इंसान हो, इंसान हैं"),
    ("human", "complaint, complain, shikayat, fraud, scam, cheated, dhokha, customer care, customer support, helpline, "
              "contact support, talk to someone, real person, human, not received, not refunded, no refund, refund nahi mila, "
              "refund nahi aaya, refund not, where is my refund, money deducted, payment failed, paise kat gaye, paisa kat gaya, "
              "paise nahi mile, paisa wapas nahi, शिकायत, धोखा, कस्टमर केयर, हेल्पलाइन, रिफंड नहीं, पैसे कट गए, पैसा कट गया"),
    ("refund", "refund, refunds, cancel, cancelled, canceled, cancelling, cancellation, paisa wapas, paise wapas, "
               "रिफंड, रिफ़ंड, कैंसिल, रद्द, पैसा वापस, पैसे वापस"),
    ("join", "become a partner, become a host, become partner, list my, register my, join as, vendor registration, "
             "apna pg list, apni property, partner banna, vendor banna, पार्टनर बनना, प्रॉपर्टी लिस्ट"),
    ("my_booking", "my booking, my bookings, booking status, meri booking, my order, मेरी बुकिंग, बुकिंग स्टेटस"),
    ("phone", "phone number, contact number, mobile number, whatsapp number, vendor number, owner number, फोन नंबर, मोबाइल नंबर"),
]
SOFT_INTENTS: list[tuple[str, str]] = [   # only when the message doesn't ask for something to search
    ("payment", "payment, payments, pay, upi, advance, net banking, credit card, debit card, emi, पेमेंट, भुगतान, एडवांस"),
    ("how_to_book", "how to book, how do i book, how can i book, how does it work, how it works, book kaise, booking kaise, "
                    "kaise book, कैसे बुक, बुक कैसे, बुकिंग कैसे"),
    ("thanks", "thanks, thank you, thankyou, dhanyawad, shukriya, धन्यवाद, शुक्रिया"),
    ("hello", "hi, hii, hello, hey, namaste, namaskar, good morning, good evening, नमस्ते, नमस्कार, हैलो"),
]
_ANYWHERE = "anywhere, any city, any place, all india, kahin bhi, kahi bhi, कहीं भी"

_NUM = r"(\d[\d,]*(?:\.\d+)?)\s*(k|haza+r|thousand|lakhs?|lac|हज़ार|हजार|लाख)?(?![^\W\d_])"
_RS = r"(?:₹|\brs\.?|\binr|\brupees)?\s*"
_PRICE = [re.compile(p) for p in (
    r"(?:\bunder|\bbelow|\bless than|\bup ?to|\bmax(?:imum)?|\bwithin|\bbudget(?: is| of)?|\bnot more than)\s*" + _RS + _NUM,
    _RS + _NUM + r"\s*(?:rs\.?|rupees|rupaye|रुपये|रुपए|रुपये)?\s*(?:\btak\b|\bse kam\b|\bke andar\b|\bbudget\b|\bor less\b|तक|से कम|के अंदर)",
    r"(?:₹|\brs\.?|\binr)\s*" + _NUM,
)]
_UNITS = {"k": 1e3, "h": 1e3, "t": 1e3, "ह": 1e3, "l": 1e5, "ल": 1e5}
_MONTHS = {m: i for i, names in enumerate((
    "jan january जनवरी", "feb february फरवरी", "mar march मार्च", "apr april अप्रैल", "may मई", "jun june जून",
    "jul july जुलाई", "aug august अगस्त", "sep sept september सितंबर", "oct october अक्टूबर", "nov november नवंबर",
    "dec december दिसंबर"), 1) for m in names.split()}
_M = "(" + "|".join(sorted(_MONTHS, key=len, reverse=True)) + r")(?![^\W\d_])"
_DAY = r"(?<!\d)(\d{1,2})(?:st|nd|rd|th)?"
_DATES = [   # (pattern, order of the groups)
    (re.compile(r"(?<!\d)(\d{4})-(\d{1,2})-(\d{1,2})(?!\d)"), "ymd"),
    (re.compile(r"(?<!\d)(\d{1,2})[/.-](\d{1,2})(?:[/.-](\d{4}|\d{2}))?(?![\d/])"), "dmy"),
    (re.compile(_DAY + r"\s*(?:of\s+)?" + _M + r"\.?,?(?:\s*(\d{4}))?(?!\d)"), "dmy"),
    (re.compile(r"(?<![^\W\d_])" + _M + r"\.?\s*" + _DAY + r"(?!\d)(?:,?\s+(\d{4}))?(?!\d)"), "mdy"),
]
_DAYS = [("day after tomorrow, parso, परसों", 2), ("tomorrow, kal, कल", 1), ("today, tonight, aaj, आज", 0)]
_WEEKDAYS = ["monday, somvar, सोमवार", "tuesday, mangalvar, मंगलवार", "wednesday, budhvar, बुधवार", "thursday, guruvar, गुरुवार",
             "friday, shukravar, शुक्रवार", "saturday, shanivar, शनिवार", "sunday, ravivar, रविवार"]
_PRIVATE = re.compile(r"\b(?:otp|cvv|pin(?!\s*-?\s*code))\b\D{0,15}\d{3,8}\b|(?<!\d)(?:\d[ -]?){12,19}(?!\d)|\b[a-z]{5}\d{4}[a-z]\b", re.I)


@dataclass(frozen=True)
class Need:
    """What the customer wants so far. Worked out again from their messages each time, so nothing extra is stored."""

    lang: int = 0                       # index into SAY
    kind: Optional[str] = None
    city: Optional[str] = None
    area: Optional[str] = None
    anywhere: bool = False
    max_rupees: Optional[int] = None
    on: Optional[date] = None
    intent: str = "search"

    @property
    def is_stay(self) -> bool:
        return self.kind in STAY_NAMES

    @property
    def place(self) -> str:
        return ", ".join(x for x in (self.area, self.city) if x)


def _kind(t: str) -> Optional[str]:
    for index in (_STRONG, _WEAK):
        hits = [(-len(p), t.index(p), k) for p, k in index if p in t]
        if hits:
            return min(hits)[2]
    return None


def _price(raw: str) -> tuple[Optional[int], str]:
    for pattern in _PRICE:
        for m in pattern.finditer(raw):
            value = float(m[1].replace(",", "")) * _UNITS.get((m[2] or " ")[0], 1)
            if 100 <= value <= 10_000_000:
                return int(value), raw[:m.start()] + " " + raw[m.end():]
    return None, raw


def _date(raw: str, t: str, today: date) -> tuple[Optional[date], str]:
    for pattern, order in _DATES:
        for m in pattern.finditer(raw):
            part = dict(zip(order, m.groups()))
            month = _MONTHS.get(part["m"]) or (int(part["m"]) if part["m"].isdigit() else 0)
            year = int(part["y"]) if part["y"] else today.year
            try:
                found = date(year + 2000 if year < 100 else year, month, int(part["d"]))
                if not part["y"] and found < today:
                    found = found.replace(year=today.year + 1)
            except ValueError:
                continue
            return found, raw[:m.start()] + " " + raw[m.end():]
    for words, days in _DAYS:
        if _has(t, words):
            return today + timedelta(days=days), raw
    for i, words in enumerate(_WEEKDAYS):
        if _has(t, words):
            return today + timedelta(days=(i - today.weekday()) % 7), raw
    return None, raw


def _known_place(t: str) -> tuple[Optional[str], Optional[str]]:
    """(city, area) from the lists. The longest name wins, so 'new delhi' beats 'delhi'."""
    city = max((p for p in _CITY if p in t), key=len, default=None)
    area = max((p for p in _AREA if p in t), key=len, default=None)
    if area:
        name, home = _AREA[area]
        return (_CITY[city] if city else home), name
    return (_CITY[city] if city else None), None


def _name(words: list[str]) -> tuple[Optional[str], Optional[str]]:
    """A place that is not in the lists: fix a small spelling mistake, else use it as written."""
    text = " ".join(words)
    close = difflib.get_close_matches(text, [p.strip() for p in _CITY], n=1, cutoff=0.86) if len(text) > 4 else []
    return (_CITY[f" {close[0]} "] if close else text.title()), None


def _place_word(w: str) -> bool:
    return w not in NOT_PLACE and w not in _KIND_WORDS and w not in _MONTHS and not any(c.isdigit() for c in w)


_BEFORE_ME = {"get", "give", "tell", "send", "bring", "let", "call", "told", "suggest", "recommend", "write"}


def _place(t: str, bare: bool) -> tuple[Optional[str], Optional[str]]:
    known = _known_place(t)
    if known[0]:
        return known
    pin = re.search(r"(?<!\d)[1-9]\d{5}(?!\d)", t)
    if pin:
        return pin[0], None
    words = t.split()
    for i, w in enumerate(words):
        if w in ("in", "near", "at", "around"):
            name: list[str] = []
            for nxt in words[i + 1:i + 4]:
                if not _place_word(nxt):
                    break
                name.append(nxt)
            if name:
                return _name(name)
        # "patna me pandit", but not the English "write me a poem".
        english_me = w == "me" and (words[i - 1] in _BEFORE_ME or words[i + 1:i + 2] in (["a"], ["an"], ["the"], ["some"]))
        if w in ("mein", "me", "में") and i and not english_me and _place_word(words[i - 1]):
            return _name([words[i - 1]])
    if bare and 0 < len(words) <= 3 and all(_place_word(w) and len(w) > 2 for w in words):
        return _name(words)
    return None, None


def _lang(message: str, t: str, before: int) -> int:
    if re.search(r"[\u0900-\u097F]", message):
        return 2
    words = t.split()
    if len(HINGLISH & set(words)) >= (1 if len(words) < 8 else 2):
        return 1
    # A bare answer such as "Patna" or "12000" says nothing about the language: keep the one in use.
    return before if len(words) <= 2 else 0


def understand(message: str, today: date, before: Need = Need()) -> Need:
    raw = unicodedata.normalize("NFKC", message).lower()
    t = _norm(raw)
    now = replace(before, lang=_lang(message, t, before.lang), intent="search")
    if _PRIVATE.search(raw):
        return replace(now, intent="private")
    price, raw = _price(raw)
    on, raw = _date(raw, t, today)
    rest = _norm(raw)
    kind = _kind(t)
    for intent, words in INTENTS:
        if _has(t.replace(" free cancellation ", " "), words):
            return replace(now, intent=intent, kind=kind or before.kind)

    waiting = before.kind is not None and not before.city and not before.anywhere
    if not kind:
        for intent, words in SOFT_INTENTS:
            if _has(t, words):
                return replace(now, intent=intent)
    city, area = _place(rest, bare=waiting and not kind and price is None and on is None)
    anywhere = _has(t, _ANYWHERE)
    if not (kind or city or anywhere or price or on):
        return replace(now, intent="unclear")
    if kind and kind != before.kind:
        now = replace(now, kind=kind, max_rupees=None, on=None)
    if city or anywhere:
        now = replace(now, city=city, area=area, anywhere=anywhere and not city)
    return replace(now, max_rupees=price or now.max_rupees, on=on or now.on)


def _said(history: list[dict[str, Any]]) -> list[str]:
    return [m["content"][-1]["text"] for m in history
            if m["role"] == "user" and m["content"][-1]["type"] == "text" and not m.get("enquiry")]


class BasicAssistant:
    """Same answer() as the AI Assistant, so api.py treats both alike."""

    def __init__(self, http: httpx.AsyncClient) -> None:
        self.http = http

    async def answer(self, history: list[dict[str, Any]], text: str, page: Optional[str] = None) -> Answer:
        today = datetime.now(IST).date()
        need = Need()
        for earlier in _said(history):
            need = understand(earlier, today, need)
        first = not history
        asked_refund_for = _kind(_norm(text))
        need = understand(text, today, need)
        answer = await self._reply(need, today, asked_refund_for)
        if first and need.intent == "hello":
            answer.suggestions = EXAMPLES
        if need.intent != "private":      # a message with an OTP or card number is never saved
            answer.history = [*history, {"role": "user", "content": [{"type": "text", "text": text}]},
                              {"role": "assistant", "content": [{"type": "text", "text": answer.reply}]}]
        return answer

    async def _reply(self, need: Need, today: date, named: Optional[str]) -> Answer:
        def say(key: str, **values: Any) -> str:
            return SAY[key][need.lang].format(**values)

        if need.intent == "refund":
            keys = ["stay", "service"]
            if named:
                keys = ["stay" if named in STAY_NAMES else "service"]
            return Answer(say("refund_how"),
                          sections=[Section(title=say("title_" + k), text=say("refund_" + k)) for k in keys])
        if need.intent != "search":
            return Answer(say(need.intent), human_help=need.intent in ("human", "emergency", "unclear"),
                          suggestions=EXAMPLES if need.intent in ("unclear", "about") else [])
        if not need.kind:
            return Answer(say("ask_kind", place=need.place) if need.city else say("hello"),
                          suggestions=["PG", "Pandit", "Decorator"] if need.city else EXAMPLES)
        if need.is_stay and not need.city:
            return Answer(say("ask_city"), suggestions=STAY_CITIES)
        if not need.city and not need.anywhere:
            return Answer(say("ask_place"), suggestions=[*SERVICE_CITIES, "Anywhere"])
        if need.on and need.on < today:
            return Answer(say("past_date"))
        answer = await (self._stays if need.is_stay else self._services)(need, today, say)
        answer.actions = [*answer.actions, *self._next(need, say)]
        return answer

    @staticmethod
    def _next(need: Need, say: Any) -> list[Action]:
        """Replies to tap after a search. Each must be one understand() reads as the same request, changed."""
        cities = [c for c in (STAY_CITIES if need.is_stay else SERVICE_CITIES) if c != need.city][:3]
        if not need.is_stay and not need.anywhere:
            cities.append("Anywhere")
        out = [Action(kind="city", label=say("change_city"), options=cities)]
        if need.is_stay:       # services can't be filtered by budget
            amounts = MONTHLY_BUDGETS if need.kind in MONTHLY else NIGHTLY_BUDGETS
            out.append(Action(kind="budget", label=say("set_budget"),
                              options=[say("budget", amount=rupees(a * 100)) for a in amounts if a != need.max_rupees]))
        return out

    @staticmethod
    def _all_results(need: Need) -> str:
        """The same search on the full results page."""
        if need.is_stay:
            page, args = "/search", {"city": need.city, "query": need.area, "maxPrice": need.max_rupees,
                                     "type": None if need.kind == ANY_STAY else need.kind}
        else:
            page, args = "/services/search", {"type": need.kind, "where": need.place, "date": need.on}
        return page + "?" + urlencode({k: v for k, v in args.items() if v})

    async def _search(self, need: Need, today: date) -> tuple[dict[str, Any], ToolBox]:
        box = ToolBox(self.http, today)
        if need.is_stay:
            args = {"city": need.city, "text": need.area, "stay_type": None if need.kind == ANY_STAY else need.kind,
                    "max_price_rupees": need.max_rupees}
            out, failed = await box.run("search_stays", args)
        else:
            out, failed = await box.run("search_services", {
                "service_type": need.kind, "where": need.place or None, "available_on": need.on})
        if failed:
            raise AssistantUnavailable(out)
        return json.loads(out), box

    @staticmethod
    def _describe(need: Need) -> dict[str, str]:
        names = STAY_NAMES[need.kind] if need.is_stay else SERVICES[need.kind][:2]
        en = need.lang == 0
        limits = []
        if need.max_rupees and need.is_stay:
            amount = rupees(need.max_rupees * 100)
            limits.append((f"under {amount}", f"{amount} tak", f"{amount} तक")[need.lang])
        if need.on and not need.is_stay:
            day = f"{need.on.day} {need.on:%b %Y}"
            limits.append(f"on {day}" if en else day)
        what = names[1] if need.lang == 2 else names[0]
        return {
            "what": what if en else what[0].upper() + what[1:],
            "where": f" in {need.place}" if en and need.place else f", {need.place}" if need.place else "",
            "limits": "".join((" " if en else ", ") + x for x in limits),
        }

    def _found(self, need: Need, data: dict[str, Any], box: ToolBox, say: Any, *notes: str) -> Answer:
        total = data["total_found"]
        words = self._describe(need)
        words["what"] = words["what"][0].upper() + words["what"][1:]
        lines = [say("found", n=total, **words)]
        if total > MAX_RESULTS:
            lines.append(say("more", n=MAX_RESULTS))
        see_all = [Action(kind="link", label=say("see_all", n=total), href=self._all_results(need))] if total > MAX_RESULTS else []
        return Answer(" ".join([*lines, *notes]), cards=[c for g in box.cards.values() for c in g], actions=see_all)

    def _instead(self, need: Need, box: ToolBox, say: Any, why: str, **values: Any) -> Answer:
        return Answer(say("near_miss", **self._describe(need)) + " " + say(why, **values),
                      cards=[c for g in box.cards.values() for c in g])

    async def _stays(self, need: Need, today: date, say: Any) -> Answer:
        if need.city.isdigit():
            return Answer(say("ask_city"))       # stay search works by city, not PIN code
        data, box = await self._search(need, today)
        if data["shown"]:
            return self._found(need, data, box, say, *([say("stay_dates")] if need.on else []))
        # Nothing: drop one limit at a time and say which.
        if need.max_rupees:
            _, box = await self._search(replace(need, max_rupees=None), today)
            if box.cards.get("stay"):
                return self._instead(need, box, say, "no_budget")
        if need.kind != ANY_STAY or need.area:
            _, box = await self._search(replace(need, kind=ANY_STAY, area=None, max_rupees=None), today)
            if box.cards.get("stay"):
                return self._instead(need, box, say, "other_types", place=need.city)
        return Answer(say("none", **self._describe(need)))

    async def _services(self, need: Need, today: date, say: Any) -> Answer:
        notes = [say("service_budget")] if need.max_rupees else []
        data, box = await self._search(need, today)
        if any(v["travels_on_request"] for v in data["shown"]):
            notes.append(say("travels"))
        if data["shown"]:
            return self._found(need, data, box, say, *notes)
        if not data["place_found"]:
            return Answer(say("bad_place", place=need.place))
        if need.on:
            _, box = await self._search(replace(need, on=None), today)
            if box.cards.get("service"):
                return self._instead(need, box, say, "no_date")
        if need.city:
            _, box = await self._search(replace(need, city=None, area=None), today)
            if box.cards.get("service"):
                return self._instead(need, box, say, "elsewhere")
        return Answer(say("none", **self._describe(need)))
