# Admission Bench 0.2

**Public benchmark specification · 23 December 2026**

This document defines a portable experiment for one specific operation. A request must acquire a permit from each of three independent token buckets in one decision. A service is shared across all requests, a tenant across its accounts and an account across its tenants. A key appearing under two tenants consumes one shared account allowance. Concatenating tenant and account changes the experiment.

This is a project specification. No standards body has ratified it. Any language may implement it. CSV inputs and expected outputs define the tests independently of the optional runner and binary transport.

| Artifact | Purpose |
|---|---|
| [vectors.csv](vectors.csv) | Six sequential cases with 30 expected outcomes, including partial-debit probes |
| [races.csv](races.csv) | Four histories with concurrent starts and ordered probes |
| [histories.csv](histories.csv) | Recorded decisions and invocation/response order |
| [golden.csv](golden.csv) | Expected approval counts and decision hashes for whole traces and prefixes |
| [twitter.sha256](twitter.sha256) | Pinned source file identities |
| [twitter-v02.csv](twitter-v02.csv) | Per-configuration observations, with exact input size on every row |
| [RESULTS.md](RESULTS.md) | Interpretation, limitations and run environment |

## 1. Decision contract

Each case begins with entirely fresh state. The only operation is admit(t, tenant, account). Each attempt is a new operation, even if its arguments are repeated. Time is measured in scheduled nanoseconds from a common origin, independent of CPU time, retries and server clocks. Sequential calls are nondecreasing in t. File order resolves ties. Concurrent waves in this version have a single timestamp.

The policy consists of three (rate, burst) pairs in service, tenant, account order. Rates are positive integer permits per second dividing 1,000,000,000. Burst is a positive integer no greater than 1,000,000. Each bucket starts full, earns continuously and stops earning at capacity. Each approval costs exactly one permit on each of its three buckets.

Use the following exact rule or an equivalent algorithm. For a bucket with rate r, burst b and most recent stored time u and balance q, let S = 1,000,000,000 and express q in billionths of a permit. An absent bucket has q = bS and u = 0.

1. Compute the available balance on **each** selected bucket as min(bS, q + (t − u)r). Use sufficiently wide or saturating arithmetic. Do not round away fractional credit.
2. If all three balances are at least S, return 1 and store each balance minus S at time t.
3. Otherwise return 0 and leave every balance observationally unchanged. Internal refill bookkeeping may advance only if subsequent behavior is identical. A refusal must never reserve a token or erase a debt.

One nanosecond before refill and the refill instant are different inputs. The state of any other key must be unaffected. Use separate namespaces even when numeric IDs coincide. The portable profile covers t from 0 through 10¹⁵ inclusive, nonnegative IDs through 2³¹−1 and up to 10 million rows per case. Unsupported inputs, timeouts, missing replies, backend errors and ambiguous commits invalidate the run. They cannot be counted as refusals, retried as fresh operations or dropped.

An exact implementation must match the greedy sequential rule. A conservative implementation may refuse eligible requests in a scored replay, but must report lost approvals. It cannot claim exact conformance for a mismatching trace. Both must pass the small exact fixtures to claim the corresponding fixture result.

## 2. Sequential and concurrent fixtures

The canonical CSV files use UTF-8, a header row, decimal integers and commas. Each named group is a fresh case. The first six numeric columns give the three rate and burst pairs and must be constant within the case. The next three give scheduled nanoseconds, tenant and account. In vectors.csv the final field is the expected decision. Compare every row, including the rejection probes. The first three cases exhaust one dimension at a time and then exercise the untouched capacity in both other dimensions.

In races.csv the final field gives the width w of the first wave, repeated on every row. Issue rows 0 through w−1 on independent callers sharing one limiter. Release them from a barrier and record an ordinal immediately before and after each call using a shared incrementing counter. Record results by original row index. After all responses, issue remaining rows serially in file order on the same state. Start fresh and run each case 32 times. For a four-call wave there are at most 24 possible orders.

A history passes exactly when **some** sequential order of the initial wave, followed by the entire suffix, produces all observed decisions and respects real time. If response i precedes invocation j, i must come first. Overlapping calls may linearize in either order. The suffix makes partial spending visible even where the grant count looks correct. For example, when four tenants compete for one account, each losing tenant must still be able to spend its permit on a fresh account.

histories.csv carries the adapter name, case, round (0 for sequential), the decision string in input order and two space-separated ordinal lists in that same order. For races their union is exactly 1 through 2w and each invocation precedes its own response. Suffix order is implicit. For sequential cases both lists are empty. Report how many histories had at least one actual overlap. A run without overlap provides sequential evidence only. Distinguish external serialization from native concurrency. Passing finitely many histories establishes no general linearizability proof.

The [independent checker](audit.py) enumerates orders, checks real-time precedence and replays the suffix. Its negative controls exercise double spending, incompatible real-time order, lost suffix capacity and all six directed partial-debit errors. It also accepts a legal reordered winner.

## 3. Twitter workload

