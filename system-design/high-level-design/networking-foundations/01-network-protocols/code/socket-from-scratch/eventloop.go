package main

import (
	"encoding/binary"
	"runtime"
	"syscall"
)

// serveWithEventLoop answers framed requests from total clients on ONE OS
// thread, and returns the largest number of clients it held open at once.
//
// The loop blocks in exactly one place, waitReady. Every socket it touches is
// non-blocking, so a silent client costs a map entry and not a thread.
func serveWithEventLoop(listener, total int) (mostOpen int) {
	runtime.LockOSThread() // make "one thread" literally true
	defer runtime.UnlockOSThread()

	poller := newPoller()
	defer syscall.Close(poller)
	must("nonblock", syscall.SetNonblock(listener, true))
	watchReadable(poller, listener)

	// received holds bytes that arrived but do not form a whole frame yet.
	// Blocking code kept this in a paused function's local variables; an
	// event loop has to store it per client.
	received := map[int][]byte{}

	for closed := 0; closed < total; {
		for _, fd := range waitReady(poller) {
			if fd == listener {
				for _, client := range acceptAllPending(listener) {
					watchReadable(poller, client)
					received[client] = nil
				}
				if len(received) > mostOpen {
					mostOpen = len(received)
				}
				continue
			}
			data, open := readAvailable(fd)
			if !open {
				syscall.Close(fd) // closing also removes it from the poller
				delete(received, fd)
				closed++
				continue
			}
			requests, rest, valid := splitFrames(append(received[fd], data...))
			if !valid {
				syscall.Close(fd)
				delete(received, fd)
				closed++
				continue
			}
			received[fd] = rest
			for _, request := range requests {
				// Simplification: these replies are tiny and fit the send
				// buffer. A real loop queues what a write did not take and
				// also watches for "writable".
				writeAll(fd, encodeFrame("OK "+request))
			}
		}
	}
	return mostOpen
}

// acceptAllPending empties the accept queue without ever blocking.
func acceptAllPending(listener int) []int {
	var clients []int
	for {
		fd, err := retryInterrupted(func() (int, error) {
			client, _, err := syscall.Accept(listener)
			return client, err
		})
		if err == syscall.EAGAIN {
			return clients
		}
		must("accept", err)
		must("nonblock", syscall.SetNonblock(fd, true))
		clients = append(clients, fd)
	}
}

// readAvailable does one read. open is false once the peer has closed.
func readAvailable(fd int) (data []byte, open bool) {
	buf := make([]byte, 4096)
	n, err := readSome(fd, buf)
	if err == syscall.EAGAIN {
		return nil, true
	}
	if err != nil || n == 0 {
		return nil, false
	}
	return buf[:n], true
}

// splitFrames cuts every complete frame off the front of data and returns the
// unfinished remainder. valid is false if a frame announces too large a size.
func splitFrames(data []byte) (messages []string, rest []byte, valid bool) {
	for len(data) >= 4 {
		size := binary.BigEndian.Uint32(data)
		if size > maxFrame {
			return nil, nil, false
		}
		end := 4 + int(size)
		if len(data) < end {
			break
		}
		messages = append(messages, string(data[4:end]))
		data = data[end:]
	}
	return messages, data, true
}
