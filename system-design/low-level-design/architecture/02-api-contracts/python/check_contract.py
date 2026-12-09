"""Proves the claims in README.md over real HTTP.

Starts the reference service on 127.0.0.1 (port 0 = the OS picks a free one), drives it with an HTTP
client and curl, and always stops it. Nothing is left listening.

Run:  python3 -I check_contract.py        (exit code 1 if any check fails)
"""
from __future__ import annotations

import http.client
import json
import os
import select
import subprocess
import sys
import threading
from collections import namedtuple
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)                              # python3 -I leaves the script dir off sys.path
import http_api as api_mod  # noqa: E402
import parking_service as ps  # noqa: E402

R = namedtuple("R", "status headers body")
FAILED: list[str] = []
ERRORS_SEEN: list[R] = []                             # every >=400 response, to check they share one shape

LOTS = {"L1": {"BIKE": 2, "CAR": 10, "TRUCK": 1},
        "L-BASIC": {"BIKE": 2, "CAR": 10, "TRUCK": 1},
        "L-IDEM": {"CAR": 20, "TRUCK": 1},
        "L-FLOW": {"CAR": 5},
        "L-OFFSET": {"CAR": 30}, "L-DELETE": {"CAR": 30}, "L-CURSOR": {"CAR": 30}, "L-LIMITS": {"CAR": 30},
        "L-VER": {"CAR": 5},
        "L-RACE": {"TRUCK": 1}}


def check(label: str, ok: bool, detail: str = "") -> None:
    print(f"  {'ok  ' if ok else 'FAIL'} {label}" + (f"   -> {detail}" if detail else ""))
    if not ok:
        FAILED.append(label)


class Client:
    def __init__(self, port: int):
        self.port = port

    def call(self, method, path, body=None, headers=None, raw=None) -> R:
        data = raw if raw is not None else (json.dumps(body).encode() if body is not None else None)
        hdrs = dict(headers or {})
        if data is not None:
            hdrs.setdefault("Content-Type", "application/json")
        conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=5)
        try:
            conn.request(method, path, body=data, headers=hdrs)
            resp = conn.getresponse()
            payload = resp.read()
            out = R(resp.status, {k.lower(): v for k, v in resp.getheaders()}, json.loads(payload) if payload else None)
        finally:
            conn.close()
        if out.status >= 400:
            ERRORS_SEEN.append(out)
        return out

    def park(self, lot, body=None, key=None, version="v1") -> R:
        return self.call("POST", f"/{version}/lots/{lot}/tickets", body or {"vehicleType": "CAR"},
                         {"Idempotency-Key": key} if key else None)

    def free(self, lot, vtype="CAR") -> int:
        return self.call("GET", f"/v1/lots/{lot}/availability").body["availability"][vtype]["free"]

    def page(self, lot, query) -> R:
        return self.call("GET", f"/v1/lots/{lot}/tickets?{query}")


@contextmanager
def running(service, evolution=None, log=None):
    server = api_mod.make_server(api_mod.Api(service, evolution, log), 0)
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    try:
        yield Client(server.server_address[1])
    finally:
        server.shutdown()
        server.server_close()
        thread.join(5)


# ------------------------------------------------------------------------------------------ sections

