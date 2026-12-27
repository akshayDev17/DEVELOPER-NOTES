# Syllabus: Kafka First-Principles Coursework

> **Topic:** Apache Kafka Wire Protocol, Log Architecture, and Implementation Walkthrough  
> **Learner:** Senior engineer / self-study  
> **Reference Stack:** Apache Kafka (protocol guide, message schemas, design and implementation docs, KIPs), companion to the AMQP 0-9-1 coursework  
> **Backends:** NONE  
> **Scope knobs:** One running example (`page-views`, 200,000 events per second at peak), modules M1 through M18 covering Origins through the Appendix.  
> **Bibliography Format:** Per-module Sources (primary docs and schemas) -> Verification note; the full reference list and the limits of certainty are in M18.

## Module Table

| Module | Title | Status |
|---|---|---|
| **M1** | Origins — why a log, when a broker already exists | 📝 drafted, not yet reviewed |
| **M2** | How does one request begin and end on a raw TCP socket — and which answer belongs to which request? | 📝 drafted, not yet reviewed |
| **M3** | How do you write a value inside a request, such that both sides read back the same thing? | 📝 drafted, not yet reviewed |
| **M4** | How do you say which operation you want — and which version of its layout? | 📝 drafted, not yet reviewed |
| **M5** | How does a client start a conversation from nothing — and find where the data lives? | 📝 drafted, not yet reviewed |
| **M6** | What exactly am I writing to — the log the broker enforces | 📝 drafted, not yet reviewed |
| **M7** | What are the actual bytes of "a record"? | 📝 drafted, not yet reviewed |
| **M8** | How does a producer append a record — and know it is safe? | 📝 drafted, not yet reviewed |
| **M9** | How does a consumer read the log back — and how do many readers share it? | 📝 drafted, not yet reviewed |
| **M10** | Kafka or a queue — what differs, and which to choose? | 📝 drafted, not yet reviewed |
| **M11** | The sub-problem: everything else a cluster needs — administration, quotas, and errors | 📝 drafted, not yet reviewed |
| **M12** | The sub-problem: who am I, and over what transport — security | 📝 drafted, not yet reviewed |
| **M13** | Putting it together — the implementation walkthrough (pseudocode) | 📝 drafted, not yet reviewed |
| **M14** | Errata, gotchas, and version-dependence | 📝 drafted, not yet reviewed |
| **M15** | TODO | 📝 drafted, not yet reviewed |
| **M16** | Practical applications & patterns | 📝 drafted, not yet reviewed |
| **M17** | Background: versions, KIPs, who speaks what | 📝 drafted, not yet reviewed |
| **M18** | Appendix | 📝 drafted, not yet reviewed |

## Notes on status

- Every module was split from `system-design/deep-applications/archive/kafka.md`, which is kept as the source.
- Errors already found are marked in red inside the module where they occur. They are not yet fixed.
- "drafted, not yet reviewed" means the content has not been through a review pass the way the AMQP modules were.

## Repository Structure

```
system-design/deep-applications/kafka/
├── syllabus.md
└── modules/
    ├── m1-origins/README.md
    ├── m2-framing/README.md
    ├── m3-encoding/README.md
    ├── m4-api-keys/README.md
    ├── m5-conversation/README.md
    ├── m6-log-model/README.md
    ├── m7-record-batch/README.md
    ├── m8-producing/README.md
    ├── m9-consuming/README.md
    ├── m10-kafka-or-a-queue/README.md
    ├── m11-administration/README.md
    ├── m12-security/README.md
    ├── m13-implementation/README.md
    ├── m14-errata/README.md
    ├── m15-todo/README.md
    ├── m16-patterns/README.md
    ├── m17-background/README.md
    └── m18-appendix/README.md
```
