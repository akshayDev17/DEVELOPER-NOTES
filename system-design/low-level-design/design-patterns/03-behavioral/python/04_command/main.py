"""Command (GoF): turn a request ("block spot A1", "set rate to 300") into an object. Once a request is
an object it can be stored, queued, logged, retried and undone.

Port of ../../java/04_command/Main.java. Needs Python 3.12+ (PEP 695 generics).

Before: the console edits the lot directly. Nothing remembers what was done, so there is no undo.
After:  Command{execute, undo}; History keeps two stacks (undo, redo); CommandQueue defers
        execution; MacroCommand groups steps and rolls back on failure.

Pitfalls reproduced below, each with a check:
  1. capture the "before" value at EXECUTE time, not when the command is created
  2. a new command after an undo must clear the redo stack
  3. a queue that retries needs idempotent commands (absolute value, not "+10")
  4. one failing command must not kill the queue
  5. a macro that fails half-way must undo what it already did

PYTHON DETAIL
    * Java's static Command.of(description, doIt, undoIt) becomes a static method returning a
      _LambdaCommand built from two callables. The execute-time capture is still YOUR job: a bare
      callable pair has the same stale-capture trap as SetRateStale.
    * Java's `int[] before = new int[1]` holder exists because a Java lambda cannot assign a
      captured local (a lambda body is an expression, and the same is true here). The readable
      Python spelling is a def closure with `nonlocal`; that is what the last check uses.
    * The blocked set is a plain set[str] (Java's TreeSet keeps it sorted; the demo never relies
      on iteration order, only membership).
    * Java's IllegalStateException becomes RuntimeError.

Run:  python3 main.py
"""
from abc import ABC, abstractmethod
from collections import deque
from collections.abc import Callable


class Lot:
    """The receiver: the thing commands act on."""

    def __init__(self) -> None:
        self.blocked: set[str] = set()
        self.rate_cents = 100


class Command(ABC):
    @abstractmethod
    def execute(self) -> None: ...

    @abstractmethod
    def undo(self) -> None: ...

    @abstractmethod
    def describe(self) -> str: ...

    @staticmethod
    def of(description: str, do_it: Callable[[], None], undo_it: Callable[[], None]) -> "Command":
        """Command from two callables. A bare pair of callables is the same idea without a class."""
        return _LambdaCommand(description, do_it, undo_it)


class _LambdaCommand(Command):
    def __init__(self, description: str, do_it: Callable[[], None], undo_it: Callable[[], None]) -> None:
        self._description = description
        self._do_it = do_it
        self._undo_it = undo_it

    def execute(self) -> None:
        self._do_it()

    def undo(self) -> None:
        self._undo_it()

    def describe(self) -> str:
        return self._description


class Before:
    """Edits the lot directly: fine until someone asks "undo that"."""

    @staticmethod
    def set_rate(lot: Lot, cents: int) -> None:
        lot.rate_cents = cents


class SetRate(Command):
    def __init__(self, lot: Lot, new_rate: int) -> None:
        self._lot = lot
        self._new_rate = new_rate
        self._previous = 0                                      # captured when executed, never earlier

    def execute(self) -> None:
        self._previous = self._lot.rate_cents
        self._lot.rate_cents = self._new_rate

    def undo(self) -> None:
        self._lot.rate_cents = self._previous

    def describe(self) -> str:
        return f"set rate {self._new_rate}"


class SetRateStale(Command):
    """The bug: remembers the old value when the command is BUILT. Queued commands then restore stale values."""

    def __init__(self, lot: Lot, new_rate: int) -> None:
        self._lot = lot
        self._new_rate = new_rate
        self._previous = lot.rate_cents                          # captured at BUILD time

    def execute(self) -> None:
        self._lot.rate_cents = self._new_rate

    def undo(self) -> None:
        self._lot.rate_cents = self._previous

    def describe(self) -> str:
        return f"set rate {self._new_rate} (stale capture)"


