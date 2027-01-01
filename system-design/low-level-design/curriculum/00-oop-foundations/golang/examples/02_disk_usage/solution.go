// Problem: ../../../problems/02_disk_usage.md   (main idea: POLYMORPHISM)
//
// WRONG FIRST DESIGN
//
//	One Node struct with a `Kind` field and helpers full of
//	`switch n.Kind { case KindFile: ...; case KindFolder: ... }`.
//	Size(), FileCount(), Find() and Render() each repeat that switch.
//
// WHY IT HURTS
//
//	The follow-up adds symlinks and zip archives. Every function with the switch
//	must be found and edited; a missed one gives a wrong answer silently.
//
// THE FIX
//
//	Callers only see "an Entry that has a size". File, Folder, Symlink and Zip each
//	answer for themselves; a Folder answers by asking its children. Symlink and Zip
//	are added without editing any existing type.
//
// GO DETAIL
//
//	Go polymorphism is structural: a type is an Entry simply by having the methods,
//	no `implements`. Small optional capabilities (Container: "has children",
//	Matcher: "can match an extension") are separate one-method interfaces that
//	Render/Find test for with a type assertion, so a Symlink just doesn't have them.
//	Zip EMBEDS *Folder to reuse it and overrides Size(). Embedding is composition
//	with method promotion, not inheritance: Folder's own methods never see Zip's
//	override. That is fine here only because nothing inside Folder calls Size()
//	on itself.
//
// Run: go run solution.go
package main

import (
	"fmt"
	"reflect"
	"strings"
)

type Entry interface {
	Name() string
	Size() int64
	FileCount() int
}

type Container interface{ Children() []Entry }
type Matcher interface{ Matches(extension string) bool }

type File struct {
	name string
	size int64
}

func NewFile(name string, size int64) *File { return &File{name, size} }
func (f *File) Name() string                { return f.name }
func (f *File) Size() int64                 { return f.size }
func (f *File) FileCount() int              { return 1 }
func (f *File) Matches(ext string) bool     { return strings.HasSuffix(f.name, ext) }

type Folder struct {
	name     string
	contents []Entry
}

func NewFolder(name string, entries ...Entry) *Folder { return &Folder{name, entries} }
func (f *Folder) Add(e Entry) *Folder                 { f.contents = append(f.contents, e); return f }
func (f *Folder) Name() string                        { return f.name }
func (f *Folder) Children() []Entry                   { return f.contents }
func (f *Folder) Size() int64 {
	var total int64
	for _, c := range f.contents {
		total += c.Size()
	}
	return total
}
func (f *Folder) FileCount() int {
	total := 0
	for _, c := range f.contents {
		total += c.FileCount()
	}
	return total
}

// ---- follow-up: new kinds of entry, zero edits above this line ----

// Symlink is 0 bytes, not a file, and Find does not follow it (it has no Children).
type Symlink struct{ name, target string }

func NewSymlink(name, target string) *Symlink { return &Symlink{name, target} }
func (s *Symlink) Name() string               { return s.name }
func (s *Symlink) Size() int64                { return 0 }
func (s *Symlink) FileCount() int             { return 0 }

// Zip is listed like a folder, but only takes 40% of the space of what is inside.
type Zip struct{ *Folder }

func NewZip(name string, entries ...Entry) *Zip { return &Zip{NewFolder(name, entries...)} }
func (z *Zip) Size() int64                      { return z.Folder.Size() * 4 / 10 }

// Find and Render are free functions over the interfaces: written once, they work
// for every present and future Entry.

// Find: `path` is this entry's own path; the root is called with "/".
func Find(e Entry, extension, path string) []string {
	var found []string
	if m, ok := e.(Matcher); ok && m.Matches(extension) {
		found = append(found, path)
	}
	if c, ok := e.(Container); ok {
		for _, child := range c.Children() {
			found = append(found, Find(child, extension, strings.TrimSuffix(path, "/")+"/"+child.Name())...)
		}
	}
	return found
}

func Render(e Entry, depth int) string {
	out := fmt.Sprintf("%s%s (%d)", strings.Repeat("  ", depth), e.Name(), e.Size())
	if c, ok := e.(Container); ok {
		for _, child := range c.Children() {
			out += "\n" + Render(child, depth+1)
		}
	}
	return out
}

func check(condition bool, message string) {
	if !condition {
		panic("check failed: " + message)
	}
}

func main() {
	src := NewFolder("src",
		NewFile("main.py", 300),
		NewFolder("lib", NewFile("core.py", 1000)))
	root := NewFolder("/", NewFile("readme.md", 50), src, NewFolder("empty"))

	check(root.Size() == 1350, "size")
	check(root.FileCount() == 3, "file count")
	check(reflect.DeepEqual(Find(root, ".py", "/"), []string{"/src/main.py", "/src/lib/core.py"}), "find")
	check(NewFolder("empty").Size() == 0, "empty folder")
	fmt.Println(Render(root, 0))

	// follow-up
	src.Add(NewSymlink("latest", "/src/lib"))
	root.Add(NewZip("backup.zip", NewFile("a.txt", 100), NewFile("b.txt", 200)))
	check(root.Size() == 1350+0+120, "symlink adds 0, zip adds 40% of 300")
	check(root.FileCount() == 3+2, "zip contents count")
	check(reflect.DeepEqual(Find(root, ".txt", "/"), []string{"/backup.zip/a.txt", "/backup.zip/b.txt"}), "find in zip")
	check(reflect.DeepEqual(Find(root, ".py", "/"), []string{"/src/main.py", "/src/lib/core.py"}), "symlink not followed")

	fmt.Println("02_disk_usage: all checks passed")
}
