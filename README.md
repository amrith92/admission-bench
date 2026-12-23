# Admission Bench

**Can a limiter enforce three overlapping budgets without overspending, and which requests does it turn away?**

One call spends one service, one tenant and one account permit together. Compare your implementation with an exact reference, a dense deadline table, Bucket4j with Caffeine, and a bounded Ratebraid configuration. The core runner requires only Java 21.

[Protocol and scoring](PROTOCOL.md) · [Adapter](Limiter.java) · [Initial results](logical.csv) · [Tighter limits](tight.csv) · [Paced smoke test](paced.csv)

## Ratebraid storage comparison

[Results and reproduction](STORAGE.md) · [Decision scores](storage-matrix.csv) · [Contention](storage-contention.csv) · [Paced latency](storage-paced.csv)

Use `ratebraid-shared` to prioritize approval agreement on these traces and `ratebraid-direct` for the original control. Shared placement matched every Twitter decision over five runs. A hot tenant increased its latency cost, and both configurations missed approvals under synthetic churn. The original `ratebraid` name still selects the direct control.

## Version 0.2 · portable conformance suite

[Specification](SPEC.md) · [Sequential vectors](vectors.csv) · [Concurrent cases](races.csv) · [Results](RESULTS.md) · [Decision hashes](golden.csv) · [All Twitter scores](twitter-v02.csv)

The suite now includes independent Redis Lua and native go-rate-limit/PostgreSQL adapters. Six configurations ran all eight million offers, including an in-process control using the Go library’s token transition. The native PostgreSQL comparison covers 8,192 offers in eight separately scored prefixes. Five placements of the bounded Ratebraid configuration missed 6,919–7,387 reference approvals on cluster 006. All misses remain visible in the published data.

Verify the archived results with Python 3.10+ alone. For live tests, follow the [prerequisites and worker interface](SPEC.md#6-running-the-suite).

```bash
python3 audit.py
bash v02.sh check  # vectors, partial-debit tests and bounded histories
bash v02.sh all    # also rerun both Twitter profiles
```

## Version 0.1 · original replay

Four public [Twitter cache samples](https://github.com/twitter/cache-trace/tree/1c503676d6972d4394a360e09162149a6c00f516/samples/2020Mar) contribute one million requests each. Client ID becomes tenant, the full key becomes account, and every request shares a service budget within its cluster. The skew, repeats and recorded seconds come from production cache traffic. Limits and timing within each second are chosen here. These data contain no production rate-limiting decisions.

**Cluster 006 shows why totals can mislead.** Ratebraid approved 1,439 fewer requests than the reference. It missed 7,163 reference approvals and made 5,724 different legal approvals. Two independent checks of the actual grants found zero unsafe decisions. A simple subtraction would hide most of the disagreement.

| Cluster | Clients | Keys | Reference approvals | Ratebraid matches | Missed | Other grants | Repeat refusals |
|---|---:|---:|---:|---:|---:|---:|---:|
| 001 | 6,006 | 9,210 | 133,967 | 133,967 | 0 | 0 | 0 |
| 002 | 6,017 | 18,858 | 95,526 | 95,526 | 0 | 0 | 0 |
| 003 | 1,016 | 98,809 | 498,256 | 498,256 | 0 | 0 | 0 |
| 006 | 480 | 135,963 | 373,624 | 366,461 | 7,163 | 5,724 | 1,138 |

Both the dense and Bucket4j controls matched the reference at every event. The initial service limit never bound. With a second, tighter policy, every implementation agreed on all four traces. In cluster 001 alone, 887,035 requests encountered an exhausted service bucket under that policy. Agreement under a very restrictive policy can conceal capacity problems.

**Replay assumptions.** Within each recorded second, preserve file order and spread n requests uniformly at offsets floor(i × 10⁹ / n) ns, starting at i = 0. Group by second before replay because timestamps sometimes go backwards. Every account has rate 1/s, burst 1. Initial tenant rate is 16/s, burst 4. Service rate and burst are 8,000/s and 800 for 001 and 006, 4,000/s and 400 for 002, and 1,000/s and 100 for 003. The tighter profile uses 500/s and 50 for the service and 1/s and 1 per tenant.

### Stress cases that change the conclusion

| Workload | Exact approvals | Ratebraid matches | Ratebraid total | Repeat refusals |
|---|---:|---:|---:|---:|
| Churn | 100,000 | 98,808 | 98,808 | 0 |
| Returning accounts | 100,000 | 68,291 | 68,291 | 53 |
| Flash crowd | 19,499 | 19,498 | 19,499 | 0 |
| Hot route | 10,999 | 10,999 | 10,999 | 0 |
| Scarce stock | 500 | 500 | 500 | 0 |

The returning workload offers 50,000 accounts twice, exactly one second apart. This Ratebraid configuration missed **31,709** eligible attempts. On churn, dense storage used 8.01 bytes per final live debt against Ratebraid's 11.22 and admitted more. Dense storage benefits from a free, precomputed ID dictionary. The [protocol](PROTOCOL.md) explains what the memory measurement excludes.

These are single runs on a shared Linux VM, AMD EPYC 7763, OpenJDK 21.0.13.1 with a 2 GiB maximum heap. The adapter order follows each CSV. Approximate storage uses random internal salts. The paced runs exercise scheduled latency and late-start reporting on synthetic traffic only. Avoid ranking latency from this host. No benchmark here establishes production safety, throughput under contention or legitimate-user acceptance.

## Run the original Java suite

Use Bash and JDK 21. The quick check needs no network or third-party libraries.

```bash
bash build.sh
java -cp out/classes bench.Tests exact dense
bash run.sh logical churn,returning exact,dense
```

For the original Java study use a Linux host with curl, tar, sha256sum, Python 3 and a JDK. The script verifies the pinned downloads and writes new CSVs under out/. To check the published data alone, use the second command.

```bash
bash reproduce.sh
python3 verify.py logical.csv tight.csv paced.csv
```

To run just the Twitter samples against the two dependency-free controls, or use your own seven-column Twitter-format CSV, run the following after the quick check.

```bash
bash fetch.sh twitter
bash run.sh logical cluster001,cluster002,cluster003,cluster006 exact,dense
JAVA_TOOL_OPTIONS='-Dtrace=/tmp/requests.csv -Dservice=500 -Dburst=50 -Dtenant=1 -DtenantBurst=1' \
  bash run.sh logical custom exact,dense
```

Use `paced` instead of `logical` to wait for scheduled times. A 944-second trace takes at least that long **per adapter**. The runner keeps the entire input in memory. Select manageable intervals for large datasets.

## Add a limiter

Implement [Limiter.Factory](Limiter.java) and return a fresh limiter for each workload. The decision interface is a single method.

```java
boolean admit(long scheduledNs, int tenant, int account);
```

Use the scheduled clock, start full and debit all three budgets on success only. The factory receives the policy and both universe sizes. Pass a public no-argument factory's fully qualified class name on the command line. [Example.java](Example.java) deliberately approves everything so you can check that the audit catches it.

```bash
javac -cp out/classes -d out/classes Example.java
bash run.sh logical stock exact,dense,example.Example
```

Include the adapter source and version, all rows including losses, input hashes, policy, machine, JVM, run order and repetitions with a comparison. Keep correctness, approval agreement, memory and timing separate. A fast refusal cannot make up for an unsafe grant.
