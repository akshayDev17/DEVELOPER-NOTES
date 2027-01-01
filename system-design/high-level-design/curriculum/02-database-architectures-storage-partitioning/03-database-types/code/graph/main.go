// Command graph implements a tiny social graph with BFS traversal and
// demonstrates "index-free adjacency": a graph database stores edges *with*
// their nodes, so moving one hop from a node costs O(degree of that node) —
// it never depends on the total size of the graph. Alice-to-Diana costs the
// same whether the graph has 10 users or 10 million.
//
// Contrast with a relational model: the same data lives in a friendship
// table (from_id, to_id) with no pointers, so a depth-N traversal is N
// self-JOINs, and every hop resolves through a join + index lookup. The demo
// prints the exact JOIN count a SQL solution would need for a depth-3
// traversal.
package main

import (
	"fmt"
	"sort"
)

// socialGraph is an undirected adjacency list. The neighbor slice order is
// fixed in source, which makes the BFS results deterministic.
var socialGraph = map[string][]string{
	"Alice":   {"Bob", "Charlie"},
	"Bob":     {"Alice", "Diana", "Grace"},
	"Charlie": {"Alice", "Diana", "Ivan"},
	"Diana":   {"Bob", "Charlie", "Eve"},
	"Eve":     {"Diana", "Frank"},
	"Frank":   {"Eve"},
	"Grace":   {"Bob", "Heidi"},
	"Heidi":   {"Grace"},
	"Ivan":    {"Charlie", "Jack"},
	"Jack":    {"Ivan"},
	"Zoe":     {}, // isolated: unreachable from anyone
}

// bfsResult is the outcome of a degrees-of-separation search.
type bfsResult struct {
	found bool
	hops  int
	path  []string
}

// degreesOfSeparation runs BFS from `from` to `to`, tracking parents so the
// shortest path can be reconstructed. Each hop expands only the current
// node's neighbors: O(degree) per hop, independent of graph size.
func degreesOfSeparation(from, to string) bfsResult {
	if from == to {
		return bfsResult{found: true, hops: 0, path: []string{from}}
	}
	queue := []string{from}
	visited := map[string]bool{from: true}
	parent := map[string]string{}
	for len(queue) > 0 {
		cur := queue[0]
		queue = queue[1:]
		for _, nb := range socialGraph[cur] {
			if visited[nb] {
				continue
			}
			visited[nb] = true
			parent[nb] = cur
			if nb == to {
				var path []string
				for x := to; ; x = parent[x] {
					path = append([]string{x}, path...)
					if x == from {
						break
					}
				}
				return bfsResult{found: true, hops: len(path) - 1, path: path}
			}
			queue = append(queue, nb)
		}
	}
	return bfsResult{found: false}
}

// friendsOfFriends returns the users reachable from `user` in *exactly*
// `depth` hops (unique, sorted for deterministic output).
func friendsOfFriends(user string, depth int) []string {
	frontier := map[string]bool{user: true}
	visited := map[string]bool{user: true}
	for hop := 1; hop <= depth; hop++ {
		next := map[string]bool{}
		for u := range frontier {
			for _, nb := range socialGraph[u] {
				if !visited[nb] {
					visited[nb] = true
					next[nb] = true
				}
			}
		}
		frontier = next
	}
	result := make([]string, 0, len(frontier))
	for u := range frontier {
		result = append(result, u)
	}
	sort.Strings(result)
	return result
}

// sortedUsers returns all users in sorted order for deterministic printing.
func sortedUsers() []string {
	us := make([]string, 0, len(socialGraph))
	for u := range socialGraph {
		us = append(us, u)
	}
	sort.Strings(us)
	return us
}

func main() {
	fmt.Println("== Graph database: index-free adjacency + BFS traversal ==")
	fmt.Println()

	// 1. Print the graph.
	fmt.Println("Social graph (11 users, edges stored with the nodes):")
	for _, u := range sortedUsers() {
		nbs := append([]string(nil), socialGraph[u]...)
		sort.Strings(nbs)
		fmt.Printf("  %-8s -> %v\n", u, nbs)
	}

	// 2. BFS: degrees of separation.
	fmt.Println("\nDegrees of separation (BFS):")
	checks := [][2]string{
		{"Alice", "Diana"},
		{"Alice", "Heidi"},
		{"Diana", "Jack"},
		{"Alice", "Zoe"},
	}
	for _, c := range checks {
		r := degreesOfSeparation(c[0], c[1])
		if r.found {
			fmt.Printf("  %s -> %s in %d hops via %v\n", c[0], c[1], r.hops, r.path)
		} else {
			fmt.Printf("  %s -> %s: unreachable (no path)\n", c[0], c[1])
		}
	}

	// 3. Friends-of-friends at exactly 2 hops.
	fmt.Println("\nFriends of friends of Alice at depth 2:")
	fmt.Printf("  %v\n", friendsOfFriends("Alice", 2))

	// 4. Commentary: relational equivalent.
	fmt.Println("\nWhy a graph DB wins for traversal (vs relational SQL):")
	fmt.Println("  - Index-free adjacency: each hop follows pointers stored ON the node.")
	fmt.Println("    Cost per hop = O(degree of that node), independent of the total graph size.")
	fmt.Println("  - A depth-3 traversal from Alice to Heidi visited only the nodes on the path")
	fmt.Println("    plus their neighbors — it never examined the other components of the graph.")
	fmt.Println("  - SQL equivalent: friendship(from_id, to_id) has NO pointers, so a depth-3")
	fmt.Println("    traversal is 3 SELF-JOINs, each resolved through an index lookup per hop:")
	fmt.Printf("    SELECT ... FROM friendship f1 JOIN friendship f2 ON ... JOIN friendship f3 ON ...  -> %d JOINs\n", 3)
	fmt.Println("  - JOIN chains also get slower as the friendship table grows; edge-local traversal does not.")
	fmt.Println()
	fmt.Println("Moral: traversals are the graph database's native primitive — use it for social,")
	fmt.Println("fraud, recommendation, and routing; use SQL for global scans and aggregates.")
}
