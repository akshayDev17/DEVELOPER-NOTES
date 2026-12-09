"""Problem: ../../../problems/03_rate_limiter.md   (main idea: INTERFACE)

WRONG FIRST DESIGN
    allow(client_id) calls time.monotonic() directly.

WHY IT HURTS
    To test "the request at t=0 has left the window at t=10" you have to sleep 10
    real seconds, or monkeypatch the time module. Tests are slow and flaky, and
    you cannot replay a production log through the limiter at all.

THE FIX
    Time is a dependency, not a fact. The limiter asks a Clock, and the Clock is
    an interface (a Protocol here): SystemClock in production, FakeClock in tests.
    Nothing in the limiter changed to make it testable; it only stopped reaching
    out to the world.

FOLLOW-UP (token bucket): write TokenBucket with the same allow(client_id) and the
    same injected clock. Callers depend on "something with allow()", which is
    another interface; omitted here to keep the file short.
"""
from __future__ import annotations

import time
from collections import defaultdict, deque
from typing import Protocol


class Clock(Protocol):
    def now(self) -> float:
        """Seconds, from any fixed origin; only differences matter."""
        ...


class SystemClock:
    def now(self) -> float:
        return time.monotonic()


class FakeClock:
    def __init__(self, start: float = 0.0) -> None:
        self._t = start

    def now(self) -> float:
        return self._t

    def set(self, t: float) -> None:
        self._t = t

    def advance(self, seconds: float) -> None:
        self._t += seconds


class RateLimiter:
    """Sliding-window log: at most `max_requests` accepted requests in any (t - window, t]."""

    def __init__(self, max_requests: int, window_seconds: float, clock: Clock | None = None) -> None:
        self._max = max_requests
        self._window = window_seconds
        self._clock = clock or SystemClock()
        self._accepted: dict[str, deque[float]] = defaultdict(deque)

    def allow(self, client_id: str) -> bool:
        now = self._clock.now()
        accepted = self._accepted[client_id]
        while accepted and accepted[0] <= now - self._window:
            accepted.popleft()
        if len(accepted) >= self._max:
            return False                      # rejected requests do not count
        accepted.append(now)
        return True


if __name__ == "__main__":
    clock = FakeClock()
    limiter = RateLimiter(max_requests=3, window_seconds=10, clock=clock)

    def at(t: float, client: str = "a") -> bool:
        clock.set(t)
        return limiter.allow(client)

    assert [at(0), at(1), at(2)] == [True, True, True]
    assert at(3) is False
    assert at(9) is False
    assert at(10) is True                     # the request at t=0 left the window
    assert at(10, "b") is True                # clients are independent: "b" has no history

    started = time.monotonic()
    clock.set(1000)
    for _ in range(3):
        assert limiter.allow("c")
    assert not limiter.allow("c")
    assert time.monotonic() - started < 0.1   # no sleeping anywhere

    print("03_rate_limiter: all checks passed")
