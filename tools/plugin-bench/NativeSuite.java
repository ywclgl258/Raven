import com.raven.app.core.common.RustParsers;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import kotlin.Pair;
import org.junit.Test;
import org.junit.runner.Description;
import org.junit.runner.JUnitCore;
import org.junit.runner.notification.Failure;
import org.junit.runner.notification.RunListener;

// Standalone test process. Load the host library before any plugin or test class initializes.
class NativeSuite {
    // A successful fixture must have a decoded result AND zero misses for that operation.
    // Count negative-path tests separately, without mixing their expected failures into live traffic.
    private static final class Coverage extends RunListener {
        final Map<Integer, int[]> counts = new TreeMap<>();
        // Every miss and every declined frame is attributed to the test method that caused it,
        // so a total can be traced back to a fixture instead of only counted.
        final Map<String, Integer> sources = new TreeMap<>();
        private Map<Integer, Pair<Integer, Integer>> start;
        private Map<Integer, Integer> rejected;
        private boolean skip;

        @Override public void testStarted(Description test) {
            skip = false;
            start = RustParsers.INSTANCE.operationCounts();
            rejected = RustParsers.INSTANCE.rejectedFrames();
        }
        @Override public void testFailure(Failure failure) { skip = true; }
        @Override public void testAssumptionFailure(Failure failure) { skip = true; }
        @Override public void testFinished(Description test) {
            if (skip) return;
            var after = RustParsers.INSTANCE.rejectedFrames();
            RustParsers.INSTANCE.operationCounts().forEach((id, pair) -> {
                // Keep metric 900 (snapshot) out of its own report. LAN and cast
                // opcodes 800..839 use 901..940 so HTTP/SQL counters stay distinct.
                if (id == 900 || id > 940) return;
                var prior = start.getOrDefault(id, new Pair<>(0, 0));
                int called = pair.getFirst() - prior.getFirst();
                int misses = pair.getSecond() - prior.getSecond();
                int opcode = id >= 901 ? id - 101 : id;
                int declined = id >= 800 && id <= 839 ? 0 :
                        after.getOrDefault(opcode, 0) - rejected.getOrDefault(opcode, 0);
                if (called + misses + declined == 0) return;
                var row = counts.computeIfAbsent(id, ignored -> new int[4]);
                if (called > 0 && misses == 0 && declined == 0) row[0]++;
                row[1] += called;
                row[2] += misses;
                row[3] += declined;
                if (called > 0) {
                    String key = "ok|" + id + "|" + test.getClassName() + "#" + test.getMethodName();
                    sources.merge(key, called, Integer::sum);
                }
                if (misses > 0) {
                    String key = "miss|" + id + "|" + test.getClassName() + "#" + test.getMethodName();
                    sources.merge(key, misses, Integer::sum);
                }
                if (declined > 0) {
                    String key = "decline|" + id + "|" + test.getClassName() + "#" + test.getMethodName();
                    sources.merge(key, declined, Integer::sum);
                }
            });
        }
    }

    public static void main(String[] args) throws Exception {
        if (!RustParsers.INSTANCE.load()) throw new AssertionError("Cannot load Rust test library");
        List<Class<?>> suite = new ArrayList<>();
        for (String root : args) {
            Path folder = Path.of(root);
            if (!Files.isDirectory(folder)) continue;
            try (var files = Files.walk(folder)) {
                for (Path file : files.filter(f -> f.toString().endsWith("Test.class")).sorted().toList()) {
                    String path = folder.relativize(file).toString().replace(java.io.File.separatorChar, '.');
                    if (path.contains("$") || !path.startsWith("com.raven.")) continue;
                    String name = path.substring(0, path.length() - 6);
                    if (!name.matches(System.getProperty("suite.filter", ".*"))) continue;
                    Class<?> c = Class.forName(name, false, RustParsers.class.getClassLoader());
                    if (!Modifier.isAbstract(c.getModifiers()) &&
                            Arrays.stream(c.getMethods()).anyMatch(m -> m.isAnnotationPresent(Test.class))) {
                        suite.add(c);
                    }
                }
            }
        }
        if (suite.isEmpty()) throw new AssertionError("No test classes found");
        var runner = new JUnitCore();
        var coverage = new Coverage();
        if (Boolean.getBoolean("suite.coverage")) {
            if (RustParsers.INSTANCE.operationCounts() == null) throw new AssertionError("Missing device-metrics");
            runner.addListener(coverage);
        }
        var result = runner.run(suite.toArray(Class<?>[]::new));
        StringBuilder failures = new StringBuilder();
        for (var failure : result.getFailures()) {
            failures.append(System.lineSeparator()).append(failure.getTestHeader()).append(' ')
                    .append(failure.getException().getClass().getSimpleName())
                    .append(": ").append(String.valueOf(failure.getException().getMessage()));
            System.err.println("Test failed " + failure.getTestHeader() + " " + failure.getException().getClass().getSimpleName());
            failure.getException().printStackTrace(System.err);
        }
        String report = "ran=" + result.getRunCount() + " skipped=" + result.getAssumptionFailureCount()
                + " ignored=" + result.getIgnoreCount() + " failed=" + result.getFailureCount();
        var detail = new StringBuilder();
        coverage.counts.forEach((op, row) -> detail.append(System.lineSeparator()).append("op=").append(op)
                .append(" cleanTests=").append(row[0]).append(" returned=").append(row[1])
                .append(" missing=").append(row[2]).append(" rejected=").append(row[3]));
        coverage.sources.forEach((key, count) -> detail.append(System.lineSeparator()).append("source=")
                .append(key).append(" count=").append(count));
        Files.writeString(Path.of(System.getProperty("suite.report")), report + failures + detail);
        if (!result.wasSuccessful() || result.getRunCount() == 0 || !RustParsers.INSTANCE.getAvailable()) {
            throw new AssertionError(report);
        }
        // This JavaExec process owns the whole suite. Don't wait for idle HTTP pool threads.
        System.exit(0);
    }
}
