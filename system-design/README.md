# System Design Master Interview Preparation Repository

> A comprehensive, ground-up curriculum and reference repository for **Low-Level Design (LLD / OOD / Machine Coding)** and **High-Level Design (HLD / Distributed Systems)** interview preparation.

---

## 🧭 Coursework Tracks

```mermaid
flowchart TD
    SD["<b>System Design Master Curriculum</b>"]
    
    SD --> LLD["<b>Low-Level Design (LLD / OOD)</b><br/>• Object-Oriented Foundations & UML<br/>• SOLID Principles & Clean Architecture<br/>• Gang of Four (GoF) Design Patterns<br/>• Concurrency, Mutexes & State Safety<br/>• 30+ Machine Coding Problems<br/><br/>👉 <b><a href='low-level-design/README.md'>Open LLD Coursework</a></b>"]
    
    SD --> HLD["<b>High-Level Design (HLD / Distributed Systems)</b><br/>• Scalability, Networking & Caching<br/>• Databases, Storage Engines & Sharding<br/>• CAP Theorem, Consensus & Consistency<br/>• Message Queues (Kafka) & Resiliency<br/>• 30+ Distributed Systems Case Studies<br/><br/>👉 <b><a href='high-level-design/README.md'>Open HLD Coursework</a></b>"]
```

---

## 🗂️ Directory Structure

```
system-design/
├── README.md                      <-- Root Master Navigation Hub (This file)
├── low-level-design/              <-- Low-Level Design (LLD) & OOD Track
│   └── README.md                  <-- Complete LLD Master Coursework & Problem Taxonomy
└── high-level-design/             <-- High-Level Design (HLD) & Distributed Systems Track
    └── README.md                  <-- Complete HLD Master Coursework & Architecture Case Studies
```

---

## 📊 Comparison Matrix: LLD vs. HLD

| Dimension | Low-Level Design (LLD / OOD) | High-Level Design (HLD / Distributed Systems) |
| :--- | :--- | :--- |
| **Primary Scope** | Micro-architecture inside a single process / machine | Macro-architecture across a cluster of distributed servers |
| **Core Abstractions** | Classes, Objects, Interfaces, Design Patterns, Data Structures | Microservices, Load Balancers, Databases, Caches, Message Queues |
| **Guiding Principles** | SOLID, DRY, KISS, YAGNI, Composition over Inheritance | CAP Theorem, PACELC, ACID vs BASE, High Availability, SLA/SLO |
| **Output in Interview** | Working, extensible, thread-safe code + Class & Sequence diagrams | End-to-end component architecture diagram + Data schemas + Capacity math |
| **Interview Duration** | 45–90 minutes (Whiteboard or Machine Coding) | 45–60 minutes (Whiteboard / Architecture Diagramming) |
| **Target Roles** | SDE-1, SDE-2, SDE-3 | SDE-2, SDE-3, Staff / Principal Engineers, Engineering Managers |
| **Direct Link** | 📖 [Low-Level Design Coursework](low-level-design/README.md) | 📖 [High-Level Design Coursework](high-level-design/README.md) |

---

## 🗓️ Master Study Roadmap

```mermaid
gantt
    title Complete System Design Study Roadmap (LLD + HLD)
    dateFormat  X
    axisFormat Month %s
    section LLD Track
    OOP Foundations & SOLID Principles :active, 1, 1
    GoF Design Patterns & UML          : 2, 2
    Concurrency & Machine Coding Cases : 3, 3
    section HLD Track
    Networking, Caching & DB Engines   : 4, 4
    Distributed Theory & Message Queues: 5, 5
    Distributed Case Studies & Mocks   : 6, 6
```