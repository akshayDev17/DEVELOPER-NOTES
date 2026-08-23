// Command btree demonstrates a minimal in-memory B+Tree — the same
// page-based, in-place-update structure PostgreSQL (B-tree index) and
// MySQL InnoDB use on disk. Contrasts with an LSM-tree:
//
//   - updates mutate existing pages IN PLACE (read a page, change it,
//     write it back); an LSM never overwrites — it appends a new
//     version and lets compaction retire the old one (see ../lsm);
//   - because pages are mutated in place, crash safety needs a separate
//     write-ahead log (see ../wal); an LSM also uses a WAL, but its
//     SSTables are immutable, so they are always consistent;
//   - all values live in leaf pages linked into a sorted list, so a
//     range scan walks the leaf list; a point lookup descends
//     root -> leaf (~tree height page reads).
//
// This toy uses order = 4 (max 3 keys per page, max 4 children) so
// every page split is easy to observe. Implements Insert, Get (with
// lookup path), Update (in-place), RangeScan (leaf linked list) and
// prints the tree level by level.
package main

import "fmt"

const (
	order   = 4         // max children per internal page (branching factor / fanout)
	maxKeys = order - 1 // max keys per page (internal and leaf)
)

// page is one fixed-size "node". A real engine stores this as a
// 4/8/16 KiB disk page; here it is an in-memory struct.
type page struct {
	leaf     bool
	keys     []int
	values   []int   // leaf pages only
	children []*page // internal pages only
	next     *page   // leaf pages: next in the sorted doubly-linked list
	prev     *page
}

func newPage(leaf bool) *page { return &page{leaf: leaf} }

// childIndex returns the child slot to descend into for key: the slot
// after the last key <= key. In a B+Tree an internal key is the first
// key of its right subtree, so equality also descends right.
func childIndex(keys []int, key int) int {
	i := 0
	for i < len(keys) && keys[i] <= key {
		i++
	}
	return i
}

// insertLeaf inserts (key, value) into a leaf page at its sorted
// position — an in-place mutation of the page contents.
func insertLeaf(p *page, key, value int) {
	pos := 0
	for pos < len(p.keys) && p.keys[pos] < key {
		pos++
	}
	p.keys = append(p.keys, 0)
	copy(p.keys[pos+1:], p.keys[pos:])
	p.keys[pos] = key
	p.values = append(p.values, 0)
	copy(p.values[pos+1:], p.values[pos:])
	p.values[pos] = value
}

// insertInternal inserts a promoted key and its right child pointer
// into an internal page (again: in-place page mutation).
func insertInternal(p *page, key int, right *page) {
	pos := 0
	for pos < len(p.keys) && p.keys[pos] < key {
		pos++
	}
	p.keys = append(p.keys, 0)
	copy(p.keys[pos+1:], p.keys[pos:])
	p.keys[pos] = key
	p.children = append(p.children, nil)
	copy(p.children[pos+2:], p.children[pos+1:])
	p.children[pos+1] = right
}

// splitLeaf splits an overflowing leaf in half and returns the key to
// promote to the parent (the first key of the new right page). The new
// leaf is spliced into the sorted doubly-linked leaf list.
func splitLeaf(p *page) (int, *page) {
	mid := len(p.keys) / 2
	right := newPage(true)
	right.keys = append([]int(nil), p.keys[mid:]...)
	right.values = append([]int(nil), p.values[mid:]...)
	p.keys = p.keys[:mid]
	p.values = p.values[:mid]
	right.next = p.next
	if right.next != nil {
		right.next.prev = right
	}
	right.prev = p
	p.next = right
	fmt.Printf("    [SPLIT] leaf %v | %v -> promote %d\n", p.keys, right.keys, right.keys[0])
	return right.keys[0], right
}

// splitInternal splits an overflowing internal page; the median key is
// promoted to the parent and stays in neither child.
func splitInternal(p *page) (int, *page) {
	mid := len(p.keys) / 2
	promoted := p.keys[mid]
	old := append([]int(nil), p.keys...)
	right := newPage(false)
	right.keys = append([]int(nil), p.keys[mid+1:]...)
	right.children = append([]*page(nil), p.children[mid+1:]...)
	p.keys = p.keys[:mid]
	p.children = p.children[:mid+1]
	fmt.Printf("    [SPLIT] internal %v | %v -> promote %d\n", old, right.keys, promoted)
	return promoted, right
}

// btree is the tree. height is the number of levels (a single-leaf
// root is height 1).
type btree struct {
	root   *page
	height int
	splits int
}

// insert adds (key, value), splitting pages on the way back up.
func (t *btree) insert(key, value int) {
	if t.root == nil {
		t.root = newPage(true)
		insertLeaf(t.root, key, value)
		t.height = 1
		return
	}
	promoted, right, split := t.insertDescend(t.root, key, value)
	if split {
		// the root split: grow the tree by one level
		newRoot := newPage(false)
		newRoot.keys = []int{promoted}
		newRoot.children = []*page{t.root, right}
		t.root = newRoot
		t.height++
		fmt.Printf("    [GROW] root split -> new root [%d], height %d\n", promoted, t.height)
	}
}

