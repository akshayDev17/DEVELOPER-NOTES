"""Port of java/Composition.java.

Reuse by inheritance vs reuse by composition: count the vehicles that come through an entry gate.
Python dispatches dynamically on EVERY method call, so the fragile base class bites exactly
as in Java.

Run:  python3 composition.py
"""
from abc import ABC, abstractmethod
from typing import Protocol


class Parkable(ABC):
    @abstractmethod
    def assign(self, vehicle: str) -> None: ...


class RegularSpot(Parkable):
    def __init__(self) -> None:
        self.vehicle = None

    def assign(self, vehicle: str) -> None:
        self.vehicle = vehicle


class EvSpot(RegularSpot):
    def assign(self, vehicle: str) -> None:
        super().assign(vehicle)
        print("charging")


class Admitting(Protocol):
    def admit(self, spot: Parkable, vehicle: str) -> None: ...

    def admit_all(self, arrivals: list) -> None: ...


class EntryGate:
    """The class being reused. Note: admit_all() is implemented by calling self.admit() (a private detail)."""

    def admit(self, spot: Parkable, vehicle: str) -> None:
        spot.assign(vehicle)

    def admit_all(self, arrivals: list) -> None:
        for spot, vehicle in arrivals:
            self.admit(spot, vehicle)     # self-use: calls self.admit(), which a subclass may override


class InheritedCountingGate(EntryGate):
    """INHERITANCE: counts entries by overriding admit() and admit_all()."""

    def __init__(self) -> None:
        self._entries = 0

    @property
    def entries(self) -> int:             # read-only: no setter
        return self._entries

    def admit(self, spot: Parkable, vehicle: str) -> None:
        self._entries += 1
        super().admit(spot, vehicle)

    def admit_all(self, arrivals: list) -> None:
        self._entries += len(arrivals)
        super().admit_all(arrivals)       # calls self.admit(), the override: counts AGAIN


class CountingGate:
    """COMPOSITION: holds a gate and delegates. The held gate never calls back into this wrapper."""

    def __init__(self, inner: Admitting) -> None:
        self._inner = inner
        self._entries = 0

    @property
    def entries(self) -> int:             # read-only: no setter
        return self._entries

    def admit(self, spot: Parkable, vehicle: str) -> None:
        self._entries += 1
        self._inner.admit(spot, vehicle)

    def admit_all(self, arrivals: list) -> None:
        self._entries += len(arrivals)
        self._inner.admit_all(arrivals)   # calls inner.admit(), NOT self.admit()


if __name__ == "__main__":
    arriving = [(RegularSpot(), "KA-01"), (EvSpot(), "KA-02"), (RegularSpot(), "KA-03")]

    by_inheritance = InheritedCountingGate()
    by_inheritance.admit_all(arriving)
    print(f"inheritance: entries = {by_inheritance.entries}  (expected 3)")

    by_composition = CountingGate(EntryGate())
    by_composition.admit_all(arriving)
    print(f"composition: entries = {by_composition.entries}  (expected 3)")
