package bench;

import bench.Limiter.Budget;
import bench.Limiter.Policy;
import static bench.Limiter.SECOND;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

record Workload(String name, Policy policy, long[] time, int[] tenant, int[] account,
                int tenants, int accounts) {
    int size() { return time.length; }

    static Policy policy(int rate, int burst, int perTenant, int tenantBurst) {
        return new Policy(new Budget(rate, burst), new Budget(perTenant, tenantBurst), new Budget(1, 1));
    }
    static Workload load(String name) throws IOException {
        if (name.startsWith("cluster") || name.equals("custom")) {
            int rate = switch (name) {
                case "cluster001", "cluster006" -> 8000;
                case "cluster002" -> 4000;
                case "cluster003" -> 1000;
                default -> Integer.getInteger("service", 8000);
            };
            rate = Integer.getInteger("service", rate);
            var p = policy(rate, Integer.getInteger("burst", Math.max(1, rate / 10)),
                           Integer.getInteger("tenant", 16), Integer.getInteger("tenantBurst", 4));
            Path path = Path.of(System.getProperty("trace", "inputs/twitter/samples/2020Mar/" + name));
            try (var reader = Files.newBufferedReader(path, StandardCharsets.ISO_8859_1)) {
                return twitter(name, reader, p);
            }
        }
        return synthetic(name);
    }

    static Workload twitter(String name, BufferedReader in, Policy p) throws IOException {
        var tenants = new HashMap<String,Integer>();
        var accounts = new HashMap<String,Integer>();
        int n = 0;
        var counts = new TreeMap<Long,Integer>();
        long[] t = new long[16384];
        int[] u = new int[t.length], a = new int[t.length];
        String row;
        while ((row = in.readLine()) != null) {
            // Split from the right. Commas can be part of the key.
            int left = row.indexOf(',');
            int ttl = row.lastIndexOf(',');
            int op = row.lastIndexOf(',', ttl - 1);
            int client = row.lastIndexOf(',', op - 1);
            int value = row.lastIndexOf(',', client - 1);
            int keyEnd = row.lastIndexOf(',', value - 1);
            if (left < 1 || keyEnd <= left + 1 || op <= client + 1 || ttl <= op + 1 ||
                ttl == row.length() - 1) throw new IOException("Bad row " + (n + 1));
            long s = Long.parseLong(row.substring(0, left));
            if (s < 0) throw new IOException("Negative time at row " + (n + 1));
            counts.merge(s, 1, Integer::sum);
            if (n == t.length) {
                t = Arrays.copyOf(t, n * 2);
                a = Arrays.copyOf(a, n * 2);
                u = Arrays.copyOf(u, n * 2);
            }
            t[n] = s;
            u[n] = tenants.computeIfAbsent(row.substring(client+1, op), k -> tenants.size());
            a[n] = accounts.computeIfAbsent(row.substring(left+1, keyEnd), k -> accounts.size());
            n++;
        }
        if (n == 0) throw new IOException("Empty trace");
        // Source files can go backwards in time. Stable counting sort by second.
        var next = new HashMap<Long,Integer>();
        long[] times = new long[n];
        int[] sortedU = new int[n], sortedA = new int[n];
        int offset = 0;
        for (var e : counts.entrySet()) {
            next.put(e.getKey(), offset);
            spread(times, offset, offset + e.getValue(), e.getKey() - counts.firstKey());
            offset += e.getValue();
        }
        for (int i=0; i<n; i++) {
            int pos = next.compute(t[i], (k,v) -> v + 1) - 1;
            sortedU[pos] = u[i];
            sortedA[pos] = a[i];
        }
        return new Workload(name, p, times, sortedU, sortedA, tenants.size(), accounts.size());
    }

    private static void spread(long[] t, int start, int end, long second) {
        long base = Math.multiplyExact(second, SECOND);
        for (int i = start; i < end; i++)
            t[i] = Math.addExact(base, (i-start) * SECOND / (end-start));
    }

    static Workload synthetic(String name) {
        int n = 100_000;
        long[] t = new long[n];
        int[] u = new int[n], a = new int[n];
        Policy p = switch (name) {
            case "churn", "returning" -> policy(125000, 12500, 2000, 256);
            case "flash" -> policy(50000, 5000, 2000, 256);
            case "hot-route" -> policy(10000, 1000, 2000, 256);
            case "stock" -> policy(1, 500, 2000, 256);
            default -> throw new IllegalArgumentException(name);
        };
        for (int i=0; i<n; i++) {
            int j = name.equals("returning") ? i % (n / 2) : i;
            t[i] = switch (name) {
                case "flash" -> i < 10000 ? i*50000L : 500000000L + (i-10000)*1000L;
                case "returning" -> (i < n/2 ? 0 : SECOND) + j*10000L;
                default -> i*10000L;
            };
            a[i] = name.equals("stock") ? i / 2 : j;
            u[i] = a[i] % 128;
        }
        return new Workload(name, p, t, u, a, 128, Arrays.stream(a).max().orElseThrow()+1);
    }
}
