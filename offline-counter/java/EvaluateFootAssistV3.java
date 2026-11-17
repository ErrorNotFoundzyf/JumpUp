import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

public final class EvaluateFootAssistV3 {
    public static void main(String[] args)throws Exception{
        if(args.length!=3)throw new IllegalArgumentException("frames.csv out-prefix control|assist|guarded");
        var counter=new FootAssistedCounterV3(!args[2].equals("control"),args[2].equals("guarded"));
        var states=new StringBuilder("t_ms,count,body_proposals\n");
        for(var line:Files.readAllLines(Path.of(args[0]),StandardCharsets.UTF_8)){
            if(line.startsWith("t_ms,"))continue;var p=line.split(",");
            var f=new FootAssistedCounterV3.Frame(Long.parseLong(p[0]),Double.parseDouble(p[1]),Double.parseDouble(p[2]),Boolean.parseBoolean(p[3]),
                Double.parseDouble(p[4]),Double.parseDouble(p[5]),Double.parseDouble(p[6]),Double.parseDouble(p[7]));
            counter.update(f);states.append(f.t()+","+counter.getCount()+","+counter.getBodyCount()+"\n");
        }
        counter.flush();
        var proposals=new StringBuilder("channel,t_ms,peak_ms,old_gate,frames,window_ms,asym_median,asym_high_ms,foot_corr,dominance,foot_body_range,body_range_ratio,body_foot_corr,preparation_foot_body_range,requires_foot\n");
        for(var p:counter.getProposals()){
            var s=p.stats();proposals.append(String.format(Locale.ROOT,"%s,%d,%d,%s,%d,%d,%.12f,%d,%.12f,%.12f,%.12f,%.12f,%.12f,%.12f,%s%n",
                p.channel(),p.at(),p.peak(),p.oldGate(),s.frames(),s.window(),s.asymMedian(),s.asymHigh(),s.footCorr(),s.dominance(),s.footBodyRange(),s.bodyRangeRatio(),s.bodyFootCorr(),p.preparationFootBodyRange(),p.requiresFoot()));
        }
        var events=new StringBuilder("decision_ms,peak_ms,proposed_ms,channels,reason,count,body_peak_ms,foot_peak_ms\n");
        for(var e:counter.getResolutions())events.append(String.format(Locale.ROOT,"%d,%d,%d,%s,%s,%d,%d,%d%n",e.at(),e.peak(),e.proposedAt(),e.channels(),e.reason(),e.count(),e.bodyPeak(),e.footPeak()));
        Files.writeString(Path.of(args[1]+"-states.csv"),states,StandardCharsets.UTF_8);
        Files.writeString(Path.of(args[1]+"-proposals.csv"),proposals,StandardCharsets.UTF_8);
        Files.writeString(Path.of(args[1]+"-events.csv"),events,StandardCharsets.UTF_8);
        System.out.printf(Locale.ROOT,"%s body=%d combined=%d%n",args[2],counter.getBodyCount(),counter.getCount());
    }
}
