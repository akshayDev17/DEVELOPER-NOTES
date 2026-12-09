"""Port of java/Composition.java.

Reuse by inheritance vs reuse by composition: count how many elements were added.
Python dispatches dynamically on EVERY method call, so the fragile base class bites exactly
as in Java.

Run:  python3 composition.py
"""
from abc import ABC, abstractmethod
from typing import Iterable


class Bag(ABC):
    @abstractmethod
    def add(self, e) -> bool: ...

    @abstractmethod
    def add_all(self, items: Iterable) -> bool: ...

    @abstractmethod
    def size(self) -> int: ...


class HashBag(Bag):
    """The class being reused. Note: add_all() is implemented by calling self.add() (a private detail)."""

    def __init__(self) -> None:
        self._items: set = set()

    def add(self, e) -> bool:
        before = len(self._items)
        self._items.add(e)
        return len(self._items) > before

    def add_all(self, items: Iterable) -> bool:
        changed = False
        for e in items:
            added = self.add(e)               # self-use: calls self.add(), which a subclass may override
            changed = changed or added        # `added` is computed first, so add() always runs
        return changed

    def size(self) -> int:
        return len(self._items)


class InheritedCountingBag(HashBag):
    """INHERITANCE: counts additions by overriding add() and add_all()."""

    def __init__(self) -> None:
        super().__init__()
        self.add_count = 0

    def add(self, e) -> bool:
        self.add_count += 1
        return super().add(e)

    def add_all(self, items: Iterable) -> bool:
        items = list(items)
        self.add_count += len(items)
        return super().add_all(items)         # super().add_all() calls self.add() -> counts AGAIN


class CountingBag(Bag):
    """COMPOSITION: holds a Bag and delegates. The held object never calls back into this wrapper."""

    def __init__(self, inner: Bag) -> None:   # held by the abstract type, so it can be swapped
        self._inner = inner
        self.add_count = 0

    def add(self, e) -> bool:
        self.add_count += 1
        return self._inner.add(e)

    def add_all(self, items: Iterable) -> bool:
        items = list(items)
        self.add_count += len(items)
        return self._inner.add_all(items)     # inner.add_all() calls inner.add(), NOT self.add()

    def size(self) -> int:
        return self._inner.size()


if __name__ == "__main__":
    by_inheritance = InheritedCountingBag()
    by_inheritance.add_all(["a", "b", "c"])
    print(f"inheritance: add_count = {by_inheritance.add_count}  (expected 3)")

    by_composition = CountingBag(HashBag())
    by_composition.add_all(["a", "b", "c"])
    print(f"composition: add_count = {by_composition.add_count}  (expected 3)")
