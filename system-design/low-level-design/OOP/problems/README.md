# OOP practice problems

Five interview-style prompts, in increasing order of difficulty. Each prompt is deliberately as vague as a real interviewer's: the API, the edge cases and the scale are for you to discover by asking.

The difficulty is **not** algorithmic. It is the distance between the problem's own words and the OOP idea that fixes it: what has to be abstracted (a value, a hierarchy, an environment, a procedure, a lifecycle), how many pillars must cooperate, and how tempting the wrong first design is.

| # | Problem | Main idea | What you must see | The wrong first instinct |
| :-: | :--- | :--- | :--- | :--- |
| 1 | [Hotel booking](01_hotel_booking.md) | Encapsulation | Two dates are one concept with an invariant, and `overlaps()` belongs on it | Pass `(start, end)` pairs around and re-write the overlap check in every service |
| 2 | [Disk usage](02_disk_usage.md) | Polymorphism | A file and a folder are the same thing to the caller: "something with a size" | A `type == FILE` check and a recursive walker with a switch |
| 3 | [Rate limiter](03_rate_limiter.md) | Interface | Time is a dependency, so put a `Clock` behind an interface | Call `now()` inside the limiter, then fight flaky tests |
| 4 | [Board game engine](04_board_game_engine.md) | Abstract class (template method) | The turn loop is identical across games; only a few steps differ | Copy the loop per game, or one `Game` class full of `if (gameType == ...)` |
| 5 | [Parking spot lifecycle](05_parking_spot_lifecycle.md) | Polymorphism over *state*, plus composition | Behaviour changes while the object stays the same; an object can't change its class, so state becomes a held object | An `enum` plus `switch` in every method, or `ReservedSpot extends ParkingSpot` |

## Solutions

One folder per problem under each language: `<lang>/examples/NN_name/`.
Each solution file opens with the **wrong first design**, why it hurts, and the fix, then the runnable fixed version with a small self-check in `main`.

| Language | Run from inside the problem folder |
| :--- | :--- |
| Python | `python3 solution.py` |
| Java | `javac Main.java && java Main` |
| C++ | `g++ -std=c++17 -Wall -o sol solution.cpp && ./sol` |
| Go | `go run solution.go` |

Go has no inheritance, so problem 4 is where it differs most. See the comments in [golang/examples/04_board_game_engine](../golang/examples/04_board_game_engine/solution.go).
