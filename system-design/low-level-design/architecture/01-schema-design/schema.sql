-- Parking-lot schema (SQLite). STRICT tables need SQLite >= 3.37.
-- Load with:  sqlite3 :memory: < schema.sql      (or conn.executescript(...) in demo.py)
--
-- SQLite-specific: foreign keys are OFF by default and the setting is per connection.
-- Run PRAGMA foreign_keys = ON on EVERY connection you open (a no-op inside a transaction).
PRAGMA foreign_keys = ON;

-- ---------------------------------------------------------------- reference data
-- Closed, rarely-changing set with an attribute (the rate) -> a lookup table, not a CHECK list.
-- A new spot type is an INSERT, not an ALTER (same idea as OCP in ../../SOLID/README.md).
CREATE TABLE spot_type (
  spot_type         TEXT    NOT NULL PRIMARY KEY,
  hourly_rate_cents INTEGER NOT NULL CHECK (hourly_rate_cents >= 0)
) STRICT;

-- ---------------------------------------------------------------- composition chain
-- lot -> floor -> spot: the part cannot outlive the whole, so NOT NULL FK + ON DELETE CASCADE.
CREATE TABLE lot (
  lot_id INTEGER PRIMARY KEY,                       -- surrogate key
  name   TEXT NOT NULL UNIQUE CHECK (length(name) > 0)   -- natural key kept as UNIQUE
) STRICT;

CREATE TABLE floor (
  floor_id       INTEGER PRIMARY KEY,
  lot_id         INTEGER NOT NULL REFERENCES lot(lot_id) ON DELETE CASCADE,
  floor_no       INTEGER NOT NULL CHECK (floor_no >= 0),
  -- DELIBERATE DENORMALISATION: derivable from open tickets, kept for an O(1) read.
  -- Written only by the triggers at the bottom of this file. Reconcile query is in demo.py.
  -- Shown for its mechanics and costs. On the demo data a plain COUNT is already cheap (demo.py [6]),
  -- so measurement alone would NOT justify it here; keep it only when yours does.
  occupied_count INTEGER NOT NULL DEFAULT 0 CHECK (occupied_count >= 0),
  UNIQUE (lot_id, floor_no)                         -- natural key of a floor
) STRICT;

-- ---------------------------------------------------------------- vehicle
CREATE TABLE vehicle (
  vehicle_id   INTEGER PRIMARY KEY,
  -- natural key. UNIQUE compares bytes, so force one canonical form (upper case) with a CHECK.
  plate        TEXT NOT NULL UNIQUE CHECK (plate = upper(plate) AND length(plate) BETWEEN 4 AND 12),
  vehicle_type TEXT NOT NULL CHECK (vehicle_type IN ('BIKE', 'CAR', 'TRUCK')),   -- closed set, no attributes -> CHECK
  owner_name   TEXT
) STRICT;

-- 0..1 : a vehicle has at most one pass. 1:1 = FK + UNIQUE on the FK column.
CREATE TABLE season_pass (
  pass_id     INTEGER PRIMARY KEY,
  vehicle_id  INTEGER NOT NULL UNIQUE REFERENCES vehicle(vehicle_id) ON DELETE CASCADE,
  valid_until TEXT NOT NULL CHECK (date(valid_until) = valid_until)
) STRICT;

-- ---------------------------------------------------------------- spot (single-table inheritance)
-- EV spots carry charger_kw; every other type has NULL there. The CHECK is what makes the NULLs safe.
CREATE TABLE spot (
  spot_id    INTEGER PRIMARY KEY,
  floor_id   INTEGER NOT NULL REFERENCES floor(floor_id) ON DELETE CASCADE,       -- composition
  spot_no    INTEGER NOT NULL CHECK (spot_no > 0),
  spot_type  TEXT    NOT NULL REFERENCES spot_type(spot_type),                    -- default: NO ACTION
  charger_kw REAL    CHECK (charger_kw > 0),
  -- aggregation: a reserved vehicle does not belong to the spot. Nullable FK; the vehicle
  -- outlives the link, and deleting the vehicle only clears it.
  reserved_for_vehicle_id INTEGER REFERENCES vehicle(vehicle_id) ON DELETE SET NULL,
  UNIQUE (floor_id, spot_no),                                                     -- natural key of a spot
  CHECK ((spot_type = 'EV') = (charger_kw IS NOT NULL))
) STRICT;

