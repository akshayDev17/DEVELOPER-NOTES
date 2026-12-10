"""Why Factory Method: per-product handling forces an OCP violation into a registry's shared method.

The registry design (After A) is easy to think of: one object, a dict of creators, an `admit()`.
It stays honest as long as every product is handled the same way. The moment ONE product needs
its own handling -- an EV needs a battery certificate, a truck needs a weight declaration -- the
handling has to go somewhere, and the registry has only one place to put it: `admit()` itself.
Every new product's rule is then an edit to that shared method. That is the OCP violation.

Factory Method (After B) has a seam for exactly that: the per-product handling is an abstract
hook next to the creation hook, in the class that owns the product. A new product is one new
class; `admit()` is never reopened.

Two smaller things this file also shows:
  * registration is per-kind knowledge that has to live in each product's module, so the list of
    modules is a second thing to keep correct -- and forgetting an entry is a runtime failure
  * `register()` takes an enum member, not a string: a foreign type is rejected on the spot
    (`Registry.register` raises), which is where a wire format gets parsed into the type

Run:  python3 per_kind_rules.py
"""
from abc import ABC, abstractmethod
from collections.abc import Callable
from dataclasses import dataclass
from enum import Enum
from typing import final, override


class VehicleType(Enum):
    BIKE = "BIKE"
    CAR = "CAR"
    TRUCK = "TRUCK"
    EV = "EV"
    SCOOTER = "SCOOTER"                # added after admit() was first written


@dataclass(frozen=True)
class Arrival:
    """What the lane sees: the plate plus whatever each kind needs."""

    plate: str
    battery_cert: str | None = None    # EV
    weight_kg: int = 0                 # TRUCK
    helmet: bool = False               # BIKE, and SCOOTER once someone remembers


@dataclass(frozen=True)
class Vehicle(ABC):
    plate: str

    @property
    @abstractmethod
    def kind(self) -> VehicleType: ...


@dataclass(frozen=True)
class Bike(Vehicle):
    helmet: bool = False

    @property
    @override
    def kind(self) -> VehicleType:
        return VehicleType.BIKE


@dataclass(frozen=True)
class Car(Vehicle):
    @property
    @override
    def kind(self) -> VehicleType:
        return VehicleType.CAR


@dataclass(frozen=True)
class Truck(Vehicle):
    weight_kg: int = 0

    @property
    @override
    def kind(self) -> VehicleType:
        return VehicleType.TRUCK


@dataclass(frozen=True)
class EvCar(Vehicle):
    battery_cert: str | None = None

    @property
    @override
    def kind(self) -> VehicleType:
        return VehicleType.EV


@dataclass(frozen=True)
class Scooter(Vehicle):
    helmet: bool = False

    @property
    @override
    def kind(self) -> VehicleType:
        return VehicleType.SCOOTER


# ---------------------------------------------------------------------------------------------
# AFTER A: one shared object. Each kind's module registers it; the handling lives in admit().
# ---------------------------------------------------------------------------------------------
class Registry:
    def __init__(self) -> None:
        self._creators: dict[VehicleType, Callable[[Arrival], Vehicle]] = {}

    def register(self, kind: VehicleType, creator: Callable[[Arrival], Vehicle]) -> "Registry":
        if not isinstance(kind, VehicleType):
            raise ValueError(f"unknown foreign vehicle type: {kind!r}")   # the strict check
        self._creators[kind] = creator
        return self

    def admit(self, kind: VehicleType, arrival: Arrival) -> Vehicle:
        if not arrival.plate.strip():
            raise ValueError("plate required")
        # ---- THE OCP VIOLATION: every product's special handling is an edit to this method ----
        if kind is VehicleType.EV and not arrival.battery_cert:
            raise ValueError("EV needs a battery certificate")
        elif kind is VehicleType.TRUCK and not 0 < arrival.weight_kg <= 12_000:
            raise ValueError("truck needs a weight declaration (1..12000 kg)")
        elif kind is VehicleType.BIKE and not arrival.helmet:
            raise ValueError("bike needs a helmet")
        # SCOOTER needs a helmet too -- but it was added after these lines were written
        return self._creators[kind](arrival)                # KeyError if its module was not wired


# ---- one module per kind: the product and its registration travel together ------------------
# The registration is correct inside each module. What no module can guarantee is that the
# wiring collects them all -- that is the second fragility of After A.
def register_bike(registry: Registry) -> None:              # vehicles/bike.py
    registry.register(VehicleType.BIKE, lambda a: Bike(a.plate, a.helmet))


def register_car(registry: Registry) -> None:               # vehicles/car.py
    registry.register(VehicleType.CAR, lambda a: Car(a.plate))


def register_truck(registry: Registry) -> None:             # vehicles/truck.py
    registry.register(VehicleType.TRUCK, lambda a: Truck(a.plate, a.weight_kg))


def register_ev(registry: Registry) -> None:                # vehicles/ev.py
    registry.register(VehicleType.EV, lambda a: EvCar(a.plate, a.battery_cert))


def register_scooter(registry: Registry) -> None:           # vehicles/scooter.py
    registry.register(VehicleType.SCOOTER, lambda a: Scooter(a.plate, a.helmet))


