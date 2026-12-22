package example;

import bench.Limiter;

/** A minimal adapter and negative control. Never use it to serve traffic. */
public final class Example implements Limiter.Factory {
    @Override public Limiter open(Limiter.Policy p, int tenants, int accounts) {
        return (scheduledNs, tenant, account) -> true;
    }
}