def resources_and_shapes(c: Client):
    print("\n== 2-3. Resources, safe and idempotent methods, DTO shape")
    a1, a2 = c.call("GET", "/v1/lots/L-BASIC/availability"), c.call("GET", "/v1/lots/L-BASIC/availability")
    check("GET availability is safe: twice gives the same answer", a1.body == a2.body and a1.status == 200)
    check("availability states its staleness (Cache-Control)", a1.headers.get("cache-control") == "max-age=5",
          a1.headers.get("cache-control", ""))
    t = c.park("L-BASIC", {"vehicleType": "CAR", "plate": " ka01ab1234 "})
    check("POST creates: 201 + Location", t.status == 201 and t.headers["location"] == f"/v1/lots/L-BASIC/tickets/{t.body['id']}",
          t.headers.get("location", ""))
    check("Location resolves to the same resource", c.call("GET", t.headers["location"]).body == t.body)
    check("input is normalised (plate trimmed + upper-cased)", t.body["plate"] == "KA01AB1234", t.body["plate"])
    check("response DTO has exactly the promised keys (no seq, no gateDeviceId)",
          set(t.body) == {"id", "lotId", "vehicleType", "plate", "status", "enteredAt", "fee"}, ",".join(sorted(t.body)))
    tid = t.body["id"]
    exit_via_get = c.call("GET", f"/v1/lots/L-BASIC/tickets/{tid}/exit")
    check("a state-changing action is not reachable by GET: 405 + Allow: POST",
          exit_via_get.status == 405 and exit_via_get.headers.get("allow") == "POST", exit_via_get.headers.get("allow", ""))
    before = c.free("L-BASIC")
    d1 = c.call("DELETE", f"/v1/lots/L-BASIC/tickets/{tid}")
    d2 = c.call("DELETE", f"/v1/lots/L-BASIC/tickets/{tid}")
    check("DELETE is idempotent without giving identical responses: 204 then 404",
          (d1.status, d2.status) == (204, 404), f"{d1.status}, {d2.status}")
    check("...and the slot was freed once, not twice", c.free("L-BASIC") == before + 1, f"free {before} -> {c.free('L-BASIC')}")


def validation_and_errors(c: Client, svc: ps.ParkingService):
    print("\n== 4-5, 9-10. Validation, status codes, error model")
    free0 = c.free("L-BASIC")
    mass = c.park("L-BASIC", {"vehicleType": "CAR", "status": "PAID", "fee": 0, "id": "tk_forged"})
    fields = sorted(e["field"] for e in (mass.body or {}).get("errors", []))
    check("mass assignment rejected: 422 naming the server-owned fields", mass.status == 422 and fields == ["fee", "id", "status"],
          ",".join(fields))
    check("...and nothing was created", c.free("L-BASIC") == free0)
    bad = c.park("L-BASIC", {"vehicleType": "SPACESHIP", "plate": "!!"})
    check("all field errors come back at once (422)", bad.status == 422 and len(bad.body["errors"]) == 2,
          json.dumps([(e["field"], e["code"]) for e in bad.body["errors"]]))
    check("malformed JSON is 400, not 422", c.call("POST", "/v1/lots/L-BASIC/tickets", raw=b"{nope").status == 400)
    check("oversize body is 413", c.call("POST", "/v1/lots/L-BASIC/tickets", raw=b" " * 2000).status == 413)
    check("unknown lot: 404 LOT_NOT_FOUND", c.call("GET", "/v1/lots/NOPE/availability").body["code"] == "LOT_NOT_FOUND")
    check("unknown ticket: 404 TICKET_NOT_FOUND", c.call("GET", "/v1/lots/L-BASIC/tickets/tk_none").body["code"] == "TICKET_NOT_FOUND")
    check("unknown route: 404 in the same shape", c.call("GET", "/v1/nothing").body["code"] == "ROUTE_NOT_FOUND")
    check("wrong method: 405", c.call("PUT", "/v1/lots/L-BASIC/tickets").status == 405)
    check("unknown version is a plain 404", c.call("GET", "/v3/lots/L-BASIC/availability").status == 404)

    # 500 must not leak: inject a service that fails with a secret in its message.
    class Boom(ps.ParkingService):
        def availability(self, lot_id):
            raise RuntimeError("db password is hunter2")
    log: list[str] = []
    with running(Boom({"L1": {}}), log=log.append) as bc:
        r = bc.call("GET", "/v1/lots/L1/availability")
        leaked = "hunter2" in json.dumps(r.body)
        check("unexpected failure: 500 INTERNAL, secret not in the response", r.status == 500 and r.body["code"] == "INTERNAL" and not leaked)
        check("...but it is in the server log", any("hunter2" in line for line in log))

    shapes_ok = all(e.headers.get("content-type") == "application/problem+json"
                    and {"type", "title", "status", "code", "detail"} <= set(e.body) and e.body["status"] == e.status
                    for e in ERRORS_SEEN)
    codes = sorted({f"{e.status} {e.body['code']}" for e in ERRORS_SEEN})
    check(f"all {len(ERRORS_SEEN)} error responses so far share one shape", shapes_ok)
    print("       codes seen:", "; ".join(codes))
    unmapped = [cls.__name__ for cls in ps.ParkingError.__subclasses__() if cls not in api_mod.DOMAIN_ERRORS]
    check("every domain exception has a wire mapping", not unmapped, ",".join(unmapped))


