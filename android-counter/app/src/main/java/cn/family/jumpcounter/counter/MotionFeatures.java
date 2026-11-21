package cn.family.jumpcounter.counter;

import java.util.*;

/** Literal numerical port of the two frozen Python feature extractors (2026-11-18). */
public final class MotionFeatures {
    private MotionFeatures() {}
    public static final double NAN = Double.NaN;
    public static final class Pose {
        public final long at;
        public final int width, height;
        // x, y, visibility, presence. Keep full precision/confidence; missing stays missing.
        public final double[][] points;
        public Pose(long at, int width, int height, double[][] points) {
            this.at=at; this.width=width; this.height=height; this.points=points;
        }
        public boolean valid(int i) {
            if (points.length != 33) return false;
            double[] p=points[i];
            return p[2]>=.55 && p[3]>=.5 && p[0]>=.02 && p[0]<=.98 && p[1]>=.02 && p[1]<=.98;
        }
    }
    static double[] array(List<Double> a) { return a.stream().mapToDouble(x->x).toArray(); }
    static double mean(double[] a) { double s=0; int n=0; for(double v:a) if(Double.isFinite(v)){s+=v;n++;} return n>0?s/n:NAN; }
    static double std(double[] a) { double m=mean(a),s=0; int n=0; for(double v:a) if(Double.isFinite(v)){s+=(v-m)*(v-m);n++;} return n>0?Math.sqrt(s/n):NAN; }
    static double quantile(double[] a,double q) {
        double[] s=Arrays.stream(a).filter(Double::isFinite).sorted().toArray();
        if(s.length==0)return NAN; double j=(s.length-1)*q; int i=(int)j;
        return s[i]+(s[Math.min(i+1,s.length-1)]-s[i])*(j-i);
    }
    static double span(double[] a) { return Arrays.stream(a).filter(Double::isFinite).count()>=3?quantile(a,.9)-quantile(a,.1):NAN; }
    static double[] filled(int n) { double[] a=new double[n]; Arrays.fill(a,NAN); return a; }
    static double corr(double[] a,double[] b) {
        List<Double> x=new ArrayList<>(),y=new ArrayList<>();
        for(int i=0;i<a.length;i++)if(Double.isFinite(a[i])&&Double.isFinite(b[i])){x.add(a[i]);y.add(b[i]);}
        if(x.size()<4)return NAN; double[] xx=array(x),yy=array(y); double ma=mean(xx),mb=mean(yy),sx=0,sy=0,c=0;
        for(int i=0;i<xx.length;i++){double u=xx[i]-ma,v=yy[i]-mb;sx+=u*u;sy+=v*v;c+=u*v;}
        return Math.sqrt(sx/xx.length)<1e-8||Math.sqrt(sy/xx.length)<1e-8?NAN:c/Math.sqrt(sx*sy);
    }
    static double[] detrend(double[] t,double[] y) {
        double[] out=filled(t.length); List<Double> ts=new ArrayList<>(),ys=new ArrayList<>();
        for(int i=0;i<t.length;i++)if(Double.isFinite(y[i])){ts.add(t[i]);ys.add(y[i]);}
        if(ts.size()<4)return out; double mt=mean(array(ts)),my=mean(array(ys)),s=0,c=0;
        for(int i=0;i<ts.size();i++){double d=ts.get(i)-mt;s+=d*d;c+=d*(ys.get(i)-my);}
        double slope=s>1e-20?c/s:0;
        for(int i=0;i<t.length;i++)if(Double.isFinite(y[i]))out[i]=y[i]-my-slope*(t[i]-mt);
        return out;
    }
    static double[] leastSquares(double[][] x,double[] y) {
        // Modified Gram-Schmidt QR; no Android, BLAS, or on-device training dependency.
        int n=x.length,p=x[0].length; double[][] q=new double[p][n],r=new double[p][p];
        for(int j=0;j<p;j++){
            for(int k=0;k<n;k++)q[j][k]=x[k][j];
            for(int i=0;i<j;i++){for(int k=0;k<n;k++)r[i][j]+=q[i][k]*q[j][k];for(int k=0;k<n;k++)q[j][k]-=r[i][j]*q[i][k];}
            for(int k=0;k<n;k++)r[j][j]+=q[j][k]*q[j][k];r[j][j]=Math.sqrt(r[j][j]);
            if(r[j][j]<1e-12)return filled(p);
            for(int k=0;k<n;k++)q[j][k]/=r[j][j];
        }
        double[] fit=new double[p];
        for(int i=p-1;i>=0;i--){for(int k=0;k<n;k++)fit[i]+=q[i][k]*y[k];for(int j=i+1;j<p;j++)fit[i]-=r[i][j]*fit[j];fit[i]/=r[i][i];}
        return fit;
    }
    static double[] harmonic(double[] t,double[] y,double f) {
        List<Double> ts=new ArrayList<>(),ys=new ArrayList<>();
        for(int i=0;i<t.length;i++)if(Double.isFinite(y[i])){ts.add(t[i]);ys.add(y[i]);}
        int n=ts.size(); if(n<6||!Double.isFinite(f))return filled(4);
        double[][] x=new double[n][4],base=new double[n][2];double[] values=array(ys);
        for(int i=0;i<n;i++){double v=ts.get(i)-ts.get(n-1);x[i]=new double[]{1,v,Math.sin(2*Math.PI*f*v),Math.cos(2*Math.PI*f*v)};base[i]=new double[]{1,v};}
        double[] fit=leastSquares(x,values),bf=leastSquares(base,values);double total=0,res=0;
        for(int i=0;i<n;i++){double a=values[i]-bf[0]-bf[1]*x[i][1],b=values[i];for(int j=0;j<4;j++)b-=x[i][j]*fit[j];total+=a*a;res+=b*b;}
        return new double[]{Math.max(0,1-res/Math.max(total,1e-12)),Math.hypot(fit[2],fit[3]),fit[2],fit[3]};
    }
    static double arch(double[] t,double[] y,double peak) {
        List<Double> ts=new ArrayList<>(),ys=new ArrayList<>();
        for(int i=0;i<t.length;i++)if(Double.isFinite(y[i])&&t[i]>=peak-.19&&t[i]<=peak+.19){ts.add(t[i]);ys.add(y[i]);}
        int n=ts.size(); if(n<5||peak-ts.get(0)<.07||ts.get(n-1)-peak<.07)return NAN;
        int k=Math.max(1,n/5);double a=quantile(array(ys.subList(0,k)),.5),b=quantile(array(ys.subList(n-k,n)),.5),best=-Double.MAX_VALUE;
        for(int i=0;i<n;i++)if(Math.abs(ts.get(i)-peak)<=.085){double line=a+(b-a)*(ts.get(i)-ts.get(0))/Math.max(ts.get(n-1)-ts.get(0),1e-6);best=Math.max(best,line-ys.get(i));}
        return best==-Double.MAX_VALUE?NAN:best;
    }
    static double repeat(double[] t,double[] y,double period) {
        List<Double> ts=new ArrayList<>(),ys=new ArrayList<>();for(int i=0;i<t.length;i++)if(Double.isFinite(y[i])){ts.add(t[i]);ys.add(y[i]);}
        if(ts.size()<8||!Double.isFinite(period))return NAN;int count=0,j=0;double error=0;
        for(int i=0;i<ts.size();i++)if(ts.get(i)-period>=ts.get(0)){
            double at=ts.get(i)-period;while(j+1<ts.size()&&ts.get(j+1)<at)j++;
            double old=ys.get(j);if(j+1<ts.size())old+=(ys.get(j+1)-old)*(at-ts.get(j))/(ts.get(j+1)-ts.get(j));
            error+=(ys.get(i)-old)*(ys.get(i)-old);count++;
        }
        return count<4?NAN:Math.sqrt(error/count)/Math.max(std(array(ys)),.005);
    }
    static final class Window {
        final int n;final double[] t,scale;final double[][][] xy;final double[][] hip,shoulder;
        final double unit;
        Window(List<Pose> rows) {
            n=rows.size();t=new double[n];scale=new double[n];xy=new double[n][33][2];hip=new double[n][2];shoulder=new double[n][2];
            for(int k=0;k<n;k++){
                Pose p=rows.get(k);t[k]=p.at/1000.0;
                for(int i=0;i<33;i++) {Arrays.fill(xy[k][i],NAN);if(p.valid(i)){xy[k][i][0]=p.points[i][0]*p.width/p.height;xy[k][i][1]=p.points[i][1];}}
                for(int a=0;a<2;a++){hip[k][a]=(xy[k][23][a]+xy[k][24][a])/2;shoulder[k][a]=(xy[k][11][a]+xy[k][12][a])/2;}
                scale[k]=Math.hypot(hip[k][0]-shoulder[k][0],hip[k][1]-shoulder[k][1]);
            }
            double[] observed=Arrays.stream(scale).filter(v->Double.isFinite(v)&&v>.03).toArray();unit=observed.length>0?quantile(observed,.5):.1;
        }
        double[] coord(int point,int axis){double[] out=new double[n];for(int i=0;i<n;i++)out[i]=xy[i][point][axis]/unit;return out;}
        double[] rel(int a,int b,int axis){double[] out=new double[n];for(int i=0;i<n;i++)out[i]=(xy[i][a][axis]-xy[i][b][axis])/unit;return out;}
        double[] trunk(int wrist,int axis){double[] out=new double[n];for(int i=0;i<n;i++)out[i]=(xy[i][wrist][axis]-hip[i][axis])/unit;return out;}
    }
    static double coverage(double[] a){int n=0;for(double v:a)if(Double.isFinite(v))n++;return (double)n/a.length;}
    static double speed(Window w,double[] x,double[] y){List<Double> out=new ArrayList<>();for(int i=1;i<w.n;i++){double dt=w.t[i]-w.t[i-1];if(dt>0&&dt<=.12)out.add(Math.hypot((x[i]-x[i-1])/Math.max(dt,1e-6),(y[i]-y[i-1])/Math.max(dt,1e-6)));}return mean(array(out));}

