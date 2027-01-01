#!/usr/bin/env python3
"""Runnable proofs for README.md (Architecture 1: Schema Design).

    python3 -I demo.py

Every claim the README makes about behaviour is one `check(...)` line below.
In-memory SQLite databases only; nothing is written to disk.
Needs SQLite >= 3.37 (STRICT tables). Section numbers match the README.
"""
import random
import sqlite3
import sys
from datetime import datetime, timedelta
from pathlib import Path

HERE = Path(__file__).resolve().parent
failures: list[str] = []


# ---------------------------------------------------------------- helpers

def check(claim: str, ok: bool) -> None:
    print(("  PASS  " if ok else "  FAIL  ") + claim)
    if not ok:
        failures.append(claim)


def connect() -> sqlite3.Connection:
    """New in-memory DB. Autocommit; foreign keys ON (SQLite: off by default, per connection)."""
    conn = sqlite3.connect(":memory:", isolation_level=None)
    conn.execute("PRAGMA foreign_keys = ON")
    return conn


def error_of(conn: sqlite3.Connection, sql: str, params=()) -> str | None:
    """Run one statement; return the error text, or None if it succeeded."""
    try:
        conn.execute(sql, params)
        return None
    except sqlite3.Error as e:
        return f"{type(e).__name__}: {e}"


def fails_with(conn: sqlite3.Connection, kind: str, sql: str, params=()) -> bool:
    """True if the statement is rejected AND the error text names `kind` (e.g. 'CHECK', 'UNIQUE', 'FOREIGN KEY')."""
    err = error_of(conn, sql, params)
    return err is not None and kind in err


def scalar(conn: sqlite3.Connection, sql: str, params=()):
    return conn.execute(sql, params).fetchone()[0]


def plan(conn: sqlite3.Connection, sql: str, params=()) -> str:
    return " | ".join(row[3] for row in conn.execute("EXPLAIN QUERY PLAN " + sql, params))


def vm_steps(conn: sqlite3.Connection, sql: str, params=()) -> int:
    """Count SQLite virtual-machine instructions: a deterministic 'work done' number (not wall time)."""
    n = 0

    def tick() -> int:
        nonlocal n
        n += 1
        return 0  # 0 = keep going

    conn.set_progress_handler(tick, 1)
    conn.execute(sql, params).fetchall()
    conn.set_progress_handler(None, 0)
    return n


def db_bytes(conn: sqlite3.Connection) -> int:
    return scalar(conn, "PRAGMA page_count") * scalar(conn, "PRAGMA page_size")


def sql_parts(filename: str) -> dict[str, str]:
    """Split normalisation.sql on its '-- ==== PART name ====' markers."""
    parts: dict[str, list[str]] = {}
    current = None
    for line in (HERE / filename).read_text().splitlines():
        if line.startswith("-- ==== PART "):
            current = line.split()[3]
            parts[current] = []
        elif current:
            parts[current].append(line)
    return {name: "\n".join(lines) for name, lines in parts.items()}


def parking_db(seed_data: bool = True) -> sqlite3.Connection:
    conn = connect()
    conn.executescript((HERE / "schema.sql").read_text())
    if seed_data:
        conn.executescript("""
            INSERT INTO spot_type VALUES ('COMPACT',3000),('LARGE',6000),('MOTORBIKE',1000),('EV',9000);
            INSERT INTO lot(name) VALUES ('Central');
            INSERT INTO floor(lot_id, floor_no) VALUES (1,0),(1,1);          -- floor_id 1, 2
            INSERT INTO spot(floor_id, spot_no, spot_type, charger_kw) VALUES
                (1,1,'COMPACT',NULL),(1,2,'COMPACT',NULL),                   -- spot_id 1, 2 on floor 1
                (2,1,'LARGE',NULL),(2,2,'EV',7.4);                           -- spot_id 3, 4 on floor 2
            INSERT INTO vehicle(plate, vehicle_type, owner_name) VALUES
                ('KA01AB1234','CAR','Asha'),('KA05XY9999','TRUCK','Ravi'),('MH12ZZ0001','BIKE','Meera');
        """)
    return conn


def open_ticket(conn: sqlite3.Connection, vehicle_id: int, spot_id: int, ts: str) -> int:
    rate = scalar(conn, "SELECT hourly_rate_cents FROM spot JOIN spot_type USING (spot_type) WHERE spot_id = ?",
                  (spot_id,))
    return conn.execute(
        "INSERT INTO ticket(vehicle_id, spot_id, entry_ts, rate_cents_applied) VALUES (?,?,?,?)",
        (vehicle_id, spot_id, ts, rate)).lastrowid


def close_ticket(conn: sqlite3.Connection, ticket_id: int, ts: str, amount_cents: int) -> None:
    conn.execute("UPDATE ticket SET exit_ts = ?, amount_cents = ? WHERE ticket_id = ?", (ts, amount_cents, ticket_id))


# ---------------------------------------------------------------- [1] + [2] ER, cardinality, keys

