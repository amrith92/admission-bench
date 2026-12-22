package bench;

/** One fresh instance per trace, one caller, monotone scheduled nanoseconds. */
public interface Limiter {
    long SECOND = 1_000_000_000L;
    record Budget(int rate, int burst) {
        public Budget {
            if (rate < 1 || SECOND % rate != 0 || burst < 1 || burst > 1_000_000)
                throw new IllegalArgumentException("Require integral ns per permit and burst in [1,1M]");
        }
    }
    record Policy(Budget service, Budget tenant, Budget account) {}
    /** Tenant and account IDs are independent, zero-based and dense. Charge all three or none. */
    boolean admit(long scheduledNs, int tenant, int account);
    /** Optional reachable bytes after replay. Negative means unavailable. */
    default long bytes() { return -1; }
    interface Factory {
        Limiter open(Policy policy, int tenants, int accounts);
    }
}