// insertDescend recurses to the leaf, inserts, then propagates splits
// upward. Returns the promoted key + new right sibling if p split.
func (t *btree) insertDescend(p *page, key, value int) (int, *page, bool) {
	if p.leaf {
		insertLeaf(p, key, value)
		if len(p.keys) <= maxKeys {
			return 0, nil, false
		}
		t.splits++
		promoted, right := splitLeaf(p)
		return promoted, right, true
	}
	idx := childIndex(p.keys, key)
	promoted, right, split := t.insertDescend(p.children[idx], key, value)
	if !split {
		return 0, nil, false
	}
	insertInternal(p, promoted, right)
	if len(p.keys) <= maxKeys {
		return 0, nil, false
	}
	t.splits++
	p2, r2 := splitInternal(p)
	return p2, r2, true
}

// get returns the value for key plus the root-to-leaf path of page key
// sets, so the demo can print the lookup path.
func (t *btree) get(key int) (int, bool, [][]int) {
	var path [][]int
	p := t.root
	for {
		path = append(path, p.keys)
		if p.leaf {
			break
		}
		p = p.children[childIndex(p.keys, key)]
	}
	for i, k := range p.keys {
		if k == key {
			return p.values[i], true, path
		}
	}
	return 0, false, path
}

// update overwrites an existing key's value inside the leaf page — the
// B+Tree "in-place update". An LSM-tree would instead append a new
// (key, value) version to its memtable and let compaction retire the
// old one.
func (t *btree) update(key, value int) bool {
	p := t.root
	for !p.leaf {
		p = p.children[childIndex(p.keys, key)]
	}
	for i, k := range p.keys {
		if k == key {
			old := p.values[i]
			p.values[i] = value // in-place overwrite on the page
			fmt.Printf("  key 14: value %d -> %d written IN PLACE inside leaf page %v\n", old, value, p.keys)
			return true
		}
	}
	return false
}

// rangeScan returns all keys in [low, high] and how many leaf pages it
// walked: it finds the leftmost candidate leaf and follows the leaf
// next pointers — the reason B+Tree leaves are doubly linked.
func (t *btree) rangeScan(low, high int) ([]int, int) {
	p := t.root
	for !p.leaf {
		p = p.children[childIndex(p.keys, low)]
	}
	var out []int
	pages := 0
	for p != nil {
		pages++
		for _, k := range p.keys {
			if k > high {
				return out, pages
			}
			if k >= low {
				out = append(out, k)
			}
		}
		p = p.next
	}
	return out, pages
}

// pageCount counts every page in the tree (level-order walk).
func (t *btree) pageCount() int {
	if t.root == nil {
		return 0
	}
	n := 0
	queue := []*page{t.root}
	for len(queue) > 0 {
		p := queue[0]
		queue = queue[1:]
		n++
		if !p.leaf {
			queue = append(queue, p.children...)
		}
	}
	return n
}

// printStructure prints the tree level by level (I = internal page,
// L = leaf page) and the sorted leaf chain.
func (t *btree) printStructure() {
	fmt.Println("Tree structure (level-order):")
	queue := []*page{t.root}
	level := 0
	for len(queue) > 0 {
		n := len(queue)
		fmt.Printf("  level %d:", level)
		for ; n > 0; n-- {
			p := queue[0]
			queue = queue[1:]
			kind := "L"
			if !p.leaf {
				kind = "I"
			}
			fmt.Printf(" [%s %v]", kind, p.keys)
			if !p.leaf {
				queue = append(queue, p.children...)
			}
		}
		fmt.Println()
		level++
	}
	left := t.root
	for !left.leaf {
		left = left.children[0]
	}
	fmt.Print("  leaf chain (sorted, via next pointers):")
	for p := left; p != nil; p = p.next {
		fmt.Printf(" %v", p.keys)
	}
	fmt.Println()
}

func main() {
	// Fixed (not sorted) seed order so splits happen at observable points.
	seed := []int{12, 4, 19, 27, 3, 15, 8, 22, 30, 1, 17, 9, 24, 6, 20,
		11, 28, 2, 14, 25, 7, 18, 5, 21, 10, 26, 13, 29, 16, 23}

	fmt.Println("=== B+Tree demo (order 4: max 3 keys per page) ===")
	fmt.Println("Inserting 30 keys (value = key*10) in a fixed order; splits print as they happen:")
	var t btree
	for _, k := range seed {
		t.insert(k, k*10)
	}
	fmt.Printf("Inserted %d keys: %d page splits, height %d, %d pages total\n",
		len(seed), t.splits, t.height, t.pageCount())

	fmt.Println()
	t.printStructure()

	fmt.Println()
	fmt.Println("Point lookups (root-to-leaf path, ~height page reads):")
	for _, k := range []int{14, 28, 31} {
		v, ok, path := t.get(k)
		fmt.Printf("  Get(%d): path", k)
		for _, p := range path {
			fmt.Printf(" %v", p)
		}
		if ok {
			fmt.Printf(" -> found %d\n", v)
		} else {
			fmt.Println(" -> not found")
		}
	}

	fmt.Println()
	keys, pages := t.rangeScan(8, 20)
	fmt.Printf("RangeScan(8, 20) -> %v\n", keys)
	fmt.Printf("  %d keys returned, walking %d leaf pages via the leaf linked list\n", len(keys), pages)

	fmt.Println()
	fmt.Println("In-place update (B+Tree) vs append (LSM):")
	if t.update(14, 141) {
		v, _, _ := t.get(14)
		fmt.Printf("  Get(14) after update -> %d (page overwritten in place; an LSM would append a new version)\n", v)
	}
}