def demo_er_and_keys() -> None:
    print("\n[1] Cardinality as constraints")
    db = parking_db()
    check("lot with ZERO floors is accepted: an FK enforces 'child has a parent', not 'parent has >= 1 child'",
          error_of(db, "INSERT INTO lot(name) VALUES ('Empty lot')") is None)

    db.execute("INSERT INTO season_pass(vehicle_id, valid_until) VALUES (1, '2027-01-31')")
    err = error_of(db, "INSERT INTO season_pass(vehicle_id, valid_until) VALUES (1, '2027-02-28')")
    check("1:1 (0..1) = FK + UNIQUE on the FK column: a second pass for the same vehicle is rejected",
          err is not None and "UNIQUE" in err)
    loose = connect()
    loose.executescript("CREATE TABLE pass(pass_id INTEGER PRIMARY KEY, vehicle_id INTEGER NOT NULL);"
                        "INSERT INTO pass(vehicle_id) VALUES (1);")
    check("the same FK WITHOUT the UNIQUE is silently 1:N: a second pass for vehicle 1 is accepted",
          error_of(loose, "INSERT INTO pass(vehicle_id) VALUES (1)") is None)
    check("...and a vehicle with no pass is fine (the optional side)",
          scalar(db, "SELECT count(*) FROM vehicle WHERE vehicle_id NOT IN (SELECT vehicle_id FROM season_pass)") == 2)

    t1 = open_ticket(db, 1, 1, "2026-12-01 09:00:00")
    close_ticket(db, t1, "2026-12-01 10:00:00", 3000)
    t2 = open_ticket(db, 1, 2, "2026-12-02 09:00:00")
    close_ticket(db, t2, "2026-12-02 10:00:00", 3000)
    t3 = open_ticket(db, 2, 1, "2026-12-03 09:00:00")
    close_ticket(db, t3, "2026-12-03 10:00:00", 3000)
    check("M:N vehicle-spot over time lives in ticket: one vehicle -> 2 spots, one spot -> 2 vehicles",
          scalar(db, "SELECT count(DISTINCT spot_id) FROM ticket WHERE vehicle_id = 1") == 2
          and scalar(db, "SELECT count(DISTINCT vehicle_id) FROM ticket WHERE spot_id = 1") == 2)

    print("\n[2] Surrogate vs natural keys")
    nat = connect()
    nat.executescript("""
        CREATE TABLE vehicle(plate TEXT NOT NULL PRIMARY KEY, owner TEXT);
        CREATE TABLE ticket(ticket_id INTEGER PRIMARY KEY, plate TEXT NOT NULL REFERENCES vehicle(plate));
        INSERT INTO vehicle VALUES ('KA01A81234', 'Asha');            -- gate camera read B as 8
        INSERT INTO ticket(plate) VALUES ('KA01A81234'), ('KA01A81234'), ('KA01A81234');
    """)
    err = error_of(nat, "UPDATE vehicle SET plate = 'KA01AB1234' WHERE plate = 'KA01A81234'")
    check("natural PK: correcting the mis-read plate is refused while tickets reference it",
          err is not None and "FOREIGN KEY" in err)

    cas = connect()
    cas.executescript("""
        CREATE TABLE vehicle(plate TEXT NOT NULL PRIMARY KEY, owner TEXT);
        CREATE TABLE ticket(ticket_id INTEGER PRIMARY KEY,
                            plate TEXT NOT NULL REFERENCES vehicle(plate) ON UPDATE CASCADE);
        INSERT INTO vehicle VALUES ('KA01A81234', 'Asha');
        INSERT INTO ticket(plate) VALUES ('KA01A81234'), ('KA01A81234'), ('KA01A81234');
        UPDATE vehicle SET plate = 'KA01AB1234' WHERE plate = 'KA01A81234';
    """)
    check("natural PK + ON UPDATE CASCADE: works, but rewrites every child row (3 here)",
          scalar(cas, "SELECT count(*) FROM ticket WHERE plate = 'KA01AB1234'") == 3)

    cur = db.execute("UPDATE vehicle SET plate = 'KA01AB9999' WHERE vehicle_id = 1")
    check("surrogate PK: the same correction touches exactly ONE row; tickets still point at the vehicle",
          cur.rowcount == 1
          and scalar(db, "SELECT count(*) FROM ticket t JOIN vehicle v USING (vehicle_id) "
                         "WHERE v.plate = 'KA01AB9999'") == 2)

    sur = connect()
    sur.execute("CREATE TABLE v(vehicle_id INTEGER PRIMARY KEY, plate TEXT NOT NULL)")
    sur.execute("INSERT INTO v(plate) VALUES ('KA01AB1234')")
    check("surrogate key WITHOUT a UNIQUE natural key: the same plate gets two identities",
          error_of(sur, "INSERT INTO v(plate) VALUES ('KA01AB1234')") is None)
    err = error_of(db, "INSERT INTO vehicle(plate, vehicle_type) VALUES ('KA01AB9999', 'CAR')")
    check("surrogate key + UNIQUE(plate): duplicate plate rejected", err is not None and "UNIQUE" in err)
    err = error_of(db, "INSERT INTO vehicle(plate, vehicle_type) VALUES ('ka01ab0001', 'CAR')")
    check("UNIQUE compares bytes, so the schema also forces one canonical case (CHECK plate = upper(plate))",
          err is not None and "CHECK" in err)

    reuse, auto = connect(), connect()
    reuse.execute("CREATE TABLE r(id INTEGER PRIMARY KEY)")
    auto.execute("CREATE TABLE a(id INTEGER PRIMARY KEY AUTOINCREMENT)")
    for conn, table in ((reuse, "r"), (auto, "a")):
        conn.execute(f"INSERT INTO {table} DEFAULT VALUES")
        conn.execute(f"INSERT INTO {table} DEFAULT VALUES")
        conn.execute(f"DELETE FROM {table} WHERE id = 2")
    check("SQLite INTEGER PRIMARY KEY: the id of a deleted LAST row is handed out again",
          reuse.execute("INSERT INTO r DEFAULT VALUES").lastrowid == 2)
    check("...AUTOINCREMENT never reuses it",
          auto.execute("INSERT INTO a DEFAULT VALUES").lastrowid == 3)


