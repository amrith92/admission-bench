package bench;

import io.ratebraid.core.RatebraidLimiter;
import io.ratebraid.core.policy.LimitPolicy;
import java.util.List;

public final class Ratebraid implements Limiter {
    private final RatebraidLimiter.AdmissionBatch batch;
    private final RatebraidLimiter limiter;
    private final RatebraidLimiter.Budget service, tenant, account;
    private static LimitPolicy limit(String name, Budget b) {
        return new LimitPolicy(name, b.rate(), b.burst(), 60);
    }
    public Ratebraid(Policy p, int n, int m) {
        this(p,n,m,"ratebraid");
    }
    public Ratebraid(Policy p, int n, int m, String variant) {
        var builder = RatebraidLimiter.builder().withPolicies(List.of()).withMaxPolicies(3)
            .withShardCapacity(16384).withSketch(4, 4096)
            .withSegmentedExactMemory(8192, 2048, 16)
            .withStagedAdmission(1, 1000);
        switch (variant) {
            case "ratebraid", "ratebraid-direct" -> builder.withRetryAwareTagIndex(16384, 8);
            case "ratebraid-shared" -> builder.withCompactingTagIndex(16384, false);
            case "ratebraid-sized", "ratebraid-sliced", "ratebraid-shared-sliced" -> {
                if (variant.equals("ratebraid-shared-sliced")) builder.withCompactingTagIndex(16384, false);
                else builder.withRetryAwareTagIndex(16384, 8);
                // Allow the archived 0.2 dependency to build without the new API.
                try {
                    builder.getClass().getMethod("withSizedOverflow", int.class)
                        .invoke(builder,variant.equals("ratebraid-sized") ? 1 : 4);
                } catch (ReflectiveOperationException e) {
                    throw new IllegalArgumentException("Variant needs Ratebraid with sized overflow",e);
                }
            }
            default -> throw new IllegalArgumentException(variant);
        }
        limiter = builder.build();
        service = limiter.bindPinned(limit("service", p.service()), 1);
        tenant = limiter.bind(limit("tenant", p.tenant()));
        account = limiter.bind(limit("account", p.account()));
        batch = limiter.newBatch();
    }
    // One independent transaction workspace per caller, sharing all ledgers.
    private Ratebraid(Ratebraid shared) {
        limiter = shared.limiter;
        service = shared.service;
        tenant = shared.tenant;
        account = shared.account;
        batch = limiter.newBatch();
    }
    Ratebraid caller() { return new Ratebraid(this); }
    private static long key(int id) { return (id + 1L) * 0x9e3779b97f4a7c15L; }
    public boolean admit(long t, int u, int a) {
        batch.add(service, 1);
        batch.add(tenant, key(u));
        batch.add(account, key(a));
        return batch.checkNanos(t) == 0;
    }
}
