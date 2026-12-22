package bench;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.TimeMeter;
import java.time.Duration;

/** Serialized check-then-charge. No eviction of unrefilled buckets. */
public final class BucketCache implements Limiter, TimeMeter {
    private long now;
    private final Policy p;
    private final Bucket service;
    private final Cache<Integer,Bucket> tenants, accounts;
    public BucketCache(Policy p, int n, int m) {
        this.p = p;
        service = bucket(p.service());
        tenants = cache(p.tenant());
        accounts = cache(p.account());
    }
    private Cache<Integer,Bucket> cache(Budget b) {
        return Caffeine.newBuilder().ticker(this::currentTimeNanos).executor(Runnable::run)
            .expireAfterAccess(Duration.ofNanos(b.burst() * (SECOND / b.rate()))).build();
    }
    private Bucket bucket(Budget b) {
        return Bucket.builder().withCustomTimePrecision(this)
            .addLimit(l -> l.capacity(b.burst()).refillGreedy(b.rate(), Duration.ofSeconds(1))).build();
    }
    public boolean isWallClockBased() { return false; }
    public long currentTimeNanos() { return now; }
    public boolean admit(long t, int tenant, int account) {
        now = t;
        if (service.getAvailableTokens() < 1) return false;
        Bucket u = tenants.get(tenant, k -> bucket(p.tenant()));
        if (u.getAvailableTokens() < 1) return false;
        if (!accounts.get(account, k -> bucket(p.account())).tryConsume(1)) return false;
        if (!u.tryConsume(1) || !service.tryConsume(1)) throw new AssertionError("Partial debit");
        return true;
    }
}
