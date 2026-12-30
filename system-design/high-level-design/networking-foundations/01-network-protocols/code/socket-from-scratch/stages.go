package main

import (
	"fmt"
	"sync"
	"syscall"
	"time"
)

// silence is how long the slow client says nothing in stages 4 to 6.
const silence = 300 * time.Millisecond

func showOneConversation() {
	fmt.Println("=== 1. One conversation ===")
	listener, port := listenOnFreePort()
	client := connectTo(port)
	server := acceptClient(listener)

	fmt.Printf("listening socket: fd %d, port %d\n", listener, port)
	fmt.Printf("client socket:    fd %d, local port %d -> remote port %d\n", client, localPort(client), peerPort(client))
	fmt.Printf("accepted socket:  fd %d, local port %d -> remote port %d\n", server, localPort(server), peerPort(server))
	fmt.Println("accept returned a NEW descriptor; the listening one is still listening")

	writeAll(client, []byte("is seat A1 free?"))
	question, _ := readExactly(server, len("is seat A1 free?"))
	writeAll(server, []byte("yes"))
	answer, _ := readExactly(client, len("yes"))
	fmt.Printf("server read %q, client read %q\n\n", question, answer)

	syscall.Close(client)
	syscall.Close(server)
	syscall.Close(listener)
}

func showBytesHaveNoEdges() {
	fmt.Println("=== 2. Bytes have no edges ===")
	client, server := connectedPair()
	messages := []string{"HOLD A1", "HOLD A2", "HOLD A3"}
	for _, message := range messages {
		writeAll(client, []byte(message))
	}
	waitUntilBuffered(server, 21)

	buf := make([]byte, 10)
	n, err := readSome(server, buf)
	must("read", err)
	fmt.Printf("client wrote %d times: %q\n", len(messages), messages)
	fmt.Printf("server read 1, buffer of 10: %q\n", buf[:n])
	buf = make([]byte, 100)
	n, err = readSome(server, buf)
	must("read", err)
	fmt.Printf("server read 2, buffer of 100: %q\n", buf[:n])
	fmt.Println("3 writes became 2 reads, and the first read cut a message in half")
	fmt.Println()
	syscall.Close(client)
	syscall.Close(server)
}

func showFraming() {
	fmt.Println("=== 3. Framing puts the edges back ===")
	client, server := connectedPair()
	fmt.Printf("on the wire, \"HOLD A1\" is now % x\n", encodeFrame("HOLD A1"))
	for _, message := range []string{"HOLD A1", "HOLD A2", "HOLD A3"} {
		writeAll(client, encodeFrame(message))
	}
	must("shutdown", syscall.Shutdown(client, syscall.SHUT_WR))
	for {
		message, ok := readFrame(server)
		if !ok {
			break
		}
		fmt.Printf("server read one message: %q\n", message)
	}
	fmt.Println("then read returned 0 bytes: the client finished sending")
	fmt.Println()
	syscall.Close(client)
	syscall.Close(server)
}

func showOneClientAtATime() {
	fmt.Println("=== 4. One client at a time (blocking) ===")
	wait := timeQuickClient(func(listener int) {
		for i := 0; i < 2; i++ {
			answerOneRequest(acceptClient(listener))
		}
	})
	fmt.Printf("slow client silent for %v; quick client waited >= %v: %t (measured %v)\n\n",
		silence, silence, wait >= silence, wait.Round(10*time.Microsecond))
}

func showOneThreadPerClient() {
	fmt.Println("=== 5. One goroutine per client, each blocking its own OS thread ===")
	wait := timeQuickClient(func(listener int) {
		var clients sync.WaitGroup
		for i := 0; i < 2; i++ {
			fd := acceptClient(listener)
			clients.Add(1)
			go func() {
				defer clients.Done()
				answerOneRequest(fd)
			}()
		}
		clients.Wait()
	})
	fmt.Printf("slow client silent for %v; quick client waited < %v: %t (measured %v)\n\n",
		silence, silence, wait < silence, wait.Round(10*time.Microsecond))
}

