import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Isolated streaming experiment. Original counters and walking gate remain unchanged. */
public final class FootAssistedCounterV3 {
    public record Frame(long t,double body,double scale,boolean reliable,double hipL,double hipR,double ankleL,double ankleR) {}
    public record Stats(int frames,long window,double asymMedian,long asymHigh,double footCorr,double dominance,
                        double footBodyRange,double bodyRangeRatio,double bodyFootCorr) {
        JointMotionGate.Features oldFeatures() {
            return new JointMotionGate.Features(frames,window,asymMedian,asymHigh,footCorr,dominance,Double.NaN,Double.NaN,0,Double.NaN);
        }
    }
    public record Proposal(String channel,long at,long peak,Stats stats,String oldGate,double preparationFootBodyRange,boolean requiresFoot) {}
    public record Resolution(long at,long peak,long proposedAt,String channels,String reason,int count,
                             long bodyPeak,long footPeak,Stats bodyStats,Stats footStats) {}
    private record Sample(Frame frame,double bodyFiltered,double footFiltered) {}
    private final boolean assist,guard;
    private final AdaptivePeakCounter body=new AdaptivePeakCounter(AdaptivePeakCounter.Config.localFixed());
    private final AdaptivePeakCounter feet=new AdaptivePeakCounter(new AdaptivePeakCounter.Config(false,.012,.012,.012,.25,170,1100,20));
    private final List<Sample> history=new ArrayList<>();
    private final List<Proposal> pending=new ArrayList<>();
    private final List<Proposal> proposals=new ArrayList<>();
    private final List<Resolution> resolutions=new ArrayList<>();
    private long lastT=-1,lastAccepted=-10000;
    private int count;
    private boolean lastAcceptedFootOnly;
    private boolean waitingForFoot;
    private long firstT=-1,lastActivity=-1;

