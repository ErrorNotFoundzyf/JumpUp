import cn.family.jumpcounter.LiveJumpCounter;
import cn.family.jumpcounter.CounterTrace;
import cn.family.jumpcounter.counter.AlternatingJumpCounterV3.Frame;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;

/** End-to-end export/replay using the actual compiled app adapter and serializer. */
public class VerifyLiveReplay {
    public static void main(String[] args) throws Exception {
        var folder = Path.of(args[0]); Files.createDirectories(folder);
        var live = new LiveJumpCounter();
        var trace = new StringBuilder(CounterTrace.HEADER);
        for (int id = 1; id <= 4; id++) {
            long start = id * 100_000L;
            long duration = id == 2 ? 1 : id == 4 ? 201 : 6001;
            live.beginSegment(start, start + duration);
            trace.append(CounterTrace.INSTANCE.marker("begin", id, 0, live.getCount()));
            for (int i = 0; i <= 180 && id != 2; i++) {
                long t = Math.round(i * 1000.0 / 30);
                if (t >= duration) break;
                double w = Math.cos(2 * Math.PI * 3 * t / 1000), leg = Math.cos(Math.PI * 3 * t / 1000);
                double b = .45 + .008 * w;
                var frame = new Frame(start + t, b, .2, true, b, b,
                    .8 + .012 * w + .035 * leg, .8 + .012 * w - .035 * leg, !(t >= 2200 && t < 2800));
                live.update(frame);
                trace.append(CounterTrace.INSTANCE.sample(id, start, frame, 12, live.getCount(), 30, live.getPhase()));
            }
            live.closeWindow(start + duration); live.finishSegment();
            trace.append(CounterTrace.INSTANCE.marker("end", id, duration, live.getCount()));
        }
        if (live.getCount() != 36) throw new AssertionError("Expected two completed 18-hop segments; got " + live.getCount());
        var csv = folder.resolve("export-pause-resume-fixture.csv");
        Files.writeString(csv, "\uFEFF# algorithm=alternating-body-foot-v3; predicted=" + live.getCount() + "; actual=36\n" + trace, StandardCharsets.UTF_8);
        ReplayCsv.main(new String[]{csv.toString()});
        System.out.println("PASS: pause/resume, empty segment, partial cycle, ankle confidence loss, full precision export replay");
        if (args.length > 1) verifyFrozenMatrix(Path.of(args[1]), folder);
    }

    private static void verifyFrozenMatrix(Path root, Path output) throws Exception {
        int cases = 0;
        try (var files = Files.walk(root, 3)) {
            for (var input : files.filter(p -> p.getFileName().toString().equals("input.csv")).sorted().toList()) {
                var lines = Files.readAllLines(input, StandardCharsets.UTF_8);
                var states = Files.readAllLines(input.resolveSibling("candidate-states.csv"), StandardCharsets.UTF_8);
                var events = Files.readAllLines(input.resolveSibling("candidate-events.csv"), StandardCharsets.UTF_8);
                int expected = Integer.parseInt(events.get(events.size() - 1).split(",")[5]);
                var c = new LiveJumpCounter();
                long start = 100_000;
                long end = Long.parseLong(lines.get(lines.size() - 1).split(",")[0]) + 1;
                c.beginSegment(start, start + end);
                var trace = new StringBuilder(CounterTrace.HEADER);
                trace.append(CounterTrace.INSTANCE.marker("begin", 1, 0, 0));
                for (int i = 1; i < lines.size(); i++) {
                    var p = lines.get(i).split(",");
                    var f = new Frame(start + Long.parseLong(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2]),
                        Boolean.parseBoolean(p[3]), Double.parseDouble(p[4]), Double.parseDouble(p[5]), Double.parseDouble(p[6]),
                        Double.parseDouble(p[7]), Boolean.parseBoolean(p[8]));
                    c.update(f);
                    int stateCount = Integer.parseInt(states.get(i).split(",")[1]);
                    if (c.getCount() != stateCount) throw new AssertionError("Adapter differs from frozen state: " + input + " frame=" + i);
                    trace.append(CounterTrace.INSTANCE.sample(1, start, f, 0, c.getCount(), 0, c.getPhase()));
                }
                c.closeWindow(start + end); c.finishSegment();
                if (c.getCount() != expected) throw new AssertionError("Adapter final count differs: " + input);
                trace.append(CounterTrace.INSTANCE.marker("end", 1, end, c.getCount()));
                String name = root.relativize(input.getParent()).toString().replace('\\', '-').replace('/', '-');
                var csv = output.resolve(name + "-export.csv");
                Files.writeString(csv, "# algorithm=alternating-body-foot-v3; predicted=" + c.getCount() + "; actual=unknown\n" + trace, StandardCharsets.UTF_8);
                ReplayCsv.main(new String[]{csv.toString()});
                cases++;
            }
        }
        if (cases != 35) throw new AssertionError("Expected 35 cases, got " + cases);
        System.out.println("PASS: 35/35 compiled live-adapter frame counts and settled totals match frozen results; all serialized exports replay exactly");
    }
}