func showEventLoop() {
	fmt.Printf("=== 6. One thread, many clients (%s) ===\n", pollerName)
	wait := timeQuickClient(func(listener int) { serveWithEventLoop(listener, 2) })
	fmt.Printf("slow client silent for %v; quick client waited < %v: %t (measured %v)\n",
		silence, silence, wait < silence, wait.Round(10*time.Microsecond))

	const crowd = 100
	listener, port := listenOnFreePort()
	done := make(chan int)
	go func() { done <- serveWithEventLoop(listener, crowd) }()
	fds := make([]int, crowd)
	for i := range fds {
		fds[i] = connectTo(port)
	}
	answered := 0
	for i := crowd - 1; i >= 0; i-- { // last to connect speaks first
		writeAll(fds[i], encodeFrame("HOLD A1"))
		if reply, ok := readFrame(fds[i]); ok && reply == "OK HOLD A1" {
			answered++
		}
	}
	for _, fd := range fds {
		syscall.Close(fd)
	}
	mostOpen := <-done
	syscall.Close(listener)
	fmt.Printf("%d clients connected, %d answered, up to %d open at once, 1 event loop\n\n", crowd, answered, mostOpen)
}

func showTimeWait() {
	fmt.Println("=== 7. Closing: TIME-WAIT ===")
	fmt.Printf("restart on the same port, plain:             %s\n", describe(restartServer(false)))
	fmt.Printf("restart on the same port, with SO_REUSEADDR: %s\n", describe(restartServer(true)))
}

// restartServer runs a server that hangs up on its client first, stops it, and
// returns the result of binding a new server to the same port. reuse sets
// SO_REUSEADDR on both servers: Linux refuses the port unless the OLD server
// had set it too, so a real server sets it on every start.
func restartServer(reuse bool) error {
	listener := openTCPSocket()
	if reuse {
		allowAddressReuse(listener)
	}
	must("bind", syscall.Bind(listener, loopback(0)))
	must("listen", syscall.Listen(listener, 128))
	port := localPort(listener)
	client := connectTo(port)
	server := acceptClient(listener)

	syscall.Close(server) // closing first puts the server's side in TIME-WAIT
	n, err := readSome(client, make([]byte, 1))
	must("read", err)
	if n != 0 {
		must("read", fmt.Errorf("expected end of stream, got %d bytes", n))
	}
	syscall.Close(client)
	syscall.Close(listener)
	time.Sleep(50 * time.Millisecond) // let the last FIN and ACK cross

	restarted := openTCPSocket()
	defer syscall.Close(restarted)
	if reuse {
		allowAddressReuse(restarted)
	}
	return syscall.Bind(restarted, loopback(port))
}

func allowAddressReuse(fd int) {
	must("setsockopt", syscall.SetsockoptInt(fd, syscall.SOL_SOCKET, syscall.SO_REUSEADDR, 1))
}

func describe(err error) string {
	if err == nil {
		return "ok"
	}
	return err.Error()
}

// connectedPair returns the two ends of one TCP connection.
func connectedPair() (client, server int) {
	listener, port := listenOnFreePort()
	client = connectTo(port)
	server = acceptClient(listener)
	syscall.Close(listener)
	return client, server
}

// waitUntilBuffered peeks, without consuming, until the kernel's receive
// buffer holds size bytes. It keeps stage 2 repeatable.
func waitUntilBuffered(fd, size int) {
	buf := make([]byte, size)
	for {
		n, _, err := syscall.Recvfrom(fd, buf, syscall.MSG_PEEK)
		if err != syscall.EINTR {
			must("peek", err)
		}
		if n >= size {
			return
		}
		time.Sleep(time.Millisecond)
	}
}

// answerOneRequest blocks until the client has sent one whole frame.
func answerOneRequest(fd int) {
	if request, ok := readFrame(fd); ok {
		writeAll(fd, encodeFrame("OK "+request))
	}
	syscall.Close(fd)
}

// timeQuickClient connects a slow client first and a quick one second, then
// returns how long the quick client waited for its answer under serve.
func timeQuickClient(serve func(listener int)) time.Duration {
	listener, port := listenOnFreePort()
	slow := connectTo(port)
	quick := connectTo(port)
	served := make(chan struct{})
	start := time.Now()
	go func() {
		serve(listener)
		close(served)
	}()
	go func() {
		time.Sleep(silence)
		writeAll(slow, encodeFrame("HOLD A1"))
	}()

	writeAll(quick, encodeFrame("HOLD B7"))
	readFrame(quick)
	wait := time.Since(start)
	syscall.Close(quick)
	readFrame(slow)
	syscall.Close(slow)
	<-served
	syscall.Close(listener)
	return wait
}
