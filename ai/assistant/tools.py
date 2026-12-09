"""The tools Philo may call. Each one runs in Spring, as the signed-in user (or the visitor), through
POST /internal/assistant/tools/{name}; Spring checks the permission matrix again and validates every input.

Which tools a request gets depends on the audience and, for staff, on the modules the role can view, so the
model is never offered a tool the person couldn't use in the app."""

from __future__ import annotations

from typing import Any

ROOM_TYPES = ["Solo", "Duo", "VIP", "Standard"]

_DATE = {"type": "string", "description": "A night in YYYY-MM-DD"}


def _obj(props: dict[str, Any] | None = None) -> dict[str, Any]:
    props = props or {}
    return {"type": "object", "properties": props, "required": list(props), "additionalProperties": False}


def _tool(name: str, description: str, props: dict[str, Any] | None = None) -> dict[str, Any]:
    # strict: the API guarantees inputs match the schema (they're small, so input streaming isn't needed)
    return {"name": name, "description": description, "strict": True, "input_schema": _obj(props)}


STAY = {
    "checkIn": {**_DATE, "description": "Arrival day, YYYY-MM-DD"},
    "checkOut": {**_DATE, "description": "Departure day, YYYY-MM-DD (after checkIn)"},
    "adults": {"type": "integer", "description": "Number of adults, 1 to 4"},
}

CHECK_AVAILABILITY = _tool(
    "check_availability",
    "Free rooms of each type for a stay, with each type's price per night and capacity. Use it before saying "
    "anything about availability.",
    STAY,
)
QUOTE = _tool(
    "quote",
    "The exact price of a stay in one room type: nights, room total, add-ons, tax and total, in FCFA. Use it "
    "before stating any price.",
    {
        "roomType": {"type": "string", "enum": ROOM_TYPES},
        **STAY,
        "addOns": {"type": "array", "items": {"type": "string"}, "description": "Add-on ids from packages_and_add_ons; [] for none"},
    },
)
PACKAGES = _tool(
    "packages_and_add_ons",
    "The hotel's room types (price per night, capacity, amenities), stay packages and add-ons with their ids "
    "and prices.",
)
ESCALATE = _tool(
    "escalate_to_staff",
    "Hand the conversation to the reception: they get a notice and a receptionist joins this chat. Use it when "
    "the person asks for a human, is unhappy, or needs something you can't do.",
    {"reason": {"type": "string", "description": "One sentence for the receptionist, in English"}},
)
UNANSWERED = _tool(
    "note_unanswered",
    "Record a question you couldn't answer from the hotel facts or the tools, so the manager can add the "
    "answer to the FAQ.",
    {"question": {"type": "string", "description": "The question, as the person asked it"}},
)
MY_BOOKINGS = _tool(
    "my_bookings",
    "The signed-in guest's bookings: reference, room type, dates, guests, status, total, paid and balance.",
)
PROPOSE_BOOKING = _tool(
    "propose_booking",
    "Show the signed-in guest a booking summary with a Confirm button. Nothing is booked until they press "
    "Confirm. Check availability and the quote first.",
    {
        "roomType": {"type": "string", "enum": ROOM_TYPES},
        **STAY,
        "addOns": {"type": "array", "items": {"type": "string"}, "description": "Add-on ids; [] for none"},
        "note": {"type": "string", "description": "Special requests for the reception; empty if none"},
    },
)
PROPOSE_CANCELLATION = _tool(
    "propose_cancellation",
    "Show the signed-in guest a cancellation summary for one of their pending or confirmed bookings, with a "
    "Confirm button. Nothing changes until they press it.",
    {"ref": {"type": "string", "description": "Booking reference, e.g. LP-5123"}},
)

ARRIVALS = _tool(
    "arrivals_departures",
    "Arrivals and departures on a day: guest, booking reference, room type, room (or none yet), status and "
    "balance. Also lists bookings arriving that day with no room assigned.",
    {"date": {**_DATE, "description": "The day, YYYY-MM-DD"}},
)
ROOMS_STATUS = _tool(
    "rooms_status",
    "Every room: number, type, floor, status (available, occupied, dirty, maintenance) with the maintenance "
    "note, the current guest and the next arrival.",
)
FIND_RESERVATION = _tool(
    "find_reservation",
    "Find bookings by reference (LP-…) or guest name: dates, room, status, channel, total, paid and balance.",
    {"query": {"type": "string", "description": "A booking reference or part of a guest's name"}},
)
FIND_GUEST = _tool(
    "find_guest",
    "Find guests by name: nationality, VIP, stays, loyalty points, preferences, notes and upcoming bookings.",
    {"name": {"type": "string", "description": "Part of the guest's name"}},
)
BALANCES = _tool(
    "outstanding_balances",
    "Active bookings (not cancelled or checked out) that still owe money, with the amounts and the total due.",
)
HOUSEKEEPING = _tool(
    "housekeeping_tasks",
    "Open cleaning tasks: room, stage (todo, in-progress, inspection), assignee and priority.",
)
FORECAST = _tool(
    "forecast_summary",
    "The occupancy forecast for the next days: per night the expected occupancy %, rooms on the books, "
    "events and holidays; the model's accuracy; price suggestions.",
    {"days": {"type": "integer", "description": "How many nights ahead, 1 to 30"}},
)

# staff tools and the module the role must be able to view
STAFF_TOOLS: list[tuple[dict[str, Any], str]] = [
    (ARRIVALS, "reservations"),
    (FIND_RESERVATION, "reservations"),
    (ROOMS_STATUS, "rooms"),
    (FIND_GUEST, "guests"),
    (BALANCES, "billing"),
    (HOUSEKEEPING, "housekeeping"),
    (FORECAST, "forecasting"),
]


def tools_for(audience: str, modules: list[str]) -> list[dict[str, Any]]:
    """The tools offered to this audience, always in the same order (a stable prefix keeps the prompt cache)."""
    common = [CHECK_AVAILABILITY, QUOTE, PACKAGES]
    if audience == "visitor":
        return [*common, ESCALATE, UNANSWERED]
    if audience == "guest":
        return [*common, MY_BOOKINGS, PROPOSE_BOOKING, PROPOSE_CANCELLATION, ESCALATE, UNANSWERED]
    allowed = set(modules)
    return [*common, *(tool for tool, module in STAFF_TOOLS if module in allowed)]


def names(tools: list[dict[str, Any]]) -> set[str]:
    return {t["name"] for t in tools}