# ---------------------------------------------------------------------------------------------
# AFTER B: the per-kind handling is a hook beside the creation hook, in the product's own class.
# ---------------------------------------------------------------------------------------------
class EntryGate(ABC):
    @final
    def admit(self, arrival: Arrival) -> Vehicle:
        if not arrival.plate.strip():
            raise ValueError("plate required")
        self.validate(arrival)                              # the seam After A does not have
        return self.create_vehicle(arrival)

    @abstractmethod
    def validate(self, arrival: Arrival) -> None: ...       # abstract: a kind cannot skip it

    @abstractmethod
    def create_vehicle(self, arrival: Arrival) -> Vehicle: ...


class BikeGate(EntryGate):
    @override
    def validate(self, arrival: Arrival) -> None:
        if not arrival.helmet:
            raise ValueError("bike needs a helmet")

    @override
    def create_vehicle(self, arrival: Arrival) -> Vehicle:
        return Bike(arrival.plate, arrival.helmet)


class CarGate(EntryGate):
    @override
    def validate(self, arrival: Arrival) -> None:
        return None                                          # nothing extra

    @override
    def create_vehicle(self, arrival: Arrival) -> Vehicle:
        return Car(arrival.plate)


class TruckGate(EntryGate):
    @override
    def validate(self, arrival: Arrival) -> None:
        if not 0 < arrival.weight_kg <= 12_000:
            raise ValueError("truck needs a weight declaration (1..12000 kg)")

    @override
    def create_vehicle(self, arrival: Arrival) -> Vehicle:
        return Truck(arrival.plate, arrival.weight_kg)


class EvGate(EntryGate):
    @override
    def validate(self, arrival: Arrival) -> None:
        if not arrival.battery_cert:
            raise ValueError("EV needs a battery certificate")

    @override
    def create_vehicle(self, arrival: Arrival) -> Vehicle:
        return EvCar(arrival.plate, arrival.battery_cert)


class ScooterGate(EntryGate):
    """The fifth kind: one new class. `admit()` above is not reopened."""

    @override
    def validate(self, arrival: Arrival) -> None:
        if not arrival.helmet:
            raise ValueError("scooter needs a helmet")

    @override
    def create_vehicle(self, arrival: Arrival) -> Vehicle:
        return Scooter(arrival.plate, arrival.helmet)


class ForgotRuleGate(EntryGate):
    """'Forgetting' in After B: the class cannot be instantiated at all."""

    @override
    def create_vehicle(self, arrival: Arrival) -> Vehicle:
        return Scooter(arrival.plate)


def expect_error[E: BaseException](exc_type: type[E], fn: Callable[[], object]) -> E:
    try:
        fn()
    except exc_type as error:
        return error
    raise AssertionError(f"expected {exc_type.__name__}")


def main() -> None:
    # ---- registration is strict about the type, and about being collected --------------------
    error = expect_error(ValueError, lambda: Registry().register("EV", Car))  # type: ignore[arg-type]
    print(f"register('EV')          -> {error}")
    error = expect_error(ValueError, lambda: Registry().register(None, Car))  # type: ignore[arg-type]
    print(f"register(None)          -> {error}")

    registry = Registry()
    for module in (register_bike, register_car, register_truck, register_ev):
        module(registry)
    print("wired                    -> BIKE, CAR, TRUCK, EV (each by its own module)")
    error = expect_error(KeyError, lambda: registry.admit(VehicleType.SCOOTER, Arrival("KA01SC1")))
    print(f"unwired module           -> {type(error).__name__}: {error}  (only when that kind arrives)")
    register_scooter(registry)

    # ---- the rules work for the kinds admit() was written for --------------------------------
    error = expect_error(ValueError, lambda: registry.admit(VehicleType.EV, Arrival("KA01EV1")))
    print(f"registry: EV, no cert    -> {error}")
    error = expect_error(ValueError, lambda: registry.admit(VehicleType.BIKE, Arrival("KA01BK1")))
    print(f"registry: bike, no helmet-> {error}")

    # ---- and the OCP violation: the rule for a later kind is nobody's ------------------------
    scooter = registry.admit(VehicleType.SCOOTER, Arrival("KA01SC2"))
    print(f"registry: scooter, no helmet -> ADMITTED as {scooter.kind.name}: admit() predates scooters")
    print("          adding that rule means editing admit(), which every other kind already lives in")

    # ---- After B: same requirement, one class, admit() untouched -----------------------------
    error = expect_error(ValueError, lambda: ScooterGate().admit(Arrival("KA01SC3")))
    print(f"gate: scooter, no helmet -> {error}")
    ok = ScooterGate().admit(Arrival("KA01SC4", helmet=True))
    print(f"gate: scooter + helmet   -> admitted as {ok.kind.name}")

    error = expect_error(ValueError, lambda: EvGate().admit(Arrival("KA01EV3")))
    print(f"gate: EV, no cert        -> {error}")
    error = expect_error(ValueError, lambda: BikeGate().admit(Arrival("KA01BK3")))
    print(f"gate: bike, no helmet    -> {error}")
    print(f"gate: car                -> admitted as {CarGate().admit(Arrival('KA01CA3')).kind.name}")

    error = expect_error(TypeError, ForgotRuleGate)
    print(f"gate that forgot its rule-> {type(error).__name__}: {error}")

    print("per_kind_rules: all checks passed")


if __name__ == "__main__":
    main()
