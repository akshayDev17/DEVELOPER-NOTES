"""Wire contract for the parking-lot service: routes, DTOs, validation, errors, idempotency.

This layer knows HTTP and JSON; the domain (parking_service.py) does not. No entity ever leaves:
every response is built by a DTO function, every request is parsed into a validated dict first.

Run:  python3 -I http_api.py [port]     (port 0 = pick a free one; binds 127.0.0.1 only)
"""
from __future__ import annotations

import base64
import hashlib
import json
import os
import re
import sys
import threading
from dataclasses import dataclass
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qsl, urlsplit

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))   # python3 -I leaves the script dir off sys.path
import parking_service as ps  # noqa: E402

MAX_BODY_BYTES = 1024
DEFAULT_LIMIT, MAX_LIMIT = 20, 100
V1_SUNSET = "Fri, 31 Dec 2027 23:59:59 GMT"       # illustrative date for the RFC 8594 `Sunset` header


# ---------------------------------------------------------------- errors: one shape for every failure

class ApiError(Exception):
    def __init__(self, status, code, title, detail, errors=None, headers=None):
        super().__init__(code)
        self.status, self.code, self.title, self.detail = status, code, title, detail
        self.errors, self.headers = errors, headers or {}


# Domain exception -> (status, stable machine code, title). The domain knows nothing about this table.
DOMAIN_ERRORS = {
    ps.LotNotFound:       (404, "LOT_NOT_FOUND",       "Lot not found"),
    ps.TicketNotFound:    (404, "TICKET_NOT_FOUND",    "Ticket not found"),
    ps.LotFull:           (409, "LOT_FULL",            "No free slot for this vehicle type"),
    ps.TicketNotPaid:     (409, "TICKET_NOT_PAID",     "Ticket must be paid before exit"),
    ps.AlreadyPaid:       (409, "ALREADY_PAID",        "Ticket is already settled"),
    ps.AlreadyExited:     (409, "ALREADY_EXITED",      "Ticket already exited"),
    ps.TicketNotVoidable: (409, "TICKET_NOT_VOIDABLE", "Only an unpaid ticket can be voided"),
}


def problem(err: ApiError):
    """Problem-details-shaped body (RFC 9457 field names) plus our own stable `code`."""
    body = {"type": "/errors/" + err.code.lower().replace("_", "-"), "title": err.title,
            "status": err.status, "code": err.code, "detail": err.detail}
    if err.errors:
        body["errors"] = err.errors
    return err.status, {"Content-Type": "application/problem+json", **err.headers}, body


# ---------------------------------------------------------------- validation at the boundary

def check_body(data, rules):
    """rules: {field: (required, parse)}. Returns the cleaned dict, or raises 422 listing ALL problems."""
    if not isinstance(data, dict):
        raise ApiError(422, "VALIDATION_FAILED", "Request validation failed", "expected a JSON object")
    errors = [{"field": k, "code": "UNKNOWN_FIELD", "detail": "not an accepted field"}
              for k in data if k not in rules]
    clean = {}
    for name, (required, parse) in rules.items():
        if name not in data:
            if required:
                errors.append({"field": name, "code": "REQUIRED", "detail": "is required"})
            continue
        try:
            clean[name] = parse(data[name])
        except ValueError as e:
            errors.append({"field": name, "code": "INVALID", "detail": str(e)})
    if errors:
        raise ApiError(422, "VALIDATION_FAILED", "Request validation failed",
                       f"{len(errors)} problem(s); see errors", errors=errors)
    return clean


def one_of(*allowed):
    def parse(v):
        if v not in allowed:
            raise ValueError("must be one of " + ", ".join(allowed))
        return v
    return parse


def plate(v):
    if not isinstance(v, str):
        raise ValueError("must be a string")
    v = v.strip().upper()                                   # normalise before checking or comparing
    if not re.fullmatch(r"[A-Z0-9-]{1,16}", v):
        raise ValueError("1-16 characters from A-Z, 0-9, '-'")
    return v


def int_in(lo, hi):
    def parse(v):
        try:
            n = int(v)
        except (TypeError, ValueError):
            raise ValueError("must be an integer") from None
        if not lo <= n <= hi:
            raise ValueError(f"must be between {lo} and {hi}")
        return n
    return parse


def encode_cursor(seq: int) -> str:                          # opaque to clients: the format may change
    return base64.urlsafe_b64encode(f"after:{seq}".encode()).decode().rstrip("=")


def decode_cursor(token: str) -> int:
    try:
        kind, num = base64.urlsafe_b64decode(token + "=" * (-len(token) % 4)).decode().split(":")
        if kind != "after":
            raise ValueError
        return int(num)
    except ValueError:
        raise ValueError("not a cursor issued by this API") from None


# ---------------------------------------------------------------- DTOs: the public shape, per version

def iso(dt) -> str:
    return dt.strftime("%Y-%m-%dT%H:%M:%SZ")                 # convention: UTC, second precision, `Z`


def money(minor: int, version: str):
    if version == "v1":
        return minor / 100                                   # v1 mistake: float, currency unstated
    return {"amount": minor, "currency": ps.CURRENCY}        # v2: minor units + currency