# ---------------------------------------------------------------- [3] normalisation

def demo_normalisation() -> None:
    parts = sql_parts("normalisation.sql")

    print("\n[3a] 1NF: a list in a column")
    db = connect()
    db.executescript(parts["1nf"])
    wrong = {r[0] for r in db.execute("SELECT ticket_id FROM ticket_bad WHERE payment_methods LIKE '%CARD%'")}
    check("LIKE '%CARD%' on a list column also matches GIFTCARD (tickets 1 and 2 returned, only 1 is right)",
          wrong == {1, 2})
    db.execute("INSERT INTO ticket_bad VALUES (4, 'BITCOIN')")
    err = error_of(db, "INSERT INTO ticket_payment VALUES (4, 'BITCOIN')")
    check("one-row-per-method: the CHECK now guards every element; the list column could not", err is not None)
    db.executescript("INSERT INTO ticket_payment VALUES (1,'CARD'),(1,'UPI'),(2,'CASH'),(3,'UPI');")
    check("...and the predicate is exact (= 'CARD' returns only ticket 1)",
          [r[0] for r in db.execute("SELECT ticket_id FROM ticket_payment WHERE method = 'CARD'")] == [1])

    print("\n[3b] 2NF/3NF: anomalies in the flat table, then the decomposition")
    db = connect()
    db.executescript(parts["flat"] + parts["3nf"])
    join_all = """SELECT st.plate, st.entry_ts, st.exit_ts, v.owner_name, v.owner_phone, st.spot_id,
                         sp.floor_no, sp.spot_type, t.hourly_rate_cents
                    FROM stay st JOIN vehicle v USING (plate) JOIN spot sp USING (spot_id)
                    JOIN spot_type t USING (spot_type)"""
    lost = db.execute(f"SELECT * FROM flat_record EXCEPT {join_all}").fetchall()
    extra = db.execute(f"{join_all} EXCEPT SELECT * FROM flat_record").fetchall()
    check("decomposition is LOSSLESS: joining the four tables gives back exactly the 6 flat rows",
          not lost and not extra and scalar(db, "SELECT count(*) FROM flat_record") == 6)

    # --- update anomalies, same operation on both designs
    db.execute("UPDATE flat_record SET owner_phone = '90000-99999' WHERE plate = 'KA01AB1234' AND exit_ts IS NULL")
    check("UPDATE anomaly (2NF): phone changed on the open ticket only -> plate KA01AB1234 now has 2 phone numbers",
          scalar(db, "SELECT count(DISTINCT owner_phone) FROM flat_record WHERE plate = 'KA01AB1234'") == 2)
    db.execute("UPDATE flat_record SET hourly_rate_cents = 3500 WHERE spot_id = 11")
    check("UPDATE anomaly (3NF): COMPACT rate raised via spot 11 only -> COMPACT now has 2 rates",
          scalar(db, "SELECT count(DISTINCT hourly_rate_cents) FROM flat_record WHERE spot_type = 'COMPACT'") == 2)
    db.execute("UPDATE vehicle SET owner_phone = '90000-99999' WHERE plate = 'KA01AB1234'")
    db.execute("UPDATE spot_type SET hourly_rate_cents = 3500 WHERE spot_type = 'COMPACT'")
    check("normalised: each of those is ONE row, so there is one answer",
          scalar(db, "SELECT count(*) FROM vehicle WHERE owner_phone = '90000-99999'") == 1
          and scalar(db, "SELECT count(*) FROM spot_type WHERE hourly_rate_cents = 3500") == 1)

    # --- insert anomaly
    err = error_of(db, "INSERT INTO flat_record(plate, entry_ts, owner_name, owner_phone, spot_id, floor_no, "
                       "spot_type, hourly_rate_cents) VALUES (NULL, NULL, '', '', 31, 3, 'EV', 9000)")
    check("INSERT anomaly: a new EV spot cannot be recorded until a vehicle parks there (key columns NOT NULL)",
          err is not None and "NOT NULL" in err)
    db.executescript("INSERT INTO spot_type VALUES ('EV', 9000); INSERT INTO spot VALUES (31, 3, 'EV');")
    check("normalised: the spot is recorded with no vehicle at all",
          scalar(db, "SELECT count(*) FROM spot WHERE spot_id = 31") == 1)

    # --- delete anomaly: erase one customer's tickets
    db.execute("DELETE FROM flat_record WHERE plate = 'KA05XY9999'")
    check("DELETE anomaly: erasing Ravi's tickets also erases the only record that spot 21 is LARGE at 6000",
          scalar(db, "SELECT count(*) FROM flat_record WHERE spot_type = 'LARGE'") == 0)
    db.execute("DELETE FROM stay WHERE plate = 'KA05XY9999'")
    check("normalised: the same erase leaves spot 21 and the LARGE rate intact",
          scalar(db, "SELECT hourly_rate_cents FROM spot JOIN spot_type USING (spot_type) WHERE spot_id = 21") == 6000)

    print("\n[3c] BCNF: a rule that is not a key, and the dependency BCNF can lose")
    db = connect()
    db.executescript(parts["bcnf"])

    def verdicts(label, first, second_same_attendant, second_same_slot):
        """Run both bad scenarios against one design; True = the bad row was REJECTED."""
        for sql in first:
            db.execute(sql)
        a = error_of(db, second_same_attendant) is not None
        b = error_of(db, second_same_slot) is not None
        return label, a, b

    db.executescript("INSERT INTO b_attendant VALUES ('Ravi', 2), ('Meera', 2);")
    db.executescript("INSERT INTO c_attendant VALUES ('Ravi', 2), ('Meera', 2);")
    rows = [
        verdicts("A 3NF single table", ["INSERT INTO a_roster VALUES ('MORNING', 2, 'Ravi')"],
                 "INSERT INTO a_roster VALUES ('EVENING', 3, 'Ravi')",
                 "INSERT INTO a_roster VALUES ('MORNING', 2, 'Meera')"),
        verdicts("B textbook BCNF", ["INSERT INTO b_roster VALUES ('MORNING', 'Ravi')"],
                 "INSERT INTO b_attendant VALUES ('Ravi', 3)",
                 "INSERT INTO b_roster VALUES ('MORNING', 'Meera')"),
        verdicts("C BCNF + guard", ["INSERT INTO c_roster VALUES ('MORNING', 'Ravi', 2)"],
                 "INSERT INTO c_roster VALUES ('EVENING', 'Ravi', 3)",
                 "INSERT INTO c_roster VALUES ('MORNING', 'Meera', 2)"),
    ]
    for label, rejects_two_floors, rejects_two_on_slot in rows:
        print(f"        {label:20} Ravi on 2 floors rejected: {rejects_two_floors!s:5}   "
              f"2 attendants on floor 2 morning rejected: {rejects_two_on_slot}")
    a, b, c = rows
    check("A (3NF, not BCNF): 'attendant -> floor' is not enforced, Ravi gets two floors", a[1] is False and a[2] is True)
    check("B (BCNF): Ravi can have one floor, BUT the 'one attendant per floor per shift' FD is lost",
          b[1] is True and b[2] is False)
    check("C (BCNF + UNIQUE + composite FK): both rules enforced", c[1] is True and c[2] is True)


