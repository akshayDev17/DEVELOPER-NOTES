package main

import "syscall"

const pollerName = "kqueue"

func newPoller() int {
	fd, err := syscall.Kqueue()
	must("kqueue", err)
	return fd
}

func watchReadable(poller, fd int) {
	var change syscall.Kevent_t
	syscall.SetKevent(&change, fd, syscall.EVFILT_READ, syscall.EV_ADD)
	_, err := syscall.Kevent(poller, []syscall.Kevent_t{change}, nil, nil)
	must("kevent add", err)
}

// waitReady sleeps until at least one watched socket is readable.
func waitReady(poller int) []int {
	events := make([]syscall.Kevent_t, 64)
	n, err := retryInterrupted(func() (int, error) { return syscall.Kevent(poller, nil, events, nil) })
	must("kevent wait", err)
	ready := make([]int, n)
	for i := range ready {
		ready[i] = int(events[i].Ident)
	}
	return ready
}
