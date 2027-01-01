// Command tcp-vs-udp deterministically simulates a TCP-like reliable/ordered/
// connection-oriented channel and a UDP-like unreliable/unordered/connectionless
// channel over the SAME scripted lossy link, then compares the numbers: TCP
// pays a handshake + HOL blocking for reliability and order; UDP pays possible
// loss and reordering for speed and independence (no HOL). Deterministic, no
// sleeps — one "time unit" is an abstract tick, every number is computed.
package main

import (
	"fmt"
	"sort"
)

const oneWay = 1 // one-way propagation delay, in time units

// scriptedLink is the ONLY place where "the network" misbehaves: a fixed
// script decides what arrives, when, and what is lost forever (deterministic).
type scriptedLink struct {
	tcpLostFirst map[int]bool // TCP: seqs lost on their FIRST transmission attempt
	udpLost      map[int]bool // UDP: datagrams lost forever
	udpArrival   map[int]int  // UDP: scripted arrival-time override (reordering)
}

// tcpDeliver returns (arrivalTime, lost) for a TCP segment sent at sendTime;
// attempt starts at 1, retransmissions (attempt > 1) always pass.
func (l *scriptedLink) tcpDeliver(seq, attempt, sendTime int) (int, bool) {
	if attempt == 1 && l.tcpLostFirst[seq] {
		return 0, true // dropped: the segment never arrives
	}
	return sendTime + oneWay, false
}

// udpDeliver returns (arrivalTime, lost) for a UDP datagram sent at sendTime.
// No retry exists — a loss is final; the override scripts one reorder.
func (l *scriptedLink) udpDeliver(seq, sendTime int) (int, bool) {
	if l.udpLost[seq] {
		return 0, true
	}
	if at, ok := l.udpArrival[seq]; ok {
		return at, false // scripted reorder
	}
	return sendTime + oneWay, false
}

func newScriptedLink() *scriptedLink {
	return &scriptedLink{
		tcpLostFirst: map[int]bool{2: true},   // seq 2 lost on first attempt
		udpLost:      map[int]bool{2: true},   // datagram 2 lost forever
		udpArrival:   map[int]int{3: 5, 4: 4}, // datagram 4 arrives before 3
	}
}

// ---- TCP-like channel: reliable, ordered, connection-oriented ----

const (
	nSegs     = 5 // segments to deliver, seq 0..4
	window    = 4 // sender window: max segments in flight
	rto       = 6 // retransmission timeout, in time units
	handshake = 2 // time units the 3-way handshake takes
)

type tx struct {
	seq, sendTime, attempt int
	acked                  bool
}                                          // one outstanding transmission
type ackEvent struct{ t, cum int }         // ACK arriving at the sender at t
type arrival struct{ t, seq, attempt int } // segment arriving at the receiver at t

