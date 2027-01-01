"""Port of java/Vehicle.java: one abstract class + one interface, both listed as bases.

Java allows one `extends` and many `implements`. Python has no such split: it allows
multiple inheritance of anything, so Crashable (state + behaviour) and Drivable (contract)
are both just base classes.
"""
import copy

from crashable import Crashable
from drivable import Drivable


class Vehicle(Crashable, Drivable):
    def __init__(self, num_wheels: int | None = None, speed: float | None = None) -> None:
        super().__init__()
        self.num_wheels = 2
        self.the_speed = 0.0
        self.car_strength = 0
        if num_wheels is not None and speed is not None:
            self.set_speed(speed)
            self.set_wheels(num_wheels)

    def get_wheel(self) -> int:
        return self.num_wheels

    def set_wheels(self, num_wheels: int) -> None:
        self.num_wheels = num_wheels

    def get_speed(self) -> float:
        return self.the_speed

    def set_speed(self, speed: float) -> None:
        self.the_speed = speed

    def set_car_strength(self, strength: int) -> None:
        self.car_strength = strength

    def get_car_strength(self) -> int:
        return self.car_strength

    def clone(self) -> "Vehicle":
        return copy.copy(self)