    public static Map<String,Double> extract(List<Pose> history,long peakMs,List<Long> priorPeaks) {
        Map<String,Double> out=new HashMap<>();if(history.isEmpty())return out;
        long last=history.get(history.size()-1).at;List<Pose> rows=new ArrayList<>();for(Pose p:history)if(p.at>=last-1200)rows.add(p);
        Window w=new Window(rows);double peak=peakMs/1000.0;double[] body=new double[w.n],hy=new double[w.n],sy=new double[w.n];
        for(int i=0;i<w.n;i++){hy[i]=w.hip[i][1]/w.unit;sy[i]=w.shoulder[i][1]/w.unit;body[i]=(.7*w.hip[i][1]+.3*w.shoulder[i][1])/w.unit;}
        out.put("body_coverage",coverage(body));out.put("history_span_s",w.t[w.n-1]-w.t[0]);out.put("observations",(double)w.n);
        out.put("body_local_arch",arch(w.t,body,peak));out.put("body_range",span(body));out.put("body_detrended_range",span(detrend(w.t,body)));
        out.put("shoulder_hip_corr",corr(sy,hy));out.put("scale_relative_range",span(w.scale)/w.unit);
        List<Double> gaps=new ArrayList<>();Long prev=null;
        for(long at:priorPeaks)if(at>=peakMs-1600&&at<=peakMs){if(prev!=null){double gap=at/1000.0-prev/1000.0;if(gap>=.17&&gap<=1.1)gaps.add(gap);}prev=at;}
        double period=gaps.isEmpty()?NAN:quantile(array(gaps.subList(Math.max(0,gaps.size()-4),gaps.size())),.5);
        out.put("candidate_period_s",period);out.put("candidate_gap_cv",gaps.size()>=2?std(array(gaps))/mean(array(gaps)):NAN);
        double freq=Double.isFinite(period)?1/period:NAN;
        if(!Double.isFinite(freq)){double best=-Double.MAX_VALUE;for(int i=0;i<17;i++){double f=1+i*.25,p=harmonic(w.t,body,f)[0];if(Double.isFinite(p)&&p>best){best=p;freq=f;}}}
        out.put("body_periodicity",harmonic(w.t,body,freq)[0]);
        double[][] feet=new double[2][],coeffs=new double[2][];double[] arches=new double[2],handCoverage=new double[2];
        for(int side=0;side<2;side++){
            String s=side==0?"left_":"right_";int ankle=27+side,heel=29+side,toe=31+side,wrist=15+side,elbow=13+side;
            double[] foot=w.coord(ankle,1);feet[side]=foot;
            out.put(s+"foot_coverage",coverage(foot));out.put(s+"foot_arch",arch(w.t,foot,peak));out.put(s+"foot_body_corr",corr(detrend(w.t,foot),detrend(w.t,body)));out.put(s+"foot_range",span(foot));arches[side]=out.get(s+"foot_arch");
            double[] sole=filled(w.n);for(int i=0;i<w.n;i++){int n=0;double sum=0;for(int joint:new int[]{ankle,heel,toe})if(Double.isFinite(w.xy[i][joint][1])){sum+=w.xy[i][joint][1]/w.unit;n++;}if(n>=2)sole[i]=sum/n;}
            out.put(s+"sole_arch",arch(w.t,sole,peak));double[] rx=w.rel(wrist,elbow,0),ry=w.rel(wrist,elbow,1);int seen=0;
            for(int i=0;i<w.n;i++)if(Double.isFinite(rx[i])&&Double.isFinite(ry[i]))seen++;
            handCoverage[side]=(double)seen/w.n;out.put(s+"hand_coverage",handCoverage[side]);
            double[] powers=new double[2],amps=new double[2],coef=new double[4];
            for(int a=0;a<2;a++){String axis=a==0?"x":"y";double[] rel=a==0?rx:ry;out.put(s+"wrist_elbow_"+axis+"_range",span(rel));out.put(s+"wrist_trunk_"+axis+"_range",span(w.trunk(wrist,a)));
                double[] h=harmonic(w.t,rel,freq);powers[a]=h[0];amps[a]=h[1];coef[2*a]=h[2];coef[2*a+1]=h[3];out.put(s+"hand_"+axis+"_periodicity",h[0]);out.put(s+"hand_"+axis+"_repeat_error",repeat(w.t,rel,period));}
            coeffs[side]=coef;out.put(s+"hand_harmonic_amplitude",Math.hypot(amps[0],amps[1]));out.put(s+"hand_periodicity",mean(powers));out.put(s+"hand_speed",speed(w,rx,ry));
            double orbit=NAN;if(seen>=6){List<Double> xs=new ArrayList<>(),ys=new ArrayList<>();for(int i=0;i<w.n;i++)if(Double.isFinite(rx[i])&&Double.isFinite(ry[i])){xs.add(rx[i]);ys.add(ry[i]);}double mx=mean(array(xs)),my=mean(array(ys)),cross=0,abs=0;for(int i=1;i<seen;i++){double v=(xs.get(i-1)-mx)*(ys.get(i)-my)-(ys.get(i-1)-my)*(xs.get(i)-mx);cross+=v;abs+=Math.abs(v);}orbit=Math.abs(cross)/Math.max(abs,1e-9);}
            out.put(s+"hand_orbit_consistency",orbit);
        }
        double[] lower=filled(w.n);for(int i=0;i<w.n;i++)if(Double.isFinite(feet[0][i])&&Double.isFinite(feet[1][i]))lower[i]=Math.max(feet[0][i],feet[1][i]);
        out.put("lower_foot_coverage",coverage(lower));out.put("lower_foot_arch",arch(w.t,lower,peak));out.put("lower_foot_body_corr",corr(detrend(w.t,lower),detrend(w.t,body)));out.put("lower_foot_range",span(lower));
        out.put("best_single_foot_arch",Arrays.stream(arches).filter(Double::isFinite).max().orElse(NAN));out.put("best_hand_coverage",Math.max(handCoverage[0],handCoverage[1]));
        double dot=0,aa=0,bb=0;for(int i=0;i<4;i++){dot+=coeffs[0][i]*coeffs[1][i];aa+=coeffs[0][i]*coeffs[0][i];bb+=coeffs[1][i]*coeffs[1][i];}
        out.put("bilateral_hand_phase_alignment",dot/Math.max(Math.sqrt(aa)*Math.sqrt(bb),1e-10));return out;
    }

