import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Causal body-cycle proposals with independent feet and support-foot evidence.
 * Walking is NOT inferred from alternating feet. Experimental, not wired to Android.
 */
public final class AlternatingJumpCounterV3 {
    public record Frame(long t,double body,double scale,boolean reliable,double hipL,double hipR,double ankleL,double ankleR,boolean feetReliable){
        public Frame(long t,double body,double scale,boolean reliable,double hipL,double hipR,double ankleL,double ankleR){this(t,body,scale,reliable,hipL,hipR,ankleL,ankleR,reliable);}
    }
    public record Evidence(int frames,long window,double bodyRange,double leftRange,double rightRange,double lowerRange,
                           double bodyLowerCorr,double leftRightCorr,int switches,double scaleGrowth,double bodyTrend,double lowerTrend,double lowerEfficiency,String gait){}
    public record Proposal(String channel,long at,long peak){}
    public record Resolution(long at,long peak,long proposedAt,String channels,String reason,int count,
                             long strongPeak,long weakPeak,Evidence evidence,Evidence travelEvidence,String gait,boolean support){}
    private record Sample(Frame f,double filteredBody,double filteredLower){}
    private final AdaptivePeakCounter strong=new AdaptivePeakCounter(AdaptivePeakCounter.Config.localFixed());
    private final AdaptivePeakCounter weak=new AdaptivePeakCounter(new AdaptivePeakCounter.Config(false,.012,.012,.012,.25,170,1100,30));
    private final AdaptivePeakCounter left=footCounter(),right=footCounter(),lower=footCounter();
    private static AdaptivePeakCounter footCounter(){return new AdaptivePeakCounter(new AdaptivePeakCounter.Config(false,.012,.012,.012,.25,170,1100,20));}
    private final List<Sample> history=new ArrayList<>();
    private final List<Proposal> pending=new ArrayList<>(),proposals=new ArrayList<>(),footEvents=new ArrayList<>();
    private final List<Resolution> resolutions=new ArrayList<>();
    private long lastT=-1,lastFlight=-1,lastAccepted=-10000,lastFootSample=-1;
    private boolean lastAcceptedWeak;
    private int count;
    private final boolean strictStart;
    public AlternatingJumpCounterV3(){this(false);}
    public AlternatingJumpCounterV3(boolean strictStart){this.strictStart=strictStart;}
    public int getCount(){return count;}
    public int getStrongCount(){return strong.getCount();}
    public List<Proposal> getProposals(){return List.copyOf(proposals);}
    public List<Resolution> getResolutions(){return List.copyOf(resolutions);}
    private static double median(List<Double> xs){
        if(xs.isEmpty())return Double.NaN;var s=new ArrayList<>(xs);s.sort(Double::compare);int n=s.size();
        return n%2>0?s.get(n/2):(s.get(n/2-1)+s.get(n/2))/2;
    }
    private static double range(List<Double> a){return a.isEmpty()?0:a.stream().mapToDouble(x->x).max().orElse(0)-a.stream().mapToDouble(x->x).min().orElse(0);}
    private static double corr(List<Double> a,List<Double> b){
        if(a.size()<3)return Double.NaN;
        double ma=a.stream().mapToDouble(x->x).average().orElse(0),mb=b.stream().mapToDouble(x->x).average().orElse(0),va=0,vb=0,c=0;
        for(int i=0;i<a.size();i++){double x=a.get(i)-ma,y=b.get(i)-mb;va+=x*x;vb+=y*y;c+=x*y;}
        return va<1e-12||vb<1e-12?Double.NaN:c/Math.sqrt(va*vb);
    }
    private Evidence evidence(long peak,long end,long lookback){
        var xs=history.stream().filter(s->s.f().t()>=peak-lookback&&s.f().t()<=end).toList();
        var bs=new ArrayList<Double>();var ls=new ArrayList<Double>();var rs=new ArrayList<Double>();var lows=new ArrayList<Double>();var scales=new ArrayList<Double>();
        var bv=new ArrayList<Double>();var lv=new ArrayList<Double>();var rv=new ArrayList<Double>();var lowv=new ArrayList<Double>();
        int previous=0,switches=0;
        for(var s:xs){
            var f=s.f();bs.add(s.filteredBody());ls.add(f.ankleL());rs.add(f.ankleR());lows.add(s.filteredLower());scales.add(f.scale());
            double d=((f.ankleL()-f.hipL())-(f.ankleR()-f.hipR()))/f.scale();
            int sign=d>.05?1:d<-.05?-1:0;
            if(sign!=0){if(previous!=0&&previous!=sign)switches++;previous=sign;}
        }
        for(int i=1;i<xs.size();i++){
            var a=xs.get(i-1);var b=xs.get(i);double dt=(b.f().t()-a.f().t())/1000.;
            if(dt<=0||dt>.15)continue;double scale=(a.f().scale()+b.f().scale())/2;
            bv.add((b.filteredBody()-a.filteredBody())/dt/scale);
            lowv.add((b.filteredLower()-a.filteredLower())/dt/scale);
            lv.add((b.f().ankleL()-a.f().ankleL())/dt/scale);rv.add((b.f().ankleR()-a.f().ankleR())/dt/scale);
        }
        double scale=median(scales),lr=corr(lv,rv);int n=xs.size();
        String gait=lr>=.4?"synchronous":lr<.25&&switches>0?"alternating":"mixed_or_uncertain";
        double growth=Double.NaN,bodyTrend=Double.NaN,lowerTrend=Double.NaN,lowerEfficiency=Double.NaN;
        if(n>=4){
            growth=median(scales.subList(n-2,n))/median(scales.subList(0,2))-1;
            bodyTrend=(median(bs.subList(n-2,n))-median(bs.subList(0,2)))/scale;
            lowerTrend=(median(lows.subList(n-2,n))-median(lows.subList(0,2)))/scale;
            double variation=0;boolean continuous=true;
            for(int i=1;i<n;i++){variation+=Math.abs(lows.get(i)-lows.get(i-1));if(xs.get(i).f().t()-xs.get(i-1).f().t()>150)continuous=false;}
            if(continuous&&variation>1e-9)lowerEfficiency=(lows.get(n-1)-lows.get(0))/variation;
        }
        return new Evidence(n,n==0?0:xs.get(n-1).f().t()-xs.get(0).f().t(),range(bs)/scale,range(ls)/scale,range(rs)/scale,
            range(lows)/scale,corr(bv,lowv),lr,switches,growth,bodyTrend,lowerTrend,lowerEfficiency,gait);
    }
    private void proposed(String channel,long at,long peak){var p=new Proposal(channel,at,peak);proposals.add(p);if(channel.equals("strong")||channel.equals("weak"))pending.add(p);else footEvents.add(p);}
    public void update(Frame f){
        if(f.t()<=lastT)return;lastT=f.t();if(lastFlight<0&&!strictStart)lastFlight=f.t();
        boolean a=strong.update(f.t(),f.body(),f.scale(),f.reliable()),b=weak.update(f.t(),f.body(),f.scale(),f.reliable());
        boolean l=left.update(f.t(),f.ankleL(),f.scale(),f.reliable()&&f.feetReliable()),r=right.update(f.t(),f.ankleR(),f.scale(),f.reliable()&&f.feetReliable()),lo=lower.update(f.t(),Math.max(f.ankleL(),f.ankleR()),f.scale(),f.reliable()&&f.feetReliable());
        if(f.reliable()&&f.feetReliable()&&f.scale()>=.03){history.add(new Sample(f,strong.getFiltered(),lower.getFiltered()));lastFootSample=f.t();}
        history.removeIf(s->s.f().t()<f.t()-2500);
        if(l)proposed("left",f.t(),left.getLastPeakTime());if(r)proposed("right",f.t(),right.getLastPeakTime());if(lo)proposed("lower",f.t(),lower.getLastPeakTime());
        if(a)proposed("strong",f.t(),strong.getLastPeakTime());if(b)proposed("weak",f.t(),weak.getLastPeakTime());
        resolve(f.t(),false);
    }
    private boolean support(long peak,long now,Evidence e,Evidence gait){
        if(e.frames()<4||e.window()<120||e.bodyRange()<.008)return false;
        boolean nearLower=footEvents.stream().anyMatch(p->p.channel().equals("lower")&&p.at()<=now&&Math.abs(p.peak()-peak)<=120);
        boolean movement=e.lowerRange()>=.008&&e.leftRange()>=.008&&e.rightRange()>=.008&&e.bodyLowerCorr()>=.25;
        return nearLower||(movement&&(gait.gait().equals("synchronous")||gait.gait().equals("alternating")));
    }
    private boolean completeFootCycle(long peak,long now){
        boolean l=false,r=false;
        for(var p:footEvents)if(p.at()<=now&&Math.abs(p.peak()-peak)<=120){
            if(p.channel().equals("lower"))return true;
            if(p.channel().equals("left"))l=true;if(p.channel().equals("right"))r=true;
        }
        return l&&r;
    }
    private void resolve(long now,boolean flush){
        pending.sort(Comparator.comparingLong(Proposal::peak));
        while(!pending.isEmpty()){
            var first=pending.get(0);if(!flush&&now-first.at()<180)break;
            Proposal other=null;
            for(var p:pending)if(!p.channel().equals(first.channel())&&Math.abs(p.peak()-first.peak())<=80)
                if(other==null||Math.abs(p.peak()-first.peak())<Math.abs(other.peak()-first.peak()))other=p;
            pending.remove(first);if(other!=null)pending.remove(other);
            Proposal a=first.channel().equals("strong")?first:other,b=first.channel().equals("weak")?first:other;
            long peak=a!=null?a.peak():b.peak(),at=Math.max(first.at(),other==null?first.at():other.at());
            long end=Math.min(now,Math.max(peak+120,at));
            var e=evidence(peak,end,200);var gait=evidence(peak,end,800);var travel=evidence(peak,end,400);
            boolean supported=support(peak,now,e,gait);
            boolean approaching=travel.frames()>=4&&travel.scaleGrowth()>.06&&travel.lowerTrend()>.04&&travel.lowerEfficiency()>.7&&travel.lowerTrend()>1.5*e.bodyRange();
            boolean needsFoot=lastFlight<0||at-lastFlight>=1000;
            String reason;
            if(approaching)reason="reject_opposed_approach_motion";
            else if(a==null&&!supported)reason="reject_weak_without_foot_evidence";
            else if(needsFoot&&(!supported||!completeFootCycle(peak,now))&&!((e.frames()<4||e.window()<120)&&!strictStart&&lastFootSample>=0&&now-lastFootSample<=1500))reason="reject_inactive_without_complete_foot_cycle";
            else if(peak-lastAccepted<170&&a!=null&&lastAcceptedWeak){lastAccepted=peak;lastAcceptedWeak=false;reason="replace_weak_with_strong";if(supported)lastFlight=now;}
            else if(peak-lastAccepted<170)reason="reject_duplicate_or_short_interval";
            else{count++;lastAccepted=peak;lastAcceptedWeak=a==null;reason=a==null?"count_supported_weak":(e.frames()<4||e.window()<120?"count_strong_uncertain_feet":"count_strong");if(supported)lastFlight=now;}
            resolutions.add(new Resolution(now,peak,Math.min(first.at(),other==null?first.at():other.at()),a!=null?(b!=null?"strong+weak":"strong"):"weak",reason,count,a==null?-1:a.peak(),b==null?-1:b.peak(),e,travel,gait.gait(),supported));
        }
    }
    public void flush(){if(lastT>=0)resolve(lastT,true);}
}
