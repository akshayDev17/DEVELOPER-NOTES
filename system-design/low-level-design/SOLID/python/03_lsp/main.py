"""LSP: code written against a type must keep working when given ANY subtype.

Port of ../../java/03_lsp/Main.java. Needs Python 3.12+ (typing.override).
A type checker can verify signatures; LSP is about BEHAVIOUR, which no checker can verify.

Example 1 (Bird/Penguin): a subtype that cannot do what the base type promises.
Example 2 (Rectangle/Square): a subtype that breaks an assumption clients rely on.

WRONG FIRST DESIGN
    Penguin extends Bird and overrides fly() to raise; Square extends a mutable Rectangle
    and makes both setters change both sides.

THE FIX
    Split by capability (Bird -> FlyingBird -> Sparrow; Penguin extends Bird only) and
    make Rectangle / Square immutable siblings behind a Shape with area().

PYTHON DETAIL
    * Duck typing: nothing is checked at definition or import time, so LSP violations
      show up only when the bad call runs. In Java, `migrate(List<FlyingBird>)` given a
      Penguin does not compile. Here the same call RUNS and fails inside migrate() with
      AttributeError. A type checker should flag that argument; NOT verified (no
      mypy/pyright installed when this was written).
    * Attribute assignment hides side effects: `r.width = 5` looks like a field write, but
      Square's property setter also changes height, so stretch() is surprised. Java's
      setWidth(5) at least looked like a method call.
    * A frozen dataclass is Python's immutable record: assigning a field raises
      FrozenInstanceError (Java: no setter, so it does not compile).
    * Python has no UnsupportedOperationException; NotImplementedError is the usual stand-in.

Run:  python3 -I main.py
"""
from abc import ABC, abstractmethod
from collections.abc import Callable, Sequence
from dataclasses import FrozenInstanceError, dataclass
from typing import override


class Before:
    """The wrong first design."""

    class Bird:
        def fly(self) -> str:
            return "flies"

    class Sparrow(Bird):
        pass

    class Penguin(Bird):
        @override
        def fly(self) -> str:
            raise NotImplementedError("penguins cannot fly")

    @staticmethod
    def migrate(flock: Sequence[Bird]) -> int:
        """Written against Bird, as the base type promises."""
        flew = 0
        for bird in flock:
            bird.fly()
            flew += 1
        return flew

    class Rectangle:
        def __init__(self) -> None:
            self._width = 0
            self._height = 0

        @property
        def width(self) -> int:
            return self._width

        @width.setter
        def width(self, value: int) -> None:
            self._width = value

        @property
        def height(self) -> int:
            return self._height

        @height.setter
        def height(self, value: int) -> None:
            self._height = value

        def area(self) -> int:
            return self._width * self._height

    class Square(Rectangle):
        """Mathematically a rectangle; as a MUTABLE type it breaks "width and height are independent"."""

        @property
        def width(self) -> int:
            return self._width

        @width.setter
        def width(self, value: int) -> None:
            self._width = self._height = value

        @property
        def height(self) -> int:
            return self._height

        @height.setter
        def height(self, value: int) -> None:
            self._width = self._height = value

    @staticmethod
    def stretch(r: Rectangle) -> int:
        """Client assumption: after setting 5 x 4 the area is 20."""
        r.width = 5
        r.height = 4
        return r.area()


class After:
    """The fix."""

    class Bird(ABC):
        """The hierarchy only promises what every member can do."""

        def eat(self) -> str:
            return "eats"

    class FlyingBird(Bird):
        @abstractmethod
        def fly(self) -> str: ...

    class Sparrow(FlyingBird):
        @override
        def fly(self) -> str:
            return "flies"

    class Penguin(Bird):
        def swim(self) -> str:
            return "swims"

    @staticmethod
    def migrate(flock: Sequence[FlyingBird]) -> int:
        """Needs flying, so it asks for FlyingBird."""
        flew = 0
        for bird in flock:
            bird.fly()
            flew += 1
        return flew

    class Shape(ABC):
        """No shared mutable state to break: each type states exactly what it is."""

        @abstractmethod
        def area(self) -> int: ...

    @dataclass(frozen=True)
    class Rectangle(Shape):
        width: int
        height: int

        @override
        def area(self) -> int:
            return self.width * self.height

    @dataclass(frozen=True)
    class Square(Shape):
        side: int

        @override
        def area(self) -> int:
            return self.side * self.side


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
    # Example 1: before. A checker is happy (a Penguin IS a Bird); the failure is behavioural.
    crash = expect_error(NotImplementedError, lambda: Before.migrate([Before.Sparrow(), Before.Penguin()]))
    print(f"before: migrate() crashed: {crash}")

    # Example 1: after
    check(After.migrate([After.Sparrow(), After.Sparrow()]) == 2, "after: only flyers are accepted")
    check(After.Penguin().swim() == "swims", "penguin keeps its own abilities")

    # Java: this does not compile. Python runs it and fails inside migrate(). A type checker
    # should flag the Penguin argument on this line (not verified: none installed).
    misuse = expect_error(AttributeError, lambda: After.migrate([After.Sparrow(), After.Penguin()]))
    check(misuse.name == "fly", "after: a Penguin has no fly()")
    print(f"after: migrate([Sparrow, Penguin]) fails at runtime only: {misuse}")

    # Example 2: before
    check(isinstance(Before.Square(), Before.Rectangle), "the type system accepts Square as a Rectangle")
    rectangle_area = Before.stretch(Before.Rectangle())
    square_area = Before.stretch(Before.Square())
    print(f"before: stretch(Rectangle) = {rectangle_area}, stretch(Square) = {square_area}")
    check(rectangle_area == 20 and square_area == 16, "Square breaks the client's assumption")

    # Example 2: after
    check(After.Rectangle(5, 4).area() == 20, "after: rectangle")
    check(After.Square(4).area() == 16, "after: square")
    expect_error(FrozenInstanceError, lambda: setattr(After.Square(4), "side", 5))   # immutable: nothing to break

    print("03_lsp: all checks passed")


if __name__ == "__main__":
    main()
