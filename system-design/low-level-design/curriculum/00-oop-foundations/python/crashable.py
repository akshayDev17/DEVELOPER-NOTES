"""Port of java/Crashable.java: an abstract class (shared state + shared behaviour + abstract methods)."""
from abc import ABC, abstractmethod


class Crashable(ABC):
    def __init__(self) -> None:
        self.car_drivable = True

    def you_crashed(self) -> None:        # already implemented, shared by every subclass
        self.car_drivable = False

    @abstractmethod
    def set_car_strength(self, strength: int) -> None: ...

    @abstractmethod
    def get_car_strength(self) -> int: ...
