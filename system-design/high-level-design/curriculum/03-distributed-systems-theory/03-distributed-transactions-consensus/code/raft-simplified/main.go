// Command raft-simplified is a MINIMAL but RUNNABLE toy Raft with 3 nodes.
// It demonstrates the two core pieces of Raft:
//
//  1. Leader election: each node is a goroutine with a role (Follower /
//     Candidate / Leader) and a monotonic term. A node whose randomized
//     election timeout (150-350ms) fires with no leader contact becomes a
//     Candidate, bumps its term, and asks peers for votes via RequestVote;
//     the first candidate with a MAJORITY (2 of 3) becomes Leader.
//  2. Log replication + commit: the Leader appends ONE entry (value=42),
//     sends it via AppendEntries (heartbeats piggyback the entry), and
//     commits it only once a MAJORITY has acknowledged it - then applies it
//     to the state machine and tells the followers, who apply it too.
//
// Messages travel over buffered channels with non-blocking sends and a
// select+ticker loop, so there are no deadlocks. Election timeouts are
// intentionally randomized (like real Raft): if the first election splits
// the vote, nodes time out and retry in a higher term, so a leader and a
// commit are ALWAYS reached within a few seconds. The program terminates on
// its own (< 10s) after the entry is committed.
package main

import (
	"fmt"
	"math/rand"
	"sync"
	"time"
)

// --- Types ------------------------------------------------------------------

// Role is one of Raft's three node states.
type Role int

const (
	Follower Role = iota
	Candidate
	Leader
)

// Entry is a single log entry (our toy log holds at most one entry).
type Entry struct {
	index int
	term  int
	value int
}

// Msg is a generic RPC envelope; unused fields are zero values.
type Msg struct {
	kind        int   // one of the Msg* constants below
	from        int   // sender node id (0..2)
	term        int   // sender's current term
	lastLogTerm int   // sender's last log term (vote up-to-date checks)
	lastLogIdx  int   // sender's last log index (vote up-to-date checks)
	hasEntry    bool  // AppendEntries carries a new entry?
	entry       Entry // the replicated entry, when present
	commitIndex int   // highest committed index the sender knows about
}

// Message kinds.
const (
	MsgRequestVote   = iota // Candidate -> peers
	MsgVoteGranted          // Peer -> Candidate
	MsgAppendEntries        // Leader -> peers (heartbeat, maybe with entry + commitIndex)
	MsgAppendAck            // Follower -> Leader (confirms it appended up to lastLogIdx)
)

// majority is the quorum size for a 3-node cluster: 2 of 3.
const majority = 2

// clusterSize is the number of nodes (3).
const clusterSize = 3

// nodes is the shared cluster. Initialized once in main() before any
// goroutine starts, then only read - safe to share.
var nodes []*Node

// Node is one Raft peer. All mutable state lives in a single goroutine (the
// run loop), so no mutex is needed.
type Node struct {
	id          int
	inbox       chan Msg // buffered channel of incoming RPCs
	role        Role
	term        int           // monotonic; never decreases
	votedFor    int           // -1 = none; else the candidate voted for this term
	votes       int           // votes collected (candidate only)
	log         []Entry       // the replicated log (at most one entry here)
	matchIndex  []int         // leader only: highest index acked by each peer
	applied     bool          // entry applied to the state machine?
	committed   bool          // leader only: entry committed?
	lastContact time.Time     // last time we heard from a leader / granted a vote
	timeout     time.Duration // randomized election timeout
	stop        chan struct{} // closed by main to shut the node down
	done        chan<- Entry  // leader reports the committed entry here
}

func randomElectionTimeout() time.Duration {
	// 150ms + [0,200)ms -> 150-350ms, per the Raft paper's guidance.
	return time.Duration(150+rand.Intn(200)) * time.Millisecond
}

// send delivers a message without blocking: if the inbox is full the message
// is dropped (heartbeats are re-sent on the next tick anyway). Buffered
// inboxes make drops essentially impossible at this scale.
func send(ch chan Msg, m Msg) {
	select {
	case ch <- m:
	default:
	}
}

// lastLogTerm returns the term of the last log entry (0 if the log is empty).
func (n *Node) lastLogTerm() int {
	if len(n.log) == 0 {
		return 0
	}
	return n.log[len(n.log)-1].term
}

// --- The node's main loop ---------------------------------------------------

// run is the node's single goroutine: handle messages; on a ticker, either
// send heartbeats (leader) or check the election timeout (everyone else).
func (n *Node) run(wg *sync.WaitGroup) {
	defer wg.Done()
	ticker := time.NewTicker(40 * time.Millisecond)
	defer ticker.Stop()
	for {
		select {
		case m := <-n.inbox:
			n.handle(m)

		case <-ticker.C:
			switch n.role {
			case Leader:
				n.broadcastAppendEntries() // heartbeat + replicate + propagate commit
			default:
				if time.Since(n.lastContact) > n.timeout {
					n.startElection()
				}
			}

		case <-n.stop:
			fmt.Printf("[n%d] shutting down\n", n.id)
			return
		}
	}
}

