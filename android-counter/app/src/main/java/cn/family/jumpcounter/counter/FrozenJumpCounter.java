package cn.family.jumpcounter.counter;

import java.util.*;

/** Bounded causal stream: frozen proposals -> 200 ms context -> both models -> frozen gates. */
public final class FrozenJumpCounter {
    public static final String VERSION="app-v1-2026-11-18";
    private final StreamingBodyCandidates body=new StreamingBodyCandidates(false,true);
    private final FrozenDecisionGate gate=new FrozenDecisionGate();
    private final List<MotionFeatures.Pose> history=new ArrayList<>();
    private final List<StreamingBodyCandidates.Resolution> queue=new ArrayList<>(),known=new ArrayList<>();
    private final List<FrozenDecisionGate.Decision> decisions=new ArrayList<>();
    private boolean finished;
    private long last=-1;
    private String reason="等待有效跳绳动作";
    public int count(){return gate.count();}
    public String reason(){return reason;}
    public List<Long> peaks(){return gate.peaks();}
    public List<FrozenDecisionGate.Decision> drainDecisions(){var out=new ArrayList<>(decisions);decisions.clear();return out;}
    public interface ScoreObserver {void scored(long peak,long at,Map<String,Double> base,Map<String,Double> local,double probability,double boundary);}
    public ScoreObserver observer;

    public int update(MotionFeatures.Pose pose){
        if(finished||pose.at<=last)return count();last=pose.at;history.add(pose);
        body.update(candidateFrame(pose));collect();scoreReady(last,false);
        history.removeIf(p->p.at<last-4500);known.removeIf(p->p.at()<last-5000);
        collectDecisions();return count();
    }
    private void collect(){var fresh=body.drainResolutions();known.addAll(fresh);queue.addAll(fresh);}
    private void scoreReady(long available,boolean seal){
        queue.sort(Comparator.comparingLong((StreamingBodyCandidates.Resolution r)->seal?Math.min(r.at()+200,available):r.at()+200).thenComparingLong(StreamingBodyCandidates.Resolution::peak));
        Iterator<StreamingBodyCandidates.Resolution> it=queue.iterator();
        while(it.hasNext()){
            var r=it.next();long at=seal?Math.min(r.at()+200,available):r.at()+200;if(at>available)break;
            List<MotionFeatures.Pose> window=new ArrayList<>();for(var f:history)if(f.at>=at-1200&&f.at<=at)window.add(f);
            TreeSet<Long> priors=new TreeSet<>();for(var p:known)if(p.at()<=at&&p.peak()<=r.peak())priors.add(p.peak());
            Map<String,Double> features=MotionFeatures.extract(window,r.peak(),new ArrayList<>(priors));
            Map<String,Double> local=MotionFeatures.boundary(window,r.peak(),features);
            double probability=FrozenModels.action(features),shortScore=FrozenModels.boundary(local);
            if(observer!=null)observer.scored(r.peak(),at,features,local,probability,shortScore);
            var e=new FrozenDecisionGate.Event(r.peak(),at,r.reason().startsWith("count_"),probability,features,r.reason().equals("replace_weak_with_strong")||r.reason().equals("reject_duplicate_or_short_interval"));
            gate.offerSingle(e,features,local,shortScore,r.reason());it.remove();
        }
    }
    private void collectDecisions(){var ds=gate.drain();if(!ds.isEmpty())reason=ds.get(ds.size()-1).reason;decisions.addAll(ds);}
    public int finish(){
        if(finished)return count();body.flush();collect();if(last>=0)scoreReady(last,true);
        gate.finish(Math.max(0,last+1));collectDecisions();finished=true;return count();
    }
    private static boolean valid(MotionFeatures.Pose p,int i){
        if(p.points.length!=33)return false;double[] x=p.points[i];return x[2]>=(double).55f&&x[3]>=.5&&x[0]>=(double).02f&&x[0]<=(double).98f&&x[1]>=(double).02f&&x[1]<=(double).98f;
    }
    public static StreamingBodyCandidates.Frame candidateFrame(MotionFeatures.Pose p){
        boolean body=valid(p,11)&&valid(p,12)&&valid(p,23)&&valid(p,24),feet=valid(p,27)&&valid(p,28);double y=0,scale=0;
        double hl=0,hr=0,al=0,ar=0;
        if(p.points.length==33){
            double hip=((float)p.points[23][1]+(float)p.points[24][1])/2.0,shoulder=((float)p.points[11][1]+(float)p.points[12][1])/2.0;
            float dxSum=(float)p.points[23][0]+(float)p.points[24][0]-(float)p.points[11][0]-(float)p.points[12][0];
            double dx=dxSum/2.0*p.width/p.height;y=.7*hip+.3*shoulder;scale=Math.hypot(dx,hip-shoulder);
            hl=p.points[23][1];hr=p.points[24][1];al=p.points[27][1];ar=p.points[28][1];
        }
        return new StreamingBodyCandidates.Frame(p.at,y,scale,body,hl,hr,al,ar,feet);
    }
}