    public FootAssistedCounterV3(boolean assist,boolean guard){this.assist=assist;this.guard=guard;}
    public int getCount(){return count;}
    public int getBodyCount(){return body.getCount();}
    public List<Proposal> getProposals(){return List.copyOf(proposals);}
    public List<Resolution> getResolutions(){return List.copyOf(resolutions);}
    private static double median(List<Double> xs){
        if(xs.isEmpty())return Double.NaN;
        var a=new ArrayList<>(xs);a.sort(Double::compare);int n=a.size();
        return n%2==1?a.get(n/2):(a.get(n/2-1)+a.get(n/2))/2;
    }
    private static double range(List<Double> a){
        if(a.isEmpty())return 0;
        return a.stream().mapToDouble(x->x).max().orElse(0)-a.stream().mapToDouble(x->x).min().orElse(0);
    }
    private static double corr(List<Double> a,List<Double> b){
        if(a.size()<3)return Double.NaN;
        double ma=a.stream().mapToDouble(x->x).average().orElse(0),mb=b.stream().mapToDouble(x->x).average().orElse(0);
        double va=0,vb=0,c=0;
        for(int i=0;i<a.size();i++){double x=a.get(i)-ma,y=b.get(i)-mb;va+=x*x;vb+=y*y;c+=x*y;}
        return va<1e-12||vb<1e-12?Double.NaN:c/Math.sqrt(va*vb);
    }
    private Stats evidence(long peak,long at){ return evidence(peak,at,200); }
    private Stats evidence(long peak,long at,long lookback){
        var xs=history.stream().filter(s->s.frame().t()>=peak-lookback&&s.frame().t()<=at).toList();
        var left=new ArrayList<Double>();var right=new ArrayList<Double>();var scales=new ArrayList<Double>();
        var asym=new ArrayList<Double>();var bodies=new ArrayList<Double>();
        var lv=new ArrayList<Double>();var rv=new ArrayList<Double>();var bv=new ArrayList<Double>();var fv=new ArrayList<Double>();
        long start=-1,last=-1,longest=0;
        for(var s:xs){
            var f=s.frame();left.add(f.ankleL());right.add(f.ankleR());scales.add(f.scale());bodies.add(s.bodyFiltered());
            double a=Math.abs((f.ankleL()-f.hipL())-(f.ankleR()-f.hipR()))/f.scale();asym.add(a);
            if(a>=.18){if(start<0||f.t()-last>100)start=f.t();last=f.t();longest=Math.max(longest,f.t()-start);}
            else{start=last=-1;}
        }
        for(int i=1;i<xs.size();i++){
            var a=xs.get(i-1);var b=xs.get(i);double dt=(b.frame().t()-a.frame().t())/1000.;
            if(dt<=0||dt>.1)continue;
            double scale=(a.frame().scale()+b.frame().scale())/2;
            lv.add((b.frame().ankleL()-a.frame().ankleL())/dt/scale);
            rv.add((b.frame().ankleR()-a.frame().ankleR())/dt/scale);
            bv.add((b.bodyFiltered()-a.bodyFiltered())/dt/scale);
            fv.add((b.footFiltered()-a.footFiltered())/dt/scale);
        }
        double la=range(left),ra=range(right),ba=range(bodies),sc=median(scales);
        return new Stats(xs.size(),xs.isEmpty()?0:xs.get(xs.size()-1).frame().t()-xs.get(0).frame().t(),
            median(asym),longest,corr(lv,rv),la+ra>1e-9?Math.abs(la-ra)/(la+ra):0,
            ba>1e-9?Math.max(la,ra)/ba:Double.NaN,ba/sc,corr(bv,fv));
    }
    private void propose(String channel,long at,long peak){
        var stats=evidence(peak,at);var gate=JointMotionGate.evaluate(stats.oldFeatures(),true).decision().name();
        var p=new Proposal(channel,at,peak,stats,gate,evidence(peak,at,400).footBodyRange(),waitingForFoot);proposals.add(p);
        if(channel.equals("feet")&&footMotion(p)){waitingForFoot=false;lastActivity=at;}
        if(channel.equals("body")||assist)pending.add(p);
    }
    public void update(Frame f){
        if(f.t()<=lastT)return;lastT=f.t();
        if(firstT<0){firstT=f.t();lastActivity=f.t();}
        if(f.t()-lastActivity>=1000)waitingForFoot=true;
        boolean b=body.update(f.t(),f.body(),f.scale(),f.reliable());
        boolean p=feet.update(f.t(),(f.ankleL()+f.ankleR())/2,f.scale(),f.reliable());
        if(f.reliable()&&f.scale()>=.03&&Double.isFinite(f.body())&&Double.isFinite(f.ankleL())&&Double.isFinite(f.ankleR()))
            history.add(new Sample(f,body.getFiltered(),feet.getFiltered()));
        history.removeIf(s->s.frame().t()<f.t()-2000);
        if(b)propose("body",f.t(),body.getLastPeakTime());
        if(p)propose("feet",f.t(),feet.getLastPeakTime());
        resolve(f.t(),false);
    }
    private static boolean footMotion(Proposal p){
        if(p==null)return false;var s=p.stats();
        return !p.oldGate().equals("REJECT_WALKING")&&s.frames()>=4&&s.window()>=120&&
            s.footCorr()>=.4&&s.dominance()<=.6&&s.asymMedian()<.12;
    }
    private static boolean footSupported(Proposal p){
        return footMotion(p)&&p.stats().bodyRangeRatio()>=.008&&p.stats().bodyFootCorr()>=.25;
    }
    private void resolve(long now,boolean flush){
        pending.sort(Comparator.comparingLong(Proposal::peak));
        while(!pending.isEmpty()){
            var first=pending.get(0);
            if(!flush&&now-first.at()<180)break;
            Proposal other=null;
            if(assist)for(var p:pending){
                if(p.channel().equals(first.channel())||Math.abs(p.peak()-first.peak())>80)continue;
                if(other==null||Math.abs(p.peak()-first.peak())<Math.abs(other.peak()-first.peak()))other=p;
            }
            pending.remove(first);if(other!=null)pending.remove(other);
            Proposal b=first.channel().equals("body")?first:other;
            Proposal f=first.channel().equals("feet")?first:other;
            boolean goodFoot=footSupported(f);String reason;
            long peak=b!=null?b.peak():f.peak();
            if(b!=null&&b.oldGate().equals("REJECT_WALKING"))reason="reject_walking";
            else if(b!=null&&guard&&b.requiresFoot()&&!footMotion(f))
                reason="reject_inactive_body_without_foot_cycle";
            else if(b==null&&proposals.stream().anyMatch(p->p.channel().equals("body")&&p.oldGate().equals("REJECT_WALKING")&&Math.abs(p.peak()-f.peak())<170))reason="reject_foot_near_walking_body";
            else if(b==null&&!goodFoot)reason="reject_unsupported_foot_event";
            else{
                if(b==null)peak=f.peak();
                if(peak-lastAccepted<170 && b!=null && lastAcceptedFootOnly){
                    reason="replace_recent_foot_with_body";lastAccepted=peak;lastAcceptedFootOnly=false;lastActivity=now;
                }
                else if(peak-lastAccepted<170)reason="reject_duplicate_or_short_interval";
                else{count++;lastAccepted=peak;lastAcceptedFootOnly=b==null;lastActivity=now;reason=b!=null?(goodFoot?"count_body_and_feet":"count_body"):"count_foot_assist";}
            }
            resolutions.add(new Resolution(now,peak,Math.min(first.at(),other==null?first.at():other.at()),
                b!=null?(f!=null?"body+feet":"body"):"feet",reason,count,b==null?-1:b.peak(),f==null?-1:f.peak(),
                b==null?null:b.stats(),f==null?null:f.stats()));
        }
    }
    public void flush(){if(lastT>=0)resolve(lastT,true);}
}
