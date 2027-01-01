"""Problem: ../../../problems/05_parking_spot_lifecycle.md   (main idea: POLYMORPHISM OVER STATE + COMPOSITION)

WRONG FIRST DESIGN (two of them)
    A) enum State + `if self.state == RESERVED: ... elif ...` inside reserve(), park(),
       leave(), cancel(), ... Five states x six operations = a 30-cell table
       smeared across six methods.
    B) `class ReservedSpot(ParkingSpot)`, `class OccupiedSpot(ParkingSpot)`.
       An object cannot change its class at runtime, so "becoming occupied" would
       mean replacing the spot object and fixing every reference to it.

WHY IT HURTS
    The behaviour changes over time while the object (and its identity) stays the
    same. Neither an if-chain nor subclassing models "same object, different
    behaviour now".

THE FIX
    The spot holds a state OBJECT (composition) and forwards every operation to it
    (polymorphism). Each state class is one column of the table. A transition is
    "swap the held object", done through one method that also keeps the audit log.
    Unlisted operations inherit a default that raises, so a state only writes the
    operations it actually allows.

FOLLOW-UP
    Charging (new state) + audit log (one place: _to). Existing states are not
    re-read. The one honest edit: Occupied gains start_charging(), because that
    is the only way into the new state.
"""
from __future__ import annotations

from dataclasses import dataclass

from typing import Protocol


class Clock(Protocol):
    def now(self) -> float: ...


class FakeClock:
    def __init__(self, start: float = 0.0) -> None:
        self._t = start

    def now(self) -> float:
        return self._t

    def advance(self, seconds: float) -> None:
        self._t += seconds


RESERVATION_SECONDS = 5 * 60


@dataclass(frozen=True)
class Vehicle:
    plate: str
    driver: str


class IllegalTransition(Exception):
    def __init__(self, op: str, state: str, detail: str = "") -> None:
        suffix = f" ({detail})" if detail else ""
        super().__init__(f"{op} not allowed in {state}{suffix}")


class SpotState:
    """Default for every operation is 'not allowed'. States override what they allow."""

    name = "?"

    def reserve(self, spot: ParkingSpot, driver: str) -> None:
        raise IllegalTransition("reserve", self.name)

    def park(self, spot: ParkingSpot, vehicle: Vehicle) -> None:
        raise IllegalTransition("park", self.name)

    def leave(self, spot: ParkingSpot) -> float:
        raise IllegalTransition("leave", self.name)

    def cancel(self, spot: ParkingSpot) -> None:
        raise IllegalTransition("cancel", self.name)

    def mark_out_of_service(self, spot: ParkingSpot) -> None:
        raise IllegalTransition("mark_out_of_service", self.name)

    def restore(self, spot: ParkingSpot) -> None:
        raise IllegalTransition("restore", self.name)

    def start_charging(self, spot: ParkingSpot) -> None:        # follow-up
        raise IllegalTransition("start_charging", self.name)

    def stop_charging(self, spot: ParkingSpot) -> None:         # follow-up
        raise IllegalTransition("stop_charging", self.name)

    def on_tick(self, spot: ParkingSpot) -> None:
        """Time-driven transitions (only Reserved has one)."""


class Available(SpotState):
    name = "Available"

    def reserve(self, spot, driver):
        spot._to(Reserved(driver, spot.clock.now()))

    def park(self, spot, vehicle):
        spot._to(Occupied(vehicle, spot.clock.now()))

    def mark_out_of_service(self, spot):
        spot._to(OutOfService())


class Reserved(SpotState):
    name = "Reserved"

    def __init__(self, holder: str, since: float) -> None:
        self.holder, self.since = holder, since

    def park(self, spot, vehicle):
        if vehicle.driver != self.holder:
            raise IllegalTransition("park", self.name, f"held for {self.holder}")
        spot._to(Occupied(vehicle, spot.clock.now()))

    def cancel(self, spot):
        spot._to(Available())

    def on_tick(self, spot):
        if spot.clock.now() - self.since >= RESERVATION_SECONDS:
            spot._to(Available())


