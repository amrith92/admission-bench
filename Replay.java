package bench;

import java.util.*;
import java.util.concurrent.locks.LockSupport;
import static bench.Limiter.SECOND;

public final class Replay {
    static final long LATE_NS = 100_000;
    static Limiter.Factory factory(String name) throws ReflectiveOperationException {
        if (name.equals("exact")) return Exact::new;
        if (name.equals("dense")) return Dense::new;
        if (name.startsWith("ratebraid-")) {
            var ctor = Class.forName("bench.Ratebraid").asSubclass(Limiter.class)
                .getConstructor(Limiter.Policy.class, int.class, int.class, String.class);
            return (p,n,m) -> {
                try { return ctor.newInstance(p,n,m,name); }
                catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
            };
        }
        var c = Class.forName(switch (name) {
            case "bucket" -> "bench.BucketCache";
            case "ratebraid" -> "bench.Ratebraid";
            default -> name;
        });
        if (Limiter.Factory.class.isAssignableFrom(c))
            return (Limiter.Factory)c.getConstructor().newInstance();
        var ctor = c.asSubclass(Limiter.class).getConstructor(Limiter.Policy.class, int.class, int.class);
        return (p,n,m) -> {
            try { return ctor.newInstance(p,n,m); }
            catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        };
    }
    static final class Score {
        long unsafe, granted, matching, missed, extra, eligibleDenied, repeat, reference;
        final Exact oracle, shadow;
        final Dense audit;
        final boolean[] denied;
        Score(Workload w) {
            oracle = new Exact(w.policy(), w.tenants(), w.accounts());
            shadow = new Exact(w.policy(), w.tenants(), w.accounts());
            audit = new Dense(w.policy(),w.tenants(),w.accounts());
            denied = new boolean[w.accounts()];
        }
        void accept(long t, int u, int a, boolean yes) {
            boolean ref = oracle.admit(t,u,a);
            boolean eligible = shadow.step(t,u,a,false,yes);
            if (eligible != audit.step(t,u,a,false,yes))
                throw new AssertionError("Conflicting safety audits at " + t);
            if (yes) granted++;
            if (yes && !eligible) unsafe++;
            if (ref) reference++;
            if (ref && yes) matching++;
            if (ref && !yes) missed++;
            if (!ref && yes) extra++;
            if (eligible) {
                if (!yes) {
                    eligibleDenied++;
                    if (denied[a]) repeat++;
                }
                denied[a] = !yes;
            } else if (yes) denied[a] = false;
        }
    }

    static long quantile(long[] sorted, double q) {
        return sorted[(int)Math.ceil(sorted.length*q)-1];
    }

    static void run(Workload w, String name, boolean paced) throws Exception {
        var factory = factory(name);
        var p = w.policy();
        int n = w.size();
        if (paced) {
            var warm = factory.open(p,w.tenants(),w.accounts());
            for (int i=0; i<Math.min(n,50000); i++) warm.admit(w.time()[i],w.tenant()[i],w.account()[i]);
        }
        var candidate = factory.open(p,w.tenants(),w.accounts());
        boolean[] decisions = new boolean[n];
        long[] latency = paced ? new long[n] : null;
        int late = 0;
        long base = System.nanoTime() + 50_000_000L;
        for (int i=0; i<n; i++) {
            long t = w.time()[i], due = base+t;
            if (paced) {
                long left;
                while ((left = due - System.nanoTime()) > 0) {
                    if (left > 100_000) LockSupport.parkNanos(left-50_000);
                    else Thread.onSpinWait();
                }
                if (-left > LATE_NS) late++;
            }
            decisions[i] = candidate.admit(t,w.tenant()[i],w.account()[i]);
            if (paced) latency[i] = System.nanoTime()-due;
        }
        long bytes = Footprint.measure(candidate);
        Score score = new Score(w);
        int[] previous = new int[w.accounts()];
        Arrays.fill(previous,-1);
        int returns = 0;
        for (int i=0; i<n; i++) {
            int a = w.account()[i];
            if (previous[a]>=0 && w.time()[previous[a]]/SECOND < w.time()[i]/SECOND) returns++;
            previous[a]=i;
            score.accept(w.time()[i],w.tenant()[i],a,decisions[i]);
        }
        long debts = score.shadow.debts(w.time()[n-1]);
        if (paced) Arrays.sort(latency);
        String timing = paced ? late+","+quantile(latency,.50)+","+quantile(latency,.99)+","+
            quantile(latency,.999)+","+latency[n-1] : "NA,NA,NA,NA,NA";
        String ratio = bytes < 0 || debts == 0 ? "NA" : String.format(Locale.ROOT,"%.2f",(double)bytes/debts);
        System.out.println(String.join(",",w.name(),name,paced?"paced":"logical",
            n+","+w.tenants()+","+w.accounts()+","+returns+","+w.time()[n-1],
            p.service().rate()+","+p.service().burst()+","+p.tenant().rate()+","+p.tenant().burst(),
            score.oracle.serviceBlocks+","+score.oracle.tenantBlocks+","+score.oracle.accountBlocks,
            score.reference+","+score.granted+","+score.matching+","+score.missed+","+score.extra,
            score.unsafe+","+score.eligibleDenied+","+score.repeat,
            debts+","+(bytes<0?"NA":bytes)+","+ratio,timing));
    }
    public static void main(String[] args) throws Exception {
        if (args.length != 3 || !Set.of("logical","paced").contains(args[0]))
            throw new IllegalArgumentException("logical|paced workload[,workload] adapter[,adapter]");
        System.out.println("trace,adapter,mode,offered,tenants,accounts,laterSecondReturns,lastNs,"+
            "serviceRate,serviceBurst,tenantRate,tenantBurst,serviceBlocks,tenantBlocks,accountBlocks,"+
            "reference,granted,matching,missed,extra,unsafe,eligibleDenied,repeatRefusals,"+
            "liveDebts,bytes,bytesPerDebt,lateStarts,p50Ns,p99Ns,p999Ns,maxNs");
        for (String trace : args[1].split(",")) {
            Workload w = Workload.load(trace);
            for (String name : args[2].split(",")) run(w,name,args[0].equals("paced"));
        }
    }
}