Obtain the four March 2020 [Twitter cache samples](https://github.com/twitter/cache-trace/tree/1c503676d6972d4394a360e09162149a6c00f516/samples/2020Mar) at the indicated commit. Check their SHA-256 values before use. Attribution and license are in [the original protocol](PROTOCOL.md). These are cache requests. Tenant, account, policy and subsecond timing are experimental interpretations. There is no ground truth about production admissions or legitimate users.

1. Treat each input file as a separate universe. Include all one million rows exactly once. Split off the recorded second at the first comma and the five metadata fields at the last five commas. Use the complete key bytes as account and the client ID bytes as tenant. Ignore size, operation and TTL. No lossy decoding or case folding.
2. Assign independent zero-based dense IDs in order of first appearance **before sorting**. Preserve file order within each recorded second, then concatenate groups in ascending second order. Let s₀ be the minimum second. For row i of n in second s, starting at zero, use t = (s − s₀)S + floor(iS/n). Preserve gaps and boundary seconds. Use no clock jitter.
3. Use profiles below, resetting the adapter between profiles. A prefix is the first 1,024 rows **after scheduling the whole file**, with no respacing. Label prefix results separately.

| Profile | Clusters | Service rate / burst | Tenant rate / burst | Account rate / burst |
|---|---|---|---|---|
| initial | 001, 006 | 8000 / 800 | 16 / 4 | 1 / 1 |
| initial | 002 | 4000 / 400 | 16 / 4 | 1 / 1 |
| initial | 003 | 1000 / 100 | 16 / 4 | 1 / 1 |
| tight | all four | 500 / 50 | 1 / 1 | 1 / 1 |

The exact decision digest is the lowercase hexadecimal SHA-256 of one binary byte per decision (0x00 or 0x01), in offer order, with no separators, header or newline. The independent [Python reference](reference.py) uses raw keys and virtual finish times. In golden.csv the three Only counts refer to attempts where exactly that one dimension blocks the greedy approval. They exclude multi-cause refusals.

## 4. Scoring rules

Maintain two separate histories. The greedy reference charges all and only its own approvals. The safety audit tests each request against the implementation's prior approvals and charges only actual approvals, even if that makes a balance negative. Count each illegal grant once and disqualify the run if any occur. Record all rows before drawing conclusions.

* matching counts joint approvals. missed counts reference-only approvals and extra counts candidate-only approvals. A different legal approval does not itself imply overspending. Approval agreement is matching divided by reference, undefined at zero.
* eligibleDenied counts refusals when the candidate's own history allowed the request. repeatRefusals counts those where the same account's preceding eligible attempt was refused. Ineligible refusals leave the flag unchanged. An approval clears it.
* liveDebts counts non-full buckets after refill to the final time in the candidate audit. For a measured graph, bytesPerDebt equals reachable bytes divided by liveDebts. Use NA for unknown memory or zero denominator. Do not compare heap graph size with database or process RSS.
* The logical study makes no latency claim. A separately labeled paced run counts starts more than 100 µs after schedule and measures every completion relative to schedule, including refusals. See [timing and memory definitions](PROTOCOL.md).

## 5. Optional binary worker interface

A worker reads frames on standard input, writes one response per frame to standard output and logs only to standard error. Use big-endian unsigned integers. Reset all logical state on every frame. End cleanly on EOF between frames. Fail closed with a nonzero exit on any backend or framing failure. The fixture files themselves are sufficient for implementations without this transport.

| Frame part | Representation |
|---|---|
| Header | Eight u32 values in order, service rate, service burst, tenant rate, tenant burst, account rate, account burst, N, w |
| Offers | N records of u64 scheduled ns, u32 tenant and u32 account |
| Decisions | N bytes, exactly 0 or 1, in input order |
| Call intervals | w pairs of u32 invocation and u32 response ordinals, in input order |

N is positive. Width zero means entirely sequential, otherwise w is at most min(N, 8). The caller sends a complete frame before reading the reply. Flush the response before reading another header. Do not pass expected outcomes to the candidate. Use the supplied binary worker for Redis or Go, or set AB_WORKER to an absolute executable path for a third-party implementation.

## 6. Running the suite

For the archived results only, run `python3 audit.py` from the repository root. Python 3.10+ suffices. No database or trace download is needed. Regenerate the golden file independently with `bash fetch.sh twitter` and `python3 reference.py > out/golden.csv`, then compare it to golden.csv.

For a new full run use Bash, Linux, JDK 21, Go 1.27, Python 3.10+, curl, tar, sha256sum, cmp, redis-server and PostgreSQL 16 server tools (initdb, pg_ctl and postgres on PATH). Run as a non-root user. The scripts start fresh password-protected loopback services on temporary ports. No external database credentials or existing tables are needed. The scripts remove those services and temporary data on exit. Hardware, version pins and backend scope are in [RESULTS.md](RESULTS.md).

```bash
bash v02.sh check   # build, vectors, concurrency and audit
bash v02.sh all     # also regenerate digests and run the Twitter matrix
python3 audit.py out
```

By default go-pg uses the 1,024-row prefix per combination. Set `PG_ROWS=1000000` for full native PostgreSQL replay. Plan for eight million durable command receipts, significant WAL and much longer runtime. The PostgreSQL path is never silently replaced by a local implementation.

To plug in another worker, build with `bash fetch.sh && bash build.sh full` and run the following. The external study command expects exact semantics.

```bash
export AB_WORKER=/absolute/path/to/your-worker
java -cp 'out/classes:out/lib/*' bench.Conformance external > out/your-histories.csv
python3 audit.py --external out/your-histories.csv
bash study.sh external > out/your-twitter.csv
```