    public static Map<String,Double> boundary(List<Pose> history,long peakMs,Map<String,Double> original) {
        Map<String,Double> out=new HashMap<>();Set<String> suffixes=new TreeSet<>();
        for(var e:original.entrySet()){String k=e.getKey();if(k.startsWith("left_"))suffixes.add(k.substring(5));else if(!k.startsWith("right_"))out.put(k,e.getValue());}
        for(String suffix:suffixes)aggregate(out,"side_"+suffix,original.getOrDefault("left_"+suffix,NAN),original.getOrDefault("right_"+suffix,NAN));
        List<Pose> rows=new ArrayList<>();for(Pose p:history)if(p.at>=peakMs-220&&p.at<=peakMs+220)rows.add(p);if(rows.isEmpty())return out;
        Window w=new Window(rows);List<Map<String,Double>> sides=new ArrayList<>();
        for(int side=0;side<2;side++){
            int shoulder=11+side,elbow=13+side,wrist=15+side;double[] rx=w.rel(wrist,elbow,0),ry=w.rel(wrist,elbow,1),tx=w.trunk(wrist,0),ty=w.trunk(wrist,1);
            int seen=0;for(int i=0;i<w.n;i++)if(Double.isFinite(rx[i])&&Double.isFinite(ry[i]))seen++;
            Map<String,Double> s=new HashMap<>();s.put("coverage",(double)seen/w.n);
            if(seen>=4&&(double)seen/w.n>=.6){
                s.put("wrist_hip_height",mean(ty));s.put("wrist_elbow_height",mean(ry));double[] distance=new double[w.n],angles=new double[w.n];
                for(int i=0;i<w.n;i++){distance[i]=Math.hypot(tx[i],ty[i]);double ux=w.xy[i][shoulder][0]-w.xy[i][elbow][0],uy=w.xy[i][shoulder][1]-w.xy[i][elbow][1],lx=w.xy[i][wrist][0]-w.xy[i][elbow][0],ly=w.xy[i][wrist][1]-w.xy[i][elbow][1];double cosine=(ux*lx+uy*ly)/Math.max(Math.hypot(ux,uy)*Math.hypot(lx,ly),1e-9);angles[i]=Math.acos(Math.max(-1,Math.min(1,cosine)));}
                s.put("wrist_hip_distance",mean(distance));s.put("rel_x_range",span(rx));s.put("rel_y_range",span(ry));s.put("trunk_x_range",span(tx));s.put("trunk_y_range",span(ty));s.put("elbow_angle_mean",mean(angles));s.put("elbow_angle_range",span(angles));s.put("relative_speed",speed(w,rx,ry));
            }
            sides.add(s);
        }
        Set<String> names=new TreeSet<>(sides.get(0).keySet());names.addAll(sides.get(1).keySet());for(String name:names)aggregate(out,"local_hand_"+name,sides.get(0).getOrDefault(name,NAN),sides.get(1).getOrDefault(name,NAN));
        out.put("local_window_span_s",w.t[w.n-1]-w.t[0]);return out;
    }
    static void aggregate(Map<String,Double> out,String key,double a,double b) {
        double min=Double.isFinite(a)?a:b,max=Double.isFinite(b)?b:a;
        if(Double.isFinite(a)&&Double.isFinite(b)){min=Math.min(a,b);max=Math.max(a,b);}
        out.put(key+"_min",min);out.put(key+"_max",max);
    }
}