# ---------------------------------------------------------------- [4] denormalise on purpose

RECONCILE = """
    SELECT f.floor_id, f.occupied_count, COALESCE(x.n, 0) AS actual
      FROM floor f
      LEFT JOIN (SELECT s.floor_id, count(*) AS n FROM ticket t JOIN spot s USING (spot_id)
                  WHERE t.exit_ts IS NULL GROUP BY s.floor_id) x USING (floor_id)
     WHERE f.occupied_count <> COALESCE(x.n, 0)"""


def demo_denormalise() -> None:
    print("\n[4] Denormalise on purpose: floor.occupied_count")
    db = parking_db()
    before = db.total_changes
    t1 = open_ticket(db, 1, 1, "2026-12-09 09:00:00")      # floor 1
    t2 = open_ticket(db, 2, 3, "2026-12-09 09:05:00")      # floor 2
    check("counter is maintained by triggers: both floors show 1",
          db.execute("SELECT occupied_count FROM floor ORDER BY floor_id").fetchall() == [(1,), (1,)])
    check("write cost: one open = 2 row changes (the ticket + the counter), not 1",
          db.total_changes - before == 4)
    close_ticket(db, t1, "2026-12-09 10:00:00", 3000)
    check("closing decrements it", scalar(db, "SELECT occupied_count FROM floor WHERE floor_id = 1") == 0)
    check("reconcile query is empty while every write path is covered", db.execute(RECONCILE).fetchall() == [])

    db.execute("UPDATE ticket SET spot_id = 1 WHERE ticket_id = ?", (t2,))   # moves the open ticket floor 2 -> 1
    drift = db.execute(RECONCILE).fetchall()
    check("a write path NO trigger covers (moving an open ticket) makes the copy drift on both floors",
          len(drift) == 2)
    db.execute("UPDATE floor SET occupied_count = (SELECT count(*) FROM ticket t JOIN spot s USING (spot_id) "
               "WHERE t.exit_ts IS NULL AND s.floor_id = floor.floor_id)")
    check("recomputing from the source of truth repairs it (the source stays normalised)",
          db.execute(RECONCILE).fetchall() == [])

    db.execute("DELETE FROM ticket WHERE ticket_id = ?", (t2,))
    check("deleting an open ticket is covered by the third trigger", db.execute(RECONCILE).fetchall() == [])

    # snapshot vs duplicate
    db.execute("UPDATE spot_type SET hourly_rate_cents = 3500 WHERE spot_type = 'COMPACT'")
    check("snapshot is NOT denormalisation: a closed ticket keeps the rate that was charged (3000)",
          scalar(db, "SELECT rate_cents_applied FROM ticket WHERE ticket_id = ?", (t1,)) == 3000)


# ---------------------------------------------------------------- [5] constraints

