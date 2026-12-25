"""Read-only tools over BhramanKaro's public APIs. Nothing here can book, pay or change data."""

import json
import logging
from dataclasses import dataclass, field
from datetime import date, timedelta
from typing import Any, Literal, Optional, get_args
from urllib.parse import quote
from uuid import UUID

import httpx
from pydantic import BaseModel, ConfigDict, Field, ValidationError

log = logging.getLogger(__name__)

MAX_RESULTS = 6
# Stays are stored under the new city names, and the stay search doesn't know the old ones.
OLD_NAMES = {"bangalore": "Bengaluru", "gurgaon": "Gurugram", "mysore": "Mysuru", "bombay": "Mumbai",
             "madras": "Chennai", "calcutta": "Kolkata", "mangalore": "Mangaluru", "alleppey": "Alappuzha"}

ServiceType = Literal[
    "CAKE_DESIGNER", "SINGER", "PANDIT", "DECORATOR", "STAFF_HIRE", "COOK", "APPLIANCE_RENTAL",
    "DRIVER_HIRE", "VENUE", "TENT_HOUSE", "PHOTOGRAPHER", "DJ", "MEHENDI", "MAKEUP_ARTIST",
    "INTERIOR_DESIGNER", "CARPENTER",
]
StayType = Literal[
    "HOME", "ROOM", "UNIQUE", "COMMERCIAL", "VILLA", "RESORT", "HOMESTAY", "HOSTEL", "GUESTHOUSE",
    "FARMSTAY", "BNB", "LODGE", "CHALET", "APARTMENT", "VACATION_HOME", "PG", "COLIVING", "HOTEL",
    "BUDGET_HOTEL", "HOSTEL_DORM",
]


class _Input(BaseModel):
    model_config = ConfigDict(extra="forbid")


class SearchServices(_Input):
    service_type: Optional[ServiceType] = None
    text: Optional[str] = Field(None, max_length=100)
    where: Optional[str] = Field(None, max_length=100)
    available_on: Optional[date] = None
    min_rating: Optional[float] = Field(None, ge=1, le=5)
    sort: Literal["recommended", "rating", "price", "distance"] = "recommended"


class SearchStays(_Input):
    city: str = Field(min_length=2, max_length=60)
    text: Optional[str] = Field(None, max_length=100)
    stay_type: Optional[StayType] = None
    max_price_rupees: Optional[int] = Field(None, ge=1, le=10_000_000)


class CheckDates(_Input):
    kind: Literal["stay", "service", "venue"]
    id: UUID
    from_date: date
    to_date: date


class OfferHumanHelp(_Input):
    pass


def _schema(properties: dict[str, Any], required: list[str]) -> dict[str, Any]:
    return {"type": "object", "properties": properties, "required": required, "additionalProperties": False}


_DATE = {"type": "string", "format": "date"}

