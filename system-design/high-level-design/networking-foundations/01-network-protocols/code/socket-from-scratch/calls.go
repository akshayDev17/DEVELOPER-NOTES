package main

import (
	"encoding/binary"
	"fmt"
	"os"
	"syscall"
)

// must stops the demo on an unexpected error; a real server would handle it.
func must(what string, err error) {
	if err != nil {
		fmt.Fprintf(os.Stderr, "%s: %v\n", what, err)
		os.Exit(1)
	}
}

// retryInterrupted repeats a call that a signal interrupted before it did
// anything (EINTR).
func retryInterrupted(call func() (int, error)) (int, error) {
	for {
		n, err := call()
		if err != syscall.EINTR {
			return n, err
		}
	}
}

func loopback(port int) *syscall.SockaddrInet4 {
	return &syscall.SockaddrInet4{Port: port, Addr: [4]byte{127, 0, 0, 1}}
}

func openTCPSocket() int {
	fd, err := syscall.Socket(syscall.AF_INET, syscall.SOCK_STREAM, 0)
	must("socket", err)
	return fd
}

// listenOnFreePort is the server's half of the setup: socket, bind, listen.
// Port 0 asks the kernel to choose a free port.
func listenOnFreePort() (fd, port int) {
	fd = openTCPSocket()
	must("bind", syscall.Bind(fd, loopback(0)))
	must("listen", syscall.Listen(fd, 128))
	return fd, localPort(fd)
}

// connectTo is the client's half: socket, connect. There is no bind, so the
// kernel picks the client's port.
func connectTo(port int) int {
	fd := openTCPSocket()
	must("connect", syscall.Connect(fd, loopback(port)))
	return fd
}

func acceptClient(listener int) int {
	fd, err := retryInterrupted(func() (int, error) {
		client, _, err := syscall.Accept(listener)
		return client, err
	})
	must("accept", err)
	return fd
}

func localPort(fd int) int {
	addr, err := syscall.Getsockname(fd)
	must("getsockname", err)
	return addr.(*syscall.SockaddrInet4).Port
}

func peerPort(fd int) int {
	addr, err := syscall.Getpeername(fd)
	must("getpeername", err)
	return addr.(*syscall.SockaddrInet4).Port
}

func readSome(fd int, buf []byte) (int, error) {
	return retryInterrupted(func() (int, error) { return syscall.Read(fd, buf) })
}

// writeAll loops because one write may accept only part of the data.
func writeAll(fd int, data []byte) {
	for len(data) > 0 {
		n, err := retryInterrupted(func() (int, error) { return syscall.Write(fd, data) })
		must("write", err)
		data = data[n:]
	}
}

// readExactly loops because one read may return fewer bytes than asked for.
// It reports false if the peer closed first.
func readExactly(fd, size int) ([]byte, bool) {
	data := make([]byte, size)
	for got := 0; got < size; {
		n, err := readSome(fd, data[got:])
		must("read", err)
		if n == 0 {
			return nil, false
		}
		got += n
	}
	return data, true
}

// encodeFrame puts a 4-byte big-endian length in front of the message.
func encodeFrame(message string) []byte {
	frame := make([]byte, 4, 4+len(message))
	binary.BigEndian.PutUint32(frame, uint32(len(message)))
	return append(frame, message...)
}

// maxFrame bounds the length a peer may announce, so a hostile or corrupt
// prefix cannot make the server allocate gigabytes.
const maxFrame = 1024

func readFrame(fd int) (string, bool) {
	header, ok := readExactly(fd, 4)
	if !ok {
		return "", false
	}
	size := binary.BigEndian.Uint32(header)
	if size > maxFrame {
		return "", false
	}
	body, ok := readExactly(fd, int(size))
	return string(body), ok
}
