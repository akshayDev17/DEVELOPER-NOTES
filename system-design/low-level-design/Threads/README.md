
## Analogy of process (closed program) and thread (fundamental unit of execution)
- say program == "Bake a cake", thread pool = You, your sister, your mother, your father.
- House: shared memory space, another person's house = another process's shared memory space
    - hence inter process communication will be relatively tough
- steps (tasks) of the Recipe == can be scheduled and carried out upon threads
    - you bring up all ingredients
    - sister whisks the eggs
    - father grinds the sugar and whisks it with butter
    - mother heats up the milk and melts the chocolate, and brings up all purpose flour and cocoa powder. 
    - and so on.., essentially each task gets assigned to the idle thread.

## Thread vs Runnable vs Callable
- `Thread`: abstract class, a concrete class is supposed to implement the run method.
- `Runnable`: interface, a concrete class is supposed to implement the run method.
    - more advantageous as a class can implement multiple other interfaces in addition to being `Runnable` (thread compliant) as well.
- `Callable`: interface, a concrete class is supposed to implement the `call` method; unlike `run`, it returns a value (via `Future`) and can throw checked exceptions.

<details>
<summary>💡 Thread vs Runnable vs Callable — one example each (click to expand)</summary>

```java
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

// 1. THREAD — extend the Thread class and override run(); start() launches a new OS thread.
//    Downside: single inheritance, so the class cannot extend anything else.
class MyThread extends Thread {
    @Override
    public void run() {
        for (int i = 0; i < 5; i++) {
            System.out.println("Thread " + Thread.currentThread().getId() + " is running: Loop " + i);
            try {
                Thread.sleep(500); // 500 ms
            } catch (InterruptedException e) {
                System.out.println("Thread interrupted");
            }
        }
    }
}

// 2. RUNNABLE — implement run(); no return value, cannot throw checked exceptions.
//    Advantage over Thread: the class can still implement other interfaces.
class MyRunnable implements Runnable {
    @Override
    public void run() {
        for (int i = 0; i < 5; i++) {
            System.out.println("Runnable " + Thread.currentThread().getId() + " is running: Loop " + i);
            try {
                Thread.sleep(500); // 500 ms
            } catch (InterruptedException e) {
                System.out.println("Runnable interrupted");
            }
        }
    }
}

// 3. CALLABLE — implement call(); returns a value and can throw checked exceptions.
//    Normally submitted to an ExecutorService; the result is read back via a Future.
class MyCallable implements Callable<String> {
    @Override
    public String call() throws Exception {
        Thread.sleep(500);
        return "Callable " + Thread.currentThread().getId() + " finished";
    }
}

public class ThreadExample {
    public static void main(String[] args) throws Exception {
        // 1. Thread: instantiate and start directly
        new MyThread().start();

        // 2. Runnable: wrap the object in a Thread, then start
        new Thread(new MyRunnable()).start();

        // 3. Callable: submit to an executor, collect the result from a Future
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<String> future = executor.submit(new MyCallable());
        System.out.println(future.get()); // blocks until the callable finishes
        executor.shutdown();
    }
}
```

</details>

### Same pattern in other languages

<details>
<summary>🐍 Python — Thread vs Runnable vs Callable (click to expand)</summary>

```python
import threading
import time
from concurrent.futures import ThreadPoolExecutor

# 1. THREAD — subclass threading.Thread and override run(); start() launches it.
#    Downside: single inheritance — the class cannot extend anything else.
class MyThread(threading.Thread):
    def run(self):
        for i in range(5):
            print(f"Thread {self.ident} is running: Loop {i}")
            time.sleep(0.5)  # 500 ms

# 2. RUNNABLE — a plain function (or any callable) passed as target=.
#    No interface needed, so the function/class can still do anything else.
def my_runnable():
    for i in range(5):
        print(f"Runnable {threading.current_thread().ident} is running: Loop {i}")
        time.sleep(0.5)

# 3. CALLABLE — submit a callable to an executor; the result comes back via Future.
def my_callable():
    time.sleep(0.5)
    return f"Callable {threading.current_thread().ident} finished"

if __name__ == "__main__":
    # 1. Thread: instantiate the subclass and start
    MyThread().start()

    # 2. Runnable: pass the function to a Thread
    threading.Thread(target=my_runnable).start()

    # 3. Callable: submit to an executor, read the result from a Future
    with ThreadPoolExecutor() as executor:
        future = executor.submit(my_callable)
        print(future.result())  # blocks until the callable finishes
```

