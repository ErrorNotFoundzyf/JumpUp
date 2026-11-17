import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Diagnostic only: the same frozen local-extrema detector on separate foot signals. */
public final class InspectGaitSignals {
    public static void main(String[] args)throws Exception{
        String[] names={"left","right","lower","mean","weak_body"};
        var counters=new AdaptivePeakCounter[5];
        for(int i=0;i<4;i++)counters[i]=new AdaptivePeakCounter(new AdaptivePeakCounter.Config(false,.012,.012,.012,.25,170,1100,20));
        counters[4]=new AdaptivePeakCounter(new AdaptivePeakCounter.Config(false,.012,.012,.012,.25,170,1100,30));
        var out=new StringBuilder("channel,t_ms,peak_ms,count,filtered\n");
        for(String line:Files.readAllLines(Path.of(args[0]),StandardCharsets.UTF_8)){
            if(line.startsWith("t_ms,"))continue;var p=line.split(",");
            long t=Long.parseLong(p[0]);double scale=Double.parseDouble(p[2]);boolean reliable=Boolean.parseBoolean(p[3]);
            double l=Double.parseDouble(p[6]),r=Double.parseDouble(p[7]);double[] ys={l,r,Math.max(l,r),(l+r)/2,Double.parseDouble(p[1])};
            for(int i=0;i<5;i++)if(counters[i].update(t,ys[i],scale,reliable))out.append(String.format(Locale.ROOT,"%s,%d,%d,%d,%.12f%n",names[i],t,counters[i].getLastPeakTime(),counters[i].getCount(),counters[i].getFiltered()));
        }
        Files.writeString(Path.of(args[1]),out.toString(),StandardCharsets.UTF_8);
        for(int i=0;i<5;i++)System.out.print(names[i]+"="+counters[i].getCount()+" ");
        System.out.println();
    }
}