def idempotency(c: Client, svc: ps.ParkingService):
    print("\n== 6. Idempotency keys")
    lot = "L-IDEM"
    n0 = c.free(lot)
    a, b = c.park(lot), c.park(lot)
    check("NAIVE: two POSTs, no key -> two tickets, two slots gone",
          a.body["id"] != b.body["id"] and c.free(lot) == n0 - 2, f"free {n0} -> {c.free(lot)}")
    n1 = c.free(lot)
    first, replay = c.park(lot, key="park-001"), c.park(lot, key="park-001")
    check("same key twice -> same ticket, one slot gone", first.body["id"] == replay.body["id"] and c.free(lot) == n1 - 1,
          f"{first.body['id']} == {replay.body['id']}, free {n1} -> {c.free(lot)}")
    check("replay says so (Idempotent-Replayed) and keeps status 201",
          replay.status == 201 and replay.headers.get("idempotent-replayed") == "true" and "idempotent-replayed" not in first.headers)
    diff = c.park(lot, {"vehicleType": "BIKE"}, key="park-001")
    check("same key, different body -> 422 IDEMPOTENCY_KEY_REUSED", diff.status == 422 and diff.body["code"] == "IDEMPOTENCY_KEY_REUSED")
    spaced = c.call("POST", f"/v1/lots/{lot}/tickets", raw=b'{ "vehicleType" :  "CAR" }', headers={"Idempotency-Key": "park-001"})
    check("fingerprint is the canonical body, not raw bytes (extra whitespace still replays)",
          spaced.status == 201 and spaced.body["id"] == first.body["id"])

    n2 = c.free(lot)
    with ThreadPoolExecutor(8) as pool:
        results = list(pool.map(lambda _: c.park(lot, key="park-concurrent"), range(8)))
    ids = {r.body["id"] for r in results}
    check("8 concurrent requests, one key -> exactly one ticket", len(ids) == 1 and c.free(lot) == n2 - 1,
          f"{len(ids)} id(s), replays={sum(1 for r in results if 'idempotent-replayed' in r.headers)}")

    c.park(lot, {"vehicleType": "TRUCK"})                       # fill the single truck slot
    full = c.park(lot, {"vehicleType": "TRUCK"}, key="truck-1")
    check("failures are not stored: LOT_FULL with a key", full.status == 409 and full.body["code"] == "LOT_FULL")
    victim = svc_first_truck(svc, lot)
    c.call("DELETE", f"/v1/lots/{lot}/tickets/{victim}")        # a slot frees up
    retry = c.park(lot, {"vehicleType": "TRUCK"}, key="truck-1")
    check("...so the same key succeeds on retry once a slot is free", retry.status == 201)

    print("   -- pay: a key is required, and it replays the original payment")
    t = c.park(lot).body["id"]
    path = f"/v1/lots/{lot}/tickets/{t}/payments"
    nokey = c.call("POST", path, {"method": "CARD"})
    check("no key on pay -> 400 IDEMPOTENCY_KEY_REQUIRED", nokey.status == 400 and nokey.body["code"] == "IDEMPOTENCY_KEY_REQUIRED")
    p1 = c.call("POST", path, {"method": "CARD"}, {"Idempotency-Key": "pay-A"})
    p2 = c.call("POST", path, {"method": "CARD"}, {"Idempotency-Key": "pay-A"})
    check("same key twice -> same payment id, charged once",
          p1.status == p2.status == 201 and p1.body["id"] == p2.body["id"] and len(svc.payments_for(t)) == 1,
          f"{p1.body['id']}, payments recorded: {len(svc.payments_for(t))}")
    p3 = c.call("POST", path, {"method": "CARD"}, {"Idempotency-Key": "pay-B"})
    check("a NEW key on a paid ticket -> 409 ALREADY_PAID (state guard, but the client gets no receipt)",
          p3.status == 409 and p3.body["code"] == "ALREADY_PAID" and len(svc.payments_for(t)) == 1)
    check("Location of the payment resolves", c.call("GET", p1.headers["location"]).body == p1.body)
    forged = c.call("POST", path, {"method": "CARD", "amount": 1}, {"Idempotency-Key": "pay-C"})
    check("client cannot supply the amount: 422 on `amount`", forged.status == 422 and forged.body["errors"][0]["field"] == "amount")


