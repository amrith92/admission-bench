# Admission Bench · protocol 0.1

A request costs one permit from each of three token buckets. One bucket belongs to the service, one to the tenant and one to the account. Each starts full. A refusal costs zero on every dimension. Accounts are global **within** one workload. In particular, if two clients use the same key, they compete for the same account allowance.

The unit of comparison is one ordered offer stream, one policy, one adapter and one caller. Use a fresh adapter for each run. The only input clock is scheduled nanoseconds. Real dispatch delay never buys extra permits. Equal timestamps retain source order. This test can detect observable debit errors, including with targeted probes in [Tests.java](Tests.java). It cannot prove atomicity or concurrency safety.

## From Twitter to offers

Use the public [March 2020 Twitter cache samples](https://github.com/twitter/cache-trace/tree/1c503676d6972d4394a360e09162149a6c00f516/samples/2020Mar). Credit goes to Juncheng Yang, Yao Yue and K. V. Rashmi, [A Large Scale Analysis of Hundreds of In-Memory Cache Clusters at Twitter](https://www.usenix.org/conference/osdi20/presentation/yang), OSDI 2020. See [upstream terms](https://github.com/twitter/cache-trace/blob/1c503676d6972d4394a360e09162149a6c00f516/LICENSE). This project distributes checksums and aggregate results. Fetch source data separately with `bash fetch.sh twitter`.

1. Replay each cluster independently. Use every row exactly once, including writes and deletes. Ignore operation, size and TTL for pricing. The tenant is the anonymized client ID (field 5). The account is the entire anonymized key (field 2). A client may be a frontend, a key may be a cached object, and neither identifies a person.
2. Read the CSV as a byte-preserving Latin-1 string. Split off the timestamp on the left and five metadata fields on the right. Assign independent dense IDs by first appearance in file order, comparing complete strings. Do not join clusters or hash keys into a smaller space.
3. Group by recorded second and sort the groups. Within each group retain file order. At second s with n rows, zero-based row i arrives at `(s − minSecond) × 1,000,000,000 + floor(i × 1,000,000,000 / n)` ns. Preserve empty seconds. Include boundary seconds even if partial. The four files contain 46, 66, 55 and 54 backward timestamp steps respectively. Sorting by second avoids time reversal. Uniform spacing suppresses unknown subsecond bursts.
4. Keep all events in memory. For larger traces, select a complete interval of recorded seconds, describe that interval and record its checksum. Never extrapolate timing from this single-caller replay to a production gateway.

### Chosen policies

Rates are permits per second. Capacities are burst permits. Continuous greedy refill is capped at capacity. All profiles give each account one permit per second with burst one. The initial profile uses a service rate below the rounded mean offered load and about 100 ms of burst capacity. This allows the service to be idle after account filtering. The tight profile deliberately places pressure on all three dimensions. It was added after seeing zero service blocks in the initial Twitter replay.

| Profile | Cluster | Service rate | Service burst | Tenant rate | Tenant burst |
|---|---|---:|---:|---:|---:|
| Initial | 001 and 006 | 8,000 | 800 | 16 | 4 |
| Initial | 002 | 4,000 | 400 | 16 | 4 |
| Initial | 003 | 1,000 | 100 | 16 | 4 |
| Tight | All four | 500 | 50 | 1 | 1 |

These limits and the intra-second clock are experimental choices. Twitter recorded cache operations, without any admission decision or ground truth about user intent. Approval agreement measures policy fidelity. It cannot measure legitimate customer goodput.

## Synthetic stress cases

All have 100,000 attempts, 128 tenants, tenant rate 2,000 and burst 256. Tenant ID is account ID modulo 128. Except where stated, accounts are fresh, offers start at zero and spacing is 10 µs. Each workload has a single shared service. For the hot-route case that service represents the one overloaded route.

| Workload | Service rate | Burst | What changes |
|---|---:|---:|---|
| churn | 125,000 | 12,500 | All unique accounts fit the policy and remain in debt through the end. |
| returning | 125,000 | 12,500 | 50,000 accounts return in order exactly one second later. Keep previous refusals. |
| flash | 50,000 | 5,000 | First 10,000 at 50 µs spacing, then 90,000 at 1 µs starting at 500 ms. |
| hot-route | 10,000 | 1,000 | Service is the bottleneck under steady input. |
| stock | 1 | 500 | Two adjacent attempts per account. The run ends before the first whole service permit refills. |

## Score before comparing speed

For each candidate there are two distinct histories. A greedy reference charges every eligible request. A separate audit charges **only actual grants**, even if a grant puts the balance below zero. The audit computes eligibility both by integer nano-token balances and by a dense array of theoretical arrival times. Any disagreement aborts the run. A grant at the precise refill boundary is legal. The random test uses a fixed seed, and the negative test covers a safe substitution followed by overspending.

| CSV field | Definition |
|---|---|
| offered, tenants, accounts, lastNs | Attempt count, distinct input IDs and final scheduled time. |
| laterSecondReturns | First occurrence in a later recorded second of a previously seen key, counted once per returning key per second. |
| serviceBlocks, tenantBlocks, accountBlocks | Requests with insufficient balance on each dimension before the greedy decision. They can overlap. |
| reference, granted | Total greedy approvals and total candidate approvals. |
| matching, missed, extra | Both approved, only greedy approved, only candidate approved. Matching / reference measures approval agreement. A replacement approval can be legal. |
| unsafe | Actual grants failing at least one audit budget, counted once per event. A violation can affect later decisions. Disqualify an unsafe row. |
| eligibleDenied | Candidate refusals when its own audit would allow. May differ from missed. |
| repeatRefusals | Eligible refusal when the same account's preceding eligible attempt was also refused. Ineligible refusals leave this history alone. An approval clears it. Counts events, not distinct accounts. |
| liveDebts | Number of non-full service, tenant and account buckets in the candidate audit at lastNs. |
| bytes, bytesPerDebt | Final reachable Java graph and bytes / liveDebts. Undefined ratios are NA. |
| lateStarts | Attempts starting more than 100 µs after due time, including refusals. |
| p50Ns, p99Ns, p999Ns, maxNs | Nearest-rank completion latency from scheduled arrival over **every** attempt. |

Logical mode does no waiting and reports timing as NA. Paced mode warms up a disposable adapter on up to 50,000 events and precomputes an open-loop arrival schedule. One caller parks or spins until due, drains backlog in order and never drops a late request. Scoring, parsing, sorting and graph traversal are outside that loop. Use isolated JVMs, randomized order and repeated forks for latency comparisons. The included shared-host smoke run is useful for checking the timing path only.

### What the memory number includes

The Java instrumentation agent walks each adapter from its root after the last request. It counts shared references once by identity and includes allocated tables, stale entries, cached objects and adapter state reachable at that point. Excludes statics, class objects, threads, class loaders, weak referents, native memory, input dictionaries, trace arrays and scoring state. It does not estimate marginal allocation, peak heap or RSS. Shared reachable objects can inflate the count. A sparse final second can make bytes per debt very large. Always inspect the numerator and denominator. Keep the same JVM settings across adapters.

### Implementations

* **Exact** keeps all touched keys in maps, including refused keys. It uses nano-token arithmetic.
* **Dense** uses a long deadline per known ID. It benefits from knowing the entire universe and the free input dictionary. This is an intentionally strong control.
* **Bucket4j 8.14.0 + Caffeine 3.2.2** uses a common virtual clock and greedy refill. Each keyed cache expires after enough idle time to refill from empty. A direct executor runs maintenance. No size eviction can erase live debt. Service and tenant checks precede account consumption, followed by both commits under the one-caller contract. This wrapper is unsuitable for concurrent calls.
* **Ratebraid** uses the [pinned core](https://github.com/amrith92/ratebraid/commit/87deb153ea7ca627953b8d3b2385a31d994243aa), a pinned service and one three-target batch. See [Ratebraid.java](Ratebraid.java) for the fixed configuration, including the 16,384-position retry-aware tag index. No tuning per workload. Internal random salts vary between instances. Reproduce the experiment, expect variation in approximate results, and publish every run.

The adapters have different memory policies. The comparison does not impose equal bytes or claim that one configuration represents every deployment. Publish the policy, input checksums, commit, adapter settings, JVM, host, run order and all failed rows with any proposed result.
