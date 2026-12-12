// BlockingQueue in Go: a buffered channel IS a bounded blocking queue. Send blocks when
// full, receive blocks when empty, close signals done. Java needs a class for this;
// Go ships it in the language itself.
//
//   go run blocking_queue.go
package main

import (
	"fmt"
	"time"
)

func check(cond bool, msg string) {
	if !cond {
		panic(msg)
	}
}

func main() {
	lane := make(chan string, 3) // bounded queue, capacity 3

	lane <- "CAR-1" // non-blocking: there is room
	lane <- "CAR-2"
	lane <- "CAR-3"
	check(len(lane) == 3 && cap(lane) == 3, "lane is full")

	// non-blocking send when full — select's default = Java's offer() returning false
	select {
	case lane <- "CAR-4":
		check(false, "should not have fit")
	default:
		fmt.Println("full: send would block (offer returned false in Java)")
	}

	// FIFO order
	check(<-lane == "CAR-1", "FIFO")
	check(<-lane == "CAR-2", "FIFO")
	check(<-lane == "CAR-3", "FIFO")

	// blocking receive when empty — demonstrated on a goroutine with a timeout
	got := make(chan string, 1)
	go func() { got <- <-lane }() // blocks until something is sent
	select {
	case <-got:
		check(false, "receiver should still be blocked")
	case <-time.After(50 * time.Millisecond):
		fmt.Println("empty: receive blocks (take() blocks in Java)")
	}
	lane <- "CAR-4"          // unblocks the receiver
	check(<-got == "CAR-4", "blocking receive unblocked")

	close(lane) // signals "no more sends" (the poison pill)
	check(len(lane) == 0, "drained")

	fmt.Println("ok: buffered channel = bounded blocking queue")
}