def demo_constraints() -> None:
    print("\n[5] Constraints as the schema's invariants")
    # --- the double-booking story, interleaved by hand (this reproduces the ORDER of events, not real threads)
    naive = connect()
    naive.execute("CREATE TABLE ticket(ticket_id INTEGER PRIMARY KEY, spot_id INT NOT NULL, "
                  "vehicle_id INT NOT NULL, entry_ts TEXT NOT NULL, exit_ts TEXT)")
    free_a = scalar(naive, "SELECT count(*) FROM ticket WHERE spot_id = 42 AND exit_ts IS NULL") == 0   # gate A checks
    free_b = scalar(naive, "SELECT count(*) FROM ticket WHERE spot_id = 42 AND exit_ts IS NULL") == 0   # gate B checks
    naive.execute("INSERT INTO ticket(spot_id, vehicle_id, entry_ts) VALUES (42, 1, '2026-12-09 09:00:00')")
    naive.execute("INSERT INTO ticket(spot_id, vehicle_id, entry_ts) VALUES (42, 2, '2026-12-09 09:00:01')")
    check("check-then-insert with no constraint: both gates saw 'free', and 2 open tickets now exist for spot 42",
          free_a and free_b and scalar(naive, "SELECT count(*) FROM ticket WHERE spot_id = 42 AND exit_ts IS NULL") == 2)

    db = parking_db()
    ta = open_ticket(db, 1, 1, "2026-12-09 09:00:00")
    err = error_of(db, "INSERT INTO ticket(vehicle_id, spot_id, entry_ts, rate_cents_applied) "
                       "VALUES (2, 1, '2026-12-09 09:00:01', 3000)")
    check("partial UNIQUE INDEX (spot_id) WHERE exit_ts IS NULL: the second gate's insert fails",
          err is not None and "UNIQUE" in err)
    err = error_of(db, "INSERT INTO ticket(vehicle_id, spot_id, entry_ts, rate_cents_applied) "
                       "VALUES (1, 2, '2026-12-09 09:00:02', 3000)")
    check("same trick per vehicle: one car cannot be inside twice", err is not None and "UNIQUE" in err)
    close_ticket(db, ta, "2026-12-09 10:00:00", 3000)
    check("history is unrestricted: after exit, the spot can be taken again",
          error_of(db, "INSERT INTO ticket(vehicle_id, spot_id, entry_ts, rate_cents_applied) "
                       "VALUES (2, 1, '2026-12-09 10:30:00', 3000)") is None)

    # --- CHECK / NOT NULL / FK
    check("CHECK: exit before entry rejected",
          fails_with(db, "CHECK", "INSERT INTO ticket(vehicle_id, spot_id, entry_ts, exit_ts, rate_cents_applied, "
                                  "amount_cents) VALUES (3, 3, '2026-12-09 10:00:00', '2026-12-09 09:00:00', 6000, 0)"))
    check("CHECK: non-canonical timestamp ('T' separator) rejected, so text order == time order",
          fails_with(db, "CHECK", "INSERT INTO ticket(vehicle_id, spot_id, entry_ts, rate_cents_applied) "
                                  "VALUES (3, 3, '2026-12-09T11:00:00', 6000)"))
    tid = open_ticket(db, 3, 3, "2026-12-09 11:00:00")
    check("CHECK: a ticket cannot be closed without being billed (exit_ts set, amount_cents NULL)",
          fails_with(db, "CHECK", "UPDATE ticket SET exit_ts = '2026-12-09 12:00:00' WHERE ticket_id = ?", (tid,)))
    check("CHECK: EV spot without charger_kw rejected",
          fails_with(db, "CHECK", "INSERT INTO spot(floor_id, spot_no, spot_type) VALUES (1, 9, 'EV')"))
    check("CHECK: non-EV spot with charger_kw rejected",
          fails_with(db, "CHECK", "INSERT INTO spot(floor_id, spot_no, spot_type, charger_kw) "
                                  "VALUES (1, 9, 'COMPACT', 7.4)"))
    check("NOT NULL: ticket without a vehicle rejected",
          fails_with(db, "NOT NULL", "INSERT INTO ticket(spot_id, entry_ts, rate_cents_applied) "
                                     "VALUES (1, '2026-12-09 13:00:00', 0)"))
    check("FK: ticket for a spot that does not exist rejected (vehicle 1 is free, so it is the FK that fires)",
          fails_with(db, "FOREIGN KEY", "INSERT INTO ticket(vehicle_id, spot_id, entry_ts, rate_cents_applied) "
                                        "VALUES (1, 999, '2026-12-09 13:00:00', 0)"))
    check("payment: amount 0 rejected, unknown method rejected",
          fails_with(db, "CHECK", "INSERT INTO payment(ticket_id, method, amount_cents, paid_at) "
                                  "VALUES (?, 'CARD', 0, '2026-12-09 12:00:00')", (tid,))
          and fails_with(db, "CHECK", "INSERT INTO payment(ticket_id, method, amount_cents, paid_at) "
                                      "VALUES (?, 'BITCOIN', 100, '2026-12-09 12:00:00')", (tid,)))
    err = error_of(db, "ALTER TABLE payment DROP CONSTRAINT any_name")
    check("SQLite: a CHECK cannot be altered in place (ALTER ... DROP CONSTRAINT is a syntax error; rebuild the table)",
          err is not None and "syntax error" in err)

    # --- lifetime test -> ON DELETE
    print("    lifetime test -> ON DELETE")
    life = parking_db()
    life.execute("INSERT INTO season_pass(vehicle_id, valid_until) VALUES (3, '2027-01-31')")
    life.execute("UPDATE spot SET reserved_for_vehicle_id = 3 WHERE spot_id = 2")
    life.execute("DELETE FROM vehicle WHERE vehicle_id = 3")
    check("aggregation (nullable FK, SET NULL): deleting the vehicle clears the reservation; the spot survives",
          scalar(life, "SELECT count(*) FROM spot WHERE spot_id = 2 AND reserved_for_vehicle_id IS NULL") == 1)
    check("pass -> vehicle is CASCADE: the pass went with the vehicle",
          scalar(life, "SELECT count(*) FROM season_pass") == 0)

    t = open_ticket(life, 1, 1, "2026-12-09 09:00:00")
    close_ticket(life, t, "2026-12-09 10:00:00", 3000)
    err = error_of(life, "DELETE FROM vehicle WHERE vehicle_id = 1")
    check("association we must keep (ticket -> vehicle, RESTRICT): vehicle with history cannot be deleted",
          err is not None and "FOREIGN KEY" in err)
    counts_before = (scalar(life, "SELECT count(*) FROM floor"), scalar(life, "SELECT count(*) FROM spot"))
    err = error_of(life, "DELETE FROM lot WHERE lot_id = 1")
    counts_after = (scalar(life, "SELECT count(*) FROM floor"), scalar(life, "SELECT count(*) FROM spot"))
    check("composition CASCADE is stopped by a RESTRICT further down: deleting the lot fails as a whole, nothing removed",
          err is not None and counts_before == counts_after == (2, 4))

    clean = parking_db()
    clean.execute("DELETE FROM lot WHERE lot_id = 1")
    check("composition (NOT NULL FK, CASCADE): with no history, deleting the lot removes its floors and spots",
          scalar(clean, "SELECT count(*) FROM floor") == 0 and scalar(clean, "SELECT count(*) FROM spot") == 0)

    # --- SQLite-specific traps
    print("    SQLite-specific traps")
    off = sqlite3.connect(":memory:", isolation_level=None)       # NO pragma: the default
    off.executescript("CREATE TABLE p(id INTEGER PRIMARY KEY); "
                      "CREATE TABLE c(id INTEGER PRIMARY KEY, p_id INTEGER NOT NULL REFERENCES p(id));")
    check("foreign keys are OFF by default: an orphan row is accepted on a fresh connection",
          error_of(off, "INSERT INTO c(p_id) VALUES (12345)") is None)
    off.execute("BEGIN")
    off.execute("PRAGMA foreign_keys = ON")
    check("PRAGMA foreign_keys = ON is silently ignored inside a transaction", scalar(off, "PRAGMA foreign_keys") == 0)
    off.execute("ROLLBACK")
    off.execute("PRAGMA foreign_keys = ON")
    check("...and takes effect outside one", scalar(off, "PRAGMA foreign_keys") == 1)

    loose = connect()
    loose.executescript("CREATE TABLE a(x INTEGER); CREATE TABLE b(x INTEGER) STRICT;")
    loose.execute("INSERT INTO a VALUES ('free')")
    check("type affinity is advisory: INTEGER column stores the text 'free'",
          scalar(loose, "SELECT typeof(x) FROM a") == "text")
    err = error_of(loose, "INSERT INTO b VALUES ('free')")
    check("STRICT table rejects it", err is not None and "cannot store TEXT" in err)

    q = connect()
    q.executescript("CREATE TABLE pk_loose(a TEXT PRIMARY KEY); CREATE TABLE pk_strict(a TEXT PRIMARY KEY) STRICT;")
    check("non-STRICT TEXT PRIMARY KEY accepts NULL (legacy quirk; declare NOT NULL)",
          error_of(q, "INSERT INTO pk_loose VALUES (NULL)") is None)
    check("STRICT PRIMARY KEY rejects NULL", error_of(q, "INSERT INTO pk_strict VALUES (NULL)") is not None)

    n = connect()
    n.executescript("CREATE TABLE c1(x INTEGER CHECK (x >= 0)); CREATE TABLE u1(x INTEGER UNIQUE);")
    check("CHECK passes when the expression is NULL: pair it with NOT NULL", error_of(n, "INSERT INTO c1 VALUES (NULL)") is None)
    n.execute("INSERT INTO u1 VALUES (NULL)")
    check("UNIQUE allows many NULLs", error_of(n, "INSERT INTO u1 VALUES (NULL)") is None)


