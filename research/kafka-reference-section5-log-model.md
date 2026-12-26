# Reference archive — §5 (the log model), pre-derivation version

This is the full, previously-written content of §5 (the log model) in `kafka.md`, saved here for reference before that chapter was rebuilt using the same first-principles derivation method used in `amqp.md` (Origins → one question per section → each section's last question opens the next).

All facts here remain accurate and sourced from the Kafka protocol guide, the message schemas, the design docs and the KIPs. They are re-derived in the main document rather than stated directly, so the reasoning is visible. Section numbers and cross-references below are the **old** numbering.

---

## 5. The sub-problem: what am I writing to — the log model the protocol enforces

**The problem.** Every request in §§7–9 names a partition. To implement any of them you have to know what a partition is made of, which broker is allowed to answer for it, what the numbers in the response mean, and what happens to a record after it is appended. The protocol does not merely carry these concepts; the broker *enforces* them, and a client that ignores them gets specific error codes.

**The solution in one line.** A partition is an ordered log with a leader, a set of replicas tracked as an in-sync set, and three offsets (log start, high watermark, last stable) that bound what anyone may read; the leader accepts appends, followers copy by fetching with a replica id, and everything else — election, replication, retention — is the cluster's business, surfaced through epochs and error codes.

---

### 5.1 Topic, partition, offset

- A **topic** is a named stream. It has a **fixed** number of partitions at creation (`CreatePartitions` can only add more; there is no shrink API). A topic can also be addressed by its **`topicId`**, a UUID assigned at creation; `Metadata` v10+, `Fetch` v13+, `Produce` v13+ and `DeleteTopics` v6+ can use it, and it survives a rename.
- A **partition** is the unit of *everything*: ordering, replication, leader election, retention, cancellation. "Ordering of messages is always maintained" **within a partition**; there is no cross-partition order and the protocol gives you no way to ask for one.
- An **offset** is a 64-bit integer identifying a *position*, not an identity. "the offset for a message never changes. It is the permanent identifier for a position in the log." It is **assigned by the leader at append time**; a producer never chooses it.
- **Offsets are dense in the head and possibly gapped in the compacted tail.** After compaction, "all offsets remain valid positions in the log, even if the message with that offset has been compacted away", so a read at offset 36 may return a batch starting at 38 (the design doc's own example). This is why a consumer must *always* advance its position to `baseOffset + lastOffsetDelta + 1` from the batch it actually received, never to `previousOffset + 1`.
- **The log is files on disk**, and the on-disk bytes are the wire bytes: "The message log maintained by the broker is itself just a directory of files, each populated by a sequence of message sets that have been written to disk in the same format used by the producer and consumer."

---

### 5.2 Leader, follower, ISR — and the fetch that replicates

The design doc's model, which the wire reflects exactly:

- "Under non-failure conditions, each partition in Kafka has a **single leader and zero or more followers**. The total number of replicas including the leader constitute the replication factor. **All writes go to the leader** of the partition, and reads can go to the leader or the followers of the partition."
- "**Followers consume messages from the leader just as a normal Kafka consumer would** and apply them to their own log." That sentence is the whole replication protocol at the wire level: a follower sends `Fetch` with `replica_id` set to its own broker id instead of `-1`. Everything else — the batching, the offsets, the compressed bytes copied byte-for-byte — is identical to a client fetch.
- "The logs on the followers are identical to the leader's log — all have the same offsets and messages in the same order (though, of course, at any given time the leader may have a few as-yet-unreplicated messages at the end of its log)."
- **Two conditions make a replica "in sync":** "1. Brokers must maintain an active session with the controller… 2. Brokers acting as followers must replicate the writes from the leader and not fall 'too far' behind." The second is bounded by `replica.lag.time.max.ms`.
- **If either fails, the controller (or the leader) removes the broker from the ISR.** "Replicas that cannot catch up to the end of the log on the leader within the max time set by this configuration are removed from the ISR."
- **Only ISR members are eligible to be elected leader**, and "A write to a Kafka partition is not considered committed until *all* in-sync replicas have received the write."

So the replication mechanism, as messages:

| Step | What happens | On the wire |
|---|---|---|
| 1 | Follower sends a fetch for the records after its log end | `Fetch` with `replica_state.replica_id = <follower brokerId>`, `fetch_offset = follower end`, `log_start_offset = follower's` (v5+) |
| 2 | Leader reads at that offset and sends batches | `Fetch` response `records` — the same bytes, uncompressed or not, no re-encoding |
| 3 | Follower appends at the *same* offsets | no acknowledgement message; the next fetch's `fetch_offset` **is** the acknowledgement |
| 4 | Leader computes the new high watermark as the minimum log end across the ISR | exposed as `high_watermark` in every `Fetch` response |
| 5 | Leader's `Produce` waits for `acksMode` replicas | `Produce` response, or a timeout |

**Note what does not exist in the replication protocol:** there is no `Ack`, no `AppendEntries`, no `Heartbeat` between leader and follower. A follower's catch-up state is entirely inferred from where it asks to fetch next. (KRaft's controller quorum *does* use Raft with explicit vote/heartbeat messages — that is the `Vote`/`BeginQuorumEpoch` keys, and it is a different protocol layered on the same framing.)

---

### 5.3 Leader epoch — the fencing counter

- Each partition has a **`leaderEpoch`**, an integer the controller increments on every leadership change. `MetadataResponse` v7+ returns it; a `Metadata` v7+ client should send it as `currentLeaderEpoch` on `Fetch` (v9+) and `ListOffsets` (v4+).
- Its purpose is **fencing**: if a broker thinks it is the leader at epoch 5 and the cluster has moved to epoch 6, a request that says `currentLeaderEpoch = 6` lets that broker answer `FENCED_LEADER_EPOCH` (74) instead of serving stale data. The mirror error is `UNKNOWN_LEADER_EPOCH` (75) — the request's epoch is *newer* than the broker's.
- **Inside the record batch** there is a separate `partitionLeaderEpoch` field, written by the leader when it appends, and **deliberately outside the CRC** (§2.6). A follower or consumer can therefore see which epoch wrote each batch.
- **The restoration problem the epoch solves** is subtle enough to be worth stating: a follower may be acked by a leader, then crash before flushing; on return it may have "lost" records that were acked. The design doc: "Our protocol for allowing a replica to rejoin the ISR ensures that before rejoining, it must fully re-sync again even if it lost unflushed data in its crash." The `OffsetForLeaderEpoch` API (key 23) is the query that makes this precise: a follower asks "what was the end offset of epoch E?", and truncates its log to that. §5.9 lists it among the internal APIs.

---

### 5.4 Three offsets, and which one bounds your read

| Name | Field | What it is | Who cares |
|---|---|---|---|
| **Log start offset** | `log_start_offset` | the lowest offset still in the log. Everything below was deleted by time/size retention or `DeleteRecords`. | a consumer that asks for an offset below it gets `OFFSET_OUT_OF_RANGE` (1) and must reset; a follower that lags past it can be forced to truncate |
| **High watermark** | `high_watermark` | `min(logEndOffset over ISR)` — the boundary of what is *committed* and therefore what may be read | **every** consumer: a `read_uncommitted` consumer is handed records only up to here |
| **Last stable offset** | `last_stable_offset` | "the last offset such that the state of all transactional records prior to this offset have been decided (ABORTED or COMMITTED)" | a `read_committed` consumer: it reads only below **this**, and receives the `aborted_transactions` list to filter with |

- **`lastStableOffset` equals `highWatermark` when no transaction is open.** It is `-1` from brokers older than Fetch response v4, so a v4+ client can rely on it.
- **The high watermark is what makes "committed" observable.** "Only committed messages are ever given out to the consumer. This means that the consumer need not worry about potentially seeing a message that could be lost if the leader fails."
- **A consumer's position (`fetchOffset`) is its own**; it is not the same as any of the three, and the broker does not track it unless the consumer commits (§8.8).

---

### 5.5 `acks`, `min.insync.replicas`, and what "committed" actually means

`acksMode` in `Produce` is a **signed 16-bit** field with exactly three meaningful values:

| `acksMode` | Broker behaviour | Failure mode |
|---|---|---|
| `0` | append and answer **nothing**. "the record will be immediately added to the socket buffer and considered sent. No guarantee can be made that the server has received the record." The producer's offset for each record is `-1`. | silent loss |
| `1` | wait for the leader's local append only | loss if the leader dies before replicas copy |
| `-1` (written `all`) | "wait for the full set of in-sync replicas to acknowledge the record" | see below |

- **`acks=all` does not mean all assigned replicas.** "Note that 'acknowledgement by all replicas' does not guarantee that the full set of assigned replicas have received the message. By default, when acks=all, acknowledgement happens as soon as all the current in-sync replicas have received the message." With replication factor 2 and one replica down, `acks=all` succeeds with only the leader — the documented example.
- **`min.insync.replicas` is the durability knob**, and it only applies to `acks=all`: "This setting only takes effect if the producer uses acks=all and guarantees that the message will be acknowledged by at least this many in-sync replicas." Below it, the produce fails with `NOT_ENOUGH_REPLICAS` (19) — or `NOT_ENOUGH_REPLICAS_AFTER_APPEND` (20) if the append happened and then the ISR shrank.
- **The visibility rule is not the same as the ack rule.** "Regardless of the `acks` setting, the messages will not be visible to the consumers until all the following conditions are met: 1. The messages are replicated to all the in-sync replicas. 2. The number of the in-sync replicas is no less than the effective minimum in-sync replica count, `min(min.insync.replicas, replica count)`."
- **The guarantee Kafka actually offers:** "a committed message will not be lost, as long as there is at least one in sync replica alive, at all times." And: "Kafka will remain available in the presence of node failures after a short fail-over period, but may not remain available in the presence of network partitions."
- **`unclean.leader.election.enable`** trades that guarantee for availability. "By default from version 0.11.0.0, Kafka chooses the first strategy [wait for an in-sync replica] and favor waiting for a consistent replica."
- **A wrong `acksMode` is `INVALID_REQUIRED_ACKS` (21).** Anything other than 0, 1, -1 is rejected. Note *how* the value is written: `-1` on the wire, `all` only in configuration files.

---

### 5.6 Retention, compaction, tombstones, and `DeleteRecords`

- **Delete-based retention** removes whole log segments once the segment's largest timestamp is older than the retention time, or the partition exceeds the size bound. "A segment will be deleted whenever *either* of these criteria are met. Deletion always happens from the end of the log." (sample broker config). The effect visible on the wire is that **`logStartOffset` moves forward**.
- **Compaction** ("cleanup.policy=compact") keeps at least the last value per key: "Log compaction ensures that Kafka will always retain at least the last known value for each message key within the log of data for a single topic partition." It removes records, never reorders them, and never changes any offset.
- **A tombstone is a record with a key and a null value.** "A message with a key and a null payload will be treated as a delete from the log." The tombstone itself is retained for a while so that consumers that lag see the deletion; the window is `delete.retention.ms`, default 24 hours, after which "it is possible for a consumer to miss delete markers if it lags by more than `delete.retention.ms`."
- **A compacted topic can contain empty batches.** "it is possible to have empty batches in the log when all the records in the batch are cleaned but batch is still retained in order to preserve a producer's last sequence number." Your decoder must handle a batch with `recordCount = 0` without allocating or dividing by it.
- **`baseTimestamp` is not preserved by compaction** and can be rewritten to a delete-horizon timestamp, in which case attribute **bit 6 (`hasDeleteHorizonMs`)** is set. "Compaction may also modify the baseTimestamp if the record batch contains records with a null payload or aborted transaction markers."
- **`DeleteRecords` (key 21)** moves `logStartOffset` forward on demand: it asks the leader to delete all records before a given offset. It is how "mark everything consumed as deleted" is expressed in the protocol, and it is what `log_start_offset` changes for.
- **`ListOffsets` can be asked for any of six positions** — latest (-1), earliest (-2), the max-timestamp offset (-3, KIP-734), the earliest *local* offset (-4, KIP-405 tiered storage), the latest tiered offset (-5, KIP-1005) and the earliest pending upload offset (-6, KIP-1023). §8.4 has the table.

---

### 5.7 The internal topics

| Topic | Created by | Purpose | Visible how |
|---|---|---|---|
| `__consumer_offsets` | the first group offset commit, or `offsets.topic.replication.factor` config | one compacted log holding every group's committed offsets | `Metadata` shows it with `IsInternal = true` |
| `__transaction_state` | the first transactional producer, or `transaction.state.log.replication.factor` | the transaction coordinator's log: transaction state, partition list, timer | `IsInternal = true` |
| `__cluster_metadata` | KRaft formatting (`kafka-storage.sh format`) | the Raft log of all cluster metadata | **not a normal topic**; it lives in `metadata.log.dir` and is read with `kafka-metadata-shell.sh` |
| `__share_group_state` | first share group use (Kafka 4.0+) | the share-group coordinator's state | `IsInternal = true` |
| `__remote_log_metadata` | tiered storage | the upload state of tiered segments | internal |

- **`__consumer_offsets` is a compacted *Kafka topic***, which is the elegant part: "When the group coordinator receives an OffsetCommitRequest, it appends the request to a special compacted Kafka topic named `__consumer_offsets`. The broker sends a successful offset commit response to the consumer only after all the replicas of the offsets topic receive the offsets." The offsets are then replicated, compacted and leader-elected by the *same* machinery as user data. Its partition count is fixed at creation and cannot be changed — which is why a cluster with too few offset-topic partitions hits a group-coordination ceiling.
- **Group-to-partition mapping:** a group's coordinator is "the leader of [its] partition of the offsets topic", and "Consumer groups are assigned to coordinators based on their group names". That is what `FindCoordinator` computes, and why `COORDINATOR_LOAD_IN_PROGRESS` (14) exists: a coordinator that has just become leader of an offsets partition must replay it into an in-memory cache before it can answer.
- **The transaction coordinator** is the same idea for `__transaction_state`; `FindCoordinator` with `coordinatorKeyType = 1` finds it.

---

### 5.8 Placement: who holds which replica

- **A partition has a replica set** — `replicaBrokerIds` in `Metadata` — fixed at topic creation or by `CreateTopics`' `manualReplicaAssignments`. The leader is one of them; `leaderEpoch` changes; the set does not (until `AlterPartitionReassignments`).
- **Broker-side balancing** is round-robin by design: "We attempt to balance partitions within a cluster in a round-robin fashion to avoid clustering all partitions for high-volume topics on a small number of nodes. Likewise we try to balance leadership so that each node is the leader for a proportional share of its partitions." A client does not do this and should not try.
- **Rack awareness** is a client- and broker-side optimisation, not a protocol rule. On the broker: replica assignment can be rack-aware, so a leader's followers are spread across racks. On the client: `Fetch` carries a `rack_id` (v11+, `consumerRackId`) so the broker can prefer a replica in the consumer's rack, and the response can name a `preferred_read_replica` (a field in older Fetch responses). A **consumer fetching from a follower** is legal for `read_uncommitted` and bounded by the high watermark; the broker advertises which replica it would prefer.
- **Offline replicas** are exposed as `offlineReplicaIds` (Metadata v5+); they are not in the ISR.
- **`AlterPartitionReassignments` (45)** and `ListPartitionReassignments` (46) move replicas between brokers; while one is in flight, a produce may fail with `REASSIGNMENT_IN_PROGRESS` (60).

---

### 5.9 KRaft — the metadata layer, and the keys it owns

This is context for the API key table, not a client-protocol chapter.

- **Controllers** are Kafka servers with the `controller` role in `process.roles`, configured with `controller.quorum.bootstrap.servers` (dynamic quorum, KIP-853) or `controller.quorum.voters` (static quorum). "A majority of the controllers must be alive in order to maintain availability. With 3 controllers, the cluster can tolerate 1 controller failure; with 5 controllers, the cluster can tolerate 2 controller failures."
- **The metadata is a log**, `__cluster_metadata`, replicated among the voters by Kafka's own Raft implementation, plus periodic snapshots. You can read it directly: `kafka-dump-log.sh --cluster-metadata-decoder`, or interactively with `kafka-metadata-shell.sh`.
- **Brokers register with the controller and heartbeat it.** That is `BrokerRegistration` (62), `BrokerHeartbeat` (63), `UnregisterBroker` (64) and `ControllerRegistration` (70). A broker that misses `broker.session.timeout.ms` of heartbeats is considered offline — which is the "active session" condition in §5.2.
- **Leadership and ISR changes are pushed by the controller** via `AlterPartition` (56, from the broker to the controller) — in 3.x this was the `LeaderAndIsr` (4) / `UpdateMetadata` (6) / `StopReplica` (5) trio; 4.0 keeps `AlterPartition` as the internal API.
- **The Raft messages themselves** are `Vote` (52), `BeginQuorumEpoch` (53), `EndQuorumEpoch` (54), `FetchSnapshot` (59), `DescribeQuorum` (55, readable), `AddRaftVoter` (80) and `RemoveRaftVoter` (81).
- **`Envelope` (58)** is how a broker forwards a controller-bound admin request to the controller — it wraps a serialized request. It exists because a client cannot (and must not) connect to the controller listener.
- **Metadata versioning** rides on `ApiVersions`: the `SupportedFeatures` / `FinalizedFeatures` tagged fields in `ApiVersionsResponse` expose the `metadata.version` feature level, which is how a client learns which features the cluster has finalized (KIP-584).
- **Controller and broker share one wire protocol but different listeners.** "the inter-broker listener is used exclusively for requests between brokers. Controllers, on the other hand, must use a separate listener which is defined by the `controller.listener.names` configuration. This cannot be set to the same value as the inter-broker listener." A client that gets `LISTENER_NOT_FOUND` (72) has sent a request on a listener that cannot serve it.

**Where this leaves you.** You know what a partition is, who leads it, what the three offsets mean, and what "committed" costs. Next: the actual bytes of a record — see §6.
