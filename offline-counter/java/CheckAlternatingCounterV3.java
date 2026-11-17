public final class CheckAlternatingCounterV3{
    static int checks;
    static void eq(int a,int b,String name){if(a!=b)throw new AssertionError(name+" "+a+" != "+b);checks++;}
    static AlternatingJumpCounterV3 simulation(int fps,double hz,boolean alternating,boolean weakBody){
        var c=new AlternatingJumpCounterV3();
        for(int i=0;i<=Math.round(18/hz*fps);i++){
            long t=Math.round(i*1000./fps);double s=t/1000.,hop=Math.cos(2*Math.PI*hz*s),leg=Math.cos(Math.PI*hz*s);
            double body=.45+(weakBody?.0025:.008)*hop;
            double l=.8+.012*hop+(alternating?.035*leg:0),r=.8+.012*hop-(alternating?.035*leg:0);
            c.update(new AlternatingJumpCounterV3.Frame(t,body,.2,true,body,body,l,r));
        }
        c.flush();return c;
    }
    public static void main(String[] args){
        for(int fps:new int[]{30,20,15})for(double hz:new double[]{2,3,4})for(boolean alt:new boolean[]{false,true}){
            eq(simulation(fps,hz,alt,false).getCount(),18,"strong modes "+fps+" "+hz+" "+alt);
            eq(simulation(fps,hz,alt,true).getCount(),18,"weak modes "+fps+" "+hz+" "+alt);
        }
        for(int fps:new int[]{30,20,15,10}){
            var idle=new AlternatingJumpCounterV3(true);
            for(int i=0;i<=fps*5;i++){
                long t=Math.round(i*1000./fps);double s=t/1000.,v=Math.sin(Math.PI*3*s),b=.45+.008*Math.cos(2*Math.PI*3*s);
                idle.update(new AlternatingJumpCounterV3.Frame(t,b,.2,true,b,b,.8-.05*Math.max(0,v),.8-.05*Math.max(0,-v)));
            }
            idle.flush();eq(idle.getCount(),0,"in-place stepping grounded "+fps);
        }
        var full=new AlternatingJumpCounterV3();var prefix=new AlternatingJumpCounterV3();
        for(int i=0;i<=240;i++){
            long t=Math.round(i*1000./30);double s=t/1000.,w=Math.cos(2*Math.PI*3*s),leg=Math.cos(Math.PI*3*s);
            boolean alt=t>=3500;double b=.45+.003*w;
            var f=new AlternatingJumpCounterV3.Frame(t,b,.2,true,b,b,.8+.012*w+(alt?.035*leg:0),.8+.012*w-(alt?.035*leg:0));
            full.update(f);if(t<=4000)prefix.update(f);
        }
        if(!prefix.getResolutions().equals(full.getResolutions().stream().filter(e->e.at()<=4000).toList()))throw new AssertionError("Future input changed prefix");checks++;
        int before=prefix.getCount();prefix.update(new AlternatingJumpCounterV3.Frame(4000,.3,.2,true,.45,.45,.7,.7));eq(prefix.getCount(),before,"duplicate timestamp");
        var missing=new AlternatingJumpCounterV3();
        for(int i=0;i<200;i++)missing.update(new AlternatingJumpCounterV3.Frame(i*33,.45,.2,false,.45,.45,.8,.8));
        missing.flush();eq(missing.getCount(),0,"missing observations");
        var approach=new AlternatingJumpCounterV3(true);
        for(int i=0;i<=60;i++){
            long t=Math.round(i*1000./30);double s=t/1000.,b=.45+.008*Math.cos(2*Math.PI*3*s)+.015*s;
            approach.update(new AlternatingJumpCounterV3.Frame(t,b,.2+.12*s,true,b,b,.8+.04*s,.8+.04*s));
        }
        approach.flush();eq(approach.getCount(),0,"approach with grounded feet");
        var occluded=new AlternatingJumpCounterV3();
        for(int i=0;i<=180;i++){
            long t=Math.round(i*1000./30);double s=t/1000.,w=Math.cos(2*Math.PI*3*s),b=.45+.008*w;
            boolean visible=!(t>=2200&&t<2800);
            occluded.update(new AlternatingJumpCounterV3.Frame(t,b,.2,true,b,b,.8+.012*w,.8+.012*w,visible));
        }
        occluded.flush();eq(occluded.getCount(),18,"temporary ankle confidence loss preserves body cycles");
        System.out.println("PASS "+checks+" synthetic scenarios (not real-video accuracy)");
    }
}