def ticket_dto(t: ps.Ticket, version: str, evolution=None) -> dict:
    dto = {"id": t.id, "lotId": t.lot_id, "vehicleType": t.vehicle_type, "plate": t.plate,
           "status": t.status, "enteredAt": iso(t.entered_at), "fee": money(t.fee_minor, version)}
    # Demo switch: lets check_contract.py play the two ways v1 could evolve.
    if version == "v1" and evolution == "additive":
        dto.update({"feeMinor": t.fee_minor, "currency": ps.CURRENCY})   # new fields only
    if version == "v1" and evolution == "breaking":
        dto["fee"] = money(t.fee_minor, "v2")                            # same field, new type
    return dto


def payment_dto(p: ps.Payment, version: str) -> dict:
    return {"id": p.id, "ticketId": p.ticket_id, "amount": money(p.amount_minor, version),
            "method": p.method, "paidAt": iso(p.paid_at)}


# ---------------------------------------------------------------- idempotency

class KeyReused(ApiError):
    def __init__(self):
        super().__init__(422, "IDEMPOTENCY_KEY_REUSED", "Idempotency key reused",
                         "this key was already used with a different request")


class Idempotency:
    """key -> (request fingerprint, stored response). Only successful responses are stored."""

    def __init__(self):
        self._lock = threading.Lock()
        self._stored = {}

    def run_once(self, key, fingerprint, action):
        with self._lock:                                      # check-then-act is atomic; real systems use a unique constraint
            if key in self._stored:
                saved_fingerprint, (status, body, headers) = self._stored[key]
                if saved_fingerprint != fingerprint:
                    raise KeyReused()
                return status, body, {**headers, "Idempotent-Replayed": "true"}
            response = action()                               # a failed attempt raises, so nothing is stored and it may be retried
            self._stored[key] = (fingerprint, response)
            return response


# ---------------------------------------------------------------- the API: (request) -> (response)

@dataclass
class Request:
    method: str
    path: str
    query: dict
    headers: dict          # lower-cased names
    raw: bytes

    def json_body(self):
        try:
            return json.loads(self.raw) if self.raw else {}
        except ValueError:
            raise ApiError(400, "MALFORMED_JSON", "Malformed JSON", "body is not valid JSON") from None


LOT = r"/(v[12])/lots/([^/]+)"
ROUTE_TABLE = [
    ("GET",    LOT + r"/availability",                      "availability"),
    ("POST",   LOT + r"/tickets",                           "park"),
    ("GET",    LOT + r"/tickets",                           "list_tickets"),
    ("GET",    LOT + r"/tickets/([^/]+)",                   "get_ticket"),
    ("DELETE", LOT + r"/tickets/([^/]+)",                   "void"),
    ("POST",   LOT + r"/tickets/([^/]+)/payments",          "pay"),
    ("GET",    LOT + r"/tickets/([^/]+)/payments/([^/]+)",  "get_payment"),
    ("POST",   LOT + r"/tickets/([^/]+)/exit",              "exit"),
]


