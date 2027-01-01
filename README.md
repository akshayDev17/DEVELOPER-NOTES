# Developer Notes

My self-study notes and courses on software engineering.

Some folders are full courses, with a reading order, runnable code and design exercises. Others are compact reference notes. Each section below says what you will find inside.

## Contents

- **Courses**
  - [System design](#system-design)
  - [Development strategies](#development-strategies)
  - [Programming languages and runtimes](#programming-languages-and-runtimes)
  - [Time complexity](#time-complexity)
- **Reference notes**
  - [Operating systems](#operating-systems)
  - [Data structures and algorithms](#data-structures-and-algorithms)
  - [Developer tools](#developer-tools)
  - [iOS and Swift](#ios-and-swift)

---

## System design

[`system-design/`](system-design/README.md) is the largest part of the repository. It looks at software design from three heights: the classes inside one program, the machines that make up one system, and the internals of the infrastructure those systems rely on.

- [**Low-level design**](system-design/low-level-design/README.md): how to structure the code of a single application.
  - [Object-oriented foundations](system-design/low-level-design/curriculum/00-oop-foundations/), [SOLID](system-design/low-level-design/curriculum/01-solid-principles/), [composition over inheritance](system-design/low-level-design/curriculum/02-composition-over-inheritance/) and [design patterns](system-design/low-level-design/curriculum/03-design-patterns/)
  - [Concurrency](system-design/low-level-design/curriculum/04-concurrency/), from threads up to classic patterns, and [schema, API and clean architecture](system-design/low-level-design/curriculum/05-schema-api-architecture/)
  - About 30 [worked problems](system-design/low-level-design/problem-solutions/README.md), such as a parking lot, chess and a rate limiter
- [**High-level design**](system-design/high-level-design/README.md): how to build systems that run across many machines.
  - A [phased curriculum](system-design/high-level-design/curriculum/): networking, scaling and caching, data, distributed theory, asynchronous processing, resiliency and the interview method
  - About 30 [worked problems](system-design/high-level-design/problem-solutions/README.md), such as Uber, Netflix and a payment gateway
  - Short plain-English [refreshers](system-design/high-level-design/refreshers/README.md) for when a term has slipped your mind
- [**Deep applications**](system-design/deep-applications/README.md): building real infrastructure from first principles, down to the bytes on the wire.
  - [AMQP 0-9-1](system-design/deep-applications/amqp-0-9-1/syllabus.md): the protocol behind RabbitMQ
  - [Kafka](system-design/deep-applications/kafka/syllabus.md): a partitioned commit log and its protocol

## Development strategies

[`development-strategies/`](development-strategies/README.md) is about **how** software gets built, where system design is about **what** gets built. It covers the habits and processes a team works by.

- [**Test-first**](development-strategies/test-first/README.md): TDD, BDD and ATDD
- [**Workflow**](development-strategies/workflow/README.md): Waterfall, Scrum, Kanban, Extreme Programming and modern delivery
- [**Verification**](development-strategies/verification/README.md): the test pyramid, property-based, mutation and contract testing
- [**Design**](development-strategies/design/README.md): domain-driven design and design for testability

## Programming languages and runtimes

[`programming-languages-coursework/`](programming-languages-coursework/syllabus.md) explains what happens underneath the code you write. It asks how memory, types and concurrency work, across C, C++, Go and Swift.

- [Foundations of language runtimes](programming-languages-coursework/modules/m01-foundations-and-runtimes/README.md): compile time and run time, typing, stack and heap, garbage collection
- [C](programming-languages-coursework/modules/m02-c-memory-and-scope/README.md): memory alignment, scope, function pointers, manual allocation
- [C++](programming-languages-coursework/modules/m03-cpp-abstractions-and-containers/README.md): containers, sorting internals, abstract classes
- [Go](programming-languages-coursework/modules/m04-go-runtime-and-concurrency/README.md): the compiler pipeline, goroutines and escape analysis
- [Swift and iOS](programming-languages-coursework/modules/m05-swift-ios-type-system-and-ui/README.md): the type system and native app architecture

## Time complexity

[`time-complexity-coursework/`](time-complexity-coursework/syllabus.md) teaches how to measure an algorithm's cost and **prove** the result, not just quote it.

- [Big-O and upper bounds](time-complexity-coursework/modules/m01-foundations-and-big-o/README.md)
- [Lower, tight and strict bounds](time-complexity-coursework/modules/m02-omega-theta-small-o/README.md)
- [Recurrences, the Master Theorem and complexity classes](time-complexity-coursework/modules/m03-recurrences-and-complexity-classes/README.md)
- [Algorithm proofs](time-complexity-coursework/modules/m04-algorithmic-proofs-and-euclidean-gcd/README.md), with Euclid's GCD as the main case

---

## Operating systems

[`operatingSystems/`](operatingSystems/) holds notes on how an operating system shares one computer among many programs. Most topics have diagrams.

- [Basics](operatingSystems/preliminary/README.md): what an OS is for, its structure, interrupts and I/O
- [Processes](operatingSystems/processes/README.md): states, context switches and communication between processes
- [Threads](operatingSystems/threads/README.md): threading models, `fork` and `exec`
- [CPU scheduling](operatingSystems/scheduling/README.md): first-come first-served, shortest job first, priority and round robin
- [Process synchronisation](operatingSystems/processSynchronisation/README.md): race conditions, semaphores and the classic problems
- [Deadlocks](operatingSystems/deadlocks/README.md): conditions, prevention and the Banker's algorithm
- [Memory management](operatingSystems/memoryManagement/README.md): contiguous and non-contiguous allocation
- [Virtual machines](operatingSystems/virtualMachines/README.md): a short introduction

## Data structures and algorithms

[`dataStructures/`](dataStructures/README.md) is small for now. It holds one comparison: **quicksort against merge sort**, including why quicksort makes better use of the CPU cache.

## Developer tools

[`developer-tools/`](developer-tools/README.md) covers the tools you use to reach a machine and work on it.

- [Terminal emulators](developer-tools/terminal-emulators.md): from teletype machines to pseudo-terminals
- [SSH](developer-tools/ssh.md): how a session is set up, keys and tunneling
- [File transfer](developer-tools/file-transfer.md): FTP, SFTP and why SFTP replaced FTP

## iOS and Swift

[`IOS/`](IOS/) holds working notes from learning Apple development.

- [Learning Swift](IOS/learnSwift/README.md): language basics, classes, properties and protocols, with sample `.swift` files and a cheat sheet
- [Xcode notes](IOS/xcodeNotes/README.md): building projects, views, app extensions and useful tips
