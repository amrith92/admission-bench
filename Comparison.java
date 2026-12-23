package bench;
import java.util.*;

/** Replay both Twitter policies and every synthetic case with fresh instances. */
public final class Comparison {
    public static void main(String[] args) throws Exception {
        if (args.length < 2) throw new IllegalArgumentException("rounds adapter...");
        int rounds = Integer.parseInt(args[0]);
        var adapters = new ArrayList<>(Arrays.asList(args).subList(1,args.length));
        System.out.println("round,trace,profile,adapter,offered,reference,granted,matching,missed,extra,unsafe,eligibleDenied,repeatRefusals,liveDebts,bytes,bytesPerDebt,decisionSHA256");
        for (String trace : List.of("churn","returning","flash","hot-route","stock",
                                    "cluster006","cluster001","cluster002","cluster003")) {
            var original = Workload.load(trace);
            boolean twitter = trace.startsWith("cluster");
            if (original.size() != (twitter ? 1000000 : 100000)) throw new AssertionError(trace);
            for (var profile : twitter ? List.of("initial","tight") : List.of("synthetic")) {
                var w = profile.equals("tight") ? new Workload(trace,Workload.policy(500,50,1,1),
                        original.time(),original.tenant(),original.account(),original.tenants(),original.accounts()) : original;
                for (int r=1; r<=rounds; r++) {
                    for (String name : adapters) {
                        System.out.print(r+",");
                        Study.measure(w,profile,name,null);
                    }
                    Collections.rotate(adapters,1);
                }
            }
        }
    }
}