-- ---------------------------------------------------------------- ticket = the M:N between vehicle and spot over time
-- A record that must be kept: RESTRICT (deleting a vehicle or spot that has history is refused).
CREATE TABLE ticket (
  ticket_id          INTEGER PRIMARY KEY,
  vehicle_id         INTEGER NOT NULL REFERENCES vehicle(vehicle_id) ON DELETE RESTRICT,
  spot_id            INTEGER NOT NULL REFERENCES spot(spot_id)       ON DELETE RESTRICT,
  -- SQLite has no date type. ISO-8601 text sorts correctly; the CHECK rejects non-canonical text.
  entry_ts           TEXT    NOT NULL CHECK (datetime(entry_ts) = entry_ts),
  exit_ts            TEXT             CHECK (datetime(exit_ts)  = exit_ts),
  -- SNAPSHOT, not duplication: the rate that was charged for THIS ticket. If spot_type's rate
  -- changes later, this old fact must NOT change (see "denormalise on purpose").
  rate_cents_applied INTEGER NOT NULL CHECK (rate_cents_applied >= 0),
  amount_cents       INTEGER          CHECK (amount_cents >= 0),
  CHECK (exit_ts IS NULL OR exit_ts > entry_ts),
  CHECK ((exit_ts IS NULL) = (amount_cents IS NULL))          -- billed exactly when closed
) STRICT;

-- The invariant that stops double-booking: at most ONE OPEN ticket per spot, and per vehicle.
-- Partial unique indexes: history (closed tickets) is unrestricted.
CREATE UNIQUE INDEX ticket_one_open_per_spot    ON ticket(spot_id)    WHERE exit_ts IS NULL;
CREATE UNIQUE INDEX ticket_one_open_per_vehicle ON ticket(vehicle_id) WHERE exit_ts IS NULL;

-- 0..n payments per ticket (split payments). Money is never silently deleted: RESTRICT.
CREATE TABLE payment (
  payment_id   INTEGER PRIMARY KEY,
  ticket_id    INTEGER NOT NULL REFERENCES ticket(ticket_id) ON DELETE RESTRICT,
  method       TEXT    NOT NULL CHECK (method IN ('CARD', 'UPI', 'CASH')),
  amount_cents INTEGER NOT NULL CHECK (amount_cents > 0),
  paid_at      TEXT    NOT NULL CHECK (datetime(paid_at) = paid_at)
) STRICT;

-- ---------------------------------------------------------------- triggers that maintain floor.occupied_count
-- This list IS the cost of the denormalisation: every write path that can change "open tickets
-- per floor" needs one. Covered: open a ticket, close it, delete an open one.
-- NOT covered on purpose: moving an open ticket to another spot (demo.py shows the drift).
CREATE TRIGGER ticket_opened AFTER INSERT ON ticket WHEN NEW.exit_ts IS NULL
BEGIN
  UPDATE floor SET occupied_count = occupied_count + 1
   WHERE floor_id = (SELECT floor_id FROM spot WHERE spot_id = NEW.spot_id);
END;

CREATE TRIGGER ticket_closed AFTER UPDATE OF exit_ts ON ticket
WHEN OLD.exit_ts IS NULL AND NEW.exit_ts IS NOT NULL
BEGIN
  UPDATE floor SET occupied_count = occupied_count - 1
   WHERE floor_id = (SELECT floor_id FROM spot WHERE spot_id = NEW.spot_id);
END;

CREATE TRIGGER ticket_open_deleted AFTER DELETE ON ticket WHEN OLD.exit_ts IS NULL
BEGIN
  UPDATE floor SET occupied_count = occupied_count - 1
   WHERE floor_id = (SELECT floor_id FROM spot WHERE spot_id = OLD.spot_id);
END;
