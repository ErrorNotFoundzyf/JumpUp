import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;

/** Reads causal features, outputs every proposed event and both ablation decisions. */
public final class EvaluateJointGate {
    public static void main(String[] args) throws Exception {
        var lines=Files.readAllLines(Path.of(args[0]),StandardCharsets.UTF_8);
        var names=lines.get(0).split(",");
        var columns=new HashMap<String,Integer>();
        for(int i=0;i<names.length;i++)columns.put(names[i],i);
        int feetCount=0,jointCount=0;
        var out=new StringBuilder(lines.get(0)+",feet_decision,feet_reason,feet_count,joint_decision,joint_reason,joint_count\n");
        for(int i=1;i<lines.size();i++) {
            var values=lines.get(i).split(",",-1);
            java.util.function.Function<String,Double> d=n->{
                var s=values[columns.get(n)];
                return s.equalsIgnoreCase("nan")?Double.NaN:Double.parseDouble(s);
            };
            var f=new JointMotionGate.Features(d.apply("foot_frames").intValue(),d.apply("window_ms").longValue(),
                d.apply("asym_median"),d.apply("asym_high_ms").longValue(),d.apply("foot_corr"),
                d.apply("foot_dominance"),d.apply("left_hand_lift"),d.apply("right_hand_lift"),
                d.apply("wrist_frames").intValue(),d.apply("scale_growth"));
            var feet=JointMotionGate.evaluate(f,true);
            var joint=JointMotionGate.evaluate(f,false);
            if(feet.retained())feetCount++;
            if(joint.retained())jointCount++;
            out.append(String.format(Locale.ROOT,"%s,%s,%s,%d,%s,%s,%d%n",lines.get(i),
                feet.decision(),feet.reason(),feetCount,joint.decision(),joint.reason(),jointCount));
        }
        Files.writeString(Path.of(args[1]),out.toString(),StandardCharsets.UTF_8);
        System.out.printf(Locale.ROOT,"proposals=%d feet=%d joint=%d%n",lines.size()-1,feetCount,jointCount);
    }
}
