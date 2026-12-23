package bench;

import java.util.*;
import java.util.concurrent.*;

/** Closed-loop operation latency. Logical time stays at zero during each burst. */
public final class Contention {
    private static final int SIZE = 100_000;
    record Result(long end, int grants) {}

    static void sample(ExecutorService pool, int round, String variant, int workers,
                       String shape) throws Exception {
        var policy = Workload.policy(1, SIZE, 1, SIZE);
        var gate = (Ratebraid) Replay.factory(variant).open(policy,128,SIZE);
        boolean hot = shape.equals("hot-account");
        boolean tenant = shape.equals("hot-tenant");
        var ready = new CountDownLatch(workers);
        var go = new CountDownLatch(1);
        var futures = new ArrayList<Future<Result>>();
        var ns = new long[SIZE];
        for (int j=0; j<workers; j++) {
            int from = SIZE*j/workers, to = SIZE*(j+1)/workers;
            var caller = gate.caller();
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                int granted=0;
                for(int i=from;i<to;i++) {
                    int u = tenant ? 0 : i & 127;
                    int a = hot ? 0 : i;
                    long begin = System.nanoTime();
                    boolean yes = caller.admit(0,u,a);
                    ns[i] = System.nanoTime()-begin;
                    if(yes) granted++;
                }
                return new Result(System.nanoTime(),granted);
            }));
        }
        if (!ready.await(30,TimeUnit.SECONDS)) throw new AssertionError("barrier");
        long start = System.nanoTime();
        go.countDown();
        int grants=0;
        long end=start;
        for(var f:futures) {
            var r=f.get(120,TimeUnit.SECONDS);
            grants+=r.grants();
            end=Math.max(end,r.end());
        }
        if ((hot && grants!=1) || grants>SIZE || grants<1) throw new AssertionError(grants);
        if (round<=0) return;
        Arrays.sort(ns);
        System.out.printf(Locale.ROOT,"%d,%s,%d,%s,%d,%d,%.1f,%d,%d,%d,%d%n",
                round,variant,workers,shape,SIZE,grants,SIZE*1e9/(end-start),
                Replay.quantile(ns,.5),Replay.quantile(ns,.99),Replay.quantile(ns,.999),ns[SIZE-1]);
    }

    public static void main(String[] args) throws Exception {
        System.out.println("round,adapter,workers,shape,offered,granted,opsPerSec,p50Ns,p99Ns,p999Ns,maxNs");
        var variants = new ArrayList<>(Arrays.asList(args));
        if (variants.isEmpty()) throw new IllegalArgumentException("expected adapter names");
        var order = new Random(241223);
        try(var pool=Executors.newFixedThreadPool(8)) {
            for(int round=-1;round<=5;round++) {
                for (String shape : List.of("spread","hot-tenant","hot-account")) {
                    for (int workers : new int[]{1,4,8}) {
                        Collections.shuffle(variants,order);
                        for(String v:variants) sample(pool,round,v,workers,shape);
                    }
                }
            }
        }
    }
}
