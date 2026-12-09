"""Prototype: make a new object by COPYING a configured one, instead of building it from scratch.

Port of ../../java/05_prototype/Main.java. Needs Python 3.12+.

Scenario: a parking floor template (spots and EV flags) that is expensive to load. A lot needs 10 floors.

    Step 0  build every floor from scratch                -> the expensive load runs 10 times
    Step 1  copy.copy                                     -> shallow: floors share one spot list
    Step 2  copy.deepcopy; hand-written clone() on a      -> deepcopy is correct; the frozen clone()
            frozen dataclass                                 fails (Java: "cannot assign to final")
    Step 3  copy-constructor-style classmethod + registry -> one load; fields stay frozen

Mutable spots are deliberate. If the objects were immutable you would share them and need no Prototype.

PYTHON DETAIL
    * The shallow trap is the same: copy.copy copies the Floor, not what its list points at.
      The `name` (a str) was independent, which is why the bug is easy to miss.
    * No `final`. Java's compile error becomes a runtime FrozenInstanceError (mypy also flags
      the assignment). `typing.Final` and `@final` are checker-only; a frozen dataclass is the
      only runtime enforcement, and it is shallow (the tuple stops reassignment, the Spots
      inside it are still mutable).
    * copy.copy / deepcopy rebuild the object without calling __init__ or __setattr__, so a
      frozen dataclass copies fine. That path is why Python has no "clone() and final" clash.
    * Idiomatic alternative (bottom of main): a dict of prototypes plus copy.deepcopy. No
      copy code to update when a field is added, but it copies everything reachable.

Run:  python3 main.py
"""
import copy
from collections.abc import Callable
from dataclasses import FrozenInstanceError, dataclass, replace
from typing import ClassVar


@dataclass
class Spot:
    id: str
    ev: bool                                                   # mutable on purpose


class LayoutLoader:
    """Stand-in for reading a floor layout from disk or a database."""
    loads: ClassVar[int] = 0

    @classmethod
    def load(cls, spot_count: int, ev_count: int) -> list[Spot]:
        cls.loads += 1
        return [Spot(f"S{i}", i <= ev_count) for i in range(1, spot_count + 1)]


@dataclass
class MutableFloor:
    """Steps 1 and 2: copy.copy is shallow, copy.deepcopy is not."""
    name: str
    spots: list[Spot]


@dataclass(frozen=True)
class FrozenFloor:
    """Step 2, the Java "final" problem: a hand-written clone() must assign a frozen field."""
    name: str
    spots: list[Spot]

    def clone(self) -> "FrozenFloor":
        twin = copy.copy(self)
        twin.spots = [copy.copy(s) for s in self.spots]        # type: ignore[misc]  # FrozenInstanceError
        return twin


@dataclass(frozen=True)
class Floor:
    """Step 3: fields stay frozen; the copy is built, not patched."""
    name: str
    spots: tuple[Spot, ...]

    @classmethod
    def from_prototype(cls, prototype: "Floor", new_name: str) -> "Floor":     # the "clone" operation
        return cls(new_name, tuple(copy.copy(s) for s in prototype.spots))     # copy what is mutable


class FloorTemplates:
    """GoF "prototype manager": named, pre-configured examples; create() hands out copies."""

    def __init__(self) -> None:
        self._prototypes: dict[str, Floor] = {}

    def register(self, key: str, prototype: Floor) -> None:
        self._prototypes[key] = Floor.from_prototype(prototype, prototype.name)   # keep a private copy

    def create(self, key: str, new_name: str) -> Floor:
        return Floor.from_prototype(self._prototypes[key], new_name)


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
    # Step 0: from scratch
    for i in range(1, 11):
        Floor(f"F{i}", tuple(LayoutLoader.load(50, 5)))
    print(f"step 0: 10 floors from scratch -> {LayoutLoader.loads} expensive loads")
    check(LayoutLoader.loads == 10, "step 0: one load per floor")

    # Step 1: shallow copy
    f1 = MutableFloor("F1", LayoutLoader.load(3, 0))
    f2 = copy.copy(f1)
    f2.name = "F2"
    f2.spots[0].ev = True                                      # intended: only floor 2
    print(f"step 1: F1's first spot is EV? {f1.spots[0].ev} (it should be False)")
    check(f1.spots is f2.spots and f1.spots[0].ev, "step 1: shallow copy shares the list and the spots")
    check(f1.name != f2.name, "step 1: the str field was independent, which is why the bug is easy to miss")

    # Step 2: deep copy, then the hand-written clone() on a frozen dataclass
    d1 = MutableFloor("F1", LayoutLoader.load(3, 0))
    d2 = copy.deepcopy(d1)
    d2.spots[0].ev = True
    check(not d1.spots[0].ev and d1.spots is not d2.spots, "step 2: deepcopy is independent")
    error = expect_error(FrozenInstanceError, FrozenFloor("F1", LayoutLoader.load(3, 0)).clone)
    print(f"step 2: deepcopy is independent; a frozen dataclass's hand-written clone() -> FrozenInstanceError: {error}")

    # Step 3: copy constructor + registry; the expensive load happens once
    LayoutLoader.loads = 0
    templates = FloorTemplates()
    templates.register("standard", Floor("template", tuple(LayoutLoader.load(50, 5))))
    floors = [templates.create("standard", f"F{i}") for i in range(1, 11)]
    print(f"step 3: 10 floors from a prototype -> {LayoutLoader.loads} expensive load")
    check(LayoutLoader.loads == 1, "step 3: one load")
    check(len(floors[0].spots) == 50 and floors[0].spots[0].ev and not floors[0].spots[5].ev,
          "step 3: copies carry the configuration")

    floors[0].spots[10].ev = True                              # tweak one floor
    check(not floors[1].spots[10].ev, "step 3: other floors unaffected")
    check(not templates.create("standard", "F11").spots[10].ev, "step 3: the registered prototype is unaffected")

    # Idiomatic alternative: a dict of prototypes and deepcopy; replace() renames the frozen copy
    LayoutLoader.loads = 0
    prototypes = {"standard": Floor("template", tuple(LayoutLoader.load(50, 5)))}
    a = replace(copy.deepcopy(prototypes["standard"]), name="F1")
    b = replace(copy.deepcopy(prototypes["standard"]), name="F2")
    a.spots[10].ev = True
    check(LayoutLoader.loads == 1 and not b.spots[10].ev and not prototypes["standard"].spots[10].ev,
          "alt: deepcopy of a prototype, one load, independent copies")

    print("05_prototype: all checks passed")


if __name__ == "__main__":
    main()