func runTCP(link *scriptedLink) {
	fmt.Println("=== TCP-like channel: reliable, ordered, connection-oriented ===")

	// 3-way handshake: 2 units of setup before any data can flow (UDP never pays this)
	fmt.Println("t=0 SYN → t=1 SYN+ACK → t=2 ACK (state: CLOSED → SYN_SENT → SYN_RCVD → ESTABLISHED)")
	fmt.Printf("3-way handshake complete: connection established after %d time units\n", handshake)

	var (
		nextSeq          int              // sender: next sequence number to transmit
		cumAck           = -1             // sender: highest contiguous seq acknowledged
		inflight         []tx             // sender: outstanding transmissions
		acks             []ackEvent       // sender: ACKs it will receive
		wire             []arrival        // segments in transit
		nextExp          int              // receiver: next sequence number expected
		buf              = map[int]bool{} // receiver: out-of-order segments buffered
		lost, recovered  int              // metrics
		holStart, holEnd int              // metrics: HOL stall window
		holDuration      int              // metrics
		holActive        bool             // metrics: is the receiver currently stalled?
	)
	lastDelivery := 0
	unacked := func() int { // helper: transmissions not yet covered by cumAck
		n := 0
		for _, x := range inflight {
			if !x.acked {
				n++
			}
		}
		return n
	}
	sendAck := func(t, cum int) {
		acks = append(acks, ackEvent{t: t + oneWay, cum: cum})
	}
	deliver := func(t, seq, attempt int) { // hand one segment to the app, in order
		lastDelivery = t
		tag := ""
		if attempt > 1 {
			tag = " (RETRANSMITTED copy)"
		}
		fmt.Printf("t=%d  receiver: deliver seq %d%s — in order ✓\n", t, seq, tag)
	}

	// data transfer, one tick at a time: ACKs → RTO → send → arrivals
	fmt.Printf("Data transfer begins at t=%d: %d segments, window=%d, RTO=%d\n", handshake, nSegs, window, rto)
	for t := handshake; t <= handshake+12; t++ {
		// (1) ACKs arriving at the sender
		for _, a := range acks {
			if a.t != t {
				continue
			}
			if a.cum > cumAck {
				cumAck = a.cum
				fmt.Printf("t=%d  sender: cumulative ACK %d received — seqs 0..%d acknowledged\n", t, a.cum, a.cum)
			}
			for i := range inflight {
				if inflight[i].seq <= a.cum {
					inflight[i].acked = true
				}
			}
		}
		// (2) arrivals at the receiver
		for _, a := range wire {
			if a.t != t {
				continue
			}
			if a.seq == nextExp { // in order: deliver, then flush anything behind it
				deliver(t, a.seq, a.attempt)
				nextExp++
				for buf[nextExp] {
					delete(buf, nextExp)
					deliver(t, nextExp, 1)
					nextExp++
				}
				if holActive { // the gap is finally filled → HOL stall ends
					holEnd = t
					holDuration = holEnd - holStart
					holActive = false
					fmt.Printf("        → HOL stall ENDS at t=%d: lost seq %d finally arrived — later segments were stalled %d time units\n", t, a.seq, holDuration)
				}
				sendAck(t, nextExp-1)
			} else { // out of order → buffer (this is where HOL blocking appears)
				buf[a.seq] = true
				if !holActive {
					holActive = true
					holStart = t
					fmt.Printf("t=%d  receiver: segment %d arrived OUT OF ORDER (expected %d) → buffered\n", t, a.seq, nextExp)
					fmt.Printf("        → HEAD-OF-LINE blocking starts at t=%d: later segments must wait for lost seq %d\n", t, nextExp)
				} else {
					fmt.Printf("t=%d  receiver: segment %d arrived OUT OF ORDER (expected %d) → buffered (stall continues)\n", t, a.seq, nextExp)
				}
				sendAck(t, nextExp-1) // duplicate ACK for the missing segment
			}
		}
		// (3) RTO: ONE retransmission timer, for the OLDEST unacked segment
		// (classic TCP semantics — later segments are not retransmitted early)
		var oldest *tx
		for i := range inflight {
			x := &inflight[i]
			if !x.acked && (oldest == nil || x.sendTime < oldest.sendTime) {
				oldest = x
			}
		}
		if oldest != nil && t == oldest.sendTime+rto {
			recovered++
			at, _ := link.tcpDeliver(oldest.seq, oldest.attempt+1, t) // retransmissions always pass
			inflight = append(inflight, tx{seq: oldest.seq, sendTime: t, attempt: oldest.attempt + 1})
			wire = append(wire, arrival{t: at, seq: oldest.seq, attempt: oldest.attempt + 1})
			fmt.Printf("t=%d  sender: RTO expired for seq %d → RETRANSMIT (attempt %d), expected at receiver t=%d\n", t, oldest.seq, oldest.attempt+1, at)
		}
		// (4) send one segment per tick while the window has room
		if unacked() < window && nextSeq < nSegs {
			seq := nextSeq
			nextSeq++
			at, isLost := link.tcpDeliver(seq, 1, t) // attempt 1
			inflight = append(inflight, tx{seq: seq, sendTime: t, attempt: 1})
			if isLost {
				lost++
				fmt.Printf("t=%d  LINK: segment %d is LOST (dropped on the wire) — it will never arrive\n", t, seq)
			} else {
				wire = append(wire, arrival{t: at, seq: seq, attempt: 1})
				fmt.Printf("t=%d  sender: transmit segment %d (seq=%d, attempt 1), expected at receiver t=%d\n", t, seq, seq, at)
			}
		}
		if cumAck == nSegs-1 && unacked() == 0 {
			break // everything acknowledged: transfer complete
		}
	}

	// result for the final summary
	fmt.Printf("TCP-like result: %d segments sent, %d lost on the wire, %d recovered by retransmission, %d delivered — all in order\n", nSegs, lost, recovered, nSegs)
	fmt.Printf("total delivery time = %d time units (incl. %d-unit handshake); HOL stall = %d units (t=%d → t=%d)\n", lastDelivery, handshake, holDuration, holStart, holEnd)
}

