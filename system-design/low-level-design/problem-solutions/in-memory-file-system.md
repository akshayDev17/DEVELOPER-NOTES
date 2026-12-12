# In-Memory File System — Thought Tree (with LLD-tool retrieval)

🔙 [Back to LLD Problem Solutions](./README.md) · [Back to the tool catalog](../tool-catalog.md)

> **Problem (verbatim, thin)**: "Design an in-memory file system (Linux/Unix-lite)."

---

## Seed — observe, don't abstract

> "Before a single class, what *is* an in-memory file system? It is one tree rooted at `/`, built from two kinds of node: a **file** — a leaf that holds content and no children — and a **directory** — a node that holds other files and directories. Every verb — **mkdir**, **create file**, **list**, **delete** — names its target with a path like `/a/b/c`, so each operation must first *resolve* that path by walking the tree, then act on the node it lands on. Nothing else is given."

Two things to hold: **the tree** (two kinds of node — one is a leaf, one holds children) and **path resolution** (every verb walks the tree first, then acts).

---

## The thought stream (with tool retrieval)

### Thought 1 — a file and a directory are two kinds of ONE node → composite

> "'File' and 'directory' are not two unrelated objects. You can `list` either, `delete` either, and a path like `/a/b/c` names either one without the caller caring which. The only difference is this: a directory *holds children*, a file does not. So both are kinds of a single thing — a tree node — and every operation should be written against that one node type, not against two classes."

**Clarifying question #1 — "Are File and Directory two separate classes, or two kinds of one tree node?"**

*Observation that birthed it:* the same verbs (resolve, list, delete) are performed on files and directories alike, through the same path surface.

**The fork:** two unrelated classes → every verb branches on `instanceof`; one node interface → the tree is walked uniformly, and a directory is just "a node that also holds children."

🧰 **Retrieve: Composite [L4] + `interface` [L1]** — a `FileSystemNode` interface with `File` (leaf) and `Directory` (composite). The child-manipulation methods (`addChild`, `getChild`, `listChildren`) live on `Directory`, never on `File` — forcing a leaf to implement `addChild` would be a quiet ISP violation [N].

### Thought 2 — a directory finds its children by name → an index, not a list

> "To resolve `/a/b/c`, at each step I take the next name and ask the current directory *'do you have a child called `b`?'* — a name→node lookup, once per path component. If a directory stored its children in a list, every such step would scan the whole list. The children must be an *indexed* container."

**Clarifying question #2 — "How does a directory store and look up its children?"**

*Observation that birthed it:* path resolution is a sequence of name lookups — one get per component — and this is the hot path of every verb.

**The fork:** a `List<FileSystemNode>` → an O(n) scan per component; a map keyed by name → an O(1) lookup per component.

🧰 **Retrieve: `HashMap` [L2]** — `Directory` holds `Map<String, FileSystemNode> children`; resolving one component is a single `get(name)`. (Linux is case-sensitive, so the raw name is the key — no normalization happens here.)

### Thought 3 — a path string is dirty input → parse it at the boundary

> "Every verb starts with a *string*, and the string is dirty: `/a/b/c` versus `a/b/c`, `//a//b`, a trailing `/`, and `.`/`..` segments. Turning that string into a clean list of names is a pure algorithm — split on `/`, drop empties, resolve `.`/`..` — and it must run exactly once, before anything touches the tree."

**Clarifying question #3 — "Where does path-string parsing live, and what does a valid path look like?"**

*Observation that birthed it:* the path is raw input with its own grammar and edge cases, and parsing is a separate concern from walking the tree.

**The fork:** parse inline in each verb → duplicated and inconsistent; one `PathParser` → a single normalization + validation point.

🧰 **Retrieve: validation at the boundary [L3]** (+ **SRP [N]** as the justification) — a `PathParser.parse("/a/b/c") → List<String> [a, b, c]` that rejects malformed input and normalizes `.`/`..` before traversal begins.

### Thought 4 — every verb is "resolve the parent, then act" → one shared walk

> "`mkdir /a/b/c`, `create /a/b/c.txt`, `list /a/b`, `delete /a/b/c` — none starts from scratch. Each parses the path, walks to the parent (or the target), then does one small thing: insert, read contents, remove. The walk is identical code in every verb; only the final step differs."

**Clarifying question #4 — "Is the tree walk written once, or re-implemented per verb?"**

*Observation that birthed it:* all the verbs share an identical prefix — parse → walk to the parent → act — so the walk is a single reusable traversal.

**The fork:** re-walk in each method → five copies of the same loop; one resolve routine → every verb calls the same descent and adds only its own step.

🧰 **Retrieve: delegation [L3]** — each node delegates the next component to its own child (`node.getChild(name)`), so the walk composes downward and no verb reaches into a `children` map. This is the Composite payoff from Thought 1 made concrete: the traversal is written once against `FileSystemNode`, and it serves mkdir, create, list and delete alike.

### Thought 5 — mkdir: do missing ancestors get created? → a precondition

> "`mkdir /a/b/c` — but what if `/a/b` does not exist yet? Unix has two honest answers: plain `mkdir` fails with *no such file or directory*, while `mkdir -p` creates every missing ancestor along the way. That is not an implementation detail — it is a question about the operation's contract."

**Clarifying question #5 — "Does mkdir require the parent to already exist, or create missing ancestors?"**

*Observation that birthed it:* the verb has a precondition (the parent path must resolve), and Unix ships both a strict and a lenient variant.

**The fork:** fail → enforce the precondition; `-p` → auto-satisfy it by creating ancestors during the walk.

🧰 **Retrieve: design by contract [L3]** — write the precondition down ("the parent path must resolve"); plain `mkdir` enforces it, while `mkdir -p` is the same operation with the precondition relaxed.

