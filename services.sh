#!/usr/bin/env bash
# Invoke as bash services.sh COMMAND [ARGS...]. Only private, disposable loopback servers.
set -euo pipefail
d=$(mktemp -d /tmp/ab.XXXXXXXX)
export AB_DIR="$d"
cleanup() {
  if [[ -f "$d/pg/postmaster.pid" ]]; then pg_ctl -D "$d/pg" -m fast -w stop >&2 || return; fi
  if [[ -n ${redis_pid:-} ]]; then kill "$redis_pid" 2>/dev/null || true; wait "$redis_pid" || true; fi
  rm -rf "$d"
}
trap cleanup EXIT
read -r AB_PG AB_REDIS < <(python3 - <<'PORTS'
import socket
s = [socket.socket() for _ in range(2)]
for x in s: x.bind(('127.0.0.1', 0))
print(*(x.getsockname()[1] for x in s))
PORTS
)
export AB_PG AB_REDIS
python3 -c "import secrets; print(secrets.token_hex(24))" > "$d/password"
initdb -U bench -A scram-sha-256 --pwfile="$d/password" --no-locale -E UTF8 -D "$d/pg" > "$d/init.log"
pg_ctl -D "$d/pg" -l "$d/pg.log" -o "-p $AB_PG -h 127.0.0.1 -c unix_socket_directories=''" -w start >&2 || { cat "$d/pg.log" >&2; exit 1; }
echo "requirepass $(cat "$d/password")" > "$d/redis.conf"
redis-server "$d/redis.conf" --port "$AB_REDIS" --bind 127.0.0.1 --dir "$d" \
  --save "" --appendonly no --maxmemory-policy noeviction > "$d/redis.log" 2>&1 &
redis_pid=$!
for i in {1..100}; do grep -q 'Ready to accept' "$d/redis.log" && break; sleep 0.05; done
grep -q 'Ready to accept' "$d/redis.log"
"$@"
