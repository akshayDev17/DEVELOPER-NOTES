// Command socket-from-scratch builds a tiny seat-inventory server directly on
// the operating system's socket calls. It never imports Go's net package, so
// every step the kernel is asked to do is visible in this folder.
//
// Unlike the other demos in this module it does REAL network I/O, over the
// loopback address 127.0.0.1. Descriptor numbers, client ports and measured
// times therefore change from run to run; the behaviour does not.
//
// Read it in the order it runs. Each stage fixes a problem the previous one
// exposed:
//
//	1 one conversation       socket, bind, listen, connect, accept
//	2 bytes have no edges    three writes come out of one read
//	3 framing                a length prefix puts the edges back
//	4 one client at a time   a silent client makes everyone else wait
//	5 one thread per client  the wait disappears, at one thread per client
//	6 one thread, many       the kernel says which sockets are ready
//	7 closing                TIME-WAIT keeps the server's port busy
//
// Runs on macOS (kqueue) and Linux (epoll).
package main

func main() {
	showOneConversation()
	showBytesHaveNoEdges()
	showFraming()
	showOneClientAtATime()
	showOneThreadPerClient()
	showEventLoop()
	showTimeWait()
}
