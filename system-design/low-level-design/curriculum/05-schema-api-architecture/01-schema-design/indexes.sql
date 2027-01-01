-- Secondary indexes. Added AFTER demo.py shows a SCAN in the query plan for a real query,
-- never "just in case". Each one costs space and slows every write to ticket.

-- FK column. The partial unique indexes in schema.sql cannot serve "all tickets of vehicle V".
CREATE INDEX ticket_vehicle_idx ON ticket(vehicle_id);

-- Composite: equality column first, range column second.
-- Serves:  WHERE spot_id = ?                          (leftmost prefix)
--          WHERE spot_id = ? AND entry_ts >= ? ...    (equality, then range)
-- Does NOT serve  WHERE entry_ts >= ?  alone.
CREATE INDEX ticket_spot_entry_idx ON ticket(spot_id, entry_ts);