// --- Message handling -------------------------------------------------------

func (n *Node) handle(m Msg) {
	switch m.kind {
	case MsgRequestVote:
		n.handleRequestVote(m)
	case MsgVoteGranted:
		n.handleVoteGranted(m)
	case MsgAppendEntries:
		n.handleAppendEntries(m)
	case MsgAppendAck:
		n.handleAppendAck(m)
	}
}

// handleRequestVote grants a vote iff the candidate's term is current (or
// newer), its log is at least as up-to-date as ours, and we have not voted.
func (n *Node) handleRequestVote(m Msg) {
	if m.term < n.term {
		return // stale candidate - ignore
	}
	if m.term > n.term {
		// Higher term: we are out of date - step down and adopt it.
		fmt.Printf("[n%d] term %d: saw term %d from n%d - stepping down to FOLLOWER\n", n.id, n.term, m.term, m.from)
		n.term = m.term
		n.role = Follower
		n.votedFor = -1
		n.votes = 0
	}
	candidateUpToDate := m.lastLogTerm > n.lastLogTerm() ||
		(m.lastLogTerm == n.lastLogTerm() && m.lastLogIdx >= len(n.log))
	if (n.votedFor == -1 || n.votedFor == m.from) && candidateUpToDate {
		n.votedFor = m.from
		n.lastContact = time.Now() // hearing from a candidate resets our timeout
		fmt.Printf("[n%d] term %d: GRANTS vote to n%d\n", n.id, n.term, m.from)
		send(nodes[m.from].inbox, Msg{kind: MsgVoteGranted, from: n.id, term: n.term})
	}
}

// handleVoteGranted counts votes; reaching a majority makes us Leader.
func (n *Node) handleVoteGranted(m Msg) {
	if m.term < n.term || n.role != Candidate {
		return // stale vote, or we already became Leader / stepped down
	}
	n.votes++
	fmt.Printf("[n%d] term %d: received vote from n%d (votes=%d/%d)\n", n.id, n.term, m.from, n.votes, clusterSize)
	if n.votes >= majority {
		n.becomeLeader()
	}
}

// handleAppendEntries is the heartbeat/replication RPC: leader contact resets
// our election timeout; a new entry is appended; we always ack log length.
func (n *Node) handleAppendEntries(m Msg) {
	if m.term < n.term {
		return // stale leader - ignore
	}
	if m.term > n.term {
		n.term = m.term
		n.votedFor = -1
		n.votes = 0
	}
	if n.role != Follower {
		fmt.Printf("[n%d] term %d: heard from leader n%d - stepping down to FOLLOWER\n", n.id, n.term, m.from)
		n.role = Follower
	}
	n.lastContact = time.Now() // leader contact resets our election timer

	if m.hasEntry && (len(n.log) == 0 || n.log[len(n.log)-1].index < m.entry.index) {
		n.log = append(n.log, m.entry)
		fmt.Printf("[n%d] term %d: APPENDED entry {index=%d, value=%d} to log\n", n.id, n.term, m.entry.index, m.entry.value)
	} else if !m.hasEntry {
		fmt.Printf("[n%d] term %d: received heartbeat from leader n%d (no new entry)\n", n.id, n.term, m.from)
	}

	// Apply to the state machine once the leader tells us the entry is
	// committed (commitIndex >= our entry's index).
	if m.commitIndex >= 1 && len(n.log) >= 1 && !n.applied {
		n.applied = true
		fmt.Printf("[n%d] term %d: APPLIED entry {index=%d, value=%d} to state machine\n",
			n.id, n.term, n.log[0].index, n.log[0].value)
	}

	// Ack with the number of log entries we have that match the leader's.
	send(nodes[m.from].inbox, Msg{kind: MsgAppendAck, from: n.id, term: n.term, lastLogIdx: len(n.log)})
}

// handleAppendAck (leader only) records replication progress per follower and
// checks whether a majority now holds the entry.
func (n *Node) handleAppendAck(m Msg) {
	if n.role != Leader || m.term < n.term {
		return
	}
	n.matchIndex[m.from] = m.lastLogIdx
	fmt.Printf("[n%d] term %d: follower n%d ACKED entry index=%d\n", n.id, n.term, m.from, m.lastLogIdx)
	n.maybeCommit()
}

// --- Leader election and replication ----------------------------------------

// startElection makes us a Candidate for a new term and requests votes.
func (n *Node) startElection() {
	n.role = Candidate
	n.term++ // a new election means a new term
	n.votedFor = n.id
	n.votes = 1 // vote for ourselves
	n.lastContact = time.Now()
	n.timeout = randomElectionTimeout() // re-randomize for the next round
	fmt.Printf("[n%d] term %d: ELECTION STARTS - timeout fired with no leader contact, becoming CANDIDATE and requesting votes\n", n.id, n.term)
	for i := 0; i < clusterSize; i++ {
		if i == n.id {
			continue
		}
		send(nodes[i].inbox, Msg{
			kind:        MsgRequestVote,
			from:        n.id,
			term:        n.term,
			lastLogTerm: n.lastLogTerm(),
			lastLogIdx:  len(n.log),
		})
	}
}

