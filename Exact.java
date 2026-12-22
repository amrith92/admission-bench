package bench;

import java.util.HashMap;
import java.util.Map;

/** Integer nano-token balances. The audit instance debits even an illegal grant. */
public final class Exact implements Limiter {
    private static final class Cell {
        final long capacity;
        final int rate;
        long balance, at;
        Cell(Budget b) {
            capacity = balance = b.burst() * SECOND;
            rate = b.rate();
        }
        void advance(long now) {
            long elapsed = now - at;
            long missing = capacity - balance;
            balance = elapsed >= (missing + rate - 1) / rate ? capacity : balance + elapsed * rate;
            at = now;
        }
        boolean ready() { return balance >= SECOND; }
    }

    long serviceBlocks, tenantBlocks, accountBlocks;
    private final Policy p;
    private final Cell service;
    private final Map<Integer,Cell> tenants = new HashMap<>(), accounts = new HashMap<>();

    public Exact(Policy p, int tenants, int accounts) {
        this.p = p;
        service = new Cell(p.service());
    }
    public boolean admit(long t, int tenant, int account) {
        return step(t, tenant, account, true, false);
    }
    boolean step(long t, int tenant, int account, boolean greedy, boolean granted) {
        Cell u = tenants.computeIfAbsent(tenant, i -> new Cell(p.tenant()));
        Cell a = accounts.computeIfAbsent(account, i -> new Cell(p.account()));
        service.advance(t);
        u.advance(t);
        a.advance(t);
        if (!service.ready()) serviceBlocks++;
        if (!u.ready()) tenantBlocks++;
        if (!a.ready()) accountBlocks++;
        boolean ok = service.ready() && u.ready() && a.ready();
        if (greedy ? ok : granted) {
            service.balance -= SECOND;
            u.balance -= SECOND;
            a.balance -= SECOND;
        }
        return ok;
    }
    long debts(long t) {
        service.advance(t);
        long live = service.balance < service.capacity ? 1 : 0;
        for (var map : java.util.List.of(tenants, accounts)) {
            for (Cell c : map.values()) {
                c.advance(t);
                if (c.balance < c.capacity) live++;
            }
        }
        return live;
    }
}
