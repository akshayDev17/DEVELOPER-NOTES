"""Problem: ../../../problems/02_disk_usage.md   (main idea: POLYMORPHISM)

WRONG FIRST DESIGN
    One Node class with a `kind` field ("file" / "folder") and a recursive helper
    full of `if node.kind == "file": ... elif node.kind == "folder": ...`.
    size(), file_count(), find() and render() each repeat that switch.

WHY IT HURTS
    The follow-up adds symlinks and zip archives. Every function with the switch
    must be found and edited, and a missed one gives a wrong answer silently.

THE FIX
    Callers only ever see "an Entry that has a size". File, Folder, Symlink and
    Zip each answer for themselves; a Folder answers by asking its children.
    The recursion is a side effect of polymorphism, not a hand-written walker.
    Adding Symlink and Zip below touches no existing class.
"""
from __future__ import annotations

from abc import ABC, abstractmethod


class Entry(ABC):
    def __init__(self, name: str) -> None:
        self.name = name

    @abstractmethod
    def size(self) -> int: ...

    @abstractmethod
    def file_count(self) -> int: ...

    def children(self) -> list[Entry]:
        return []

    def matches(self, extension: str) -> bool:
        return False

    def find(self, extension: str, path: str = "/") -> list[str]:
        """`path` is this entry's own path; the root is called with "/"."""
        found = [path] if self.matches(extension) else []
        for child in self.children():
            child_path = path.rstrip("/") + "/" + child.name
            found += child.find(extension, child_path)
        return found

    def render(self, depth: int = 0) -> str:
        lines = ["  " * depth + f"{self.name} ({self.size()})"]
        lines += [child.render(depth + 1) for child in self.children()]
        return "\n".join(lines)


class File(Entry):
    def __init__(self, name: str, size: int) -> None:
        super().__init__(name)
        self._size = size

    def size(self) -> int:
        return self._size

    def file_count(self) -> int:
        return 1

    def matches(self, extension: str) -> bool:
        return self.name.endswith(extension)


class Folder(Entry):
    def __init__(self, name: str, contents: list[Entry] | None = None) -> None:
        super().__init__(name)
        self._contents = contents or []

    def children(self) -> list[Entry]:
        return self._contents

    def size(self) -> int:
        return sum(c.size() for c in self._contents)

    def file_count(self) -> int:
        return sum(c.file_count() for c in self._contents)


# ---- follow-up: new kinds of entry, zero edits above this line ----

class Symlink(Entry):
    """0 bytes, not a file, and find() does not follow it (it has no children)."""

    def __init__(self, name: str, target: str) -> None:
        super().__init__(name)
        self.target = target

    def size(self) -> int:
        return 0

    def file_count(self) -> int:
        return 0


class Zip(Folder):
    """Listed like a folder, but only takes 40% of the space of what is inside."""

    def size(self) -> int:
        return super().size() * 4 // 10


if __name__ == "__main__":
    root = Folder("/", [
        File("readme.md", 50),
        Folder("src", [
            File("main.py", 300),
            Folder("lib", [File("core.py", 1000)]),
        ]),
        Folder("empty"),
    ])
    assert root.size() == 1350
    assert root.file_count() == 3
    assert root.find(".py") == ["/src/main.py", "/src/lib/core.py"]
    assert Folder("empty").size() == 0
    print(root.render())

    # follow-up
    src = root.children()[1]
    src.children().append(Symlink("latest", "/src/lib"))
    root.children().append(Zip("backup.zip", [File("a.txt", 100), File("b.txt", 200)]))
    assert root.size() == 1350 + 0 + 120          # symlink adds 0, zip adds 40% of 300
    assert root.file_count() == 3 + 2
    assert root.find(".txt") == ["/backup.zip/a.txt", "/backup.zip/b.txt"]
    assert root.find(".py") == ["/src/main.py", "/src/lib/core.py"]   # symlink not followed

    print("02_disk_usage: all checks passed")
