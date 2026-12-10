"""Factory Method's neighbourhood: the WHOLE admission flow with no subclasses at all.

Companion to 01_factory_method/main.py, which fixes the duplicated type switch two ways:
    A  registry-backed simple factory (NOT a GoF pattern) -- right when DATA picks the class
    B  Factory Method                                      -- right when the OBJECT already knows
This file is pure A: no ABC, no abstract hook, no CarGate / EvGate. It pushes A as far as A goes,
so it is visible what B is actually for -- and where A runs out.

    STAGE 1  one registry, one counter, one audit   -> works, but the kind sits in admit()'s signature
    STAGE 2  counter keyed by kind                  -> numbering fixed; the signature is not
    STAGE 3  kind pinned in the instance            -> admit(plate) is back, but the algorithm is COPIED

Stage 3 is the wall. The ABC in Factory Method exists to SHARE the algorithm (validate, create,
audit, number). Pin the product into an instance and every lane re-writes that algorithm; inherit
it instead (EntryGate) and the subclass hierarchy is exactly what buys the sharing. That is why
01_factory_method's After B has three near-empty subclasses and After A does not.

WHAT PURE A IS GOOD FOR
    * one admission point in the app, and the type arrives as data (a CSV row, an API field)
    * no per-lane state, so a shared counter and a shared audit log are the correct semantics
    * it is one class, no hierarchy, and a missing registration fails loudly

Run:  python3 admitting_factory.py
"""
from abc import ABC, abstractmethod
from collections.abc import Callable
from dataclasses import dataclass
from enum import Enum
from inspect import signature
from typing import Self, TypeVar, override


class VehicleType(Enum):
    BIKE = "BIKE"
    CAR = "CAR"
    TRUCK = "TRUCK"
    EV = "EV"


@dataclass(frozen=True)
class Vehicle(ABC):
    plate: str

    @property
    @abstractmethod
    def kind(self) -> VehicleType: ...


@dataclass(frozen=True)
class Bike(Vehicle):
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
    @property
    @override
    def kind(self) -> VehicleType:
        return VehicleType.TRUCK


@dataclass(frozen=True)
class EvCar(Vehicle):
    @property
    @override
    def kind(self) -> VehicleType:
        return VehicleType.EV


@dataclass(frozen=True)
class Ticket:
    id: int
    vehicle: Vehicle


class AdmittingFactory:
    """Stage 1: one registry that also owns the admission algorithm. No subclasses anywhere.

    Three costs, all shown in main(): the kind stays in the algorithm's signature, one counter
    serves every kind, and the audit trail cannot say which gate (there is only one class).
    """

    def __init__(self) -> None:
        self._creators: dict[VehicleType, Callable[[str], Vehicle]] = {}
        self._sequence = 1
        self._audit: list[str] = []

    def register(self, kind: VehicleType, creator: Callable[[str], Vehicle]) -> Self:
        self._creators[kind] = creator
        return self

    def create(self, kind: VehicleType, plate: str) -> Vehicle:
        creator = self._creators.get(kind)
        if creator is None:
            raise ValueError(f"no creator registered for {kind.name}")
        return creator(plate)

    def _next_id(self, kind: VehicleType) -> int:
        """The seam stage 2 overrides: one counter for every kind."""
        ticket_id = self._sequence
        self._sequence += 1
        return ticket_id

    def admit(self, kind: VehicleType, plate: str) -> Ticket:
        """The shared algorithm. Note the signature: `kind` is back, on every call."""
        if not plate.strip():
            raise ValueError("plate required")
        vehicle = self.create(kind, plate)
        self._audit.append(f"{type(self).__name__} admitted {vehicle.kind.name} {plate}")
        ticket = Ticket(self._next_id(kind), vehicle)
        return ticket

    def audit(self) -> list[str]:
        return list(self._audit)


class PerKindAdmittingFactory(AdmittingFactory):
    """Stage 2: key the counter by kind. Numbering is fixed; the signature is not.

    This is the best pure A can do ABOVE the instance level: two EVs admitted through the same
    factory still share one EV sequence, so 'lane 1 EV' and 'lane 2 EV' cannot both start at 1.
    """

    def __init__(self) -> None:
        super().__init__()
        self._sequences: dict[VehicleType, int] = {}

    @override
    def _next_id(self, kind: VehicleType) -> int:
        ticket_id = self._sequences.get(kind, 1)
        self._sequences[kind] = ticket_id + 1
        return ticket_id