def svc_first_truck(svc: ps.ParkingService, lot: str) -> str:
    items, _ = svc.tickets_page(lot, 100)
    return next(t.id for t in items if t.vehicle_type == "TRUCK")


def lifecycle(c: Client):
    print("\n== 4. Status codes along the park -> pay -> unpark lifecycle")
    lot = "L-FLOW"
    t = c.park(lot).body["id"]
    base = f"/v1/lots/{lot}/tickets/{t}"
    early = c.call("POST", base + "/exit")
    check("exit before paying -> 409 TICKET_NOT_PAID (valid request, wrong state)", early.status == 409 and early.body["code"] == "TICKET_NOT_PAID")
    c.call("POST", base + "/payments", {"method": "UPI"}, {"Idempotency-Key": "flow-1"})
    freed = c.free(lot)
    done = c.call("POST", base + "/exit")
    check("exit after paying -> 200, status EXITED, slot freed", done.status == 200 and done.body["status"] == "EXITED" and c.free(lot) == freed + 1)
    again = c.call("POST", base + "/exit")
    check("exit again -> 409 ALREADY_EXITED", again.status == 409 and again.body["code"] == "ALREADY_EXITED")
    voided = c.call("DELETE", base)
    check("cannot void a settled ticket -> 409 TICKET_NOT_VOIDABLE", voided.status == 409 and voided.body["code"] == "TICKET_NOT_VOIDABLE")


def pagination(c: Client):
    print("\n== 7. Pagination: offset vs cursor")

    def fill(lot, n):
        ids = [c.park(lot).body["id"] for _ in range(n)]
        return ids, {tid: f"t{i + 1}" for i, tid in enumerate(ids)}

    def show(page, names):
        return " ".join(names.get(i["id"], "NEW") for i in page.body["items"])

    # offset + a new ticket between page 1 and page 2
    ids, names = fill("L-OFFSET", 7)
    p1 = c.page("L-OFFSET", "limit=3&offset=0")
    c.park("L-OFFSET")
    p2 = c.page("L-OFFSET", "limit=3&offset=3")
    dup = {i["id"] for i in p1.body["items"]} & {i["id"] for i in p2.body["items"]}
    check("OFFSET + insert between pages -> an item appears twice", len(dup) == 1,
          f"page1 [{show(p1, names)}]  page2 [{show(p2, names)}]  duplicate: {[names[d] for d in dup]}")

    # offset + a delete between page 1 and page 2
    ids, names = fill("L-DELETE", 7)
    p1 = c.page("L-DELETE", "limit=3&offset=0")
    c.call("DELETE", f"/v1/lots/L-DELETE/tickets/{ids[5]}")          # t6, which is on page 1
    p2 = c.page("L-DELETE", "limit=3&offset=3")
    seen = {i["id"] for i in p1.body["items"]} | {i["id"] for i in p2.body["items"]}
    skipped = [names[i] for i in ids[3:6] if i not in seen]          # t4..t6 range minus the deleted one
    check("OFFSET + delete between pages -> an item is skipped", names[ids[3]] in skipped,
          f"page1 [{show(p1, names)}]  page2 [{show(p2, names)}]  skipped: t4 (t6 deleted)")

    # cursor, same two disturbances
    ids, names = fill("L-CURSOR", 7)
    p1 = c.page("L-CURSOR", "limit=3")
    c.park("L-CURSOR")                                               # insert
    c.call("DELETE", f"/v1/lots/L-CURSOR/tickets/{ids[5]}")          # delete t6
    seen, token, pages = [i["id"] for i in p1.body["items"]], p1.body["nextCursor"], [show(p1, names)]
    while token and len(pages) < 10:                                 # bounded: a broken server must fail, not hang
        page = c.page("L-CURSOR", f"limit=3&cursor={token}")
        seen += [i["id"] for i in page.body["items"]]
        pages.append(show(page, names))
        token = page.body["nextCursor"]
    expected = list(reversed(ids[:4]))                               # t4..t1: everything older than page 1's last item
    check("CURSOR + insert + delete between pages -> no duplicate, no skip",
          seen[3:] == expected and len(seen) == len(set(seen)), "pages: " + " | ".join(f"[{p}]" for p in pages))
    check("last page has nextCursor = null", page.body["nextCursor"] is None)
    check("list response is an object, not a bare array", isinstance(p1.body, dict) and set(p1.body) == {"items", "nextCursor"})

    for label, query in [("limit=0", "limit=0"), ("limit=101", "limit=101"), ("garbage cursor", "cursor=zzz"),
                         ("cursor + offset", f"cursor={p1.body['nextCursor']}&offset=1"), ("typo'd parameter", "limt=5")]:
        r = c.page("L-LIMITS", query)
        check(f"{label} -> 422", r.status == 422, r.body["errors"][0]["code"] if r.body.get("errors") else "")


