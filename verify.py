"""Validate a complete comparison. Report failed candidates without deleting rows."""
import csv
import sys
from collections import defaultdict

def validate(path):
    with open(path, newline="") as stream:
        rows = list(csv.DictReader(stream))
    if not rows:
        raise ValueError(f"{path}: no rows")
    groups = defaultdict(dict)
    for row in rows:
        name, trace = row["adapter"], row["trace"]
        if name in groups[trace]:
            raise ValueError(f"{trace}: duplicate {name}")
        groups[trace][name] = row
        if int(row['matching']) + int(row['missed']) != int(row['reference']):
            raise ValueError(f"{trace}: bad reference accounting")
        if int(row['matching']) + int(row['extra']) != int(row['granted']):
            raise ValueError(f"{trace}: bad grant accounting")
        if int(row['unsafe']):
            raise ValueError(f"{trace}: {name} unsafe")
        if name in ('exact', 'dense', 'bucket') and any(int(row[k]) for k in ('missed','extra','eligibleDenied')):
            raise ValueError(f"{trace}: {name} diverged")
        if row['mode'] == 'paced':
            if not 0 <= int(row['lateStarts']) <= int(row['offered']):
                raise ValueError(f"{trace}: invalid late count")
            latencies = [int(row[k]) for k in ('p50Ns','p99Ns','p999Ns','maxNs')]
            if latencies != sorted(latencies) or latencies[0] < 0:
                raise ValueError(f"{trace}: invalid latencies")
    for trace, group in groups.items():
        if not {'exact','dense','bucket','ratebraid'} <= group.keys():
            raise ValueError(f"{trace}: missing adapter")
        for k in list(rows[0])[2:16]:
            if len({r[k] for r in group.values()}) != 1:
                raise ValueError(f"{trace}: inconsistent {k}")
    print(path, len(rows), 'rows passed')

for path in sys.argv[1:]:
    validate(path)
