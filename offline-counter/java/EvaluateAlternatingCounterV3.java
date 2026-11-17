import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

public final class EvaluateAlternatingCounterV3{
    public static void main(String[] args)throws Exception{
        var c=new AlternatingJumpCounterV3(args.length>2&&args[2].equals("strict"));
        var strictBody=new AdaptivePeakCounter(AdaptivePeakCounter.Config.localFixed());
        var strictReference=new StringBuilder("t_ms,peak_ms\n");
        var states=new StringBuilder("t_ms,count,strong_proposals\n");
        for(var line:Files.readAllLines(Path.of(args[0]),StandardCharsets.UTF_8)){
            if(line.startsWith("t_ms,"))continue;var p=line.split(",");
            var f=new AlternatingJumpCounterV3.Frame(Long.parseLong(p[0]),Double.parseDouble(p[1]),Double.parseDouble(p[2]),Boolean.parseBoolean(p[3]),Double.parseDouble(p[4]),Double.parseDouble(p[5]),Double.parseDouble(p[6]),Double.parseDouble(p[7]),p.length>8?Boolean.parseBoolean(p[8]):Boolean.parseBoolean(p[3]));
            if(strictBody.update(f.t(),f.body(),f.scale(),f.reliable()&&f.feetReliable()))strictReference.append(f.t()+","+strictBody.getLastPeakTime()+"\n");
            c.update(f);states.append(f.t()+","+c.getCount()+","+c.getStrongCount()+"\n");
        }
        c.flush();
        Files.writeString(Path.of(args[1]+"-strict-reference.csv"),strictReference,StandardCharsets.UTF_8);
        var proposals=new StringBuilder("channel,t_ms,peak_ms\n");
        for(var p:c.getProposals())proposals.append(p.channel()+","+p.at()+","+p.peak()+"\n");
        var events=new StringBuilder("decision_ms,peak_ms,proposed_ms,channels,reason,count,strong_peak_ms,weak_peak_ms,support,frames,window_ms,body_range,left_range,right_range,lower_range,body_lower_corr,left_right_corr,switches,gait,scale_growth,body_trend,lower_trend,lower_efficiency\n");
        for(var r:c.getResolutions()){
            var e=r.evidence();var travel=r.travelEvidence();events.append(String.format(Locale.ROOT,"%d,%d,%d,%s,%s,%d,%d,%d,%s,%d,%d,%.12f,%.12f,%.12f,%.12f,%.12f,%.12f,%d,%s,%.12f,%.12f,%.12f,%.12f%n",r.at(),r.peak(),r.proposedAt(),r.channels(),r.reason(),r.count(),r.strongPeak(),r.weakPeak(),r.support(),e.frames(),e.window(),e.bodyRange(),e.leftRange(),e.rightRange(),e.lowerRange(),e.bodyLowerCorr(),e.leftRightCorr(),e.switches(),r.gait(),travel.scaleGrowth(),travel.bodyTrend(),travel.lowerTrend(),travel.lowerEfficiency()));
        }
        Files.writeString(Path.of(args[1]+"-states.csv"),states,StandardCharsets.UTF_8);Files.writeString(Path.of(args[1]+"-proposals.csv"),proposals,StandardCharsets.UTF_8);Files.writeString(Path.of(args[1]+"-events.csv"),events,StandardCharsets.UTF_8);
        System.out.println("strong="+c.getStrongCount()+" combined="+c.getCount());
    }
}