// becomeLeader is invoked when a candidate collects a majority of votes.
func (n *Node) becomeLeader() {
	n.role = Leader
	n.lastContact = time.Now()
	fmt.Printf("[n%d] term %d: LEADER ELECTED (majority of votes)\n", n.id, n.term)

	// Reset replication tracking for this term.
	for i := range n.matchIndex {
		n.matchIndex[i] = 0
	}

	// Append entry {index=1, value=42} to our own log, or reuse the entry
	// already there if we were a previous leader / already replicated it.
	if len(n.log) == 0 {
		n.log = append(n.log, Entry{index: 1, term: n.term, value: 42})
		fmt.Printf("[n%d] term %d: leader APPENDS entry {index=1, value=42} to its own log\n", n.id, n.term)
	} else {
		fmt.Printf("[n%d] term %d: leader reuses entry {index=%d, value=%d} already in its log\n",
			n.id, n.term, n.log[0].index, n.log[0].value)
	}
	n.broadcastAppendEntries()
}

// broadcastAppendEntries sends the heartbeat / replication RPC to every peer.
func (n *Node) broadcastAppendEntries() {
	for i := 0; i < clusterSize; i++ {
		if i == n.id {
			continue
		}
		m := Msg{kind: MsgAppendEntries, from: n.id, term: n.term}
		if len(n.log) > 0 {
			m.hasEntry = true
			m.entry = n.log[0]
		}
		if n.committed {
			m.commitIndex = 1 // tell followers the entry is committed
		}
		send(nodes[i].inbox, m)
	}
}

// maybeCommit commits the entry once a MAJORITY of nodes have acked it, then
// applies it to the state machine and reports it to main.
func (n *Node) maybeCommit() {
	if n.committed || len(n.log) == 0 {
		return
	}
	acks := 1 // the leader itself has the entry
	for i := 0; i < clusterSize; i++ {
		if i != n.id && n.matchIndex[i] >= n.log[0].index {
			acks++
		}
	}
	if acks >= majority {
		n.committed = true
		n.applied = true
		fmt.Printf("[n%d] term %d: COMMITTED value=%d at term=%d (majority: %d/%d nodes have the entry)\n",
			n.id, n.term, n.log[0].value, n.log[0].term, acks, clusterSize)
		fmt.Printf("[n%d] term %d: APPLYING entry {index=%d, value=%d} to leader's state machine\n",
			n.id, n.term, n.log[0].index, n.log[0].value)
		n.broadcastAppendEntries() // propagate commitIndex to followers
		n.done <- n.log[0]         // report success to main
	}
}

// --- main -------------------------------------------------------------------

func main() {
	rand.Seed(time.Now().UnixNano()) // Go 1.18: seed math/rand explicitly

	fmt.Println("=== RAFT SIMPLIFIED (3 nodes, toy implementation) ===")
	fmt.Println("Goal: elect a leader by majority vote, then replicate + commit value=42")
	fmt.Println()

	// Build the cluster: 3 nodes with buffered inboxes (no deadlocks) and
	// fresh randomized election timeouts.
	nodes = make([]*Node, clusterSize)
	done := make(chan Entry, 1) // buffered so the leader never blocks on it
	for i := 0; i < clusterSize; i++ {
		nodes[i] = &Node{
			id:          i,
			inbox:       make(chan Msg, 64),
			role:        Follower,
			votedFor:    -1,
			matchIndex:  make([]int, clusterSize),
			lastContact: time.Now(),
			timeout:     randomElectionTimeout(),
			stop:        make(chan struct{}),
			done:        done,
		}
	}

	var wg sync.WaitGroup
	for i := 0; i < clusterSize; i++ {
		wg.Add(1)
		go nodes[i].run(&wg)
	}

	// Wait for the commit (usually < 1s; 8s backstop so the program always
	// terminates - the randomized retries make the timeout unreachable).
	var committed Entry
	select {
	case committed = <-done:
	case <-time.After(8 * time.Second):
		fmt.Println("!!! TIMEOUT: no commit reached (should not happen - retries self-heal)")
	}

	// Shut every node down cleanly and wait for the goroutines to exit before
	// printing the final summary (no interleaved output).
	for i := 0; i < clusterSize; i++ {
		close(nodes[i].stop)
	}
	wg.Wait()

	fmt.Println("\n=== SUMMARY ===")
	if committed.value != 0 || committed.term != 0 {
		fmt.Printf(">>> Leader elected and entry committed: value=%d at term=%d (majority quorum, 2/3)\n",
			committed.value, committed.term)
	} else {
		fmt.Println(">>> No entry committed within the time budget.")
	}
	fmt.Println(">>> All 3 nodes stopped cleanly - Raft demo complete.")
}
