import cn.family.jumpcounter.JumpCounter;
import cn.family.jumpcounter.LiveJumpCounter;
import cn.family.jumpcounter.counter.AlternatingJumpCounterV3.Frame;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

/** Replays exported position samples through the actual compiled app counter; no model or video. */
public class ReplayCsv {
    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Expected one exported CSV path");
        var path = Path.of(args[0]);
        var lines = Files.readAllLines(path, StandardCharsets.UTF_8);
        double threshold = .045;
        String metadata = String.join("\n", lines);
        if (metadata.contains("algorithm=alternating-body-foot-v3")) {
            replayV3(path, lines, metadata);
            return;
        }
        if (metadata.contains("更灵敏")) threshold = .028;
        else if (metadata.contains("更保守")) threshold = .07;
        var counter = new JumpCounter(threshold);
        long previous = -1, absolute = -1, offset = 0;
        int rows = 0, unreliable = 0, segments = 1, loggedCount = 0;
        var intervals = new ArrayList<Long>();
        for (String raw : lines) {
            String line = raw.strip().replace("\uFEFF", "");
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("elapsed_in_segment_ms,")) continue;
            String[] fields = line.split(",", -1);
            if (fields.length != 8) throw new IllegalArgumentException("Expected 8 columns at line: " + line);
            long t = Long.parseLong(fields[0]);
            double y = Double.parseDouble(fields[1]), scale = Double.parseDouble(fields[2]);
            if (!fields[3].equals("true") && !fields[3].equals("false"))
                throw new IllegalArgumentException("Invalid reliability flag");
            boolean reliable = Boolean.parseBoolean(fields[3]);
            if (previous >= 0 && t < previous) {
                // The v0.1.x export resets elapsed time on resume, but does not record pause
                // duration. Insert a gap longer than any refractory period; never join cycles.
                offset = absolute + 5000 - t;
                counter.breakCycle(); segments++;
            } else if (previous >= 0 && t > previous) intervals.add(t - previous);
            absolute = offset + t;
            counter.update(absolute, y, scale, reliable);
            previous = t;
            loggedCount = Math.max(loggedCount, Integer.parseInt(fields[5]));
            rows++;
            if (!reliable) unreliable++;
        }
        if (rows == 0) throw new IllegalArgumentException("CSV has no frame samples");
        String actual = extract(metadata, "actual");
        String predicted = extract(metadata, "predicted");
        System.out.println("file=" + path.getFileName());
        System.out.println("samples=" + rows + "; unreliable=" + unreliable + "; segments=" + segments);
        System.out.println("threshold=" + threshold + "; logged_total=" + (predicted == null ? loggedCount : predicted));
        System.out.println("replayed_bounce_v2=" + counter.getCount() + "; manual_total=" + (actual == null ? "unknown" : actual));
        if (!intervals.isEmpty()) {
            Collections.sort(intervals);
            long median = intervals.get(intervals.size() / 2);
            System.out.printf(Locale.ROOT, "median_sample_interval_ms=%d; approx_results_per_second=%.2f%n", median, 1000.0 / median);
        }
        System.out.println("No video. Replay checks counting logic only; totals cannot distinguish false positives from misses.");
        System.out.println("Pause boundaries are inferred from elapsed-time resets; very short segments may be ambiguous.");
    }
    private static void replayV3(Path path, List<String> lines, String metadata) {
        var counter = new LiveJumpCounter();
        boolean active = false;
        int segment = 0, rows = 0, uncertainFeet = 0, invalidBody = 0;
        long previous = -1;
        var intervals = new ArrayList<Long>();
        for (String raw : lines) {
            String line = raw.strip().replace("\uFEFF", "");
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("event,")) continue;
            var f = line.split(",", -1);
            if (f.length != 15) throw new IllegalArgumentException("Expected schema-2 trace (15 columns)");
            int id = Integer.parseInt(f[1]);
            long t = Long.parseLong(f[2]);
            int loggedCount = Integer.parseInt(f[12]);
            switch (f[0]) {
                case "begin" -> {
                    if (active || id <= segment || t != 0) throw new IllegalArgumentException("Invalid segment begin");
                    segment = id; active = true; previous = -1;
                    counter.beginSegment(0, Long.MAX_VALUE);
                }
                case "frame" -> {
                    if (!active || segment != id) throw new IllegalArgumentException("Frame outside segment");
                    var sample = new Frame(t, Double.parseDouble(f[3]), Double.parseDouble(f[4]),
                        Boolean.parseBoolean(f[5]), Double.parseDouble(f[6]), Double.parseDouble(f[7]),
                        Double.parseDouble(f[8]), Double.parseDouble(f[9]), Boolean.parseBoolean(f[10]));
                    counter.update(sample); rows++;
                    if (!sample.reliable()) invalidBody++;
                    if (sample.reliable() && !sample.feetReliable()) uncertainFeet++;
                    if (previous >= 0 && t > previous) intervals.add(t - previous);
                    previous = t;
                }
                case "end" -> {
                    if (!active || segment != id || previous >= t) throw new IllegalArgumentException("Invalid segment end/cutoff");
                    counter.closeWindow(t); counter.finishSegment(); active = false;
                }
                default -> throw new IllegalArgumentException("Unknown event " + f[0]);
            }
            if (counter.getCount() != loggedCount)
                throw new AssertionError("Replay differs: segment=" + id + " t=" + t + " event=" + f[0] + " replay=" + counter.getCount() + " logged=" + loggedCount);
        }
        if (active) throw new IllegalArgumentException("Trace is unfinished; missing segment end");
        String predicted = extract(metadata, "predicted");
        if (predicted != null && counter.getCount() != Integer.parseInt(predicted))
            throw new AssertionError("Final replay total differs from exported total");
        System.out.println("file=" + path.getFileName() + "; schema=2; segments=" + segment + "; samples=" + rows);
        System.out.println("replayed_v3=" + counter.getCount() + "; logged_total=" + predicted + "; manual_total=" + extract(metadata, "actual"));
        System.out.println("invalid_body=" + invalidBody + "; body_valid_feet_uncertain=" + uncertainFeet + "; all_logged_counts_match=true");
        if (!intervals.isEmpty()) {
            Collections.sort(intervals);
            long median = intervals.get(intervals.size() / 2);
            System.out.printf(Locale.ROOT, "median_sample_interval_ms=%d; approx_results_per_second=%.2f%n", median, 1000.0 / median);
        }
        System.out.println("Replayed the compiled Android counter and pause boundaries. No video or pose-model rerun.");
    }
    private static String extract(String text, String name) {
        var match = Pattern.compile("(?:^|[;#\\s])" + name + "=([^;\\r\\n]+)", Pattern.MULTILINE).matcher(text);
        return match.find() ? match.group(1).strip() : null;
    }
}
