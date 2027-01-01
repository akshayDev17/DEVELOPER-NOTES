"""Port of java/Cat.java. Needs Python 3.12+ (typing.override)."""
from typing import override

from animals import Animals


class Cat(Animals):
    def __init__(self, name: str | None = None, fav_food: str | None = None, fav_toy: str = "Yarn") -> None:
        super().__init__(name, fav_food)
        self.fav_toy = fav_toy        # new field the Animals class doesn't have

    def play_with(self) -> None:
        print("Yay " + self.fav_toy)

    @override                          # Java's @Override: a checker flags it if nothing is overridden
    def walk_around(self) -> None:
        print(self._get_name() + " purrs around")

    def get_toy(self) -> str:
        return self.fav_toy
