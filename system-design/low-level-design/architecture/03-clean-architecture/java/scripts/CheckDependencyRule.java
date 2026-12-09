import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Fails (exit 1) if an inner layer depends on an outer one, by scanning SOURCE text.
 *
 *   bootstrap (3)  may see everything
 *   infrastructure (2), api (2)  may see application and domain, NOT each other
 *   application (1)  may see domain
 *   domain (0)  may see only the JDK packages allow-listed below
 *
 * It looks at import lines AND at fully-qualified names used inline, with comments and string
 * literals blanked out first. It cannot see reflection (Class.forName("...")): see check-bytecode-deps.sh.
 *
 * Run (no compile step):  java CheckDependencyRule.java src
 */
public final class CheckDependencyRule {
    private static final Map<String, Integer> RANK =
            Map.of("domain", 0, "application", 1, "infrastructure", 2, "api", 2, "bootstrap", 3);

    /** JDK packages the inner layers may use; java.io, java.nio, java.net, java.sql, javax.*, third-party are all outside. */
    private static final Map<String, List<String>> JDK_ALLOWED = Map.of(
            "domain", List.of("java.lang.", "java.math.", "java.time.", "java.util."),
            "application", List.of("java.lang.", "java.time.", "java.util."));

    private static final Pattern NOT_CODE = Pattern.compile("\"(?:\\\\.|[^\"\\\\])*\"|//[^\\n]*|/\\*.*?\\*/", Pattern.DOTALL);
    private static final Pattern DECLARATION = Pattern.compile("^\\s*(import|package)\\s+(?:static\\s+)?([\\w.]+?)(?:\\.\\*)?\\s*;", Pattern.MULTILINE);
    private static final Pattern INLINE_REF = Pattern.compile("\\bparking\\.(\\w+)\\b");

    public static void main(String[] args) throws IOException {
        if (args.length != 1) {
            System.err.println("usage: java CheckDependencyRule.java <source-root>");
            System.exit(2);
        }
        Path root = Path.of(args[0]);
        List<Path> files;
        try (Stream<Path> walk = Files.walk(root)) {
            files = walk.filter(p -> p.toString().endsWith(".java")).sorted().toList();
        }
        if (files.isEmpty()) {
            System.err.println("no .java files under " + root);
            System.exit(2);
        }

        List<String> violations = new ArrayList<>();
        Map<String, TreeSet<String>> layerEdges = new TreeMap<>();
        Map<String, TreeSet<String>> jdkUsed = new TreeMap<>();

        for (Path file : files) {
            String layer = layerOf(root, file);
            if (layer == null) {
                violations.add(file + ": not inside parking/<known layer>/");
                continue;
            }
            String code = blankOutNonCode(Files.readString(file));
            Matcher declarations = DECLARATION.matcher(code);
            StringBuilder body = new StringBuilder(code);
            while (declarations.find()) {
                if (declarations.group(1).equals("import")) checkReference(file, code, declarations.start(2), layer, declarations.group(2), violations, layerEdges, jdkUsed);
                for (int i = declarations.start(); i < declarations.end(); i++) if (body.charAt(i) != '\n') body.setCharAt(i, ' ');
            }
            Matcher inline = INLINE_REF.matcher(body);
            while (inline.find()) checkReference(file, code, inline.start(), layer, "parking." + inline.group(1) + ".", violations, layerEdges, jdkUsed);
        }

        System.out.println("dependency rule: scanned " + files.size() + " files under " + root);
        for (String layer : List.of("domain", "application", "infrastructure", "api", "bootstrap")) {
            String project = layerEdges.getOrDefault(layer, new TreeSet<>()).isEmpty() ? "-" : String.join(", ", layerEdges.get(layer));
            String jdk = JDK_ALLOWED.containsKey(layer) ? "   JDK: " + String.join(", ", jdkUsed.getOrDefault(layer, new TreeSet<>())) : "";
            System.out.printf("  %-15s depends on: %s%s%n", layer, project, jdk);
        }
        if (violations.isEmpty()) {
            System.out.println("OK: no inner layer depends on an outer one, and siblings do not depend on each other");
            return;
        }
        violations.forEach(v -> System.out.println("VIOLATION " + v));
        System.out.println("FAIL: " + violations.size() + " violation(s)");
        System.exit(1);
    }

    private static void checkReference(Path file, String code, int offset, String from, String name,
                                       List<String> violations, Map<String, TreeSet<String>> layerEdges, Map<String, TreeSet<String>> jdkUsed) {
        int line = 1 + (int) code.substring(0, offset).chars().filter(c -> c == '\n').count();
        String where = file + ":" + line + " ";
        if (name.startsWith("parking.")) {
            String to = name.split("\\.")[1];
            if (!RANK.containsKey(to)) { violations.add(where + from + " refers to unknown layer '" + to + "'"); return; }
            if (to.equals(from)) return;
            layerEdges.computeIfAbsent(from, k -> new TreeSet<>()).add(to);
            if (RANK.get(to) > RANK.get(from)) {
                violations.add(where + from + " must not depend on " + to + " (" + name + "): inner layers cannot see outer ones");
            } else if (RANK.get(to).equals(RANK.get(from))) {
                violations.add(where + from + " and " + to + " are siblings and must not depend on each other (" + name + ")");
            }
            return;
        }
        List<String> allowed = JDK_ALLOWED.get(from);
        if (allowed == null) return;                           // outer layers may use anything
        String packageName = name.contains(".") ? name.substring(0, name.lastIndexOf('.')) : name;
        jdkUsed.computeIfAbsent(from, k -> new TreeSet<>()).add(packageName);
        if (allowed.stream().noneMatch(prefix -> (name + ".").startsWith(prefix))) {
            violations.add(where + from + " imports " + name + ", outside its allow-list " + allowed);
        }
    }

    private static String layerOf(Path root, Path file) {
        Path relative = root.relativize(file);
        if (relative.getNameCount() < 3 || !relative.getName(0).toString().equals("parking")) return null;
        String layer = relative.getName(1).toString();
        return RANK.containsKey(layer) ? layer : null;
    }

    /** Replaces comments and string literals with spaces, keeping newlines so line numbers survive. */
    private static String blankOutNonCode(String source) {
        Matcher m = NOT_CODE.matcher(source);
        StringBuilder out = new StringBuilder();
        while (m.find()) m.appendReplacement(out, Matcher.quoteReplacement(m.group().replaceAll("[^\\n]", " ")));
        m.appendTail(out);
        return out.toString();
    }
}