class PinnedLaneFactory:
    """Stage 3: pin the kind (and a lane name) into the instance, so admit(plate) loses `kind`.

    This is the Creator's calling convention with zero subclasses -- what EntryGate gets from its
    class, FnGate/ProductGate get from a field. What it cannot get is the SHARED ALGORITHM: with no
    base class the four steps below are a copy of AdmittingFactory.admit, and every lane keeps a
    copy. That copy is the duplication 01_factory_method set out to kill, so stage 3 is where pure A
    has to hand over to After B.

    A subclass would also guarantee that this instance can only ever be an EV gate; `kind` here is
    just a field that could be reassigned.
    """

    def __init__(self, factory: AdmittingFactory, kind: VehicleType, name: str) -> None:
        self._factory = factory
        self._kind = kind
        self._name = name
        self._next_id = 1
        self._audit: list[str] = []

    def admit(self, plate: str) -> Ticket:
        # copy 1 of the shared algorithm -- compare AdmittingFactory.admit
        if not plate.strip():
            raise ValueError("plate required")
        vehicle = self._factory.create(self._kind, plate)      # the registry still names the classes
        self._audit.append(f"{self._name} admitted {vehicle.kind.name} {plate}")
        ticket = Ticket(self._next_id, vehicle)
        self._next_id += 1
        return ticket

    def audit(self) -> list[str]:
        return list(self._audit)


def check(condition: bool, message: str) -> None:
    if not condition:
        raise AssertionError(message)


def expect_error[E: BaseException](exc_type: type[E], fn: Callable[[], object]) -> E:
    try:
        fn()
    except exc_type as error:
        return error
    raise AssertionError(f"expected {exc_type.__name__}")


def main() -> None:
    F = TypeVar("F", bound=AdmittingFactory)

    def wired(factory: F) -> F:                            # returns the same concrete type
        return factory.register(VehicleType.CAR, Car).register(VehicleType.EV, EvCar).register(
            VehicleType.BIKE, Bike
        )

    # Stage 1: it works, and that is the point -- no subclass is needed to run the algorithm
    factory = wired(AdmittingFactory())
    ids = [
        factory.admit(VehicleType.EV, "KA01EV0001").id,
        factory.admit(VehicleType.CAR, "KA01AB0001").id,
        factory.admit(VehicleType.EV, "KA01EV0002").id,
    ]
    print(f"stage 1: EV, CAR, EV -> ticket ids {ids}")
    check(ids == [1, 2, 3], "stage 1: one counter serves every kind, so EV restarts are impossible")
    print(f"stage 1: audit line -> {factory.audit()[0]!r}")
    check(factory.audit()[0].startswith("AdmittingFactory"), "stage 1: the audit names the class")
    error = expect_error(ValueError, lambda: factory.admit(VehicleType.TRUCK, "X"))
    print(f"stage 1: an unregistered kind still fails loudly -> {error}")
    error = expect_error(ValueError, lambda: factory.admit(VehicleType.CAR, " "))
    print(f"stage 1: validation is still one place -> {error}")

    # Stage 2: keying the counter by kind fixes numbering across kinds, nothing else
    per_kind = wired(PerKindAdmittingFactory())
    ids = [
        per_kind.admit(VehicleType.EV, "KA01EV0001").id,
        per_kind.admit(VehicleType.CAR, "KA01AB0001").id,
        per_kind.admit(VehicleType.EV, "KA01EV0002").id,
    ]
    print(f"stage 2: EV, CAR, EV -> ticket ids {ids}")
    check(ids == [1, 1, 2], "stage 2: numbering is now per kind")
    params = list(signature(per_kind.admit).parameters)
    check(params == ["kind", "plate"], "stage 2: the kind is still in the algorithm's signature")
    print(f"stage 2: the algorithm still takes {params} -- the kind never left the call")

    # Stage 3: kind pinned in the instance -- the Creator's calling convention, without a Creator
    lane = PinnedLaneFactory(per_kind, VehicleType.EV, "lane-3")
    lane_ids = [lane.admit("KA01EV0100").id, lane.admit("KA01EV0101").id]
    print(f"stage 3: admit(plate) is back -> ids {lane_ids}, audit {lane.audit()[0]!r}")
    check(lane_ids == [1, 2], "stage 3: the lane owns its own sequence")
    check(lane.audit()[0] == "lane-3 admitted EV KA01EV0100", "stage 3: the lane names itself")

    # ...but the algorithm was copied to get there, and that copy is the whole problem
    print("stage 3: PinnedLaneFactory.admit duplicates validate/create/audit/number")
    print("         -> the shared algorithm is what EntryGate's ABC exists to inherit")

    print("admitting_factory: all checks passed")


if __name__ == "__main__":
    main()