class Occupied(SpotState):
    name = "Occupied"

    def __init__(self, vehicle: Vehicle, since: float) -> None:
        self.vehicle, self.since = vehicle, since

    def leave(self, spot):
        minutes = (spot.clock.now() - self.since) / 60
        spot._to(Available())
        return minutes

    def start_charging(self, spot):                              # follow-up: the one edit
        spot._to(Charging(self.vehicle, self.since))


class OutOfService(SpotState):
    name = "OutOfService"

    def restore(self, spot):
        spot._to(Available())


class Charging(SpotState):                                       # follow-up: new state, new class
    name = "Charging"

    def __init__(self, vehicle: Vehicle, since: float) -> None:
        self.vehicle, self.since = vehicle, since

    def stop_charging(self, spot):
        spot._to(Occupied(self.vehicle, self.since))


class ParkingSpot:
    def __init__(self, clock: Clock) -> None:
        self.clock = clock
        self._state: SpotState = Available()
        self.audit: list[tuple[float, str, str]] = []            # follow-up: (time, from, to)

    def _to(self, new_state: SpotState) -> None:
        self.audit.append((self.clock.now(), self._state.name, new_state.name))
        self._state = new_state

    @property
    def state_name(self) -> str:
        self._state.on_tick(self)
        return self._state.name

    def reserve(self, driver: str) -> None:
        self._state.on_tick(self); self._state.reserve(self, driver)

    def park(self, vehicle: Vehicle) -> None:
        self._state.on_tick(self); self._state.park(self, vehicle)

    def leave(self) -> float:
        self._state.on_tick(self); return self._state.leave(self)

    def cancel(self) -> None:
        self._state.on_tick(self); self._state.cancel(self)

    def mark_out_of_service(self) -> None:
        self._state.on_tick(self); self._state.mark_out_of_service(self)

    def restore(self) -> None:
        self._state.on_tick(self); self._state.restore(self)

    def start_charging(self) -> None:
        self._state.on_tick(self); self._state.start_charging(self)

    def stop_charging(self) -> None:
        self._state.on_tick(self); self._state.stop_charging(self)


def expect_error(action) -> str:
    try:
        action()
    except IllegalTransition as e:
        return str(e)
    raise AssertionError("expected IllegalTransition")


if __name__ == "__main__":
    clock = FakeClock()
    spot = ParkingSpot(clock)
    alice_car, bob_car = Vehicle("KA-01", "alice"), Vehicle("KA-02", "bob")

    assert spot.state_name == "Available"
    spot.reserve("alice")
    assert spot.state_name == "Reserved"
    assert expect_error(lambda: spot.park(bob_car)) == "park not allowed in Reserved (held for alice)"
    assert "mark_out_of_service" in expect_error(spot.mark_out_of_service)
    spot.park(alice_car)
    assert spot.state_name == "Occupied"
    clock.advance(600)
    assert spot.leave() == 10.0
    assert spot.state_name == "Available"

    # reservation expires on its own
    spot.reserve("carol")
    clock.advance(RESERVATION_SECONDS)
    assert spot.state_name == "Available"

    # a few illegal operations from the table
    assert "leave not allowed in Available" == expect_error(spot.leave)
    assert "restore not allowed in Available" == expect_error(spot.restore)
    spot.mark_out_of_service()
    assert "reserve not allowed in OutOfService" == expect_error(lambda: spot.reserve("dave"))
    spot.restore()

    # follow-up: charging, and the audit log recorded every transition
    spot.park(bob_car)
    spot.start_charging()
    assert "leave not allowed in Charging" == expect_error(spot.leave)
    spot.stop_charging()
    spot.leave()
    transitions = [(a, b) for _, a, b in spot.audit]
    assert transitions[-4:] == [("Available", "Occupied"), ("Occupied", "Charging"),
                                ("Charging", "Occupied"), ("Occupied", "Available")]

    print("05_parking_spot_lifecycle: all checks passed")