class RaiseRate(Command):
    """Relative on purpose: "+delta" is NOT idempotent, so a retry applies it twice."""

    def __init__(self, lot: Lot, delta: int) -> None:
        self._lot = lot
        self._delta = delta

    def execute(self) -> None:
        self._lot.rate_cents += self._delta

    def undo(self) -> None:
        self._lot.rate_cents -= self._delta

    def describe(self) -> str:
        return f"raise rate by {self._delta}"


class BlockSpot(Command):
    def __init__(self, lot: Lot, spot: str) -> None:
        self._lot = lot
        self._spot = spot
        self._was_already_blocked = False

    def execute(self) -> None:
        self._was_already_blocked = self._spot in self._lot.blocked
        self._lot.blocked.add(self._spot)

    def undo(self) -> None:
        if not self._was_already_blocked:
            self._lot.blocked.remove(self._spot)                # undo only what execute actually did

    def describe(self) -> str:
        return f"block {self._spot}"


class History:
    """Invoker with two stacks. It knows nothing about lots, spots or rates."""

    def __init__(self) -> None:
        self._undo_stack: list[Command] = []
        self._redo_stack: list[Command] = []

    def run(self, c: Command) -> None:
        c.execute()
        self._undo_stack.append(c)
        self._redo_stack.clear()                                # history branched: the old "future" is gone

    def undo(self) -> bool:
        if not self._undo_stack:
            return False
        c = self._undo_stack.pop()
        c.undo()
        self._redo_stack.append(c)
        return True

    def redo(self) -> bool:
        if not self._redo_stack:
            return False
        c = self._redo_stack.pop()
        c.execute()                                             # re-executes: captures "before" again, so redo-after-undo is exact
        self._undo_stack.append(c)
        return True

    def undo_depth(self) -> int:
        return len(self._undo_stack)

    def redo_depth(self) -> int:
        return len(self._redo_stack)


class MacroCommand(Command):
    """Several commands as one undo step. If a step throws, the steps that ran are undone before rethrowing."""

    def __init__(self, name: str, steps: list[Command]) -> None:
        self._name = name
        self._steps = list(steps)                               # a copy: the caller's list may outlive us
        self._executed = 0

    def execute(self) -> None:
        self._executed = 0
        try:
            for step in self._steps:
                step.execute()
                self._executed += 1
        except Exception as error:
            self.undo()                                         # roll back only the steps that ran
            raise error

    def undo(self) -> None:
        for i in range(self._executed - 1, -1, -1):
            self._steps[i].undo()                               # reverse order
        self._executed = 0

    def describe(self) -> str:
        return self._name


class CommandQueue:
    """Deferred execution: producers enqueue, a worker drains. A failure is recorded and the queue continues."""

    def __init__(self) -> None:
        self._pending: deque[Command] = deque()
        self.failures: list[str] = []

    def submit(self, c: Command) -> None:
        self._pending.append(c)

    def drain(self, history: History) -> int:
        ok = 0
        while self._pending:
            c = self._pending.popleft()
            try:
                history.run(c)
                ok += 1
            except Exception as error:
                self.failures.append(f"{c.describe()}: {error}")
        return ok


# ---------------------------------------------------------------- harness

def check(condition: bool, message: str) -> None:
    if not condition:
        raise AssertionError(message)


def boom() -> None:
    raise RuntimeError("device offline")


def gate_stuck() -> None:
    raise RuntimeError("gate stuck")


def no_op() -> None:
    pass


