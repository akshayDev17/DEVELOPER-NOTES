# System Design Master Curriculum & Reference Repository

> A comprehensive, first-principles curriculum and reference repository covering **Low-Level Design (LLD / OOD / Machine Coding)**, **High-Level Design (HLD / Distributed Systems)**, and **Deep Applications (Protocol & Engine Derivations)**.

---

## 🧭 Coursework Tracks

```mermaid
flowchart TD
    SD["<b>System Design Master Curriculum</b>"]
    
    SD --> LLD["<b>Low-Level Design (LLD / OOD)</b><br/>• OOP Foundations & Class Modeling<br/>• SOLID Principles & Clean Architecture<br/>• GoF Design Patterns (Creational/Structural/Behavioral)<br/>• Concurrency, Thread Safety & Synchronization<br/>• 30+ Machine Coding & Design Problems<br/><br/>👉 <b><a href='low-level-design/README.md'>Open LLD Coursework</a></b>"]
    
    SD --> HLD["<b>High-Level Design (HLD / Distributed Systems)</b><br/>• Networking Foundations (OSI, HTTP/2, gRPC)<br/>• Scalability, Load Balancers & Caching<br/>• Databases, Storage Engines & Partitioning<br/>• CAP Theorem, Consensus & Consistency<br/>• 30+ Distributed Systems Case Studies<br/><br/>👉 <b><a href='high-level-design/README.md'>Open HLD Coursework</a></b>"]

    SD --> DA["<b>Deep Applications</b><br/>• AMQP 0-9-1: Wire protocol & broker architecture (M1–M9)<br/>• Kafka: Protocol & partitioned commit log engine (M1–M18)<br/>• First-principles derivations down to bytes on the wire<br/><br/>👉 <b><a href='deep-applications/README.md'>Open Deep Applications</a></b>"]
```

---

## 🗂️ Repository Structure

```
system-design/
├── README.md                      <-- Master Navigation Hub (This file)
├── low-level-design/              <-- Low-Level Design (LLD) & OOD Track
│   ├── README.md                  <-- LLD Master Curriculum & Problem Taxonomy
│   ├── curriculum/                <-- One folder per phase, numbered by phase
│   │   ├── 00-oop-foundations/    <-- OOP Foundations & Class Relationships
│   │   ├── 01-solid-principles/   <-- SOLID Principles & Code Hygiene Examples
│   │   ├── 02-composition-over-inheritance/ <-- Why hold beats extend
│   │   ├── 03-design-patterns/    <-- Creational, Structural & Behavioral Patterns
│   │   ├── 04-concurrency/        <-- Locks, Thread Safety & Lock-Free Data Structures
│   │   ├── 05-schema-api-architecture/ <-- Schema Design, API Contracts & Clean Architecture
│   │   └── 06-interview-method/   <-- Think-aloud interview walkthroughs
│   ├── problem-solutions/         <-- 30+ Machine Coding Implementations
│   └── refreshers/                <-- Quick revision sheets
├── high-level-design/             <-- High-Level Design (HLD) & Distributed Systems Track
│   ├── README.md                  <-- HLD Master Curriculum & Case Study Taxonomy
│   ├── curriculum/                <-- One folder per phase, numbered in reading order
│   │   ├── 00-networking-foundations/    <-- OSI Layers, L4/L7, HTTP/1.1-2-3, gRPC, Gateways
│   │   ├── 01-scalability-building-blocks/ <-- Load Balancing, CDNs, Distributed Caching
│   │   ├── 02-database-architectures-storage-partitioning/ <-- Modeling, B-Trees/LSM, Sharding, Spatial
│   │   ├── 03-distributed-systems-theory/ <-- CAP/PACELC, Consensus (Raft/Paxos), 2PC/Saga
│   │   ├── 04-asynchronous-processing/   <-- Message Queues, Event Streaming, Delivery Guarantees
│   │   ├── 05-resiliency-reliability-observability/ <-- Circuit Breakers, Rate Limiters, Tracing
│   │   └── 07-interview-method/          <-- Estimation and the 7-step procedure
│   ├── problem-solutions/         <-- 30+ Real-World Distributed Architecture Case Studies
│   └── refreshers/                <-- Plain-English one-page refreshers per tool
└── deep-applications/             <-- First-Principles Systems Derivations (AMQP 0-9-1 & Kafka)
    ├── README.md                  <-- Index of Deep Application Courseworks
    ├── amqp-0-9-1/                <-- AMQP 0-9-1 Broker & Wire Protocol (M1–M9)
    │   ├── syllabus.md            <-- 9-Module Syllabus Blueprint
    │   └── modules/               <-- m1-origins through m9-confirms
    └── kafka/                     <-- Distributed Log Engine & Kafka Protocol (M1–M18)
        ├── syllabus.md            <-- 18-Module Syllabus Blueprint
        └── modules/               <-- m1-origins through m18-appendix
```