TOOLS: list[dict[str, Any]] = [
    {
        "name": "search_services",
        "description": "Find event and home service vendors: cooks, cakes, decorators, pandits, singers, makeup, "
                       "mehendi, tent houses, venues, drivers, carpenters and so on. Use it whenever the customer "
                       "wants a vendor. Results are also shown to the customer as cards.",
        "strict": True,
        "input_schema": _schema({
            "service_type": {"type": "string", "enum": list(get_args(ServiceType))},
            "text": {"type": "string", "description": "Extra words, such as a vendor name, 'banquet hall' or 'bridal'."},
            "where": {"type": "string", "description": "City, area or 6-digit pincode in India."},
            "available_on": {**_DATE, "description": "Event date as YYYY-MM-DD, if the customer gave one."},
            "min_rating": {"type": "number", "description": "1 to 5, only if the customer asks for a rating."},
            "sort": {"type": "string", "enum": ["recommended", "rating", "price", "distance"]},
        }, []),
    },
    {
        "name": "search_stays",
        "description": "Find places to stay: homes, PGs, hotels, villas, hostels. Needs a city. Results are also "
                       "shown to the customer as cards. It does not check dates; use check_dates for that.",
        "strict": True,
        "input_schema": _schema({
            "city": {"type": "string"},
            "text": {"type": "string", "description": "Area or extra words, such as 'Gachibowli' or 'near airport'."},
            "stay_type": {"type": "string", "enum": list(get_args(StayType))},
            "max_price_rupees": {"type": "integer",
                                 "description": "Highest price in rupees, in the listing's own unit (night, month or hour)."},
        }, ["city"]),
    },
    {
        "name": "check_dates",
        "description": "Check the calendar of one result from a search in this chat. Use kind 'venue' for "
                       "service_type VENUE, 'service' for other vendors and 'stay' for stays. "
                       "Covers up to 62 days.",
        "strict": True,
        "input_schema": _schema({
            "kind": {"type": "string", "enum": ["stay", "service", "venue"]},
            "id": {"type": "string", "description": "The id from the search result."},
            "from_date": _DATE,
            "to_date": {**_DATE, "description": "Last date to check. For a stay, the last night."},
        }, ["kind", "id", "from_date", "to_date"]),
    },
    {
        "name": "offer_human_help",
        "description": "Show the customer a button to contact BhramanKaro's support team. Use it for complaints, "
                       "payment or refund problems, safety concerns, or when they ask for a person.",
        "strict": True,
        "input_schema": _schema({}, []),
    },
]


class Card(BaseModel):
    """What the customer sees. Built from live data here, never from text the model wrote."""

    kind: Literal["stay", "service"]
    id: str
    title: str
    subtitle: str = ""
    imageUrl: Optional[str] = None
    price: Optional[str] = None
    rating: Optional[float] = None
    ratingCount: int = 0
    offer: Optional[str] = None      # a driver's running offer, e.g. "10% off trips until 31 Jan"
    href: str


def rupees(paise: Any) -> Optional[str]:
    """20000000 -> '₹2,00,000' (Indian grouping)."""
    if not isinstance(paise, (int, float)) or paise <= 0:
        return None
    digits = str(int(round(paise / 100)))
    head, tail = digits[:-3], digits[-3:]
    groups: list[str] = []
    while head:
        groups.insert(0, head[-2:])
        head = head[:-2]
    return "₹" + ",".join([*groups, tail])


def _short(value: Any, limit: int = 160) -> str:
    text = " ".join(str(value or "").split())
    return text if len(text) <= limit else text[: limit - 1] + "…"


def _image(url: Any) -> Optional[str]:
    return url if isinstance(url, str) and url.startswith("https://") else None


def _subtitle(code: Any, city: Any) -> str:
    kind = str(code or "")
    label = {"PG": "PG", "DJ": "DJ", "BNB": "B&B"}.get(kind, kind.replace("_", " ").capitalize())
    return " · ".join(x for x in (label, _short(city, 40)) if x)


def driver_price(rates: Any) -> Optional[str]:
    """Lowest published rate. The vendor search has none for drivers. Same rule as fromPrice in safar-web lib/driver-rates.ts."""
    if not isinstance(rates, dict):
        return None
    cars = rates.get("cars") or []
    for pricing, key, unit in (("PER_KM", "perKmPaise", "km"), ("DAILY", "dailyRentPaise", "day")):
        low = min((c[key] for c in cars if c.get("pricing") == pricing and c.get(key)), default=None)
        if low:
            return f"From {rupees(low)} / {unit}"
    alone = rates.get("driverOnly") or {}
    base = rupees(alone.get("hourlyBasePaise"))
    return f"Driver only, {base} for {alone.get('baseHours')} hrs" if base else None