# ---------------------------------------------------------------- [6] indexes

def build_big_parking_db(n_tickets: int = 20_000) -> sqlite3.Connection:
    """schema.sql + 5 floors x 80 spots, 500 vehicles, n closed tickets, 300 open ones."""
    rng = random.Random(7)
    db = parking_db(seed_data=False)
    fmt = "%Y-%m-%d %H:%M:%S"
    base = datetime(2026, 10, 1)
    db.execute("BEGIN")
    db.executemany("INSERT INTO spot_type VALUES (?,?)", [("COMPACT", 3000), ("LARGE", 6000), ("EV", 9000)])
    db.execute("INSERT INTO lot(name) VALUES ('Big')")
    db.executemany("INSERT INTO floor(lot_id, floor_no) VALUES (1, ?)", [(i,) for i in range(5)])
    spots = []
    for floor_id in range(1, 6):
        for spot_no in range(1, 81):
            kind = "EV" if spot_no % 10 == 0 else ("LARGE" if spot_no % 5 == 0 else "COMPACT")
            spots.append((floor_id, spot_no, kind, 7.4 if kind == "EV" else None))
    db.executemany("INSERT INTO spot(floor_id, spot_no, spot_type, charger_kw) VALUES (?,?,?,?)", spots)
    db.executemany("INSERT INTO vehicle(plate, vehicle_type) VALUES (?, 'CAR')",
                   [(f"KA{i:08d}",) for i in range(1, 501)])
    rows = []
    for i in range(n_tickets):
        entry = base + timedelta(minutes=5 * i)
        hours = rng.randint(1, 5)
        rows.append((rng.randint(1, 500), rng.randint(1, 400), entry.strftime(fmt),
                     (entry + timedelta(hours=hours)).strftime(fmt), 3000, hours * 3000))
    db.executemany("INSERT INTO ticket(vehicle_id, spot_id, entry_ts, exit_ts, rate_cents_applied, amount_cents) "
                   "VALUES (?,?,?,?,?,?)", rows)
    last = base + timedelta(minutes=5 * n_tickets + 600)
    db.executemany("INSERT INTO ticket(vehicle_id, spot_id, entry_ts, rate_cents_applied) VALUES (?,?,?,3000)",
                   [(v, v, (last + timedelta(minutes=v)).strftime(fmt)) for v in range(1, 301)])
    db.executemany("INSERT INTO vehicle(plate, vehicle_type) VALUES (?, 'CAR')",
                   [("KA99999999",), ("KA99999998",)])       # vehicles 501, 502: no tickets, used for the FK-delete test
    db.execute("COMMIT")
    return db


