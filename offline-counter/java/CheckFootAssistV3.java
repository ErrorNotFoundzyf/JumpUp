import java.util.List;

public final class CheckFootAssistV3 {
    private static int checks;
    private static FootAssistedCounterV3 make(int fps,double hz,double bodyAmplitude,double footAmplitude,boolean assist,boolean guard){
        var c=new FootAssistedCounterV3(assist,guard);int cycles=18;
        for(int i=0;i<=Math.round(cycles/hz*fps);i++){
            long t=Math.round(i*1000./fps);double wave=Math.cos(2*Math.PI*hz*t/1000);
            c.update(new FootAssistedCounterV3.Frame(t,.45+bodyAmplitude*wave,.2,true,.45,.45,.8+footAmplitude*wave,.8+footAmplitude*wave));
        }
        c.flush();return c;
    }
    private static void eq(int actual,int expected,String label){
        if(actual!=expected)throw new AssertionError(label+": "+actual+" != "+expected);checks++;
    }
    public static void main(String[] args){
        for(int fps:new int[]{30,20,15}){
            eq(make(fps,3,.008,.012,true,true).getCount(),18,"strong paired no double "+fps);
            eq(make(fps,3,.0025,.012,true,true).getCount(),18,"weak body foot assist "+fps);
            eq(make(fps,4,.0025,.012,true,true).getCount(),18,"fast weak body "+fps);
            // Once inactivity is established, body-only preparation must not arm.
            var idle=new FootAssistedCounterV3(true,true);
            for(int i=0;i<=fps*5;i++){
                long t=Math.round(i*1000./fps);double wave=t<2000?0:Math.cos(2*Math.PI*3*t/1000);
                idle.update(new FootAssistedCounterV3.Frame(t,.45+.008*wave,.2,true,.45,.45,.8,.8));
            }
            idle.flush();eq(idle.getCount(),0,"idle body motion without foot cycles "+fps);
            eq(make(fps,3,0,.012,true,true).getCount(),0,"feet move body fixed "+fps);
            eq(make(fps,3,.0001,.0001,true,true).getCount(),0,"small static noise "+fps);
        }
        var full=new FootAssistedCounterV3(true,true);var prefix=new FootAssistedCounterV3(true,true);
        for(int i=0;i<=240;i++){
            long t=Math.round(i*1000./30);double wave=Math.cos(2*Math.PI*3*t/1000);
            var f=new FootAssistedCounterV3.Frame(t,.45+.003*wave,.2,true,.45,.45,.8+.012*wave,.8+.012*wave);
            full.update(f);if(t<=4000)prefix.update(f);
        }
        var expected=full.getResolutions().stream().filter(e->e.at()<=4000).toList();
        if(!expected.equals(prefix.getResolutions()))throw new AssertionError("Future input changed emitted prefix");checks++;
        int count=prefix.getCount();prefix.update(new FootAssistedCounterV3.Frame(4000,.1,.2,true,.45,.45,.2,.2));
        eq(prefix.getCount(),count,"duplicate timestamp ignored");
        var missing=new FootAssistedCounterV3(true,true);
        for(int i=0;i<100;i++)missing.update(new FootAssistedCounterV3.Frame(i*33,.45,.2,false,.45,.45,.8,.8));
        missing.flush();eq(missing.getCount(),0,"unreliable input no inferred counts");
        for(int fps:new int[]{30,20,15})for(double phase:new double[]{-.067,.04,.067}){
            var control=new FootAssistedCounterV3(false,false);var combined=new FootAssistedCounterV3(true,true);
            for(int i=0;i<=fps*8;i++){
                long t=Math.round(i*1000./fps);double seconds=t/1000.;
                double amp=((int)(seconds*4)/4)%2==0?.008:.0025;
                double by=.45+amp*Math.cos(2*Math.PI*4*seconds);
                double fy=.8+.012*Math.cos(2*Math.PI*4*(seconds-phase));
                var f=new FootAssistedCounterV3.Frame(t,by,.2,true,.45,.45,fy,fy);
                control.update(f);combined.update(f);
            }
            control.flush();combined.flush();
            if(combined.getCount()<control.getCount())throw new AssertionError("Fusion erased strong body cycles");checks++;
            if(combined.getResolutions().stream().anyMatch(e->e.bodyPeak()>=0&&e.reason().equals("reject_duplicate_or_short_interval")))
                throw new AssertionError("Fusion rejected an original body cycle");checks++;
        }
        System.out.println("PASS "+checks+" synthetic scenarios; not real-video accuracy");
    }
}