def driver_offer(rates: Any, today: date) -> Optional[str]:
    try:
        o = rates["offer"]
        first, last = date.fromisoformat(o["from"]), date.fromisoformat(o["to"])
        if last < today:
            return None
        start = f"from {first.day} {first:%b} " if first > today else ""
        return f"{int(o['percentOff'])}% off trips {start}until {last.day} {last:%b}"
    except (KeyError, TypeError, ValueError):
        return None


@dataclass
class ToolBox:
    """Runs tools for one customer message and collects what to show."""

    http: httpx.AsyncClient
    today: date
    cards: dict[str, list[Card]] = field(default_factory=dict)   # newest search of each kind
    human_help: bool = False

    async def run(self, name: str, args: Any) -> tuple[str, bool]:
        """Returns (result for the model, is_error)."""
        handlers: dict[str, Any] = {
            "search_services": (SearchServices, self._services),
            "search_stays": (SearchStays, self._stays),
            "check_dates": (CheckDates, self._dates),
            "offer_human_help": (OfferHumanHelp, self._human),
        }
        if name not in handlers:
            return "Unknown tool.", True
        model, handler = handlers[name]
        try:
            result = await handler(model.model_validate(args))
        except ValidationError as e:
            problems = (f"{'.'.join(map(str, x['loc']))}: {x['msg']}" for x in e.errors())
            return "Invalid input: " + "; ".join(problems), True
        except httpx.HTTPError as e:
            log.warning("assistant tool %s failed: %s", name, type(e).__name__)
            return "This information is unavailable right now. Tell the customer, and don't guess.", True
        except ValueError as e:
            return str(e), True
        return json.dumps(result, ensure_ascii=False), False

    async def _get(self, path: str, params: dict[str, Any]) -> Any:
        r = await self.http.get(path, params={k: v for k, v in params.items() if v is not None})
        r.raise_for_status()
        return r.json()

    async def _driver_rates(self, found: list[dict[str, Any]]) -> dict[str, Any]:
        """Driver id -> rate card, for the drivers found. Results still show without it."""
        if not any(c.get("serviceType") == "DRIVER_HIRE" for c in found):
            return {}
        try:
            rows = await self._get("/api/v1/services/listings", {"serviceType": "DRIVER_HIRE"})
            return {r["id"]: r.get("driverRates") for r in rows}
        except (httpx.HTTPError, ValueError, KeyError, TypeError) as e:
            log.warning("assistant: driver rates unavailable: %s", type(e).__name__)
            return {}

    async def _services(self, a: SearchServices) -> dict[str, Any]:
        if a.available_on and a.available_on < self.today:
            raise ValueError("That date is in the past. Ask for a future date.")
        data = await self._get("/api/v1/services/listings/search", {
            "type": a.service_type, "q": a.text, "where": a.where, "minRating": a.min_rating, "sort": a.sort,
            "availableOn": a.available_on.isoformat() if a.available_on else None,
        })
        found, total = data.get("results") or [], data.get("total") or 0
        place_found = not a.where or (data.get("location") or {}).get("lat") is not None
        if not place_found:
            # The site couldn't locate the place, so "travels on request" vendors would match any made-up name.
            found = [c for c in found if c.get("match") != "ON_REQUEST"]
            total, place_found = len(found), bool(found)
        cards, rows = [], []
        rates = await self._driver_rates(found[:MAX_RESULTS])
        for c in found[:MAX_RESULTS]:
            price = rupees(c.get("fromPricePaise"))
            if price:
                price = " ".join(x for x in ("From", price, _short(c.get("priceUnit"), 30)) if x)
            price = price or driver_price(rates.get(c["id"]))
            offer = driver_offer(rates.get(c["id"]), self.today)
            page = "venues" if c.get("serviceType") == "VENUE" else "storefront"
            card = Card(
                kind="service", id=c["id"], title=_short(c.get("businessName"), 80),
                subtitle=_subtitle(c.get("serviceType"), c.get("homeCity")),
                imageUrl=_image(c.get("heroImageUrl")), price=price,
                rating=c.get("avgRating"), ratingCount=c.get("ratingCount") or 0, offer=offer,
                href=f"/services/{page}/{quote(str(c.get('vendorSlug') or ''), safe='')}",
            )
            cards.append(card)
            rows.append({
                "id": c["id"], "name": card.title, "service_type": c.get("serviceType"),
                "city": c.get("homeCity"), "price": price or "not published", "rating": c.get("avgRating"),
                "rating_count": card.ratingCount, "distance_km": c.get("distanceKm"),
                "travels_on_request": c.get("match") == "ON_REQUEST", "note": _short(c.get("matchNote")), "offer": offer, "tagline": _short(c.get("tagline")),
            })
        self.cards["service"] = cards
        return {"total_found": total, "place_found": place_found, "shown": rows}

    async def _stays(self, a: SearchStays) -> dict[str, Any]:
        data = await self._get("/api/v1/search/listings", {
            "city": OLD_NAMES.get(a.city.strip().lower(), a.city), "query": a.text, "type": a.stay_type, "size": MAX_RESULTS,
            "priceMax": a.max_price_rupees * 100 if a.max_price_rupees else None,
        })
        cards, rows = [], []
        for c in (data.get("listings") or [])[:MAX_RESULTS]:
            price = rupees(c.get("basePricePaise"))
            if price:
                price = f"{price} / {str(c.get('pricingUnit') or 'night').lower()}"
            card = Card(
                kind="stay", id=c["id"], title=_short(c.get("title"), 80),
                subtitle=_subtitle(c.get("type"), c.get("city")),
                imageUrl=_image(c.get("primaryPhotoUrl")), price=price,
                rating=c.get("avgRating"), ratingCount=c.get("reviewCount") or 0,
                href=f"/listings/{quote(str(c['id']), safe='')}",
            )
            cards.append(card)
            rows.append({
                "id": c["id"], "name": card.title, "type": c.get("type"), "area": _short(c.get("address"), 100),
                "price": price or "not published", "rating": c.get("avgRating"),
                "rating_count": card.ratingCount, "max_guests": c.get("maxGuests"),
                "bedrooms": c.get("bedrooms"), "amenities": (c.get("amenities") or [])[:12],
                "cancellation_policy": c.get("cancellationPolicy"), "food": c.get("foodType"),
                "for": c.get("occupancyType"), "description": _short(c.get("description"), 200),
            })
        self.cards["stay"] = cards
        return {"total_found": data.get("totalHits", len(rows)), "shown": rows}

    async def _dates(self, a: CheckDates) -> dict[str, Any]:
        if a.from_date < self.today:
            raise ValueError("from_date is in the past. Ask for a future date.")
        if not a.from_date <= a.to_date <= a.from_date + timedelta(days=62):
            raise ValueError("to_date must be on or after from_date, and within 62 days of it.")
        path = {
            "stay": f"/api/v1/listings/{a.id}/availability",
            "service": f"/api/v1/services/listings/{a.id}/availability",
            "venue": f"/api/v1/services/listings/{a.id}/venue-calendar",
        }[a.kind]
        rows = await self._get(path, {"from": a.from_date.isoformat(), "to": a.to_date.isoformat()})
        # Only dates and statuses go further: calendar rows can also hold a vendor's private notes.
        if a.kind == "stay":
            marked = [{"date": r.get("date"), "status": "NOT AVAILABLE"}
                      for r in rows if r.get("isAvailable") is not True]
        else:
            marked = [{k: r[k] for k in ("date", "session", "status") if r.get(k)} for r in rows]
        return {
            "from": a.from_date.isoformat(), "to": a.to_date.isoformat(), "marked_dates": marked,
            "note": "Dates not listed have nothing marked against them, so they look free. "
                    "The booking page makes the final check.",
        }

    async def _human(self, _: OfferHumanHelp) -> dict[str, Any]:
        self.human_help = True
        return {"shown": "Email support button (support@bhramankaro.com)"}