def demo_indexes() -> None:
    print("\n[6] Indexes (plans from EXPLAIN QUERY PLAN; 'steps' = SQLite VM instructions, not wall time)")
    db = build_big_parking_db()
    n = scalar(db, "SELECT count(*) FROM ticket")
    print(f"    {n} tickets, {scalar(db, 'SELECT count(*) FROM ticket WHERE exit_ts IS NULL')} open")
    bytes_before = db_bytes(db)

    q_vehicle = "SELECT * FROM ticket WHERE vehicle_id = ?"
    q_open_vehicle = "SELECT * FROM ticket WHERE vehicle_id = ? AND exit_ts IS NULL"
    p = plan(db, q_vehicle, (42,))
    print(f"    history by vehicle, no index:   {p}")
    check("no usable index for 'all tickets of a vehicle': full SCAN (the partial unique index cannot serve it)",
          p.startswith("SCAN ticket"))
    p2 = plan(db, q_open_vehicle, (42,))
    print(f"    ... plus 'AND exit_ts IS NULL':  {p2}")
    check("a partial index serves only queries whose WHERE implies its predicate",
          "ticket_one_open_per_vehicle" in p2)
    steps_scan = vm_steps(db, q_vehicle, (42,))
    delete_before = vm_steps(db, "DELETE FROM vehicle WHERE vehicle_id = 501")      # no tickets; FK must check the child

    db.executescript((HERE / "indexes.sql").read_text())
    bytes_after = db_bytes(db)
    p = plan(db, q_vehicle, (42,))
    print(f"    history by vehicle, FK index:   {p}")
    check("with ticket_vehicle_idx the plan becomes a SEARCH", p.startswith("SEARCH ticket USING INDEX ticket_vehicle_idx"))
    steps_idx = vm_steps(db, q_vehicle, (42,))
    print(f"    steps: scan {steps_scan}  vs  index {steps_idx}")
    check("the index does >= 20x less work for that lookup", steps_scan >= 20 * steps_idx)

    delete_after = vm_steps(db, "DELETE FROM vehicle WHERE vehicle_id = 502")
    print(f"    parent delete (FK child check) steps: no child index {delete_before}  vs  child index {delete_after}")
    check("an unindexed FK column makes every PARENT delete scan the child table",
          delete_before >= 20 * delete_after)

    # --- composite order
    win = ("2026-11-01 00:00:00", "2026-11-25 00:00:00")           # ~35% of the table by time
    q_window = ("SELECT * FROM ticket {hint} WHERE spot_id = 17 AND entry_ts >= ? AND entry_ts < ?")
    p = plan(db, q_window.format(hint=""), win)
    print(f"    spot history in a window, (spot_id, entry_ts): {p}")
    check("(spot_id, entry_ts): equality column first, then the range -> both bounds are used by the index",
          "ticket_spot_entry_idx (spot_id=? AND entry_ts>? AND entry_ts<?)" in p)
    db.execute("CREATE INDEX alt_entry_spot ON ticket(entry_ts, spot_id)")
    p_alt = plan(db, q_window.format(hint="INDEXED BY alt_entry_spot"), win)
    print(f"    same query forced onto (entry_ts, spot_id):    {p_alt}")
    s_good = vm_steps(db, q_window.format(hint="INDEXED BY ticket_spot_entry_idx"), win)
    s_alt = vm_steps(db, q_window.format(hint="INDEXED BY alt_entry_spot"), win)
    print(f"    steps: (spot_id, entry_ts) {s_good}  vs  (entry_ts, spot_id) {s_alt}")
    check("reversed order only narrows by the range, then filters spot_id row by row: >= 20x more work",
          "(entry_ts>? AND entry_ts<?)" in p_alt and s_alt >= 20 * s_good)

    # --- function on the indexed column
    q_day_fn = "SELECT * FROM ticket WHERE substr(entry_ts, 1, 10) = '2026-11-05'"
    q_day_range = "SELECT * FROM ticket WHERE entry_ts >= '2026-11-05 00:00:00' AND entry_ts < '2026-11-06 00:00:00'"
    p_fn, p_rg = plan(db, q_day_fn), plan(db, q_day_range)
    print(f"    wrap the column in a function: {p_fn}\n    rewrite as a range:            {p_rg}")
    check("a function around the indexed column defeats the index; the equivalent range uses it",
          p_fn.startswith("SCAN ticket") and "alt_entry_spot" in p_rg)
    db.execute("DROP INDEX alt_entry_spot")

    # --- leftmost prefix
    p = plan(db, "SELECT * FROM ticket WHERE entry_ts >= '2026-11-05 00:00:00'")
    print(f"    only the 2nd column of (spot_id, entry_ts): {p}")
    check("leftmost-prefix rule: a query on entry_ts alone cannot use (spot_id, entry_ts)", p.startswith("SCAN ticket"))

    # --- covering
    p_cov = plan(db, "SELECT spot_id, entry_ts FROM ticket WHERE spot_id = 17")
    p_all = plan(db, "SELECT * FROM ticket WHERE spot_id = 17")
    print(f"    covering:     {p_cov}\n    not covering: {p_all}")
    check("selecting only indexed columns -> COVERING INDEX (table rows never read); SELECT * -> plain INDEX",
          "USING COVERING INDEX ticket_spot_entry_idx" in p_cov and "USING INDEX ticket_spot_entry_idx" in p_all)

    # --- prefix search on text
    p_like = plan(db, "SELECT plate FROM vehicle WHERE plate LIKE 'KA0000%'")
    p_rng = plan(db, "SELECT plate FROM vehicle WHERE plate >= 'KA0000' AND plate < 'KA0001'")
    print(f"    prefix with LIKE:  {p_like}\n    prefix as a range: {p_rng}")
    check("prefix search: LIKE 'x%' does not use the default index in SQLite; the equivalent range does (SEARCH)",
          "SEARCH" not in p_like and "SEARCH" in p_rng)

    # --- cost
    growth = bytes_after - bytes_before
    print(f"    database size: {bytes_before:,} B -> {bytes_after:,} B  (+{growth:,} B, +{100 * growth // bytes_before}%) "
          "for 2 secondary indexes")
    check("indexes cost space: the file grew", growth > 0)

    # --- the counter vs the count, on this data
    q_count = ("SELECT count(*) FROM ticket t JOIN spot s USING (spot_id) "
               "WHERE t.exit_ts IS NULL AND s.floor_id = 1")
    q_counter = "SELECT occupied_count FROM floor WHERE floor_id = 1"
    print(f"    count query plan: {plan(db, q_count)}")
    sc, sk = vm_steps(db, q_count), vm_steps(db, q_counter)
    print(f"    steps: COUNT over open tickets {sc}  vs  read the counter {sk}")
    check("measure before denormalising: the plain COUNT already runs off the partial index (cheap); "
          "the counter is cheaper still, but is it worth a trigger list?", sk < sc)


