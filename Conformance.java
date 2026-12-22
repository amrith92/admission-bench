package bench;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

public final class Conformance {
    record Case(Workload w, int width, String expected) {}
    static List<Case> read(String path, boolean race) throws Exception {
        var groups=new LinkedHashMap<String,List<String[]>>();
        var lines=Files.readAllLines(Path.of(path));
        for(String line:lines.subList(1,lines.size())) {
            var cells=line.split(",",-1);
            if(cells.length!=11) throw new IllegalArgumentException(line);
            groups.computeIfAbsent(cells[0],k->new ArrayList<>()).add(cells);
        }
        var cases=new ArrayList<Case>();
        for(var entry:groups.entrySet()) {
            var rows=entry.getValue();
            int n=rows.size();
            var r=Arrays.stream(rows.getFirst(),1,7).mapToInt(Integer::parseInt).toArray();
            var p=new Limiter.Policy(new Limiter.Budget(r[0],r[1]),new Limiter.Budget(r[2],r[3]),
                                     new Limiter.Budget(r[4],r[5]));
            int width=race?Integer.parseInt(rows.getFirst()[10]):0;
            int[] u=new int[n], a=new int[n];
            long[] times=new long[n];
            StringBuilder expected=new StringBuilder();
            for(int i=0;i<n;i++) {
                var x=rows.get(i);
                if(!Arrays.equals(rows.getFirst(),1,7,x,1,7) || (race && Integer.parseInt(x[10])!=width))
                    throw new IllegalArgumentException();
                times[i]=Long.parseLong(x[7]);
                u[i]=Integer.parseInt(x[8]); a[i]=Integer.parseInt(x[9]);
                if(!race) expected.append(x[10]);
            }
            var w=new Workload(entry.getKey(),p,times,u,a,Arrays.stream(u).max().orElseThrow()+1,
                             Arrays.stream(a).max().orElseThrow()+1);
            cases.add(new Case(w,width,expected.toString()));
        }
        return cases;
    }
    static byte call(Limiter l, Workload w, int i) {
        return (byte)(l.admit(w.time()[i],w.tenant()[i],w.account()[i])?1:0);
    }
    static Worker.Result local(String name, Case c, ExecutorService pool) throws Exception {
        Workload w=c.w;
        var gate=Replay.factory(name).open(w.policy(),w.tenants(),w.accounts());
        int width=c.width;
        int[] start=new int[width],end=new int[width];
        var clock=new AtomicInteger();
        byte[] bits=new byte[w.size()];
        if(width>0) {
            var ready=new CyclicBarrier(width);
            List<Future<?>> futures=new ArrayList<>();
            for(int j=0;j<width;j++) {
                int i=j;
                // Share one ledger, never one mutable transaction workspace.
                Limiter caller=gate instanceof Ratebraid rb?rb.caller():gate;
                futures.add(pool.submit(()->{
                    ready.await(15,TimeUnit.SECONDS);
                    start[i]=clock.incrementAndGet();
                    if(gate instanceof Ratebraid) bits[i]=call(caller,w,i);
                    else synchronized(gate) { bits[i]=call(caller,w,i); }
                    end[i]=clock.incrementAndGet();
                    return null;
                }));
            }
            for(var f:futures) f.get(20,TimeUnit.SECONDS);
        }
        for(int i=width;i<w.size();i++) bits[i]=call(gate,w,i);
        return new Worker.Result(bits,start,end);
    }
    static String orders(int[] seq) {
        return Arrays.stream(seq).mapToObj(Integer::toString).collect(Collectors.joining(" "));
    }
    public static void main(String[] args) throws Exception {
        var vectors=read("vectors.csv",false);
        var races=read("races.csv",true);
        int rounds=Integer.getInteger("rounds",32);
        System.out.println("adapter,case,round,bits,invocations,responses");
        try(var pool=Executors.newFixedThreadPool(8)) {
            for(String name:args) {
                try(var worker=Worker.EXTERNAL.contains(name)?new Worker(name):null) {
                    for(int round=0;round<=rounds;round++) {
                        for(Case c:round==0?vectors:races) {
                            Worker.Result result=worker==null?local(name,c,pool):worker.execute(c.w,c.width);
                            var bits=new StringBuilder();
                            for(byte b:result.bits()) bits.append(b);
                            System.out.println(String.join(",",name,c.w.name(),Integer.toString(round),
                                bits,orders(result.starts()),orders(result.ends())));
                            if(round==0 && !bits.toString().equals(c.expected))
                                throw new AssertionError(name+" "+c.w.name()+" got "+bits+" expected "+c.expected);
                        }
                    }
                }
            }
        }
    }
}
