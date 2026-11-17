public final class CheckAlternatingCounter{
    static int checks;
    static void eq(int a,int b,String name){if(a!=b)throw new AssertionError(name+" "+a+" != "+b);checks++;}
    static AlternatingJumpCounter simulation(int fps,double hz,boolean alternating,boolean weakBody){
        var c=new AlternatingJumpCounter();
        for(int i=0;i<=Math.round(18/hz*fps);i++){
            long t=Math.round(i*1000./fps);double s=t/1000.,hop=Math.cos(2*Math.PI*hz*s),leg=Math.cos(Math.PI*hz*s);
            double body=.45+(weakBody?.0025:.008)*hop;
            double l=.8+.012*hop+(alternating?.035*leg:0),r=.8+.012*hop-(alternating?.035*leg:0);
            c.update(new AlternatingJumpCounter.Frame(t,body,.2,true,body,body,l,r));
        }
        c.flush();return c;
    }
    public static void main(String[] args){
        for(int fps:new int[]{30,20,15})for(double hz:new double[]{2,3,4})for(boolean alt:new boolean[]{false,true}){
            eq(simulation(fps,hz,alt,false).getCount(),18,"strong modes "+fps+" "+hz+" "+alt);
            eq(simulation(fps,hz,alt,true).getCount(),18,"weak modes "+fps+" "+hz+" "+alt);
        }
        for(int fps:new int[]{30,20,15,10}){
            var idle=new AlternatingJumpCounter(true);
            for(int i=0;i<=fps*5;i++){
                long t=Math.round(i*1000./fps);double s=t/1000.,v=Math.sin(Math.PI*3*s),b=.45+.008*Math.cos(2*Math.PI*3*s);
                idle.update(new AlternatingJumpCounter.Frame(t,b,.2,true,b,b,.8-.05*Math.max(0,v),.8-.05*Math.max(0,-v)));
            }
            idle.flush();eq(idle.getCount(),0,"in-place stepping grounded "+fps);
        }
        var full=new AlternatingJumpCounter();var prefix=new AlternatingJumpCounter();
        for(int i=0;i<=240;i++){
            long t=Math.round(i*1000./30);double s=t/1000.,w=Math.cos(2*Math.PI*3*s),leg=Math.cos(Math.PI*3*s);
            boolean alt=t>=3500;double b=.45+.003*w;
            var f=new AlternatingJumpCounter.Frame(t,b,.2,true,b,b,.8+.012*w+(alt?.035*leg:0),.8+.012*w-(alt?.035*leg:0));
            full.update(f);if(t<=4000)prefix.update(f);
        }
        if(!prefix.getResolutions().equals(full.getResolutions().stream().filter(e->e.at()<=4000).toList()))throw new AssertionError("Future input changed prefix");checks++;
        int before=prefix.getCount();prefix.update(new AlternatingJumpCounter.Frame(4000,.3,.2,true,.45,.45,.7,.7));eq(prefix.getCount(),before,"duplicate timestamp");
        var missing=new AlternatingJumpCounter();
        for(int i=0;i<200;i++)missing.update(new AlternatingJumpCounter.Frame(i*33,.45,.2,false,.45,.45,.8,.8));
        missing.flush();eq(missing.getCount(),0,"missing observations");
        System.out.println("PASS "+checks+" synthetic scenarios (not real-video accuracy)");
    }
}
