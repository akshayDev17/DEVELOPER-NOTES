"""Domain + service layer for the parking-lot contract demo.

No HTTP, no JSON, no status codes in here. The same service can be driven by the HTTP layer
(http_api.py), a CLI, a test or a queue consumer. Failures are domain exceptions; the boundary
decides what each one looks like on the wire.
"""
from __future__ import annotations

import itertools
import threading
import uuid
from dataclasses import dataclass
from datetime import datetime, timezone

VEHICLE_TYPES = ("BIKE", "CAR", "TRUCK")
FEE_MINOR = {"BIKE": 1500, "CAR": 4000, "TRUCK": 8000}   # minor units (paise): money is never a float in the domain
CURRENCY = "INR"


class ParkingError(Exception):
    """Base class: everything the service refuses to do on purpose."""


class LotNotFound(ParkingError): ...
class TicketNotFound(ParkingError): ...
class LotFull(ParkingError): ...
class TicketNotPaid(ParkingError): ...
class AlreadyPaid(ParkingError): ...
class AlreadyExited(ParkingError): ...
class TicketNotVoidable(ParkingError): ...


def _now() -> datetime:
    return datetime.now(timezone.utc).replace(microsecond=0)


class Ticket:
    """Entity. It owns its state machine (ACTIVE -> PAID -> EXITED), so no caller can skip a step."""

    def __init__(self, ticket_id: str, seq: int, lot_id: str, vehicle_type: str, plate: str | None):
        self.id = ticket_id
        self.seq = seq                          # internal ordering key: never part of the API
        self.lot_id = lot_id
        self.vehicle_type = vehicle_type
        self.plate = plate
        self.entered_at = _now()
        self.fee_minor = FEE_MINOR[vehicle_type]
        self.gate_device_id = "gate-7"          # internal ops data: never part of the API
        self._status = "ACTIVE"

    @property
    def status(self) -> str:
        return self._status

    def pay(self) -> None:
        if self._status != "ACTIVE":
            raise AlreadyPaid(f"ticket {self.id} is already settled")
        self._status = "PAID"

    def exit(self) -> None:
        if self._status == "EXITED":
            raise AlreadyExited(f"ticket {self.id} already exited")
        if self._status != "PAID":
            raise TicketNotPaid(f"ticket {self.id} must be paid before exit")
        self._status = "EXITED"


@dataclass(frozen=True)
class Payment:
    id: str
    ticket_id: str
    amount_minor: int
    currency: str
    method: str
    paid_at: datetime


class ParkingService:
    def __init__(self, lots: dict[str, dict[str, int]]):
        self._capacity = lots                                        # lot -> vehicle type -> slots
        self._tickets: dict[str, dict[str, Ticket]] = {lot: {} for lot in lots}
        self._payments: dict[str, list[Payment]] = {}
        self._seq = itertools.count(1)
        self._lock = threading.RLock()

    def _lot(self, lot_id: str) -> dict[str, Ticket]:
        if lot_id not in self._tickets:
            raise LotNotFound(f"no lot {lot_id}")
        return self._tickets[lot_id]

    def _free(self, lot_id: str, vehicle_type: str) -> int:
        occupied = sum(1 for t in self._lot(lot_id).values()
                       if t.vehicle_type == vehicle_type and t.status != "EXITED")
        return self._capacity[lot_id].get(vehicle_type, 0) - occupied

    def park(self, lot_id: str, vehicle_type: str, plate: str | None) -> Ticket:
        with self._lock:                                             # check-then-act must be atomic
            if self._free(lot_id, vehicle_type) <= 0:
                raise LotFull(f"no free {vehicle_type} slot in lot {lot_id}")
            seq = next(self._seq)
            ticket = Ticket("tk_" + uuid.uuid4().hex[:8], seq, lot_id, vehicle_type, plate)
            self._lot(lot_id)[ticket.id] = ticket
            return ticket

    def ticket(self, lot_id: str, ticket_id: str) -> Ticket:
        with self._lock:
            found = self._lot(lot_id).get(ticket_id)
            if found is None:
                raise TicketNotFound(f"no ticket {ticket_id} in lot {lot_id}")
            return found

    def tickets_page(self, lot_id: str, limit: int, after_seq: int | None = None,
                     offset: int = 0) -> tuple[list[Ticket], bool]:
        """Newest first. Cursor mode filters on the sort key; offset mode slices by position."""
        with self._lock:
            newest_first = sorted(self._lot(lot_id).values(), key=lambda t: t.seq, reverse=True)
        if after_seq is not None:
            newest_first = [t for t in newest_first if t.seq < after_seq]
        window = newest_first[offset:offset + limit + 1]            # one extra row tells us if there is more
        return window[:limit], len(window) > limit

    def pay(self, lot_id: str, ticket_id: str, method: str) -> Payment:
        with self._lock:
            ticket = self.ticket(lot_id, ticket_id)
            ticket.pay()
            payment = Payment("pay_" + uuid.uuid4().hex[:8], ticket.id, ticket.fee_minor, CURRENCY, method, _now())
            self._payments.setdefault(ticket.id, []).append(payment)
            return payment

    def payments_for(self, ticket_id: str) -> list[Payment]:
        with self._lock:
            return list(self._payments.get(ticket_id, []))

    def exit(self, lot_id: str, ticket_id: str) -> Ticket:
        with self._lock:
            ticket = self.ticket(lot_id, ticket_id)
            ticket.exit()
            return ticket

    def void(self, lot_id: str, ticket_id: str) -> None:
        """Remove a ticket issued in error. Only an untouched (ACTIVE) ticket can be voided."""
        with self._lock:
            ticket = self.ticket(lot_id, ticket_id)
            if ticket.status != "ACTIVE":
                raise TicketNotVoidable(f"ticket {ticket_id} is {ticket.status}")
            del self._lot(lot_id)[ticket_id]

    def availability(self, lot_id: str) -> dict[str, dict[str, int]]:
        with self._lock:
            self._lot(lot_id)                                        # raises LotNotFound for an unknown lot
            return {vt: {"total": total, "free": self._free(lot_id, vt)}
                    for vt, total in self._capacity[lot_id].items()}
