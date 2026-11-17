import java.util.List;

public final class CheckFootAssist {
    private static int checks;
    private static FootAssistedCounter make(int fps,double hz,double bodyAmplitude,double footAmplitude,boolean assist,boolean guard){
        var c=new FootAssistedCounter(assist,guard);int cycles=18;
        for(int i=0;i<=Math.round(cycles/hz*fps);i++){
            long t=Math.round(i*1000./fps);double wave=Math.cos(2*Math.PI*hz*t/1000);
            c.update(new FootAssistedCounter.Frame(t,.45+bodyAmplitude*wave,.2,true,.45,.45,.8+footAmplitude*wave,.8+footAmplitude*wave));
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
            eq(make(fps,3,.008,0,true,true).getCount(),0,"body moves feet planted "+fps);
            eq(make(fps,3,0,.012,true,true).getCount(),0,"feet move body fixed "+fps);
            eq(make(fps,3,.0001,.0001,true,true).getCount(),0,"small static noise "+fps);
        }
        var full=new FootAssistedCounter(true,true);var prefix=new FootAssistedCounter(true,true);
        for(int i=0;i<=240;i++){
            long t=Math.round(i*1000./30);double wave=Math.cos(2*Math.PI*3*t/1000);
            var f=new FootAssistedCounter.Frame(t,.45+.003*wave,.2,true,.45,.45,.8+.012*wave,.8+.012*wave);
            full.update(f);if(t<=4000)prefix.update(f);
        }
        var expected=full.getResolutions().stream().filter(e->e.at()<=4000).toList();
        if(!expected.equals(prefix.getResolutions()))throw new AssertionError("Future input changed emitted prefix");checks++;
        int count=prefix.getCount();prefix.update(new FootAssistedCounter.Frame(4000,.1,.2,true,.45,.45,.2,.2));
        eq(prefix.getCount(),count,"duplicate timestamp ignored");
        var missing=new FootAssistedCounter(true,true);
        for(int i=0;i<100;i++)missing.update(new FootAssistedCounter.Frame(i*33,.45,.2,false,.45,.45,.8,.8));
        missing.flush();eq(missing.getCount(),0,"unreliable input no inferred counts");
        System.out.println("PASS "+checks+" synthetic scenarios; not real-video accuracy");
    }
}