</details>

<details>
<summary>➕➕ C++ — std::thread vs callable vs std::async (click to expand)</summary>

```cpp
#include <chrono>
#include <future>
#include <iostream>
#include <sstream>
#include <string>
#include <thread>

// 1. THREAD — std::thread runs any callable; join() blocks until it finishes.
//    Like Java Thread: fire-and-forget — no return value comes back from the function.
void my_thread() {
    for (int i = 0; i < 5; i++) {
        std::cout << "Thread " << std::this_thread::get_id()
                  << " is running: Loop " << i << "\n";
        std::this_thread::sleep_for(std::chrono::milliseconds(500));
    }
}

// 2. RUNNABLE — a functor (or lambda / plain function) handed to std::thread.
//    No interface to implement, so the type can still inherit from anything.
struct MyRunnable {
    void operator()() {
        for (int i = 0; i < 5; i++) {
            std::cout << "Runnable " << std::this_thread::get_id()
                      << " is running: Loop " << i << "\n";
            std::this_thread::sleep_for(std::chrono::milliseconds(500));
        }
    }
};

// 3. CALLABLE — std::async + std::future: the task returns a value,
//    and any exception it throws is re-thrown by future.get().
std::string my_callable() {
    std::this_thread::sleep_for(std::chrono::milliseconds(500));
    std::ostringstream os;
    os << "Callable " << std::this_thread::get_id() << " finished";
    return os.str();
}

int main() {
    // 1. Thread: construct and join
    std::thread t1(my_thread);
    t1.join();

    // 2. Runnable: same mechanism with a functor / lambda
    std::thread t2(MyRunnable{});
    t2.join();

    // 3. Callable: async + future — collect the value
    std::future<std::string> future = std::async(std::launch::async, my_callable);
    std::cout << future.get() << "\n"; // blocks until the callable finishes
    return 0;
}
```

</details>

<details>
<summary>🐹 Go — goroutines, go-able functions, and channels as the Future (click to expand)</summary>

```go
package main

import (
	"fmt"
	"sync"
	"time"
)

// 1. THREAD — a goroutine is Go's lightweight thread: launch any function with `go`.
//    Fire-and-forget: the return value (if any) is discarded, so results must be
//    communicated out-of-band (channels, shared state, etc.).
func myThread() {
	for i := 0; i < 5; i++ {
		fmt.Println("Thread is running: Loop", i)
		time.Sleep(500 * time.Millisecond)
	}
}

// 2. RUNNABLE — any function or closure can be `go`-ed; there is no interface to implement.
func myRunnable() {
	for i := 0; i < 5; i++ {
		fmt.Println("Runnable is running: Loop", i)
		time.Sleep(500 * time.Millisecond)
	}
}

// 3. CALLABLE — the goroutine computes a value and sends it on a channel;
//    receiving from the channel is Go's equivalent of Future.get().
func myCallable(ch chan<- string) {
	time.Sleep(500 * time.Millisecond)
	ch <- "Callable finished"
}

func main() {
	// 1. Thread: launch and wait (WaitGroup is the idiomatic join)
	//    go func() { ... }() runs an anonymous closure on a brand-new goroutine:
	//      wg.Add(1)        -> register one goroutine main is waiting on
	//      defer wg.Done()  -> decrement the counter when the goroutine finishes
	//                          (defer guarantees it runs even if the code panics)
	//      wg.Wait()        -> block main until the counter is back to zero
	var wg sync.WaitGroup
	wg.Add(1)
	go func() {
		defer wg.Done()
		myThread()
	}()
	wg.Wait()

	// 2. Runnable: the same `go` keyword with any function/closure
	wg.Add(1)
	go func() {
		defer wg.Done()
		myRunnable()
	}()
	wg.Wait()

	// 3. Callable: channel as the Future — receive blocks until the value arrives.
	//    No WaitGroup needed here: <-ch blocks main until the goroutine sends, so the
	//    receive itself is both the synchronization point AND the result delivery.
	ch := make(chan string)
	go myCallable(ch)
	fmt.Println(<-ch)
}
```