def main() -> None:
    # ---- before: no way back ----
    plain = Lot()
    Before.set_rate(plain, 300)
    check(plain.rate_cents == 300, "before: edit works")       # ...and the old value is gone

    # ---- undo / redo ----
    lot = Lot()
    history = History()
    history.run(SetRate(lot, 200))
    history.run(BlockSpot(lot, "A1"))
    history.run(SetRate(lot, 300))
    check(lot.rate_cents == 300 and lot.blocked == {"A1"}, "three commands applied")

    history.undo()
    check(lot.rate_cents == 200, "undo restores the value from execute time")
    history.undo()
    check(not lot.blocked, "undo of block")
    history.redo()
    check(lot.blocked == {"A1"}, "redo of block")

    history.run(SetRate(lot, 999))                             # a new command after undo
    check(history.redo_depth() == 0, "new command clears redo: the old future is gone")
    check(not history.redo(), "nothing to redo")

    while history.undo():
        pass
    check(lot.rate_cents == 100 and not lot.blocked, "undoing everything restores the starting state")
    check(not history.undo(), "undo on empty history is a no-op, not an exception")

    # undo only what execute did: blocking an already-blocked spot must not unblock it on undo
    lot2 = Lot()
    lot2.blocked.add("B1")
    block = BlockSpot(lot2, "B1")
    block.execute()
    block.undo()
    check("B1" in lot2.blocked, "undo did not remove a block it never made")

    # ---- pitfall 1: capture at execute time ----
    l1 = Lot()                                                 # rate starts at 100
    built = [SetRateStale(l1, 200), SetRateStale(l1, 300)]     # both built while rate == 100
    for c in built:
        c.execute()
    built[1].undo()
    check(l1.rate_cents == 100, "stale capture: undo of the 2nd command jumps to 100, not to 200 (bug reproduced)")

    l2 = Lot()
    right = [SetRate(l2, 200), SetRate(l2, 300)]
    for c in right:
        c.execute()
    right[1].undo()
    check(l2.rate_cents == 200, "execute-time capture: undo of the 2nd command gives 200")

    # ---- queue: deferred execution, failure isolation, retry ----
    l3 = Lot()
    h3 = History()
    queue = CommandQueue()
    queue.submit(SetRate(l3, 150))
    queue.submit(Command.of("boom", boom, no_op))
    queue.submit(BlockSpot(l3, "C1"))
    check(l3.rate_cents == 100, "submitted but not run yet: execution is deferred")
    check(queue.drain(h3) == 2, "two commands succeeded")
    check(queue.failures == ["boom: device offline"], "failure recorded; the queue kept going")
    check(l3.rate_cents == 150 and "C1" in l3.blocked, "later commands still ran")

    # retry: absolute commands are safe to repeat, relative ones are not
    l4 = Lot()
    absolute = SetRate(l4, 150)
    absolute.execute()
    absolute.execute()                                         # "retry" after a lost acknowledgement
    check(l4.rate_cents == 150, "retry of an absolute command is harmless")
    l5 = Lot()
    relative = RaiseRate(l5, 50)
    relative.execute()
    relative.execute()
    check(l5.rate_cents == 200, "retry of a relative command applies twice (100 + 50 + 50)")

    # ---- macro: all-or-nothing ----
    l6 = Lot()
    opening = MacroCommand("open for the weekend", [SetRate(l6, 500), BlockSpot(l6, "D1"), BlockSpot(l6, "D2")])
    h6 = History()
    h6.run(opening)
    check(l6.rate_cents == 500 and len(l6.blocked) == 2, "macro applied")
    h6.undo()
    check(l6.rate_cents == 100 and not l6.blocked, "one undo reverts the whole macro, in reverse order")

    l7 = Lot()
    broken = MacroCommand("half-failing", [SetRate(l7, 700), BlockSpot(l7, "E1"),
                                           Command.of("fail", gate_stuck, no_op)])
    threw = False
    try:
        broken.execute()
    except RuntimeError:
        threw = True
    check(threw, "the failure still propagates")
    check(l7.rate_cents == 100 and not l7.blocked, "steps that ran were rolled back")

    # ---- Command.of: a callable pair is a command, but the execute-time capture is now YOUR job ----
    l8 = Lot()
    h8 = History()
    previous = 0

    def capture_250() -> None:                                  # Java needs an int[1] holder because a lambda
        nonlocal previous                                       # cannot assign a captured local; a def closure
        previous = l8.rate_cents                                # can, via nonlocal
        l8.rate_cents = 250

    def restore() -> None:
        l8.rate_cents = previous

    h8.run(Command.of("rate 250", capture_250, restore))
    check(l8.rate_cents == 250, "lambda command executed")
    h8.undo()
    check(l8.rate_cents == 100, "lambda command undone from the value captured at execute time")

    print("04_command: all checks passed")


if __name__ == "__main__":
    main()