### Thought 6 — delete: empty-only or recursive? → the same shape, a different axis

> "Deleting a directory is ambiguous in the same way. Unix's `rmdir` refuses a non-empty directory; `rm -r` deletes the whole subtree. Both are 'delete a directory', but they differ on whether children are a precondition or a target."

**Clarifying question #6 — "Does delete remove only an empty directory, or the entire subtree?"**

*Observation that birthed it:* delete carries the same precondition-shaped fork as mkdir, but on a different axis — emptiness, not parent-existence.

**The fork:** empty-only → enforce "no children"; recursive → walk post-order (delete children before their parent) and remove the subtree.

🧰 **Retrieve: design by contract [L3] (again)** for the `rmdir` precondition; the `rm -r` variant reuses Thought 4's walk as a *post-order* delete — the same traversal, now descending to delete children before their parent. The tool is reused on a second axis, exactly as the catalog predicts.

### Thought 7 — one surface owns the verbs → a facade

> "The caller says `mkdir("/a/b")`, not 'parse this, walk to the parent, insert a node'. Something must own the whole flow — hold the root, run the parser, drive the walk — and hand the caller one clean surface for the four verbs."

**Clarifying question #7 — "Where do the verbs live, and who orchestrates parser + root + walk?"**

*Observation that birthed it:* the file system is several collaborators (a root directory, a path parser, a traversal) that the caller should never have to assemble.

**The fork:** scatter the verbs across the nodes → the caller wires everything; one service → a single entry point hides the collaborators.

🧰 **Retrieve: Facade [L4]** — a `FileSystemService` with `mkdir`, `createFile`, `list`, `delete` that holds the `root` and the `PathParser`, then parses, resolves, and acts. The domain nodes stay pure; only the service knows the order.

### Thought 8 — one shared tree, many callers → guard the shared state

> "The service holds exactly one tree — one `root`, reachable from every call. If two threads run at once, one can resolve `/a/b` while another deletes it; the read-then-act inside `mkdir`/`delete` is the same check-then-act hazard as a parking spot."

**Clarifying question #8 — "Is the file system single-threaded, or shared across threads?"**

*Observation that birthed it:* the tree is shared mutable state, and resolve-then-mutate is a race shape.

**The fork:** single-threaded → no guard (the usual machine-coding assumption); concurrent → per-directory thread-safe child maps, plus a lock for the compound resolve-then-mutate.

🧰 **Retrieve: `ConcurrentHashMap` [L2]** for the child maps + **`synchronized` / `ReentrantLock` [L1]** around compound `mkdir`/`delete`. Say it out loud, but do not over-build: most rounds for this problem are single-threaded, and naming that is the honest answer.

---

## The collapse: tree → class diagram

```mermaid
classDiagram
    class FileSystemNode {
        <<interface>>
        +String getName()
        +boolean isDirectory()
        +long getSize()
    }
    class File {
        -String name
        -String content
    }
    class Directory {
        -String name
        -Map~String, FileSystemNode~ children
        +addChild(FileSystemNode) void
        +getChild(String) FileSystemNode
        +removeChild(String) FileSystemNode
        +listChildren() List~String~
    }
    FileSystemNode <|.. File
    FileSystemNode <|.. Directory
    Directory *-- FileSystemNode : children

    class PathParser {
        +parse(String) List~String~
    }

    class FileSystemService {
        -Directory root
        -PathParser parser
        +mkdir(String) void
        +createFile(String) void
        +list(String) List~String~
        +delete(String) void
        +resolve(String) FileSystemNode
    }
    FileSystemService *-- Directory : root
    FileSystemService ..> PathParser : uses
```

---

## Tool-composition summary

| Fork | Tool retrieved | Level | Why *this* tool |
|---|---|---|---|
| file and directory are two kinds of one node | **Composite** (+ `interface`) | L4 / L1 | treat leaf and group through one interface |
| a directory looks up children by name | **`HashMap`** | L2 | name→node index; one get per path component |
| the path string is dirty input | **validation at the boundary** | L3 | normalize/validate once, before traversal |
| every verb = resolve then act | **delegation** | L3 | one walk composes downward; reused by all verbs |
| mkdir: ancestors exist or are created | **design by contract** | L3 | precondition (parent resolves) enforced or relaxed |
| delete: empty-only or recursive | **design by contract** (2nd) | L3 | precondition (empty) vs post-order walk |
| one surface owns the verbs | **Facade** | L4 | FileSystemService hides parser + root + walk |
| one shared tree, many callers | **`ConcurrentHashMap`** + lock | L2 / L1 | guard shared child maps + compound resolve-then-mutate |

---

## Rote traps to avoid

- ❌ Opening with "we'll use Composite + a `HashMap`" before observing *why* (a file and a folder are two kinds of one node; a folder indexes its children by name).
- ❌ Modeling `File` and `Directory` as unrelated classes and then branching on `instanceof` in every verb — that is the exact smell Composite removes.
- ❌ Forcing `addChild`/`listChildren` onto the leaf — `File` must not implement methods it does not use; child operations live on `Directory`.
- ❌ Storing children in a `List` and scanning it per path component — resolution is a name lookup, so index it with a map.
- ❌ Parsing the path inline in every verb — `/a/b/c` normalization (`.`, `..`, `//`, trailing `/`) belongs in one `PathParser`, at the boundary.
- ❌ Collapsing the two precondition forks — "parent must exist" (mkdir) and "directory must be empty" (rmdir) are different contracts.
- ❌ Reciting `ConcurrentHashMap` without the "single-threaded or concurrent?" question — for most in-memory rounds the tree is single-threaded, and saying so is the answer.