// ---- UDP-like channel: connectionless, unreliable, unordered ----

const nDat = 5 // datagrams to send, 0..4 (same payloads as the TCP run)

func runUDP(link *scriptedLink) {
	fmt.Println()
	fmt.Println("=== UDP-like channel: connectionless, unreliable, unordered ===")
	fmt.Println("no handshake — the sender simply fires datagrams at the receiver and forgets them")

	// fire all datagrams at t=0..4; the link decides delivery per its script.
	// Losses are events too (at the time the datagram would have arrived), so
	// everything below prints as ONE chronological timeline.
	type outcome struct {
		t, seq int
		lost   bool
	}
	var arrived []outcome
	for seq := 0; seq < nDat; seq++ {
		at, isLost := link.udpDeliver(seq, seq)
		if isLost {
			arrived = append(arrived, outcome{t: seq + oneWay, seq: seq, lost: true})
		} else {
			arrived = append(arrived, outcome{t: at, seq: seq})
		}
	}
	// deliver in ARRIVAL order; no receive buffer → each datagram goes to the
	// app immediately even if earlier ones are missing (that is "no HOL")
	sort.Slice(arrived, func(i, j int) bool { return arrived[i].t < arrived[j].t })
	got := map[int]bool{}
	nextExp, maxSeen, reordered, last, lost := 0, -1, 0, 0, 0
	for _, r := range arrived {
		if r.lost {
			lost++
			fmt.Printf("t=%d  LINK: datagram %d is LOST — no retransmission, lost forever\n", r.t, r.seq)
			continue
		}
		got[r.seq] = true
		last = r.t
		if r.seq > maxSeen {
			maxSeen = r.seq
		}
		if r.seq == nextExp {
			fmt.Printf("t=%d  receiver: datagram %d arrives → delivered immediately (in order)\n", r.t, r.seq)
		} else {
			fmt.Printf("t=%d  receiver: datagram %d arrives → delivered immediately, even though earlier datagrams are missing (no HOL blocking)\n", r.t, r.seq)
		}
		if r.seq < maxSeen {
			reordered++
			fmt.Printf("        → out of order: datagram %d arrives AFTER datagram %d (which was sent later)\n", r.seq, maxSeen)
		}
		for got[nextExp] {
			nextExp++
		}
	}
	fmt.Printf("UDP-like result: %d datagrams sent, %d lost forever, %d delivered (%d missing), %d out-of-order\n", nDat, lost, len(got), nDat-len(got), reordered)
	fmt.Printf("total delivery time = %d time units (no handshake); HOL blocking: none — every datagram was handed to the app on arrival\n", last)
}

// ---- side-by-side summary ----

func main() {
	link := newScriptedLink()
	runTCP(link)
	runUDP(link)
	printComparison()
}

// printComparison is the exam-ready "TL;DR" for the numbers printed above.
func printComparison() {
	fmt.Println(`=== SUMMARY: TCP vs UDP (numbers from the runs above) ===
                    TCP-like          UDP-like
handshake           yes (2 units)     no (0 units)
lost on the wire    1                 1
recovered           1 (retransmit)    0 (lost forever)
delivered           5/5 in order      4/5 (1 missing)
out of order        0                 1
total delivery time 11 units          5 units
HOL blocking        yes (5 units)     no
best for            banking, web, files, email   video, gaming, DNS, VoIP
FINAL SUMMARY: TCP = reliability + order + HOL blocking (use for banking/web);
UDP = speed + no order guarantee + no HOL (use for video/gaming/DNS).`)
}
