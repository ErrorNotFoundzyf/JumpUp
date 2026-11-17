/** Offline evidence gate on frozen local-peak proposals. Does not invent jump events.
 * Unknown evidence retains the event; a retained event is not a verified rope passage.
 */
public final class JointMotionGate {
    public enum Decision { CONFIRM_MOTION, RETAIN_UNCERTAIN, REJECT_WALKING }
    public record Features(int footFrames, long windowMs, double asymMedian, long asymHighMs,
                           double footCorr, double footDominance, double leftHandLift,
                           double rightHandLift, int wristFrames, double scaleGrowth) {}
    public record Result(Decision decision, String reason) {
        public boolean retained() { return decision != Decision.REJECT_WALKING; }
    }

    // Initial hypotheses registered before evaluating the remaining three videos.
    public static Result evaluate(Features f, boolean feetOnly) {
        if (f.footFrames()<5 || f.windowMs()<120)
            return new Result(Decision.RETAIN_UNCERTAIN,"insufficient_foot_history");
        boolean asymmetric = f.asymHighMs()>=60;
        boolean inconsistent = Double.isFinite(f.footCorr()) && f.footCorr()<.25;
        boolean unilateral = f.footDominance()>.75;
        boolean walkingFeet = asymmetric && (inconsistent || unilateral);
        if (walkingFeet) {
            if (feetOnly) return new Result(Decision.REJECT_WALKING,"feet_only_asymmetric_motion");
            boolean handsLow = f.wristFrames()>=4 && f.leftHandLift()<0 && f.rightHandLift()<0;
            boolean approaching = Double.isFinite(f.scaleGrowth()) && f.scaleGrowth()>.12;
            if (handsLow || approaching)
                return new Result(Decision.REJECT_WALKING,handsLow?"feet_and_lowered_hands":"feet_and_approach");
            return new Result(Decision.RETAIN_UNCERTAIN,"asymmetric_but_no_body_or_hand_support");
        }
        if (Double.isFinite(f.asymMedian()) && f.asymMedian()<.12 &&
            Double.isFinite(f.footCorr()) && f.footCorr()>=.4)
            return new Result(Decision.CONFIRM_MOTION,"body_peak_and_synchronous_feet");
        return new Result(Decision.RETAIN_UNCERTAIN,"ambiguous_foot_motion");
    }
}
