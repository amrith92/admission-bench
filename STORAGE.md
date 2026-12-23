# Admission Bench · Ratebraid storage comparison

23 December 2026 · [Logical results](storage-matrix.csv) · [Concurrency histories](storage-histories.csv) · [Contention](storage-contention.csv) · [Scheduled latency](storage-paced.csv)

For workloads like these Twitter cache samples, start with shared exact placement when matching approvals matters most. Use the direct control to evaluate the cost of contention on a busy tenant. Neither configuration matched the reference under severe synthetic churn. This comparison leaves [0.2](RESULTS.md) and its original dependency pin intact.

## Coverage and policy

The [specification](SPEC.md) defines the clock, overlapping budgets, decision digest and independent audits. For each cluster, map client IDs to tenants and whole keys to accounts. Preserve order within each second and space offers evenly. Use a common service budget per cluster. Limits and subsecond timing are synthetic. The traces contain production cache arrivals and no production admission outcomes.

All five configurations use [the same Ratebraid revision](https://github.com/amrith92/ratebraid/commit/bc12b58da576c91ef2521a0aa9d876c16c742d92) with 8,192 shared exact slots, 2,048 reserved slots per keyed policy and 16,384 tag slots. Each logical run starts fresh with library-generated salts. The original adapter name ratebraid still selects direct placement. The preferred accuracy comparison uses ratebraid-shared.

| Adapter suffix | Placement | Directory buckets per stripe | Expiry banks |
|---|---|---:|---:|
| direct | Private reserve then retry-aware tags | 32 | 2 |
| shared | Borrow shared exact pages before compacting tags | 32 | 2 |
| sized | Direct with directory sizing | 8 | 2 |
| sliced | Direct with sizing and four expiry slices | 8 | 5 |
| shared-sliced | Shared with sizing and four expiry slices | 8 | 5 |

Direct and shared differ in both shared placement and the retry reserve. Compare direct against sized to isolate directory sizing, then sized against sliced to isolate expiry. The new option trades unused space in partly filled blocks against longer bucket scans and more tag aliases. Extra banks shorten the time accounts share a deadline and divide a fixed bit budget among more filters.

## Which approvals were missed?

The 325 logical runs cover 212.5 million decisions. Each variant ran four million Twitter requests under two policies and five 100,000-request synthetic cases, repeated five times. The five fresh placements quantify hash sensitivity on the same offers. All grant histories passed both safety audits. All 640 bounded concurrency histories admitted legal serializations, of which 138 had measured overlap. Every configuration passed the 30 sequential decisions. This evidence covers the tested inputs. See [formal verification scope](https://github.com/amrith92/ratebraid/blob/bc12b58da576c91ef2521a0aa9d876c16c742d92/formal/compacting/README.md).

Median missed reference approvals over five runs are shown below.

| Workload | Direct | Shared | Sized | Sliced | Shared-sliced |
|---|---:|---:|---:|---:|---:|
| Twitter 006 initial | 7,049 | 0 | 11 | 10 | 0 |
| Churn | 1,237 | 863 | 1,265 | 2,807 | 2,246 |
| Returning | 31,693 | 23,784 | 31,630 | 31,984 | 23,927 |
| Flash | 1 | 0 | 4 | 6 | 1 |
| Hot route | 1 | 0 | 1 | 1 | 0 |
| Stock | 0 | 0 | 0 | 0 | 0 |

Shared matched all 40 million Twitter decisions, including every approval and refusal. Direct missed 6,946–7,306 approvals on initial cluster 006. Other Twitter cases matched throughout except for one initial cluster 001 run each for sized (six missed) and sliced (one missed). Shortening expiry alone did not solve the returning workload. Its second wave arrives exactly at each individual refill boundary, when other members of the group may still carry debt.

Initial 006 reachable heap was 1,110,128 bytes for direct and 1,104,488 for shared. This measures the final reachable object graph, excluding input dictionaries, caller infrastructure and JVM overhead.

## Latency and contention

Shared Linux VM, Intel Xeon Platinum 8573C, nine visible CPUs, OpenJDK 21.0.13.1. Logical replays ran in parallel JVMs with no latency claims. Timing runs followed separately, with no dedicated host or CPU pinning. Values below are medians of five per-run statistics. Individual runs varied substantially. Do not use these timings as production SLOs.

[Contention.java](Contention.java) issues 100,000 closed-loop calls per burst. All share one root and each worker owns a separate transaction workspace. The logical clock stays at zero, service and tenant capacity equal the burst size, and each account has one permit. Spread uses 128 tenants and distinct accounts. Hot tenant shares one tenant with distinct accounts. Hot account uses 128 tenants with one shared account and must grant exactly once. Two warm-up rounds precede five measured rounds with randomized adapter order. Operation latency includes lock wait and all decisions. Throughput includes worker wakeup. There are no backend network calls.

| Shape | Callers | Direct calls/s | Shared calls/s | Direct p99 µs | Shared p99 µs | Direct p99.9 µs | Shared p99.9 µs |
|---|---:|---:|---:|---:|---:|---:|---:|
| Spread | 1 | 943,355 | 609,957 | 1.38 | 1.76 | 60.7 | 87.0 |
| Spread | 4 | 697,772 | 698,114 | 21.44 | 18.36 | 916.8 | 791.8 |
| Spread | 8 | 526,916 | 586,709 | 236.56 | 175.73 | 1,852.9 | 1,935.3 |
| Hot tenant | 8 | 492,264 | 382,116 | 23.53 | 47.71 | 3,168.4 | 3,082.0 |
| Hot account | 8 | 725,639 | 637,550 | 84.73 | 123.83 | 1,748.2 | 1,819.9 |

The separate paced experiment measures completion from scheduled arrival on one caller, including backlog, using the five synthetic schedules and alternating which adapter runs first. It is sensitive to host pauses and Java warm-up. A start over 100 µs behind schedule counts as late.

| Workload | Direct p99 ms | Shared p99 ms | Direct late starts | Shared late starts |
|---|---:|---:|---:|---:|
| Churn | 2.34 | 27.94 | 45,076 | 26,160 |
| Flash | 3.28 | 15.45 | 52,267 | 83,618 |
| Hot route | 2.17 | 1.69 | 24,156 | 13,590 |
| Returning | 5.62 | 2.99 | 23,475 | 30,934 |
| Stock | 1.33 | 2.44 | 12,062 | 28,031 |

## Reproduce

Use Linux, JDK 21, Python 3.10+, Bash, curl, tar and sha256sum. No external database is required. The comparison downloads and verifies its own core archive. It writes fresh data under out/study and leaves the archived results untouched. The combined script runs the logical JVMs serially for lower peak memory. Run the old v02.sh script separately to reproduce the 0.2 study.

```bash
python3 check_comparison.py    # offline audit of archived CSVs
bash compare.sh check         # clean core build and live fixtures
bash compare.sh all           # also run all replays and timing tests
python3 check_comparison.py out/study
```
