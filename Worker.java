package bench;

import java.io.*;
import java.util.Set;
import java.util.concurrent.TimeUnit;

final class Worker implements AutoCloseable {
    static final Set<String> EXTERNAL = Set.of("go-transition","go-pg","redis","external");
    private final Process child;
    private final DataInputStream in;
    private final DataOutputStream out;

    Worker(String name) throws IOException {
        if (!EXTERNAL.contains(name)) throw new IllegalArgumentException(name);
        ProcessBuilder builder;
        if (name.equals("external")) {
            String command=System.getenv("AB_WORKER");
            if(command==null || command.isBlank()) throw new IllegalArgumentException("set AB_WORKER");
            builder=new ProcessBuilder(command);
        } else builder=new ProcessBuilder("out/adapter",name);
        child=builder.redirectError(ProcessBuilder.Redirect.INHERIT).start();
        in = new DataInputStream(new BufferedInputStream(child.getInputStream(),1<<20));
        out = new DataOutputStream(new BufferedOutputStream(child.getOutputStream(),1<<20));
    }
    record Result(byte[] bits, int[] starts, int[] ends) {}
    Result execute(Workload w, int width) throws IOException {
        var p = w.policy();
        for (var b : new Limiter.Budget[]{p.service(),p.tenant(),p.account()}) {
            out.writeInt(b.rate());
            out.writeInt(b.burst());
        }
        out.writeInt(w.size());
        out.writeInt(width);
        for (int i=0;i<w.size();i++) {
            out.writeLong(w.time()[i]);
            out.writeInt(w.tenant()[i]);
            out.writeInt(w.account()[i]);
        }
        out.flush();
        byte[] bits = new byte[w.size()];
        in.readFully(bits);
        for (byte b : bits) if (b!=0 && b!=1) throw new IOException("invalid decision");
        int[] starts = new int[width], ends = new int[width];
        for (int i=0;i<width;i++) {
            starts[i]=in.readInt();
            ends[i]=in.readInt();
        }
        return new Result(bits,starts,ends);
    }
    public void close() throws Exception {
        try {
            out.close();
            if (!child.waitFor(30,TimeUnit.SECONDS) || child.exitValue()!=0 || in.read()!=-1)
                throw new IOException("worker failed or sent unexpected output");
        } finally {
            child.destroyForcibly();
            in.close();
        }
    }
}
