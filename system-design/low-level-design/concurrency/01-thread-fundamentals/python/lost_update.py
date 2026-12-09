"""
The GIL does not make a read-modify-write atomic.

The GIL lets one bytecode run at a time, but `counter += 1` is several bytecodes (load, add, store), and the
interpreter may switch threads between them. Whether it actually does depends on the CPython version: the interpreter
only checks for a thread switch at certain instructions (calls, backward jumps). So:

  1. `counter += 1`          plain loop: may NOT lose updates on your CPython (an implementation detail, not a promise)
  2. `counter += one()`      a function call sits between the load and the store: a switch point. Loses updates.
  3. the same under a Lock   correct. Asserted.

Races are nondeterministic, so cases 1 and 2 only REPORT what was observed.

Run:  python3 lost_update.py
"""
import dis
import sys
import threading

THREADS = 4
PER_THREAD = 250_000
EXPECTED = THREADS * PER_THREAD

counter = 0
lock = threading.Lock()


def one() -> int:
    return 1


def plain_worker():
    global counter
    for _ in range(PER_THREAD):
        counter += 1                      # LOAD_GLOBAL, LOAD_CONST, BINARY_OP, STORE_GLOBAL


def call_worker():
    global counter
    for _ in range(PER_THREAD):
        counter += one()                  # a call between the load and the store


def locked_worker():
    global counter
    for _ in range(PER_THREAD):
        with lock:
            counter += one()


def run(worker) -> int:
    global counter
    counter = 0
    threads = [threading.Thread(target=worker) for _ in range(THREADS)]
    for t in threads:
        t.start()
    for t in threads:
        t.join()
    return counter


def observe(label: str, worker, runs: int = 5) -> None:
    results = [run(worker) for _ in range(runs)]
    lost_runs = sum(1 for r in results if r != EXPECTED)
    print(f"{label}: expected {EXPECTED}, observed {results} -> lost updates in {lost_runs}/{runs} runs")
    if lost_runs == 0:
        print("  (did NOT lose updates here; that is luck, not safety)")


if __name__ == "__main__":
    gil = getattr(sys, "_is_gil_enabled", lambda: True)()
    print(f"python {sys.version.split()[0]}, GIL enabled: {gil}, default switch interval: {sys.getswitchinterval()} s")
    dis.dis(plain_worker)

    observe("1 plain  `+= 1`       ", plain_worker)
    sys.setswitchinterval(1e-6)           # ask the interpreter to consider switching threads far more often
    observe("1 plain  `+= 1`, 1 us ", plain_worker)
    sys.setswitchinterval(0.005)
    observe("2 call   `+= one()`   ", call_worker)

    for _ in range(5):
        assert run(locked_worker) == EXPECTED, "locked counter lost updates"
    print(f"3 locked `+= one()`   : expected {EXPECTED}, observed {EXPECTED} in all 5 runs (asserted)")
