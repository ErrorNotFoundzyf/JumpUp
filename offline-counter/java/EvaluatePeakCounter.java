import cn.family.jumpcounter.JumpCounter;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Evaluate fixed candidates on the exact same cached baseline observations. */
public final class EvaluatePeakCounter {
    public static void main(String[] args) throws Exception {
        if(args.length!=3) throw new IllegalArgumentException("input.csv output.csv fixed|adaptive");
        var config=args[2].equals("fixed") ? AdaptivePeakCounter.Config.localFixed() : AdaptivePeakCounter.Config.localAdaptive();
        var candidate=new AdaptivePeakCounter(config);
        var baseline=new JumpCounter(.028);
        var target=Path.of(args[1]); Files.createDirectories(target.toAbsolutePath().getParent());
        try(var out=Files.newBufferedWriter(target,StandardCharsets.UTF_8)) {
            out.write("t_ms,baseline_count,candidate_count,event,peak_time_ms,filtered,valley,peak,threshold,reason,reliable\n");
            for(String raw:Files.readAllLines(Path.of(args[0]),StandardCharsets.UTF_8)) {
                String line=raw.strip().replace("\uFEFF","");
                if(line.isEmpty()||line.startsWith("#")||line.startsWith("elapsed_in_segment_ms,")) continue;
                var p=line.split(",");long t=Long.parseLong(p[0]);double y=Double.parseDouble(p[1]),s=Double.parseDouble(p[2]);boolean valid=Boolean.parseBoolean(p[3]);
                baseline.update(t,y,s,valid);boolean counted=candidate.update(t,y,s,valid);
                out.write(String.format(Locale.ROOT,"%d,%d,%d,%s,%d,%.9f,%.9f,%.9f,%.9f,%s,%s%n",t,baseline.getCount(),candidate.getCount(),counted,
                    candidate.getLastPeakTime(),candidate.getFiltered(),candidate.getValley(),candidate.getPeak(),candidate.getThreshold(),candidate.getReason(),valid));
            }
        }
        System.out.println("baseline="+baseline.getCount()+" candidate="+candidate.getCount());
        System.out.println(config);
    }
}
