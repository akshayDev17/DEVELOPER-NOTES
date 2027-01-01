/*
 * Problem: ../../../problems/02_disk_usage.md   (main idea: POLYMORPHISM)
 *
 * WRONG FIRST DESIGN
 *   One Node struct with a `kind` enum and helpers full of
 *   `switch (node.kind) { case FILE: ...; case FOLDER: ...; }`.
 *   size(), fileCount(), find() and render() each repeat that switch.
 *
 * WHY IT HURTS
 *   The follow-up adds symlinks and zip archives. Every function with the switch
 *   must be found and edited; a missed one gives a wrong answer silently.
 *
 * THE FIX
 *   Callers only see "an Entry that has a size". File, Folder, Symlink and Zip
 *   each answer for themselves (virtual functions); a Folder answers by asking
 *   its children. Symlink and Zip are added without editing any existing class.
 *
 * C++ detail: the base class needs a virtual destructor, otherwise deleting a
 * Folder through an Entry pointer would skip Folder's destructor.
 *
 * Build: g++ -std=c++17 -Wall -Wextra -o sol solution.cpp && ./sol
 */
#include <iostream>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

class Entry {
public:
    explicit Entry(std::string name) : name_(std::move(name)) {}
    virtual ~Entry() = default;

    virtual long size() const = 0;
    virtual int fileCount() const = 0;
    virtual const std::vector<std::unique_ptr<Entry>>& children() const {
        static const std::vector<std::unique_ptr<Entry>> none;
        return none;
    }
    virtual bool matches(const std::string&) const { return false; }

    const std::string& name() const { return name_; }

    // `path` is this entry's own path; the root is called with "/".
    void find(const std::string& extension, const std::string& path, std::vector<std::string>& out) const {
        if (matches(extension)) out.push_back(path);
        for (const auto& child : children()) {
            std::string childPath = (path.back() == '/' ? path : path + "/") + child->name();
            child->find(extension, childPath, out);
        }
    }

    std::string render(int depth = 0) const {
        std::string out = std::string(depth * 2, ' ') + name_ + " (" + std::to_string(size()) + ")";
        for (const auto& child : children()) out += "\n" + child->render(depth + 1);
        return out;
    }

private:
    std::string name_;
};

class File : public Entry {
public:
    File(std::string name, long size) : Entry(std::move(name)), size_(size) {}
    long size() const override { return size_; }
    int fileCount() const override { return 1; }
    bool matches(const std::string& ext) const override {
        return name().size() >= ext.size() && name().compare(name().size() - ext.size(), ext.size(), ext) == 0;
    }

private:
    long size_;
};

class Folder : public Entry {
public:
    explicit Folder(std::string name) : Entry(std::move(name)) {}

    Folder& add(std::unique_ptr<Entry> entry) {
        contents_.push_back(std::move(entry));
        return *this;
    }
    const std::vector<std::unique_ptr<Entry>>& children() const override { return contents_; }

    long size() const override {
        long total = 0;
        for (const auto& c : contents_) total += c->size();
        return total;
    }
    int fileCount() const override {
        int total = 0;
        for (const auto& c : contents_) total += c->fileCount();
        return total;
    }

private:
    std::vector<std::unique_ptr<Entry>> contents_;
};

// ---- follow-up: new kinds of entry, zero edits above this line ----

// 0 bytes, not a file, and find() does not follow it (it has no children).
class Symlink : public Entry {
public:
    Symlink(std::string name, std::string target) : Entry(std::move(name)), target_(std::move(target)) {}
    long size() const override { return 0; }
    int fileCount() const override { return 0; }

private:
    std::string target_;
};

// Listed like a folder, but only takes 40% of the space of what is inside.
class Zip : public Folder {
public:
    using Folder::Folder;
    long size() const override { return Folder::size() * 4 / 10; }
};

static void check(bool condition, const char* message) {
    if (!condition) throw std::runtime_error(std::string("check failed: ") + message);
}

static std::vector<std::string> findAll(const Entry& root, const std::string& ext) {
    std::vector<std::string> out;
    root.find(ext, "/", out);
    return out;
}

int main() {
    auto src = std::make_unique<Folder>("src");
    auto lib = std::make_unique<Folder>("lib");
    lib->add(std::make_unique<File>("core.py", 1000));
    src->add(std::make_unique<File>("main.py", 300)).add(std::move(lib));
    Folder* srcPtr = src.get();                         // non-owning handle for the follow-up

    Folder root("/");
    root.add(std::make_unique<File>("readme.md", 50)).add(std::move(src)).add(std::make_unique<Folder>("empty"));

    check(root.size() == 1350, "size");
    check(root.fileCount() == 3, "file count");
    check((findAll(root, ".py") == std::vector<std::string>{"/src/main.py", "/src/lib/core.py"}), "find");
    check(Folder("empty").size() == 0, "empty folder");
    std::cout << root.render() << "\n";

    // follow-up
    srcPtr->add(std::make_unique<Symlink>("latest", "/src/lib"));
    auto zip = std::make_unique<Zip>("backup.zip");
    zip->add(std::make_unique<File>("a.txt", 100)).add(std::make_unique<File>("b.txt", 200));
    root.add(std::move(zip));
    check(root.size() == 1350 + 0 + 120, "symlink adds 0, zip adds 40% of 300");
    check(root.fileCount() == 3 + 2, "zip contents count");
    check((findAll(root, ".txt") == std::vector<std::string>{"/backup.zip/a.txt", "/backup.zip/b.txt"}), "find in zip");
    check((findAll(root, ".py") == std::vector<std::string>{"/src/main.py", "/src/lib/core.py"}), "symlink not followed");

    std::cout << "02_disk_usage: all checks passed\n";
}