# ---------------------------------------------------------------- [7] object model -> tables

def demo_inheritance_mapping() -> None:
    print("\n[7] Inheritance mapping")
    naive = connect()
    naive.executescript("""
        CREATE TABLE spot(spot_id INTEGER PRIMARY KEY, spot_type TEXT NOT NULL);
        CREATE TABLE ev_spot(spot_id INTEGER PRIMARY KEY REFERENCES spot(spot_id), charger_kw REAL NOT NULL);
        INSERT INTO spot(spot_type) VALUES ('COMPACT');
    """)
    check("table per type, naive FK: an ev_spot row can hang off a COMPACT spot",
          error_of(naive, "INSERT INTO ev_spot VALUES (1, 7.4)") is None)

    guarded = connect()
    guarded.executescript("""
        CREATE TABLE spot(spot_id INTEGER PRIMARY KEY, spot_type TEXT NOT NULL, UNIQUE (spot_id, spot_type));
        CREATE TABLE ev_spot(
            spot_id    INTEGER PRIMARY KEY,
            spot_type  TEXT NOT NULL DEFAULT 'EV' CHECK (spot_type = 'EV'),
            charger_kw REAL NOT NULL CHECK (charger_kw > 0),
            FOREIGN KEY (spot_id, spot_type) REFERENCES spot(spot_id, spot_type));
        INSERT INTO spot(spot_type) VALUES ('COMPACT'), ('EV');
    """)
    check("table per type, discriminator carried in a composite FK: the same insert is rejected",
          error_of(guarded, "INSERT INTO ev_spot(spot_id, charger_kw) VALUES (1, 7.4)") is not None)
    check("...and the right one is accepted", error_of(guarded, "INSERT INTO ev_spot(spot_id, charger_kw) VALUES (2, 7.4)") is None)
    guarded.execute("INSERT INTO spot(spot_type) VALUES ('EV')")
    check("but 'every EV spot HAS an ev_spot row' cannot be declared: a bare EV spot is accepted (the min-1 gap again)",
          scalar(guarded, "SELECT count(*) FROM spot s LEFT JOIN ev_spot e USING (spot_id) "
                          "WHERE s.spot_type = 'EV' AND e.spot_id IS NULL") == 1)


def main() -> int:
    print(f"SQLite {sqlite3.sqlite_version}, Python {sys.version.split()[0]}")
    if sqlite3.sqlite_version_info < (3, 37, 0):
        print("STRICT tables need SQLite >= 3.37; this demo cannot run here.")
        return 2
    demo_er_and_keys()
    demo_normalisation()
    demo_denormalise()
    demo_constraints()
    demo_indexes()
    demo_inheritance_mapping()
    total_failed = len(failures)
    print(f"\n{'ALL CHECKS PASSED' if not total_failed else str(total_failed) + ' CHECK(S) FAILED'}")
    for f in failures:
        print("  FAILED:", f)
    return 1 if total_failed else 0


if __name__ == "__main__":
    sys.exit(main())