</details>


## ExecutorService
- A pool manager: it handles thread creation, lifecycle, and reuse internally, so you never touch raw threads — you only hand it the task (function) you want executed on a worker thread.
- Two ways to submit work:
    - `execute(task)` — fire-and-forget: runs the task, no result comes back (Runnable only)
    - `submit(task)` — returns a `Future` that you can block on for the task's result (Callable/Runnable)
- The service also owns the task queue (tasks wait when every worker is busy) and cleanup (`shutdown()` — always call it when done, or your program won't terminate).

- 🎂 Back to the bake-a-cake analogy: the ExecutorService is the kitchen manager who runs the whole bake-off:
    - You (the main thread) stop walking around the kitchen assigning steps by hand — you just hand the manager the recipe steps (tasks) and it does the coordination
    - The manager keeps track of which family members are idle (the thread pool) and assigns each step to whoever is free
    - If every member is busy, the manager pins the step to the fridge (the task queue) until someone frees up
    - When a step produces a result — e.g. "chocolate melted" — the manager brings it to you (the `Future`) instead of you polling everyone
    - When the bake-off is over, the manager dismisses everyone (`shutdown()`) — no need to track each member yourself

### ExecutorService across languages

<details>
<summary>☕ Java — ExecutorService in action (click to expand)</summary>

```java
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public class ExecutorDemo {
    public static void main(String[] args) throws Exception {
        // fixed pool of 4 worker threads (the 4 family members in the kitchen)
        ExecutorService executor = Executors.newFixedThreadPool(4);

        // fire-and-forget task: execute() runs the task, no result comes back
        // (Runnable -> run() cannot throw checked exceptions, hence try/catch)
        executor.execute(() -> {
            for (int i = 0; i < 5; i++) {
                System.out.println("Task " + Thread.currentThread().getName() + " is running: Loop " + i);
                try {
                    Thread.sleep(500); // 500 ms
                } catch (InterruptedException e) {
                    System.out.println("Task interrupted");
                }
            }
        });

        // task with a result: submit() returns a Future you can block on
        // (Callable -> call() may throw checked exceptions, so no try/catch needed)
        Future<String> future = executor.submit(() -> {
            for (int i = 0; i < 5; i++) {
                Thread.sleep(500); // 500 ms
            }
            return "Task " + Thread.currentThread().getName() + " finished";
        });
        System.out.println(future.get()); // blocks until the task finishes

        // cleanup: no new tasks, waits for running ones, then releases threads
        executor.shutdown();
    }
}
```

</details>

<details>
<summary>🐍 Python — ThreadPoolExecutor in action (click to expand)</summary>

```python
import threading
import time
from concurrent.futures import ThreadPoolExecutor


# fire-and-forget task: submitted, result not used
def my_task():
    for i in range(5):
        print(f"Task {threading.current_thread().ident} is running: Loop {i}")
        time.sleep(0.5)  # 500 ms


# task with a result: same 5-iteration work, then returns a value
def my_task_with_result():
    for i in range(5):
        time.sleep(0.5)  # 500 ms
    return f"Task {threading.current_thread().ident} finished"


# fixed pool of 4 worker threads (the 4 family members in the kitchen)
with ThreadPoolExecutor(max_workers=4) as executor:
    # fire-and-forget: submit a task, ignore the result
    executor.submit(my_task)

    # task with a result: submit() returns a Future; .result() blocks until done
    future = executor.submit(my_task_with_result)
    print(future.result())

# exiting the `with` block calls shutdown() automatically:
# no new tasks are accepted and pending ones are awaited
```

</details>

<details>
<summary>➕➕ C++ — no standard executor; closest standard analogs (click to expand)</summary>

```cpp
#include <chrono>
#include <future>
#include <iostream>
#include <string>
#include <thread>

// C++ has NO standard ExecutorService. std::async is the closest standard
// analog for "submit a task, get a result" (like executor.submit());
// real thread pools are hand-rolled or come from libraries (e.g., Intel TBB).
int main() {
    // fire-and-forget analog -> std::thread + join() (no result back)
    std::thread t([] {
        for (int i = 0; i < 5; i++) {
            std::cout << "Task " << std::this_thread::get_id()
                      << " is running: Loop " << i << "\n";
            std::this_thread::sleep_for(std::chrono::milliseconds(500));
        }
    });
    t.join(); // like shutdown: wait for the worker to finish

    // submit a task that returns a value -> std::future
    std::future<std::string> future = std::async(std::launch::async, [] {
        for (int i = 0; i < 5; i++) {
            std::this_thread::sleep_for(std::chrono::milliseconds(500));
        }
        return std::string("Task finished");
    });
    std::cout << future.get() << "\n"; // blocks until the task finishes

    return 0;
}
```

</details>

<details>
<summary>🐹 Go — the worker-pool pattern (click to expand)</summary>

```go
package main

import (
	"fmt"
	"sync"
	"time"
)

// Go has no ExecutorService either — the idiomatic analog is a worker pool:
// a fixed number of goroutines (the 4 family members) pulling jobs off a channel.

func main() {
	const workers = 4
	jobs := make(chan int)

	var wg sync.WaitGroup
	// hire the workers: each keeps pulling jobs until the channel closes
	for i := 0; i < workers; i++ {
		wg.Add(1)
		go func(id int) {
			defer wg.Done()
			for job := range jobs {
				// each job does the same 5-iteration loop as the earlier examples
				for step := 0; step < 5; step++ {
					fmt.Printf("worker %d: job %d, Loop %d\n", id, job, step)
					time.Sleep(500 * time.Millisecond)
				}
			}
		}(i) // i passed by value — avoids loop-variable capture pitfalls
	}

	// submit the tasks (jobs)
	jobs <- 1
	jobs <- 2
	jobs <- 3
	close(jobs) // no more jobs -> workers drain the channel and exit

	wg.Wait() // wait for everyone to finish
}
```

</details>

## Thread Safety
- `start()`: creates the thread and calls the `run()`; `run()`: houses the main code to be run to execute the task in that thread.
    - use 2 constructor calls to create 2 thread objects, but call `thread.start()` once only, but for the 2nd directly call `thread.run()`. The latter runs in main thread.
    - thread thats already started cannot be started again, so calling start twice on the same thread object: `IllegalThreadStateException`.
- why these are the toolbox of thread safety: threads share memory, so concurrent access to the same data can corrupt it — each mechanism below is a strategy for keeping that shared state consistent (preventing race conditions, torn reads/writes, and lost updates).
- `synchronization`: `synchronized` blocks/locks enforce mutual exclusion, so only one thread at a time can touch shared data — preventing concurrent reads/writes from corrupting it.
- `immutable objects`: fields can't change after construction, so the object can be shared freely with zero locking — nothing to corrupt when no thread can modify it.
- `concurrent collections`: ready-made thread-safe structures (e.g., `ConcurrentHashMap`, `CopyOnWriteArrayList`) that manage their own internal locking — shared collections stay consistent without hand-written sync.
- `atomic variables`: `AtomicInteger`, `AtomicReference`, etc. do lock-free, thread-safe single-variable updates (via CAS) — ideal for counters/flags where full locking is overkill.
- `thread-local variables`: `ThreadLocal<T>` gives each thread its own private copy of the value — sharing is removed entirely, so the race disappears because the data is never actually shared.