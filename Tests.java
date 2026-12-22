package bench;

import java.io.*;
import java.util.*;
import static bench.Limiter.SECOND;

public final class Tests {
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }

    static void boundaries(Limiter.Factory factory) {
        var p = Workload.policy(2,2,1,1);
        var l = factory.open(p,4,4);
        check(l.admit(0,0,0));
        check(!l.admit(0,1,0)); // shared account rejects, tenant 1 stays free
        check(!l.admit(0,0,1)); // tenant rejects, account 1 stays free
        check(l.admit(0,1,1));
        check(!l.admit(0,2,2)); // service rejects, neither key is charged
        check(!l.admit(SECOND/2-1,2,2));
        check(l.admit(SECOND/2,2,2));
        check(!l.admit(SECOND-1,0,0));
        check(l.admit(SECOND,0,0));
    }

    public static void main(String[] args) throws Exception {
        var p = Workload.policy(1,1,1,1);
        String rows = "5,x,1,9,9,get,0\n3,a,b,3,0,9,set,1\n3,x,1,0,1,get,0\n";
        var w = Workload.twitter("test",new BufferedReader(new StringReader(rows)),p);
        check(Arrays.equals(w.time(),new long[]{0,SECOND/2,2*SECOND}));
        check(Arrays.equals(w.account(),new int[]{1,0,0}));
        check(Arrays.equals(w.tenant(),new int[]{0,1,0}));
        try {
            Workload.twitter("bad",new BufferedReader(new StringReader("1,truncated")),p);
            throw new AssertionError();
        } catch (IOException expected) { }
        var s = new Replay.Score(w);
        s.accept(0,0,0,false);
        s.accept(1,0,0,false);
        s.accept(2,1,1,true); // safe substitution
        check(s.unsafe == 0 && s.extra == 1 && s.repeat == 1 && s.missed == 1);
        s.accept(3,1,1,true);
        s.accept(SECOND+2,1,1,true); // illegal debt still outstanding
        check(s.unsafe == 2);
        for (String name : args) {
            var factory = Replay.factory(name);
            boundaries(factory);
            if (name.equals("ratebraid")) continue;
            var random = new Random(42);
            var policy = Workload.policy(100,10,8,3);
            var candidate = factory.open(policy,20,100);
            var oracle = new Exact(policy,20,100);
            long t = 0;
            for (int i=0; i<100000; i++) {
                t += random.nextInt(18000000);
                int u = random.nextInt(20), a = random.nextInt(100);
                check(candidate.admit(t,u,a) == oracle.admit(t,u,a));
            }
        }
        System.err.println("Tests passed for " + Arrays.toString(args));
    }
}
