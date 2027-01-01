"""Producer-consumer in Python: queue.Queue is the bounded buffer.

Three shutdown styles on the same queue:
  1. poison pill (same idea as Java)
  2. Queue.shutdown()   (Python 3.13+; closest thing to Go's close(ch))
Also: task_done()/join() to wait until every put item has been PROCESSED, not merely taken.

Run: python3 producer_consumer.py
"""
import queue
import sys
import threading

PRODUCERS, PER_PRODUCER, CONSUMERS, CAPACITY = 4, 5_000, 3, 8
TOTAL = PRODUCERS * PER_PRODUCER
POISON = object()  # compared with `is`, never equal to a real item


def run_with_pills() -> None:
    q: queue.Queue = queue.Queue(maxsize=CAPACITY)
    seen = [0] * TOTAL
    seen_lock = threading.Lock()  # `seen[i] += 1` is read-modify-write; do not rely on the GIL to make it one step

    def consumer() -> None:
        while (item := q.get()) is not POISON:
            with seen_lock:
                seen[item] += 1
            q.task_done()
        q.task_done()

    def producer(base: int) -> None:
        for i in range(PER_PRODUCER):
            q.put(base + i)  # blocks while the queue is full

    consumers = [threading.Thread(target=consumer, daemon=True) for _ in range(CONSUMERS)]
    producers = [threading.Thread(target=producer, args=(p * PER_PRODUCER,), daemon=True) for p in range(PRODUCERS)]
    for t in consumers + producers:
        t.start()
    for t in producers:
        t.join(timeout=30)
    assert not any(t.is_alive() for t in producers), "a producer is stuck"
    q.join()  # returns once every put item has been task_done()'d, i.e. PROCESSED
    for _ in consumers:
        q.put(POISON)  # one pill per consumer, only after every producer finished
    for t in consumers:
        t.join(timeout=30)
    assert not any(t.is_alive() for t in consumers), "a consumer missed its pill"
    assert all(n == 1 for n in seen), "an item was lost or duplicated"
    assert q.qsize() == 0
    print(f"pills   : {TOTAL} items, each consumed exactly once")


def run_with_shutdown() -> None:
    q: queue.Queue = queue.Queue(maxsize=CAPACITY)
    seen = [0] * TOTAL
    seen_lock = threading.Lock()

    def consumer() -> None:
        while True:
            try:
                item = q.get()
            except queue.ShutDown:  # raised once the queue is shut down AND drained
                return
            with seen_lock:
                seen[item] += 1

    def producer(base: int) -> None:
        for i in range(PER_PRODUCER):
            q.put(base + i)

    consumers = [threading.Thread(target=consumer, daemon=True) for _ in range(CONSUMERS)]
    producers = [threading.Thread(target=producer, args=(p * PER_PRODUCER,), daemon=True) for p in range(PRODUCERS)]
    for t in consumers + producers:
        t.start()
    for t in producers:
        t.join(timeout=30)
    q.shutdown()  # no more puts; gets keep returning queued items, then raise ShutDown
    for t in consumers:
        t.join(timeout=30)
    assert not any(t.is_alive() for t in consumers), "a consumer is stuck"
    assert all(n == 1 for n in seen), "an item was lost or duplicated"
    print(f"shutdown: {TOTAL} items, each consumed exactly once (Queue.shutdown, Python 3.13+)")


if __name__ == "__main__":
    print(f"python {sys.version.split()[0]}")
    run_with_pills()
    if hasattr(queue.Queue, "shutdown"):
        run_with_shutdown()
    else:
        print("shutdown: skipped, needs Python 3.13+")
