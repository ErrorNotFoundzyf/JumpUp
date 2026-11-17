import cn.family.jumpcounter.LiveJumpCounter;
import cn.family.jumpcounter.CounterTrace;
import cn.family.jumpcounter.counter.AlternatingJumpCounterV3.Frame;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Uses the actual compiled Android adapter/core. Full media timeline, no filename cutoff. */
public final class ReplayCurrentAppVideo {
    public static void main(String[] args) throws Exception {
        var input=Files.readAllLines(Path.of(args[0]),StandardCharsets.UTF_8);
        var frames=new ArrayList<Frame>();
        for (String line:input) {
            if(line.isBlank()||line.startsWith("t_ms,"))continue;
            var p=line.split(",");
            frames.add(new Frame(Long.parseLong(p[0]),Double.parseDouble(p[1]),Double.parseDouble(p[2]),
                Boolean.parseBoolean(p[3]),Double.parseDouble(p[4]),Double.parseDouble(p[5]),
                Double.parseDouble(p[6]),Double.parseDouble(p[7]),Boolean.parseBoolean(p[8])));
        }
        if(frames.isEmpty())throw new IllegalArgumentException("No frames");
        long end=frames.get(frames.size()-1).t()+1;
        var c=new LiveJumpCounter();c.beginSegment(0,end);
        var trace=new StringBuilder("# algorithm=alternating-body-foot-v3; mode=offline_full_file; no_video_in_csv\n");
        trace.append(CounterTrace.HEADER).append(CounterTrace.INSTANCE.marker("begin",1,0,0));
        long previous=-1;
        for(var f:frames) {
            if(!c.update(f))throw new AssertionError("Unexpected frame outside active window");
            double fps=previous>=0&&f.t()>previous?1000.0/(f.t()-previous):0;
            trace.append(CounterTrace.INSTANCE.sample(1,0,f,0,c.getCount(),fps,c.getPhase()));
            previous=f.t();
        }
        int before=c.getCount();c.closeWindow(end);c.finishSegment();
        trace.append(CounterTrace.INSTANCE.marker("end",1,end,c.getCount()));
        Files.writeString(Path.of(args[1]),"# predicted="+c.getCount()+"; actual=unknown; input_timing=media_pts\n"+trace,StandardCharsets.UTF_8);
        System.out.println("frames="+frames.size()+" before_settlement="+before+" count="+c.getCount()+" end_exclusive_ms="+end);
    }
}
