/*
 * Problem: ../../../problems/02_disk_usage.md   (main idea: POLYMORPHISM)
 *
 * WRONG FIRST DESIGN
 *   One Node class with a `kind` field ("file"/"folder") and helpers full of
 *   `if (node.kind == FILE) ... else if (node.kind == FOLDER) ...`.
 *   size(), fileCount(), find() and render() each repeat that switch.
 *
 * WHY IT HURTS
 *   The follow-up adds symlinks and zip archives. Every function with the switch
 *   must be found and edited; a missed one gives a wrong answer silently.
 *
 * THE FIX
 *   Callers only see "an Entry that has a size". File, Folder, Symlink and Zip
 *   each answer for themselves; a Folder answers by asking its children. The
 *   recursion is a consequence of polymorphism, not a hand-written walker.
 *   Symlink and Zip below are added without editing any existing class.
 *
 * Run:  javac Main.java && java Main
 */
import java.util.ArrayList;
import java.util.List;

abstract class Entry {
    final String name;

    Entry(String name) { this.name = name; }

    abstract long size();
    abstract int fileCount();

    List<Entry> children() { return List.of(); }
    boolean matches(String extension) { return false; }

    /** `path` is this entry's own path; the root is called with "/". */
    List<String> find(String extension, String path) {
        List<String> found = new ArrayList<>();
        if (matches(extension)) found.add(path);
        for (Entry child : children()) {
            String childPath = (path.endsWith("/") ? path : path + "/") + child.name;
            found.addAll(child.find(extension, childPath));
        }
        return found;
    }

    String render(int depth) {
        StringBuilder out = new StringBuilder("  ".repeat(depth) + name + " (" + size() + ")");
        for (Entry child : children()) out.append("\n").append(child.render(depth + 1));
        return out.toString();
    }
}

class FileEntry extends Entry {
    private final long size;

    FileEntry(String name, long size) { super(name); this.size = size; }

    long size() { return size; }
    int fileCount() { return 1; }
    @Override boolean matches(String extension) { return name.endsWith(extension); }
}

class Folder extends Entry {
    private final List<Entry> contents = new ArrayList<>();

    Folder(String name, Entry... entries) { super(name); contents.addAll(List.of(entries)); }

    Folder add(Entry entry) { contents.add(entry); return this; }

    @Override List<Entry> children() { return contents; }
    long size() { return contents.stream().mapToLong(Entry::size).sum(); }
    int fileCount() { return contents.stream().mapToInt(Entry::fileCount).sum(); }
}

// ---- follow-up: new kinds of entry, zero edits above this line ----

/** 0 bytes, not a file, and find() does not follow it (it has no children). */
class Symlink extends Entry {
    final String target;

    Symlink(String name, String target) { super(name); this.target = target; }

    long size() { return 0; }
    int fileCount() { return 0; }
}

/** Listed like a folder, but only takes 40% of the space of what is inside. */
class Zip extends Folder {
    Zip(String name, Entry... entries) { super(name, entries); }

    @Override long size() { return super.size() * 4 / 10; }
}

public class Main {
    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void main(String[] args) {
        Folder src = new Folder("src",
                new FileEntry("main.py", 300),
                new Folder("lib", new FileEntry("core.py", 1000)));
        Folder root = new Folder("/", new FileEntry("readme.md", 50), src, new Folder("empty"));

        check(root.size() == 1350, "size");
        check(root.fileCount() == 3, "file count");
        check(root.find(".py", "/").equals(List.of("/src/main.py", "/src/lib/core.py")), "find");
        check(new Folder("empty").size() == 0, "empty folder");
        System.out.println(root.render(0));

        // follow-up
        src.add(new Symlink("latest", "/src/lib"));
        root.add(new Zip("backup.zip", new FileEntry("a.txt", 100), new FileEntry("b.txt", 200)));
        check(root.size() == 1350 + 0 + 120, "symlink adds 0, zip adds 40% of 300");
        check(root.fileCount() == 3 + 2, "zip contents count");
        check(root.find(".txt", "/").equals(List.of("/backup.zip/a.txt", "/backup.zip/b.txt")), "find in zip");
        check(root.find(".py", "/").equals(List.of("/src/main.py", "/src/lib/core.py")), "symlink not followed");

        System.out.println("02_disk_usage: all checks passed");
    }
}
