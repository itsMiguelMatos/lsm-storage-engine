package engine;
import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class ReviewRegression {
    private static void check(boolean condition) { if (!condition) throw new AssertionError("Regression check failed"); }
    public static void main(String[] args) throws Exception {
        Path p = Files.createTempDirectory("lsm-review");
        try {
            try (var store = new LsmStore(p, 1)) {
                store.put("a", "old"); store.put("a", "new");
                check(store.get("a").orElseThrow().equals("new"));
                check(store.get("missing").isEmpty());
                store.compact();
            }
            var store = new LsmStore(p, 1);
            check(store.get("a").orElseThrow().equals("new"));
            store.close(); store.close();
            try { store.put("b", "x"); throw new AssertionError("closed write accepted"); }
            catch (IOException expected) {}
        } finally {
            try (var paths = Files.walk(p)) {
                for (Path f : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(f);
            }
        }
    }
}