def versions(c_ok: Client, svc: ps.ParkingService):
    print("\n== 8. Versioning: v1 and v2 over one domain; compatible vs breaking changes")
    t1 = c_ok.park("L-VER").body
    t2 = c_ok.call("GET", f"/v2/lots/L-VER/tickets/{t1['id']}")
    r1 = c_ok.call("GET", f"/v1/lots/L-VER/tickets/{t1['id']}")
    check("same ticket through /v1 and /v2", t1["id"] == t2.body["id"] and r1.body == t1)
    check("v1 fee is a bare number", t1["fee"] == 40.0, repr(t1["fee"]))
    check("v2 fee is {amount, currency} in minor units", t2.body["fee"] == {"amount": 4000, "currency": "INR"}, json.dumps(t2.body["fee"]))
    check("v1 carries Sunset, v2 does not", r1.headers.get("sunset") == api_mod.V1_SUNSET and "sunset" not in t2.headers, r1.headers.get("sunset", ""))
    check("v2 Location stays in v2", c_ok.park("L-VER", version="v2").headers["location"].startswith("/v2/"))


class ContractBroken(Exception):
    pass


def v1_consumer(ticket: dict):
    """A client written against the v1 contract: it reads only what v1 promises, and ignores the rest."""
    if not isinstance(ticket.get("id"), str):
        raise ContractBroken("id must be a string")
    if ticket.get("status") not in ("ACTIVE", "PAID", "EXITED"):
        raise ContractBroken(f"unknown status {ticket.get('status')!r}")
    fee = ticket.get("fee")
    if isinstance(fee, bool) or not isinstance(fee, (int, float)):
        raise ContractBroken(f"fee must be a number, got {fee!r}")
    return ticket["id"], ticket["status"], fee


def evolution():
    print("\n== 8. The same v1 consumer against three servers")
    for mode, expect_ok in [(None, True), ("additive", True), ("breaking", False)]:
        svc = ps.ParkingService({"L1": {"CAR": 5}})
        with running(svc, evolution=mode) as c:
            body = c.park("L1").body
            try:
                v1_consumer(body)
                outcome = "reads fine"
            except ContractBroken as e:
                outcome = f"ContractBroken: {e}"
            extra = sorted(set(body) - {"id", "lotId", "vehicleType", "plate", "status", "enteredAt", "fee"})
            check(f"v1 server evolution={mode!s:8}: consumer {outcome}", (outcome == "reads fine") == expect_ok,
                  f"extra fields: {extra}" if extra else "")
    ok = {"id": "tk_1", "status": "PAID", "fee": 40.0}
    try:
        v1_consumer({**ok, "status": "OVERSTAY"})
        raised = False
    except ContractBroken:
        raised = True
    check("a NEW ENUM VALUE in a response breaks a strict consumer too (looks additive, is not)", raised)


