package cn.family.jumpcounter.counter;

import java.util.*;

/** Frozen temporal, contextual-hand, one-side and grounded-foot gates, in the original order. */
public final class FrozenDecisionGate {
    public static final class Event {
        public final long peak, at;
        public final boolean baseline, structural;
        public final double probability, body, lower, lowerCoverage, handCoverage, bodyCoverage, history;
        public Event(long peak,long at,boolean baseline,double probability,Map<String,Double> f,boolean structural) {
            this(peak,at,baseline,probability,v(f,"body_local_arch"),v(f,"lower_foot_arch"),v(f,"lower_foot_coverage"),v(f,"best_hand_coverage"),v(f,"body_coverage"),v(f,"history_span_s"),structural);
        }
        Event(long peak,long at,boolean baseline,double probability,double body,double lower,double lowerCoverage,double handCoverage,double bodyCoverage,double history,boolean structural) {
            this.peak=peak;this.at=at;this.baseline=baseline;this.probability=probability;this.body=body;this.lower=lower;this.lowerCoverage=lowerCoverage;this.handCoverage=handCoverage;this.bodyCoverage=bodyCoverage;this.history=history;this.structural=structural;
        }
        Event change(long t,boolean accept,double p,boolean flag){return new Event(peak,t,accept,p,body,lower,lowerCoverage,handCoverage,bodyCoverage,history,flag);}
    }
    public static final class Decision {
        public final long peak, at, scoreAt;public final boolean accept;public String reason;
        Decision(Event e,long at,boolean accept,String reason){peak=e.peak;scoreAt=e.at;this.at=at;this.accept=accept;this.reason=reason;}
    }
    private static final class Pending {final Event event;long deadline;Pending(Event e,long d){event=e;deadline=d;}}
    private static final class Single {final Event event;final Map<String,Double> local;final double score;final String side;long deadline;Single(Event e,Map<String,Double> f,double s,String side,long d){event=e;local=f;score=s;this.side=side;deadline=d;}}
    private static final class Anchor {final long peak,at;final String side;Anchor(Event e,String side){peak=e.peak;at=e.at;this.side=side;}}
    private final List<Pending> pending=new ArrayList<>();
    private final List<Single> singles=new ArrayList<>();
    private final Deque<Event> anchors=new ArrayDeque<>();
    private final Deque<Anchor> singleAnchors=new ArrayDeque<>();
    private final Deque<double[]> postures=new ArrayDeque<>();
    private final TreeSet<Long> accepted=new TreeSet<>();
    private final List<Decision> decisions=new ArrayList<>();
    private long end=Long.MAX_VALUE,lastTime=-1,lastInput=-1;
    private boolean finished;
    public int count(){return accepted.size();}
    public List<Long> peaks(){return new ArrayList<>(accepted);}
    public List<Decision> drain(){var out=new ArrayList<>(decisions);decisions.clear();return out;}
    static double v(Map<String,Double> f,String key){return f.getOrDefault(key,Double.NaN);}
    static boolean quality(Event e){return e.history>=1&&e.bodyCoverage>=.7&&e.handCoverage>=.25&&e.lowerCoverage>=.6&&Double.isFinite(e.body)&&Double.isFinite(e.lower);}
    static boolean flight(Event e){return Double.isFinite(e.body)&&Double.isFinite(e.lower)&&e.body>=.028&&e.lower>=.012&&e.lowerCoverage>=.6&&e.lower>=.4*e.body;}
    static boolean comparable(Event e,Event a){return flight(e)&&a.body>0&&e.body>=.4*a.body;}
    private void emit(Event e,long at,boolean yes,String reason){
        if(yes){Long prev=accepted.floor(e.peak),next=accepted.ceiling(e.peak);if(prev!=null&&e.peak-prev<170||next!=null&&next-e.peak<170){yes=false;reason="duplicate_or_short_interval";}else accepted.add(e.peak);}
        decisions.add(new Decision(e,at,yes,reason));
    }
    private void expire(long at,boolean inclusive){var keep=new ArrayList<Pending>();for(Pending p:pending){if(p.deadline<at||inclusive&&p.deadline<=at)emit(p.event,p.deadline,false,"pending_expired_nonjump");else keep.add(p);}pending.clear();pending.addAll(keep);}
    private void offer(Event e){
        if(finished||e.at<lastTime||e.at>=end||e.peak>=end)throw new IllegalStateException("Unordered event or closed time window");
        long t=e.at;expire(t,false);lastTime=t;while(!anchors.isEmpty()&&anchors.peekFirst().at<t-2400)anchors.removeFirst();
        if(e.structural||!e.baseline){emit(e,t,false,"preserve_original_noncount");expire(t,true);return;}
        if(!quality(e)){emit(e,t,true,"baseline_insufficient_context");expire(t,true);return;}
        if(e.probability>.2){
            if(e.probability>=.8&&e.body>0){var keep=new ArrayList<Pending>();for(Pending p:pending){if(e.peak-p.event.peak>0&&e.peak-p.event.peak<=600&&t<=p.deadline&&comparable(p.event,e))emit(p.event,t,true,"local_flight_confirmed_by_next_jump");else keep.add(p);}pending.clear();pending.addAll(keep);anchors.addLast(e);}
            emit(e,t,true,"keep_original_supported_event");
        }else if(!flight(e))emit(e,t,false,"nonjump_without_local_flight");
        else if(anchors.stream().anyMatch(a->e.peak-a.peak>0&&e.peak-a.peak<=600&&comparable(e,a)))emit(e,t,true,"local_flight_supported_by_previous_jump");
        else pending.add(new Pending(e,Math.min(t+500,end-1)));
        expire(t,true);
    }
    private String rejection(Event e,Map<String,Double> f){
        if(!(v(f,"local_hand_coverage_min")>=.6))return null;
        double hmin=v(f,"local_hand_wrist_hip_height_min"),hmax=v(f,"local_hand_wrist_hip_height_max"),amin=v(f,"local_hand_elbow_angle_mean_min"),amax=v(f,"local_hand_elbow_angle_mean_max"),forearm=v(f,"local_hand_wrist_elbow_height_max");
        long last=accepted.isEmpty()?-1000000000000L:accepted.last();
        if(e.peak-last>=900&&hmax<-.5&&forearm<.1&&Double.isFinite(e.lower)&&Double.isFinite(e.body)&&e.body>0&&e.lowerCoverage>=.6&&e.lower<.4*e.body)return "boundary_grounded_arm_preparation";
        if(hmax<-.6&&forearm<-.15&&amax<Math.toRadians(75))return "boundary_handles_raised_to_face";
        List<Double> heights=new ArrayList<>(),angles=new ArrayList<>();for(double[] p:postures)if(e.at-p[0]>0&&e.at-p[0]<=3000){heights.add(p[1]);angles.add(p[2]);}
        if(heights.size()>=3&&amin>=Math.toRadians(160)&&hmin>=-.15&&(hmin+hmax)/2-MotionFeatures.quantile(MotionFeatures.array(heights),.5)>=.2&&(amin+amax)/2-MotionFeatures.quantile(MotionFeatures.array(angles),.5)>=Math.toRadians(25))return "boundary_hands_dropped_since_jumping";
        return null;
    }
    private void boundary(Event e,Map<String,Double> f,double shortScore){
        int start=decisions.size();String reject=e.baseline&&!e.structural?rejection(e,f):null;Event scored=e;
        if(reject!=null)scored=e.change(e.at,false,e.probability,true);
        else if(e.baseline&&!e.structural&&e.probability>.2&&shortScore>=.8&&flight(e))scored=e.change(e.at,e.baseline,Math.max(e.probability,shortScore),e.structural);
        offer(scored);boolean acceptedCurrent=false;
        for(int i=start;i<decisions.size();i++){Decision d=decisions.get(i);if(d.peak==e.peak&&d.scoreAt==e.at){if(reject!=null&&d.reason.equals("preserve_original_noncount"))d.reason=reject;if(d.accept)acceptedCurrent=true;}}
        if(reject==null&&acceptedCurrent&&scored.probability>=.8&&flight(e)&&v(f,"local_hand_coverage_min")>=.6){
            double a=v(f,"local_hand_wrist_hip_height_min"),b=v(f,"local_hand_wrist_hip_height_max"),c=v(f,"local_hand_elbow_angle_mean_min"),d=v(f,"local_hand_elbow_angle_mean_max");
            if(Double.isFinite(a)&&Double.isFinite(b)&&Double.isFinite(c)&&Double.isFinite(d)){postures.addLast(new double[]{e.at,(a+b)/2,(c+d)/2});if(postures.size()>6)postures.removeFirst();}
        }
    }
    private boolean forward(Event e,Map<String,Double> local,double score,String side,boolean recovered){
        int start=decisions.size();boundary(recovered?e.change(e.at,true,e.probability,e.structural):e,local,score);boolean yes=false;
        for(int i=start;i<decisions.size();i++){Decision d=decisions.get(i);if(d.peak==e.peak&&d.scoreAt==e.at&&d.accept){yes=true;if(recovered)d.reason="recovered_observed_single_side_cycle";}}
        if(yes&&side!=null&&e.probability>=.8&&score>=.8)singleAnchors.addLast(new Anchor(e,side));return yes;
    }
    private void expireSingles(long at,boolean inclusive){var keep=new ArrayList<Single>();for(Single s:singles){if(s.deadline<at||inclusive&&s.deadline<=at)forward(s.event.change(s.deadline,s.event.baseline,s.event.probability,s.event.structural),s.local,s.score,null,false);else keep.add(s);}singles.clear();singles.addAll(keep);}
    private boolean grounded(Event e,Map<String,Double> f){
        if(!e.baseline||e.structural||e.probability>.2)return false;
        for(String side:new String[]{"left","right"}){String other=side.equals("left")?"right":"left";if(v(f,side+"_foot_coverage")>=.75&&v(f,other+"_foot_coverage")<.6&&v(f,side+"_foot_arch")<=0&&v(f,side+"_sole_arch")<=0)return true;}return false;
    }
    public void offerSingle(Event original,Map<String,Double> f,Map<String,Double> local,double score,String baselineReason){
        boolean blocked=grounded(original,f);int before=decisions.size();Event e=blocked?original.change(original.at,false,original.probability,true):original;
        single(e,f,local,score,baselineReason);
        if(blocked)for(int i=before;i<decisions.size();i++){Decision d=decisions.get(i);if(d.peak==original.peak&&d.scoreAt==original.at&&!d.accept)d.reason="single_visible_foot_grounded_nonjump";}
    }
    private void single(Event e,Map<String,Double> f,Map<String,Double> local,double score,String reason){
        long t=e.at;if(finished||t<lastInput||t>=end||e.peak>=end)throw new IllegalStateException("Invalid event time");lastInput=t;expireSingles(t,false);
        while(!singleAnchors.isEmpty()&&singleAnchors.peekFirst().at<t-2400)singleAnchors.removeFirst();
        List<String> sides=new ArrayList<>();
        if(!e.structural&&e.bodyCoverage>=.7&&e.history>=.4&&e.handCoverage>=.6&&e.body>=.012)for(String s:new String[]{"left","right"})if(v(f,s+"_foot_coverage")>=.75&&v(f,s+"_foot_arch")>=.012&&v(f,s+"_sole_arch")>=.012&&v(f,s+"_foot_body_corr")>=.6)sides.add(s);
        if(!sides.isEmpty()&&rejection(e,local)!=null)sides.clear();
        boolean strong=e.probability>=.8&&score>=.8,promotable=!e.baseline&&!e.structural&&(reason.equals("reject_inactive_without_complete_foot_cycle")||reason.equals("reject_weak_without_foot_evidence"));
        if(promotable)sides.removeIf(s->!(v(f,(s.equals("left")?"right":"left")+"_foot_coverage")<.6));
        if(sides.isEmpty()){forward(e,local,score,null,false);expireSingles(t,true);return;}
        String chosen=null;for(Single s:singles)if(sides.contains(s.side)){chosen=s.side;break;}
        if(chosen==null){Iterator<Anchor> it=singleAnchors.descendingIterator();while(it.hasNext()){Anchor a=it.next();if(sides.contains(a.side)){chosen=a.side;break;}}}
        if(chosen==null)chosen=sides.get(0);final String side=chosen;
        boolean trusted=singleAnchors.stream().anyMatch(a->a.side.equals(side)&&e.peak-a.peak>0&&e.peak-a.peak<=900),pair=false;var keep=new ArrayList<Single>();
        for(Single old:singles){boolean priorStrong=old.event.probability>=.8&&old.score>=.8;long gap=e.peak-old.event.peak;
            if(old.side.equals(side)&&gap>=170&&gap<=900&&t<=old.deadline&&(strong||priorStrong)&&(promotable||e.baseline))pair=forward(old.event.change(t,old.event.baseline,old.event.probability,old.event.structural),old.local,old.score,side,true)||pair;else keep.add(old);
        }
        singles.clear();singles.addAll(keep);
        if(promotable&&(trusted||pair))forward(e,local,score,side,true);
        else if(promotable)singles.add(new Single(e,local,score,side,Math.min(t+500,end-1)));
        else forward(e,local,score,side,false);
        expireSingles(t,true);
    }
    public int finish(long endExclusive){
        if(finished)return count();end=endExclusive;
        for(Single s:singles)s.deadline=Math.min(s.deadline,end-1);
        for(Pending p:pending)p.deadline=Math.min(p.deadline,end-1);
        expireSingles(end,true);expire(end,true);finished=true;return count();
    }
}
