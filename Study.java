package bench;

import java.security.MessageDigest;
import java.util.*;

public final class Study {
    static final String[] TRACES={"cluster001","cluster002","cluster003","cluster006"};
    static Workload prefix(Workload w, int n) {
        if(n==w.size()) return w;
        if(n<1 || n>w.size()) throw new IllegalArgumentException("prefix");
        return new Workload(w.name(),w.policy(),Arrays.copyOf(w.time(),n),
            Arrays.copyOf(w.tenant(),n),Arrays.copyOf(w.account(),n),w.tenants(),w.accounts());
    }
    static void measure(Workload w, String profile, String name, Worker external) throws Exception {
        byte[] bits;
        long bytes=-1;
        if(external!=null) {
            bits=external.execute(w,0).bits();
        } else {
            var gate=Replay.factory(name).open(w.policy(),w.tenants(),w.accounts());
            bits=new byte[w.size()];
            for(int i=0;i<bits.length;i++)
                if(gate.admit(w.time()[i],w.tenant()[i],w.account()[i])) bits[i]=1;
            bytes=Footprint.measure(gate);
        }
        var s=new Replay.Score(w);
        for(int i=0;i<bits.length;i++) s.accept(w.time()[i],w.tenant()[i],w.account()[i],bits[i]==1);
        long debts=s.shadow.debts(w.time()[bits.length-1]);
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bits));
        System.out.println(String.join(",",w.name(),profile,name,Integer.toString(bits.length),
            s.reference+","+s.granted+","+s.matching+","+s.missed+","+s.extra,
            s.unsafe+","+s.eligibleDenied+","+s.repeat,debts+","+(bytes<0?"NA":bytes),
            bytes<0||debts==0?"NA":String.format(Locale.ROOT,"%.2f",(double)bytes/debts),hash));
        if (s.unsafe!=0 || (!name.equals("ratebraid") && !name.startsWith("ratebraid-") && (s.missed!=0||s.extra!=0)))
            throw new AssertionError(name+" failed "+w.name()+" "+profile);
    }

    public static void main(String[] args) throws Exception {
        System.out.println("trace,profile,adapter,offered,reference,granted,matching,missed,extra,unsafe,eligibleDenied,repeatRefusals,liveDebts,bytes,bytesPerDebt,decisionSHA256");
        if(Arrays.equals(args,new String[]{"repeat006"})) {
            var w=Workload.load("cluster006");
            if(w.size()!=1000000) throw new AssertionError("require whole sample");
            for(int i=0;i<4;i++) measure(w,"initial","ratebraid",null);
            return;
        }
        for(String trace:TRACES) {
            var original=Workload.load(trace);
            if(original.size()!=1000000) throw new AssertionError("require whole sample");
            for(String profile:List.of("initial","tight")) {
                var w=profile.equals("initial")?original:new Workload(trace,Workload.policy(500,50,1,1),
                    original.time(),original.tenant(),original.account(),original.tenants(),original.accounts());
                for(String name:args) {
                    if(Worker.EXTERNAL.contains(name)) {
                        try(var worker=new Worker(name)) {
                            int n=name.equals("go-pg")?Integer.getInteger("pgRows",1024):w.size();
                            measure(prefix(w,n),profile,name,worker);
                        }
                    } else measure(w,profile,name,null);
                }
            }
        }
    }
}
