"""
Is the repo's own Python parking lot (../../../01-solid-principles/parking_lot) safe with two gates?

ParkingLot.park() is check-then-act:   slot = strategy.find_slot(...)   <- CHECK  (is a slot unoccupied?)
                                       ticket = Ticket(vehicle, slot)   (a few calls happen here)
                                       slot.park(vehicle)               <- ACT    (mark it occupied)

This script races two gates for ONE slot, ROUNDS times, and REPORTS how often both got a ticket for it.
It reads the SOLID module's code without modifying it (no bytecode is written there).

Races are nondeterministic: nothing here asserts that a double allocation happens.

Run:  python3 parking_lot_race.py
"""
import contextlib
import io
import os
import sys
import threading

sys.dont_write_bytecode = True                      # keep the SOLID folder free of __pycache__
SOLID_LOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "..", "01-solid-principles", "parking_lot")
sys.path.insert(0, os.path.normpath(SOLID_LOT))

from models.floor import ParkingFloor              # noqa: E402
from models.slot import ParkingSlot                # noqa: E402
from models.vehicle import Car, VehicleType        # noqa: E402
from services.parking_lot import ParkingLot        # noqa: E402
from services.parking_strategy import NearestSlotStrategy  # noqa: E402

ROUNDS = 20_000


def one_slot_lot() -> ParkingLot:
    slot = ParkingSlot(slot_id="S1", distance_from_entry=1, slot_type=VehicleType.CAR)
    return ParkingLot([ParkingFloor("F1", [slot])], NearestSlotStrategy())


def race(rounds: int) -> int:
    lots = [one_slot_lot() for _ in range(rounds)]
    tickets = [[None, None] for _ in range(rounds)]
    line_up = threading.Barrier(2)

    def gate(me: int) -> None:
        car = Car(f"CAR-{me}")
        for r in range(rounds):
            line_up.wait()
            tickets[r][me] = lots[r].park(car)

    threads = [threading.Thread(target=gate, args=(g,)) for g in range(2)]
    with contextlib.redirect_stdout(io.StringIO()):   # park() prints a line per call
        for t in threads:
            t.start()
        for t in threads:
            t.join()
    return sum(1 for a, b in tickets if a is not None and b is not None)


if __name__ == "__main__":
    print(f"python {sys.version.split()[0]}, GIL enabled: {getattr(sys, '_is_gil_enabled', lambda: True)()}")
    for attempt in range(3):
        both = race(ROUNDS)
        print(f"run {attempt + 1}: both gates got a ticket for the single slot in {both} of {ROUNDS} rounds")
        if attempt == 0 and both == 0:
            print("  (did NOT reproduce in this run; that is luck, not safety)")
