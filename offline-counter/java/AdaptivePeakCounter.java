import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;

/** Causal offline candidate: alternating local extrema, no old-ground return requirement.
 * Pure Java for eventual Android reuse; NOT connected to the app in this experiment.
 */
public final class AdaptivePeakCounter {
    public record Config(boolean adaptive, double initialRatio, double minRatio,
                         double maxRatio, double amplitudeFraction, long minPeakGapMs,
                         long maxCycleMs, double smoothingMs) {
        public static Config localFixed() { return new Config(false,.028,.012,.05,.25,170,1100,30); }
        public static Config localAdaptive() { return new Config(true,.028,.012,.05,.25,170,1100,30); }
    }
    private final Config config;
    private final ArrayDeque<Double> amplitudes = new ArrayDeque<>();
    private long lastTime=-1, valleyTime, peakTime, ascentTime, lastCountedPeak=-10000, lastConfirmation=-10000;
    private double filtered=Double.NaN, valley, peak, ascentAmplitude, threshold;
    private boolean ascending;
    private int count;
    private String reason="initialize";

    public AdaptivePeakCounter(Config config) { this.config=config; }
    public int getCount() { return count; }
    public String getReason() { return reason; }
    public double getFiltered() { return filtered; }
    public double getValley() { return valley; }
    public double getPeak() { return peak; }
    public double getThreshold() { return threshold; }
    public long getLastPeakTime() { return peakTime; }
    public boolean isAscending() { return ascending; }

    public void breakCycle() {
        lastTime=-1; filtered=Double.NaN; ascending=false; amplitudes.clear(); reason="reset";
    }
    public void reset() {
        count=0; lastCountedPeak=-10000; lastConfirmation=-10000; breakCycle();
    }
    private double requiredRatio() {
        if (!config.adaptive() || amplitudes.size()<3) return config.initialRatio();
        var values=new ArrayList<>(amplitudes); Collections.sort(values);
        double median=values.get(values.size()/2);
        return Math.max(config.minRatio(), Math.min(config.maxRatio(), median*config.amplitudeFraction()));
    }
    public boolean update(long t, double y, double scale, boolean reliable) {
        if (!reliable || !Double.isFinite(y) || !Double.isFinite(scale) || scale<.03) {
            breakCycle(); reason="reset_unreliable"; return false;
        }
        if (t<=lastTime) { reason="ignored_timestamp"; return false; }
        if (lastTime<0 || t-lastTime>250) {
            filtered=valley=peak=y; valleyTime=peakTime=t; lastTime=t; ascending=false;
            reason="initialize_or_gap"; return false;
        }
        long dt=t-lastTime; lastTime=t;
        filtered += (1-Math.exp(-dt/config.smoothingMs()))*(y-filtered);
        // After a sustained pause, don't keep an obsolete motion-amplitude estimate.
        if (t-lastConfirmation>1500) amplitudes.clear();
        threshold=requiredRatio()*scale;
        if (!ascending) {
            reason="seeking_ascent";
            if (filtered>=valley) { valley=filtered; valleyTime=t; }
            if (valley-filtered>=threshold) {
                ascending=true; peak=filtered; peakTime=t; ascentTime=t;
                ascentAmplitude=valley-peak; reason="ascent_started";
            }
            return false;
        }
        if (filtered<peak) { peak=filtered; peakTime=t; }
        ascentAmplitude=Math.max(ascentAmplitude,valley-peak);
        if (t-ascentTime>config.maxCycleMs()) {
            ascending=false; valley=filtered; valleyTime=t; reason="cycle_timeout"; return false;
        }
        reason="seeking_local_return";
        // A local reversal is enough; no return to a previous global ground position.
        if (filtered-peak>=threshold && t-ascentTime>=60) {
            ascending=false; valley=filtered; valleyTime=t;
            if (peakTime-lastCountedPeak<config.minPeakGapMs()) {
                reason="peak_gap_rejected"; return false;
            }
            count++; lastCountedPeak=peakTime; lastConfirmation=t;
            amplitudes.addLast(ascentAmplitude/scale);
            while(amplitudes.size()>7) amplitudes.removeFirst();
            reason="count"; return true;
        }
        return false;
    }
}
