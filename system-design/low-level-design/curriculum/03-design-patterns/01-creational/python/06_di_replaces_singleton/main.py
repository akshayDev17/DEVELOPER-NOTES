"""When dependency injection replaces Singleton and Factory.

Port of ../../java/06_di_replaces_singleton/Main.java. Needs Python 3.12+.

A Singleton bundles two jobs: (1) there is exactly one instance, (2) anyone can reach it from
anywhere. DI keeps job 1 by WIRING (main creates one and passes it around) and drops job 2.

Part 1, Singleton -> injected single instance
  WRONG FIRST DESIGN  ParkingLot.get_instance() is reached from inside the gates. State leaks
                      between "tests".
  THE FIX             the gates take a lot in their constructor. One lot in production, a
                      fresh lot per test.

Part 2, Factory -> injected collaborator, and where the factory stays
  WRONG FIRST DESIGN  the exit flow calls ReceiptSenderFactory.create(kind) internally. A test
                      cannot see what was sent.
  THE FIX             the exit flow takes a ReceiptSender. Chosen once at startup, replaced by
                      a recorder in tests.
  Stays               when the object is made per call with runtime data (a Vehicle per arriving
                      car), inject the factory itself.

PYTHON DETAIL
    * Python lets you "fix" the Before design in a test by monkeypatching the class attribute
      or module global (unittest.mock.patch). That works, which is exactly why the hidden
      dependency survives in Python code; injection makes it visible and patch-free.
    * ReceiptSender is a typing.Protocol: RecordingSender satisfies it by shape, with no
      inheritance. Java needs `implements`.
    * Idiomatic: a class is already a factory. SensorGate(Vehicle) injects the constructor
      itself; any Callable[[str], Vehicle] works, so no Factory class is needed.

Run:  python3 main.py
"""
from collections.abc import Callable
from dataclasses import dataclass
from typing import ClassVar, Protocol
from unittest.mock import patch


# ---------------------------------------------------------------- Part 1

class Before:
    class ParkingLot:
        """Global, mutable, reachable from anywhere."""
        _instance: ClassVar["Before.ParkingLot | None"] = None

        def __init__(self) -> None:
            self._occupied: set[str] = set()

        @classmethod
        def get_instance(cls) -> "Before.ParkingLot":
            if cls._instance is None:
                cls._instance = cls()
            return cls._instance

        def park(self, spot: str) -> bool:
            if spot in self._occupied:
                return False
            self._occupied.add(spot)
            return True

    class EntryGate:
        def admit(self, spot: str) -> bool:
            return Before.ParkingLot.get_instance().park(spot)           # hidden dependency


class After:
    class ParkingLot:
        def __init__(self) -> None:
            self._occupied: set[str] = set()

        def park(self, spot: str) -> bool:
            if spot in self._occupied:
                return False
            self._occupied.add(spot)
            return True

    class EntryGate:
        def __init__(self, lot: "After.ParkingLot") -> None:             # visible dependency
            self._lot = lot

        def admit(self, spot: str) -> bool:
            return self._lot.park(spot)


# ---------------------------------------------------------------- Part 2

class ReceiptSender(Protocol):
    def send(self, to: str, text: str) -> None: ...


class SmsSender:
    def send(self, to: str, text: str) -> None:
        pass                                                             # real gateway call


class RecordingSender:
    def __init__(self) -> None:
        self.sent: list[str] = []

    def send(self, to: str, text: str) -> None:
        self.sent.append(f"{to}: {text}")


class ReceiptSenderFactory:
    @staticmethod
    def create(kind: str) -> ReceiptSender:
        if kind == "SMS":
            return SmsSender()
        raise ValueError(f"unknown sender {kind}")


class BeforeExit:
    def exit(self, driver: str, plate: str) -> str:
        sender = ReceiptSenderFactory.create("SMS")      # chosen inside; the test can only get a real SMS sender
        sender.send(driver, f"receipt for {plate}")
        return plate


class AfterExit:
    def __init__(self, sender: ReceiptSender) -> None:
        self._sender = sender

    def exit(self, driver: str, plate: str) -> str:
        self._sender.send(driver, f"receipt for {plate}")
        return plate


@dataclass(frozen=True)
class Vehicle:
    plate: str


class SensorGate:
    """The factory stays: a Vehicle is created per call, from runtime data. Inject the factory, not a Vehicle."""

    def __init__(self, vehicle_factory: Callable[[str], Vehicle]) -> None:
        self._vehicle_factory = vehicle_factory

    def on_sensor_read(self, plate: str) -> Vehicle:
        return self._vehicle_factory(plate)


def check(condition: bool, message: str) -> None:
    if not condition:
        raise AssertionError(message)


def main() -> None:
    # Part 1, before: "test A" parks A1; "test B" expects a fresh lot and does not get one
    check(Before.EntryGate().admit("A1"), "before: test A parks A1")
    test_b_sees_fresh_lot = Before.EntryGate().admit("A1")
    print(f"before: test B can park A1 in a fresh lot? {test_b_sees_fresh_lot} (state leaked from test A)")
    check(not test_b_sees_fresh_lot, "before: the singleton leaked state across tests")

    # Python only: patching the class attribute gives a test a fresh lot, with no injection (the dependency stays hidden)
    with patch.object(Before.ParkingLot, "_instance", None):
        check(Before.EntryGate().admit("A1"), "python: patch.object resets the singleton inside the with-block")

    # Part 1, after: each test builds its own lot
    check(After.EntryGate(After.ParkingLot()).admit("A1"), "after: test A")
    check(After.EntryGate(After.ParkingLot()).admit("A1"), "after: test B is isolated")

    # Production wiring: "one lot" is a decision made in ONE place (the composition root), not enforced by the class
    the_lot = After.ParkingLot()
    north, south = After.EntryGate(the_lot), After.EntryGate(the_lot)
    check(north.admit("B7") and not south.admit("B7"), "after: two gates share one lot by wiring, so B7 cannot be sold twice")

    # Part 2
    check(BeforeExit().exit("+91-98", "KA01AB1234") == "KA01AB1234", "before: runs, but sent nothing we can inspect")
    recorder = RecordingSender()
    AfterExit(recorder).exit("+91-98", "KA01AB1234")
    check(recorder.sent == ["+91-98: receipt for KA01AB1234"], "after: the test sees exactly what was sent")

    gate = SensorGate(Vehicle)                                           # the class itself is the factory
    check(gate.on_sensor_read("X1") is not gate.on_sensor_read("X1"), "factory stays: a new Vehicle per reading")

    print("06_di_replaces_singleton: all checks passed")


if __name__ == "__main__":
    main()
