import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Prefix index over plates. Lookup of a prefix costs O(prefix length) to find the subtree,
 * plus O(size of the answer) to list it. Children are a TreeMap so results come out sorted.
 */
final class PlateTrie {
    private static final class Node {
        final Map<Character, Node> children = new TreeMap<>();
        boolean isPlate;
    }

    private final Node root = new Node();

    void insert(String plate) {
        Node node = root;
        for (char c : plate.toCharArray()) {
            node = node.children.computeIfAbsent(c, k -> new Node());
        }
        node.isPlate = true;
    }

    /** Un-marks the plate and prunes branches that no longer lead to any plate (otherwise memory only grows). */
    void remove(String plate) {
        remove(root, plate, 0);
    }

    private boolean remove(Node node, String plate, int depth) {   // returns true if `node` can be deleted
        if (depth == plate.length()) {
            node.isPlate = false;
            return node.children.isEmpty();
        }
        Node child = node.children.get(plate.charAt(depth));
        if (child != null && remove(child, plate, depth + 1)) {
            node.children.remove(plate.charAt(depth));
        }
        return !node.isPlate && node.children.isEmpty();
    }

    List<String> withPrefix(String prefix) {
        Node node = root;
        for (char c : prefix.toCharArray()) {
            node = node.children.get(c);
            if (node == null) return List.of();
        }
        List<String> out = new ArrayList<>();
        collect(node, new StringBuilder(prefix), out);
        return out;
    }

    private void collect(Node node, StringBuilder path, List<String> out) {
        if (node.isPlate) out.add(path.toString());
        for (Map.Entry<Character, Node> e : node.children.entrySet()) {
            path.append(e.getKey());
            collect(e.getValue(), path, out);
            path.setLength(path.length() - 1);
        }
    }

    int nodeCount() {
        return count(root);
    }

    private int count(Node node) {
        int n = 1;
        for (Node child : node.children.values()) n += count(child);
        return n;
    }
}