---

## 📊 Comparison Matrix: LLD vs. HLD vs. Deep Applications

| Dimension | Low-Level Design (LLD / OOD) | High-Level Design (HLD / Distributed Systems) | Deep Applications |
| :--- | :--- | :--- | :--- |
| **Primary Scope** | Micro-architecture within a single process | Macro-architecture across server clusters | First-principles protocol & engine internals |
| **Core Abstractions** | Classes, Interfaces, Patterns, Locks, Memory | Services, Load Balancers, Databases, Queues | Frames, Schemas, Record Batches, Log Files, Offsets |
| **Guiding Principles** | SOLID, DRY, Clean Code, Thread Safety | CAP Theorem, PACELC, High Availability, SLA | Zero-copy, Sequential I/O, Page Cache, DMA |
| **Primary Output** | Extensible, thread-safe code + UML diagrams | Component architecture + Data schemas + Capacity math | End-to-end wire protocol & storage engine specs |
| **Target Audience** | SDE-1, SDE-2, SDE-3 | SDE-2, SDE-3, Staff / Principal Engineers | Systems Engineers, Infrastructure & Platform Engineers |
| **Direct Link** | 📖 [LLD Coursework](low-level-design/README.md) | 📖 [HLD Coursework](high-level-design/README.md) | 📖 [Deep Applications](deep-applications/README.md) |

---

## ⚡ Deep Applications: Bridging LLD and HLD

While **HLD** treats middleware like Kafka or RabbitMQ as black-box architectural blocks and **LLD** focuses on in-memory class design, **Deep Applications** bridges both by building complex distributed software from first principles:

* **[AMQP 0-9-1 Coursework](deep-applications/amqp-0-9-1/syllabus.md)** (Modules 1–9): Derives the AMQP wire protocol, framing model, exchange-queue routing, channel multiplexing, and publisher confirmations.
* **[Kafka Coursework](deep-applications/kafka/syllabus.md)** (Modules 1–18): Derives the partitioned commit log, zero-copy socket I/O, leader/follower replication, consumer groups, idempotent producers, and transactional processing.

---

## 🗓️ Master Study Roadmap

```mermaid
gantt
    title Complete System Design Study Roadmap
    dateFormat YYYY-MM-DD
    axisFormat Month %m
    section LLD Track
    OOP & SOLID Foundations            :active, 2026-01-01, 2026-02-01
    GoF Patterns & UML Modeling        : 2026-02-01, 2026-03-01
    Concurrency & Machine Coding Cases : 2026-03-01, 2026-04-01
    section HLD Track
    Networking, Caching & Storage      : 2026-04-01, 2026-05-01
    Distributed Theory & Event Streams : 2026-05-01, 2026-06-01
    Distributed Architecture Mocks     : 2026-06-01, 2026-07-01
    section Deep Applications
    AMQP 0-9-1 Protocol & Broker       : 2026-07-01, 2026-08-01
    Kafka Log Engine & Protocol        : 2026-08-01, 2026-09-01
```
