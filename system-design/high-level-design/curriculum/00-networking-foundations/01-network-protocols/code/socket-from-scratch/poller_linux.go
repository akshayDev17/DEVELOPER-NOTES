package main

import "syscall"

const pollerName = "epoll"

func newPoller() int {
	fd, err := syscall.EpollCreate1(0)
	must("epoll_create1", err)
	return fd
}

func watchReadable(poller, fd int) {
	event := syscall.EpollEvent{Events: syscall.EPOLLIN, Fd: int32(fd)}
	must("epoll_ctl", syscall.EpollCtl(poller, syscall.EPOLL_CTL_ADD, fd, &event))
}

// waitReady sleeps until at least one watched socket is readable.
func waitReady(poller int) []int {
	events := make([]syscall.EpollEvent, 64)
	n, err := retryInterrupted(func() (int, error) { return syscall.EpollWait(poller, events, -1) })
	must("epoll_wait", err)
	ready := make([]int, n)
	for i := range ready {
		ready[i] = int(events[i].Fd)
	}
	return ready
}