def concurrency(c: Client):
    print("\n== 5. Never oversell: 8 concurrent parks for one TRUCK slot")
    with ThreadPoolExecutor(8) as pool:
        codes = sorted(pool.map(lambda _: c.park("L-RACE", {"vehicleType": "TRUCK"}).status, range(8)))
    check("exactly one 201, the rest 409", codes == [201] + [409] * 7, str(codes))


def curl(*args: str) -> str:
    out = subprocess.run(["curl", "-s", "-i", *args], capture_output=True, text=True, timeout=10).stdout
    skip = ("server:", "date:", "content-length:")
    return "\n".join("       | " + line.rstrip() for line in out.splitlines() if not line.lower().startswith(skip))


def curl_transcript(port: int):
    print("\n== curl transcript (what the README shows)")
    base = f"http://127.0.0.1:{port}"
    park = ["-X", "POST", f"{base}/v1/lots/L1/tickets", "-H", "Content-Type: application/json",
            "-H", "Idempotency-Key: demo-1", "-d", '{"vehicleType":"CAR","plate":"ka01ab1234"}']
    first, second = curl(*park), curl(*park)
    print("     $ curl -i -X POST .../v1/lots/L1/tickets -H 'Idempotency-Key: demo-1' -d '{...}'   (run twice)")
    print(first)
    print("     (second run, same key)")
    print("\n".join(line for line in second.splitlines() if "Idempotent-Replayed" in line or "HTTP/" in line))
    check("curl: 201 then a replay of the same ticket", "201" in first and "Idempotent-Replayed: true" in second
          and json.loads(first.splitlines()[-1][9:])["id"] == json.loads(second.splitlines()[-1][9:])["id"])
    bad = curl("-X", "POST", f"{base}/v1/lots/L1/tickets", "-H", "Content-Type: application/json",
               "-d", '{"vehicleType":"SPACESHIP","status":"PAID"}')
    print("     $ curl -i -X POST .../v1/lots/L1/tickets -d '{\"vehicleType\":\"SPACESHIP\",\"status\":\"PAID\"}'")
    print(bad)
    check("curl: 422 problem+json with field errors", "422" in bad and "application/problem+json" in bad and "UNKNOWN_FIELD" in bad)


def standalone():
    print("\n== standalone: python3 -I http_api.py 0")
    proc = subprocess.Popen([sys.executable, "-I", os.path.join(HERE, "http_api.py"), "0"],
                            stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
    try:
        ready, _, _ = select.select([proc.stdout], [], [], 8)
        line = proc.stdout.readline().strip() if ready else ""
        check("starts and announces its URL", line.startswith("listening on http://127.0.0.1:"), line)
        if line:
            out = curl(line.split()[-1] + "/v1/lots/L1/availability")
            check("curl against the standalone process: 200", "HTTP/1.0 200" in out)
    finally:
        proc.terminate()
        proc.wait(5)
    check("standalone process stopped", proc.poll() is not None)


def main() -> int:
    svc = ps.ParkingService(LOTS)
    with running(svc) as c:
        print(f"service listening on 127.0.0.1:{c.port} (ephemeral port, stopped at the end)")
        resources_and_shapes(c)
        validation_and_errors(c, svc)
        idempotency(c, svc)
        lifecycle(c)
        pagination(c)
        versions(c, svc)
        concurrency(c)
        curl_transcript(c.port)
    evolution()
    standalone()
    print(f"\n{'ALL CHECKS PASSED' if not FAILED else 'FAILED: ' + '; '.join(FAILED)}")
    return 1 if FAILED else 0


if __name__ == "__main__":
    sys.exit(main())
