# Syllabus: AMQP 0-9-1 First-Principles Coursework

> **Topic:** AMQP 0-9-1 Wire Protocol, Broker Architecture, and Implementation Walkthrough  
> **Learner:** Senior engineer / self-study  
> **Reference Stack:** RabbitMQ / AMQP 0-9-1 Specification (John O'Hara / JPMorgan Chase origin stack)  
> **Backends:** NONE  
> **Scope knobs:** No running spine (modular chapter-by-chapter derivation), modules M1 through M9 covering Origins through Publisher Confirms.  
> **Bibliography Format:** `authorYearTopic` key format, section order: Stack-docs -> Sources (O'Hara paper, AMQP 0-9-1 Spec, RabbitMQ Errata) -> Verification note.

## Module Table

| Module | Title | Status |
|---|---|---|
| **M1** | Origins — Why a Broker Exists at All | ✅ verified |
| **M2** | How Does One Turn Begin and End on a Raw TCP Socket? | ✅ verified |
| **M3** | How Do You Write a Value Inside the Payload? | ✅ verified |
| **M4** | How Do You Signal Which Specific Operation You Want to Execute? | ✅ verified |
| **M5** | How Do Two Peers Start — and End — a Conversation? | ✅ verified |
| **M6** | Where Does the Message Go — Exchanges, Bindings, and Routing Rules | ✅ verified |
| **M7** | How Does the Publisher Actually Stream a Message onto the Wire? | ✅ verified |
| **M8** | How Does a Consumer Receive a Message and Tell the Broker It's Done? | ✅ verified |
| **M9** | How Does the Publisher Know It Actually Worked? | ✅ verified |

## Repository Structure

```
system-design/deep-applications/amqp-0-9-1/
├── syllabus.md
└── modules/
    ├── m1-origins/README.md
    ├── m2-framing/README.md
    ├── m3-encoding/README.md
    ├── m4-methods/README.md
    ├── m5-handshake/README.md
    ├── m6-routing/README.md
    ├── m7-publishing/README.md
    ├── m8-consuming/README.md
    └── m9-confirms/README.md
```
