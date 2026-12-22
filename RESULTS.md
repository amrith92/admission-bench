# Admission Bench 0.2 results

23 December 2026 · [Specification](SPEC.md) · [Twitter scores](twitter-v02.csv) · [Reference digests](golden.csv) · [Four additional runs](repeat006.csv)

## What changed when the policy changed?

Four one-million-row Twitter cache samples ran independently under two policies. These are the same four million recorded requests evaluated twice. The default comparison uses the Ratebraid version pinned by 0.1 to keep the implementation constant. No production rate-limiting or customer outcomes are inferred.

| Cluster | Initial reference approvals | Ratebraid matches | Ratebraid missed | Other legal grants | Tight approvals, all full runs |
|---|---:|---:|---:|---:|---:|
| 001 | 133,967 | 133,967 | 0 | 0 | 46,959 |
| 002 | 95,526 | 95,526 | 0 | 0 | 89,344 |
| 003 | 498,256 | 498,256 | 0 | 0 | 271,404 |
| 006 | 373,624 | 366,357 | 7,267 | 5,812 | 39,692 |

The exact map, dense table, Bucket4j with Caffeine, Redis Lua and the Go transition control each matched the independent reference on all eight million decisions. Each granted 1,548,772. All full runs had zero observed unsafe grants. The native Go/PostgreSQL backend matched each independently derived 1,024-request prefix, granting 2,742 of 8,192. The prefixes include both service-only and tenant-only blocks in the tight profile of 001. Never pool their results with the full runs.

**Cluster 006 remained difficult across five fresh Ratebraid instances.** The main run and four additional replays produced 6,919–7,387 missed approvals, median 7,038. Match rates ranged from 98.02% to 98.15%. Repeated eligible refusals ranged from 1,093 to 1,212. All five runs had zero observed unsafe grants. The random internal salts are selected by the library, with no seed export. These are repeated placements on the same offers, not independent traffic samples.

The main 006 run granted 372,169, just 1,455 below the reference. Yet 13,079 individual decisions differed. A total approval count misses that distinction. The tight profile agreed exactly, even though its lower tenant limit alone blocked 928,227 requests in 006.

## Scope of the implementations

| Adapter | Twitter rows across profiles | Atomicity under test |
|---|---:|---|
| exact | 8,000,000 | Java nano-token reference, serialized in race tests |
| dense | 8,000,000 | Java virtual deadlines, serialized in race tests |
| bucket | 8,000,000 | Bucket4j 8.14.0 and Caffeine 3.2.2, serialized wrapper |
| ratebraid | 8,000,000 + 4,000,000 repeats | Shared ledgers with one transaction workspace per concurrent caller |
| redis | 8,000,000 | Independent [Lua script](admit.lua) on Redis 7.4.2, separate client connections during races |
| go-transition | 8,000,000 | Upstream Go token transition and a benchmark-owned in-process mutex and commit step |
| go-pg | 8,192 | Native go-rate-limit strict atomic batches on PostgreSQL 16.2 |

The Redis adapter executes one EVALSHA per offer. It reads all deadlines and writes all three with one MSET on success. Sequential requests use ordered pipelines of up to 512 to amortize transport. Each run has its own key namespace. No wall-clock TTL or key eviction is used. The time and deadline bounds fit exact Lua integers in binary64. Integer deadlines are written in decimal without truncating large timestamps.

Both Go paths use [go-rate-limit](https://github.com/faustbrian/go-rate-limit/tree/ced122918f4902c2300551d7c898ccc8c5cc24ea) with its PostgreSQL module and the v4.0.0 root dependency. For each budget the base capacity is one, the additional burst is b−1 and the refill period is 10⁹/r microseconds. One logical nanosecond maps to one microsecond after a fixed epoch offset. Scaling both time and refill this way preserves every boundary without rounding.

* **Native** calls StrictService.AdmitAtomicBatch using ClientClock, all three keys and a fresh command ID for each event. A rejection must come back as ErrRejected. The database stores terminal receipts even for refusals. A local 2,000-call calibration took 23.3 seconds. At that observed rate a full native pass would take about 26 hours, before allowing for database growth. The published native rows stop at the declared prefix. The runner supports full native execution.
* **Transition control** adds [a bridge](transition.go) in a disposable copy of the pinned PostgreSQL package, leaving upstream files unchanged. It runs the package's mutateState on speculative token state copies, committing them together under one mutex. This tests refill behavior at scale. SQL locks, durable receipts, network behavior and native batch coordination are outside this control.

## How strong is the concurrency evidence?

Each configuration completed 30 sequential decisions and 32 repetitions of four bounded histories. The [first run](histories.csv) and [repeat](histories-repeat.csv) both passed. Each history has four competing invocations followed by ordered probes. The table separates histories with measured overlap from cases the scheduler effectively serialized.

| Configuration | Histories with overlap, first / 128 | Repeat / 128 | Failed histories, combined |
|---|---:|---:|---:|
| exact | 26 | 16 | 0 |
| dense | 3 | 3 | 0 |
| bucket | 94 | 76 | 0 |
| ratebraid | 58 | 55 | 0 |
| go-transition | 26 | 35 | 0 |
| redis | 128 | 128 | 0 |
| go-pg | 128 | 128 | 0 |

Of 1,792 recorded histories, 904 included overlapping call intervals. Every observed history had a legal serialization. For externally serialized controls an interval includes time waiting for the wrapper lock. Calls in the same wave use identical logical time. This experiment does not cover failures, process restarts, arbitrary interleavings or all possible keys.

## Reproducibility

Shared Linux x86-64 VM, AMD EPYC 7763, OpenJDK 21.0.13.1, 2 GiB study heap, Go 1.27.3 with GOMAXPROCS=3. Ratebraid [87deb15](https://github.com/amrith92/ratebraid/commit/87deb153ea7ca627953b8d3b2385a31d994243aa) uses its opt-in retry-aware tag index. See [build pins](fetch.sh) and [Go build](build-go.sh). Java and external study groups ran concurrently on this shared host. Within each group the CSV preserves the run order. Logical time keeps scoring independent of wall-clock scheduling.

External memory is marked NA. A final Java object graph cannot be compared directly with an external process or a database. There is no latency ranking in this replay. The previous [paced smoke test](paced.csv) is preserved separately. The [reproduction script](v02.sh) runs groups sequentially and writes to out/ so the archived CSVs are retained.
