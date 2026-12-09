"""functools.lru_cache is thread-safe, and it can still run the function twice for the same key.

The cache's own bookkeeping stays coherent. The sequence "miss -> call -> store" is not atomic,
so threads that miss the same key together all call the function (a stampede).
The second half fixes it with one in-flight future per key, as in the Java LoadingCache
(no eviction here: the point is the in-flight bookkeeping, not the LRU).

Run: python3 lru_cache_duplicate_calls.py
"""
import functools
import threading
import time
from concurrent.futures import Future

THREADS = 16


def run_together(task) -> None:
    gate = threading.Barrier(THREADS)

    def body() -> None:
        gate.wait()
        task()

    ts = [threading.Thread(target=body, daemon=True) for _ in range(THREADS)]
    for t in ts:
        t.start()
    for t in ts:
        t.join(timeout=10)
    assert not any(t.is_alive() for t in ts), "a thread is stuck"


# 1. lru_cache: coherent, but may call more than once.
calls = 0
calls_lock = threading.Lock()


@functools.lru_cache(maxsize=128)
def slow_square(x: int) -> int:
    global calls
    with calls_lock:
        calls += 1
    time.sleep(0.05)
    return x * x


run_together(lambda: slow_square(7))
print(f"lru_cache  : {THREADS} threads asked for key 7 at once -> function ran {calls} times [observed, not asserted]")


# 2. one in-flight Future per key: the first thread loads, the rest wait for it.
class LoadingCache:
    def __init__(self, loader):
        self._loader = loader
        self._lock = threading.Lock()
        self._values = {}
        self._in_flight: dict = {}

    def get(self, key):
        with self._lock:  # decide who loads; never hold the lock while loading
            if key in self._values:
                return self._values[key]
            fut = self._in_flight.get(key)
            mine = fut is None
            if mine:
                fut = self._in_flight[key] = Future()
        if not mine:
            return fut.result(timeout=10)
        try:
            value = self._loader(key)
        except BaseException as exc:
            with self._lock:
                self._in_flight.pop(key, None)
            fut.set_exception(exc)
            raise
        with self._lock:  # store the value BEFORE removing the in-flight marker, in one lock hold
            self._values[key] = value
            self._in_flight.pop(key, None)
        fut.set_result(value)
        return value


loads = 0


def loader(key: int) -> int:
    global loads
    with calls_lock:
        loads += 1
    time.sleep(0.05)
    return key * key


cache = LoadingCache(loader)
results = []
run_together(lambda: results.append(cache.get(7)))
assert loads == 1, f"loader ran {loads} times"
assert results == [49] * THREADS
print(f"in-flight  : {THREADS} threads asked for key 7 at once -> loader ran {loads} time [asserted]")
