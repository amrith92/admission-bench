package bench;

/** Independent GCRA implementation. Assumes a known, dense universe. */
public final class Dense implements Limiter {
    private static final class Table {
        final long[] ends;
        final long interval, tolerance;
        Table(Budget b, int n) {
            interval = SECOND / b.rate();
            tolerance = (b.burst() - 1) * interval;
            ends = new long[n];
        }
        boolean ready(long t, int id) { return ends[id] - tolerance <= t; }
        void charge(long t, int id) { ends[id] = Math.addExact(Math.max(ends[id], t), interval); }
    }
    private final Table s, u, a;
    public Dense(Policy p, int tenants, int accounts) {
        s = new Table(p.service(), 1);
        u = new Table(p.tenant(), tenants);
        a = new Table(p.account(), accounts);
    }
    public boolean admit(long t, int tenant, int account) {
        return step(t,tenant,account,true,false);
    }
    boolean step(long t, int tenant, int account, boolean greedy, boolean granted) {
        boolean eligible = s.ready(t, 0) && u.ready(t, tenant) && a.ready(t, account);
        if (!(greedy ? eligible : granted)) return eligible;
        s.charge(t, 0);
        u.charge(t, tenant);
        a.charge(t, account);
        return eligible;
    }
}
