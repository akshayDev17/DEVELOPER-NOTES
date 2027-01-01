// Quadtree: split a square into four when it holds too many points.
package main

import (
	"fmt"
	"math"
	"math/rand"
)

const capacity, maxDepth = 64, 20

type point struct{ x, y float64 } // kilometres on a flat local map

type node struct {
	x, y, side float64 // lower-left corner and side length
	points     []point
	children   []*node
}

func (n *node) child(p point) *node {
	i, half := 0, n.side/2
	if p.x >= n.x+half {
		i++
	}
	if p.y >= n.y+half {
		i += 2
	}
	return n.children[i]
}

func (n *node) insert(p point, depth int) {
	if n.children != nil {
		n.child(p).insert(p, depth+1)
		return
	}
	n.points = append(n.points, p)
	if len(n.points) <= capacity || depth == maxDepth {
		return
	}
	half := n.side / 2
	for i := 0; i < 4; i++ {
		n.children = append(n.children, &node{x: n.x + float64(i%2)*half, y: n.y + float64(i/2)*half, side: half})
	}
	for _, q := range n.points {
		n.child(q).insert(q, depth+1)
	}
	n.points = nil
}

// within counts points inside the circle, skipping squares the circle does not touch.
func (n *node) within(c point, r float64, read *int) (found int) {
	dx := c.x - math.Max(n.x, math.Min(c.x, n.x+n.side))
	dy := c.y - math.Max(n.y, math.Min(c.y, n.y+n.side))
	if dx*dx+dy*dy > r*r {
		return 0
	}
	for _, p := range n.points {
		*read++
		if math.Hypot(p.x-c.x, p.y-c.y) <= r {
			found++
		}
	}
	for _, ch := range n.children {
		found += ch.within(c, r, read)
	}
	return found
}

func (n *node) depths(d int, lo, hi *int, region func(*node) bool) {
	if !region(n) {
		return
	}
	if n.children == nil {
		if d < *lo {
			*lo = d
		}
		if d > *hi {
			*hi = d
		}
	}
	for _, ch := range n.children {
		ch.depths(d+1, lo, hi, region)
	}
}

func main() {
	r := rand.New(rand.NewSource(1))
	root := &node{side: 64}
	// 90,000 points in a 4 km city centre, 10,000 spread over the whole 64 km square.
	for i := 0; i < 90000; i++ {
		root.insert(point{30 + r.Float64()*4, 30 + r.Float64()*4}, 0)
	}
	for i := 0; i < 10000; i++ {
		root.insert(point{r.Float64() * 64, r.Float64() * 64}, 0)
	}
	for _, q := range []struct {
		name   string
		centre point
	}{{"centre", point{32, 32}}, {"outskirts", point{8, 8}}} {
		read := 0
		found := root.within(q.centre, 1, &read)
		lo, hi := maxDepth, 0
		c := q.centre
		root.depths(0, &lo, &hi, func(n *node) bool {
			return c.x+1 >= n.x && c.x-1 <= n.x+n.side && c.y+1 >= n.y && c.y-1 <= n.y+n.side
		})
		fmt.Printf("%-9s 1 km: read %d of 100000, found %d, leaf depth %d-%d\n", q.name, read, found, lo, hi)
	}
}