class Api:
    def __init__(self, service: ps.ParkingService, evolution=None, log=None):
        self.svc, self.evolution = service, evolution
        self.log = log or (lambda msg: print(msg, file=sys.stderr))
        self.idem = Idempotency()
        self.routes = [(m, re.compile(rx), getattr(self, name)) for m, rx, name in ROUTE_TABLE]

    def handle(self, method, target, headers, raw):
        """(method, target, headers, body bytes) -> (status, headers, body dict | None). No sockets in here."""
        status, out_headers, body = self._handle(method, target, headers, raw)
        if urlsplit(target).path.startswith("/v1/"):
            out_headers["Sunset"] = V1_SUNSET
        return status, out_headers, body

    def _handle(self, method, target, headers, raw):
        try:
            url = urlsplit(target)
            hits = [(m, rx.fullmatch(url.path), fn) for m, rx, fn in self.routes]
            hits = [(m, match, fn) for m, match, fn in hits if match]
            if not hits:
                raise ApiError(404, "ROUTE_NOT_FOUND", "No such route", f"no route for {url.path}")
            for m, match, fn in hits:
                if m == method:
                    req = Request(method, url.path, dict(parse_qsl(url.query, keep_blank_values=True)), headers, raw)
                    status, body, extra = fn(req, *match.groups())
                    return status, {"Content-Type": "application/json", **extra}, body
            raise ApiError(405, "METHOD_NOT_ALLOWED", "Method not allowed", f"{method} is not allowed here",
                           headers={"Allow": ", ".join(m for m, _, _ in hits)})
        except ApiError as e:
            return problem(e)
        except ps.ParkingError as e:
            status, code, title = DOMAIN_ERRORS.get(type(e), (500, "INTERNAL", "Internal error"))
            return problem(ApiError(status, code, title, str(e)))
        except Exception as e:                                # never leak internals; log them here instead
            self.log(f"[server] unexpected {type(e).__name__}: {e}")
            return problem(ApiError(500, "INTERNAL", "Internal error", "unexpected error"))

    # -- helpers
    def ticket(self, t, version):
        return ticket_dto(t, version, self.evolution)

    def once(self, req, action, required):
        key = req.headers.get("idempotency-key")
        if key is None:
            if required:
                raise ApiError(400, "IDEMPOTENCY_KEY_REQUIRED", "Idempotency-Key header required",
                               "send one unique key per logical operation and reuse it on every retry")
            return action()
        if not 1 <= len(key) <= 128:
            raise ApiError(422, "VALIDATION_FAILED", "Request validation failed", "Idempotency-Key must be 1-128 characters")
        canonical = json.dumps([req.method, req.path, req.json_body()], sort_keys=True)   # not raw bytes: whitespace must not matter
        return self.idem.run_once(key, hashlib.sha256(canonical.encode()).hexdigest(), action)

    # -- operations: resource in, DTO out
    def availability(self, req, v, lot):
        return 200, {"lotId": lot, "availability": self.svc.availability(lot)}, {"Cache-Control": "max-age=5"}

    def park(self, req, v, lot):
        fields = check_body(req.json_body(), {"vehicleType": (True, one_of(*ps.VEHICLE_TYPES)), "plate": (False, plate)})

        def create():
            t = self.svc.park(lot, fields["vehicleType"], fields.get("plate"))
            return 201, self.ticket(t, v), {"Location": f"/{v}/lots/{lot}/tickets/{t.id}"}
        return self.once(req, create, required=False)     # optional only so the demo can show the duplicate

    def list_tickets(self, req, v, lot):
        q = check_body(req.query, {"limit": (False, int_in(1, MAX_LIMIT)), "cursor": (False, decode_cursor),
                                   "offset": (False, int_in(0, 10**9))})
        if "cursor" in q and "offset" in q:
            raise ApiError(422, "VALIDATION_FAILED", "Request validation failed", "use cursor or offset, not both",
                           errors=[{"field": "offset", "code": "CONFLICTS_WITH", "detail": "cannot be combined with cursor"}])
        items, more = self.svc.tickets_page(lot, q.get("limit", DEFAULT_LIMIT), q.get("cursor"), q.get("offset", 0))
        next_cursor = encode_cursor(items[-1].seq) if more and "offset" not in q else None
        return 200, {"items": [self.ticket(t, v) for t in items], "nextCursor": next_cursor}, {}

    def get_ticket(self, req, v, lot, tid):
        return 200, self.ticket(self.svc.ticket(lot, tid), v), {}

    def void(self, req, v, lot, tid):
        self.svc.void(lot, tid)
        return 204, None, {}

    def pay(self, req, v, lot, tid):
        fields = check_body(req.json_body(), {"method": (True, one_of("CARD", "UPI", "CASH"))})   # amount is never client-supplied

        def charge():
            p = self.svc.pay(lot, tid, fields["method"])
            return 201, payment_dto(p, v), {"Location": f"/{v}/lots/{lot}/tickets/{tid}/payments/{p.id}"}
        return self.once(req, charge, required=True)

    def get_payment(self, req, v, lot, tid, pid):
        self.svc.ticket(lot, tid)
        for p in self.svc.payments_for(tid):
            if p.id == pid:
                return 200, payment_dto(p, v), {}
        raise ApiError(404, "PAYMENT_NOT_FOUND", "Payment not found", f"no payment {pid} on ticket {tid}")

    def exit(self, req, v, lot, tid):
        return 200, self.ticket(self.svc.exit(lot, tid), v), {}


# ---------------------------------------------------------------- HTTP glue: sockets in, Api.handle, sockets out

class Handler(BaseHTTPRequestHandler):
    api: Api

    def _serve(self):
        length = int(self.headers.get("Content-Length") or 0)
        if length > MAX_BODY_BYTES:
            status, headers, body = problem(ApiError(413, "PAYLOAD_TOO_LARGE", "Payload too large",
                                                     f"body limit is {MAX_BODY_BYTES} bytes"))
        else:
            raw = self.rfile.read(length) if length else b""
            status, headers, body = self.api.handle(self.command, self.path,
                                                    {k.lower(): v for k, v in self.headers.items()}, raw)
        payload = b"" if body is None else json.dumps(body).encode()
        self.send_response(status)
        for name, value in {**headers, "Content-Length": str(len(payload))}.items():
            self.send_header(name, value)
        self.end_headers()
        self.wfile.write(payload)

    do_GET = do_POST = do_PUT = do_PATCH = do_DELETE = _serve

    def log_message(self, *args):
        pass


def make_server(api: Api, port: int = 0) -> ThreadingHTTPServer:
    server = ThreadingHTTPServer(("127.0.0.1", port), type("BoundHandler", (Handler,), {"api": api}))
    server.daemon_threads = True
    return server


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 0
    service = ps.ParkingService({"L1": {"BIKE": 2, "CAR": 10, "TRUCK": 1}})
    server = make_server(Api(service), port)
    print(f"listening on http://127.0.0.1:{server.server_address[1]}", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
