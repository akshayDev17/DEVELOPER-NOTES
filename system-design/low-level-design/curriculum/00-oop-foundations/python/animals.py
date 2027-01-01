"""Port of java/Animals.java. Needs Python 3.12+ (typing.override).

Differences from Java worth knowing:
  * Python has no access modifiers. `__name` (double underscore) is name-mangled to
    `_Animals__name`, so a subclass cannot reach it by accident: the closest thing
    to Java's `private`. A single underscore (`_change_name`) only SIGNALS
    "protected"; nothing stops outside code from calling it.
  * `@final` (typing) is Java's `final` on a method, but only a type checker enforces it.
  * Cloneable has no equivalent: every Python object can be copied with copy.copy().
    copy.copy() makes a copy of the RUNTIME class, like Java's Object.clone().
"""
import copy
from typing import final


class Animals:
    def __init__(self, name: str | None = None, fav_food: str | None = None) -> None:
        self.__name = "Animal"
        self.fav_food = "Food"
        if name is not None:
            self._change_name(name)
        if fav_food is not None:
            self.fav_food = fav_food

    @final
    def _change_name(self, new_name: str) -> None:
        self.__name = new_name

    @final
    def _get_name(self) -> str:
        return self.__name

    def eat_stuff(self) -> None:
        print("Yum " + self.fav_food)

    def walk_around(self) -> None:
        print(self.__name + " walks")

    def clone(self) -> "Animals":
        return copy.copy(self)    # shallow copy, like Object.clone()
