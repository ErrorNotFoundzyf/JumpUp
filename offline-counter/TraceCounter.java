import cn.family.jumpcounter.JumpCounter;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.lang.reflect.Field;
import java.util.*;

/** Observe the compiled baseline's internal states without editing its implementation. */
public class TraceCounter {
    static Map<String, Field> fields = new HashMap<>();
    static double number(JumpCounter c, String name) throws Exception {
        Field f = fields.get(name);
        if (f == null) {
            f = JumpCounter.class.getDeclaredField(name); f.setAccessible(true); fields.put(name, f);
        }
        return ((Number) f.get(c)).doubleValue();
    }
    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Expected input and output CSV");
        var input = Path.of(args[0]); var output = Path.of(args[1]);
        if (Files.exists(output)) throw new IllegalArgumentException("Do not overwrite diagnostics");
        var lines = Files.readAllLines(input, StandardCharsets.UTF_8);
        String metadata = String.join("\n", lines);
        double sensitivity = metadata.contains("更灵敏") ? .028 : metadata.contains("更保守") ? .07 : .045;
        var counter = new JumpCounter(sensitivity);
        Files.createDirectories(output.toAbsolutePath().getParent());
        try (var out = Files.newBufferedWriter(output, StandardCharsets.UTF_8)) {
            out.write("t_ms,body_y,body_scale,reliable,count,event,phase,stage,filtered,valley,peak,rise_threshold,return_distance,return_required,cycle_age_ms,reason\n");
            long previous = -1;
            for (String raw : lines) {
                String line = raw.strip().replace("\uFEFF", "");
                if (line.isEmpty() || line.startsWith("#") || line.startsWith("elapsed_in_segment_ms,")) continue;
                String[] p = line.split(",", -1);
                long t = Long.parseLong(p[0]);
                if (t <= previous) throw new IllegalArgumentException("This tool expects a whole video with monotonic timestamps");
                previous = t;
                double y = Double.parseDouble(p[1]), scale = Double.parseDouble(p[2]);
                boolean reliable = Boolean.parseBoolean(p[3]);
                int beforeStage = (int) number(counter, "stage");
                long beforeTime = (long) number(counter, "lastTime");
                long beforeStarted = (long) number(counter, "started");
                boolean counted = counter.update(t, y, scale, reliable);
                int stage = (int) number(counter, "stage");
                String reason;
                if (!reliable || !Double.isFinite(y) || !Double.isFinite(scale) || scale < .03) reason = "reset_unreliable";
                else if (beforeTime < 0 || t-beforeTime > 250) reason = "initialize_or_gap";
                else if (counted) reason = "count";
                else if (beforeStage == 0 && stage == 1) reason = "ascent_started";
                else if (beforeStage == 1 && t-beforeStarted > 1100) reason = "cycle_timeout";
                else if (beforeStage == 1 && stage == 0) reason = "cooldown_rejected";
                else if (stage == 1) reason = "return_not_confirmed";
                else reason = "below_ascent_threshold";
                double filtered = number(counter,"filtered"), valley = number(counter,"valley"), peak = number(counter,"peak");
                double threshold = sensitivity * scale;
                double returned = filtered - peak, required = Math.max(threshold * .55, (valley-peak)*.72);
                out.write(String.format(Locale.ROOT,
                    "%d,%.9f,%.9f,%s,%d,%s,%s,%d,%.9f,%.9f,%.9f,%.9f,%.9f,%.9f,%d,%s%n",
                    t,y,scale,reliable,counter.getCount(),counted,counter.getPhase(),stage,filtered,valley,peak,
                    threshold,returned,required,t-(long)number(counter,"started"),reason));
            }
        }
        System.out.println("count="+counter.getCount()+"; output="+output);
    }
}
