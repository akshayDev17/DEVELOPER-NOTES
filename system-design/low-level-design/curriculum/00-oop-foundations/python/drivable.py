"""Port of java/Drivable.java: an interface (a contract with no state).

Python has no `interface` keyword. An ABC with only abstract methods plays the role, and a
class says `implements` by listing it as a base. (typing.Protocol is the alternative: a class
then satisfies it just by having the methods, with no declaration. That is how Go does it.)
"""
from abc import ABC, abstractmethod

PI = 3.14   # Java: `double PI = 3.14;` inside the interface (implicitly public static final)


class Drivable(ABC):
    @abstractmethod
    def get_wheel(self) -> int: ...

    @abstractmethod
    def set_wheels(self, num_wheels: int) -> None: ...

    @abstractmethod
    def get_speed(self) -> float: ...

    @abstractmethod
    def set_speed(self, speed: float) -> None: ...
