import java.util.List;

/** Explicit synthetic checks, not evidence of real-video accuracy. */
public final class CheckPeakCounter {
    private static void require(boolean condition,String message) {
        if (!condition) throw new AssertionError(message);
    }
    private static void wave(AdaptivePeakCounter c,int fps,double hz,int jumps,double drift,double start) {
        double duration=jumps*1000.0/hz;
        for(int i=0;i<=duration*fps/1000;i++) {
            long t=(long)(i*1000.0/fps);
            double y=.6+drift*t/1000-.025*(1-Math.cos(2*Math.PI*hz*t/1000));
            c.update((long)start+t,y,.22,true);
        }
    }
    public static void main(String[] args) {
        int cases=0;
        for(var config:List.of(AdaptivePeakCounter.Config.localFixed(),AdaptivePeakCounter.Config.localAdaptive())) {
            for(int fps:List.of(15,20,30)) for(double hz:List.of(1.5,2.,3.,4.)) for(double drift:List.of(-.015,0.,.015)) {
                var c=new AdaptivePeakCounter(config); wave(c,fps,hz,20,drift,0);
                require(c.getCount()>=19 && c.getCount()<=20,"cadence/scale/drift: "+fps+"/"+hz+"/"+drift+" => "+c.getCount()); cases++;
            }
            var noise=new AdaptivePeakCounter(config);
            for(long t=0;t<10000;t+=33) noise.update(t,.6+.001*Math.sin(t),.22,true);
            require(noise.getCount()==0,"stationary noise counted"); cases++;
            var ramp=new AdaptivePeakCounter(config);
            for(long t=0;t<10000;t+=33) ramp.update(t,.6-.00001*t,.22,true);
            require(ramp.getCount()==0,"monotonic drift counted"); cases++;
            var gap=new AdaptivePeakCounter(config);
            gap.update(0,.6,.22,true);gap.update(50,.56,.22,true);gap.update(100,.55,.22,false);gap.update(150,.6,.22,true);
            require(gap.getCount()==0,"missing pose completed cycle"); cases++;
            var pause=new AdaptivePeakCounter(config);wave(pause,30,3,10,0,0);
            int before=pause.getCount();pause.breakCycle();wave(pause,30,3,10,0,10000);
            require(pause.getCount()>=before+9 && pause.getCount()<=before+10,"pause did not retain count"); cases++;
        }
        System.out.println("PASS "+cases+" synthetic scenario checks; not real-video validation");
    }
}
