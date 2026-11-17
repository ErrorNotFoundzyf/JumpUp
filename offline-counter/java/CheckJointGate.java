public final class CheckJointGate {
    static int checks;
    static JointMotionGate.Features f(int frames,long ms,double asym,long high,double corr,double dominance,
                                     double lh,double rh,int wrists,double growth) {
        return new JointMotionGate.Features(frames,ms,asym,high,corr,dominance,lh,rh,wrists,growth);
    }
    static void expect(JointMotionGate.Features f,boolean feet,JointMotionGate.Decision expected) {
        var actual=JointMotionGate.evaluate(f,feet);
        if(actual.decision()!=expected)throw new AssertionError("Expected "+expected+" got "+actual);
        checks++;
    }
    public static void main(String[] args) {
        var yes=JointMotionGate.Decision.CONFIRM_MOTION;
        var unknown=JointMotionGate.Decision.RETAIN_UNCERTAIN;
        var no=JointMotionGate.Decision.REJECT_WALKING;
        for(boolean feet:new boolean[]{false,true}) {
            expect(f(9,267,.01,0,.95,.05,.2,.2,9,0),feet,yes);
            // Missing hands do not veto a synchronous jump. No minimum ankle amplitude gate.
            expect(f(9,267,.01,0,.95,.05,Double.NaN,Double.NaN,0,0),feet,yes);
            expect(f(4,100,.3,100,-.8,.8,-.1,-.1,4,.3),feet,unknown);
            expect(f(9,267,.3,33,-.8,.8,-.1,-.1,9,.3),feet,unknown);
            expect(f(9,267,.3,100,-.8,.8,-.1,-.1,9,0),feet,no);
            expect(f(9,267,.3,100,-.8,.8,Double.NaN,Double.NaN,0,.2),feet,no);
            expect(f(9,267,.01,0,Double.NaN,0,.2,.2,9,0),feet,unknown);
        }
        // Alternating-foot jump: feet-only would reject; conservative joint gate retains.
        expect(f(9,267,.3,100,-.8,.3,.2,.2,9,0),true,no);
        expect(f(9,267,.3,100,-.8,.3,.2,.2,9,0),false,unknown);
        expect(f(9,267,.3,100,-.8,.3,Double.NaN,Double.NaN,0,0),false,unknown);
        // A hand cue alone or body approach alone must not reject synchronous feet.
        expect(f(9,267,.01,0,.95,.05,-.1,-.1,9,.3),false,yes);
        System.out.println("PASS "+checks+" synthetic gate scenarios (not real-video accuracy)");
    }
}
