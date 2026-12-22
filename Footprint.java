package bench;

import java.lang.instrument.Instrumentation;
import java.lang.reflect.*;
import java.util.*;

/** End-of-run reachable on-heap bytes, excluding statics and VM infrastructure. */
public final class Footprint {
    private static Instrumentation agent;
    public static void premain(String args, Instrumentation instrumentation) { agent = instrumentation; }

    static long measure(Limiter limiter) throws IllegalAccessException {
        if (agent == null) return limiter.bytes();
        var seen = new IdentityHashMap<Object,Boolean>();
        var fields = new HashMap<Class<?>,List<Field>>();
        var todo = new ArrayDeque<Object>();
        todo.push(limiter);
        long bytes = 0;
        while (!todo.isEmpty()) {
            Object o = todo.pop();
            if (o instanceof Class<?> || o instanceof ClassLoader || o instanceof Thread ||
                seen.put(o, Boolean.TRUE) != null) continue;
            bytes += agent.getObjectSize(o);
            if (o instanceof Object[] array) {
                for (Object x : array) if (x != null) todo.push(x);
            } else if (!o.getClass().isArray()) {
                for (var field : fields.computeIfAbsent(o.getClass(), Footprint::references)) {
                    Object x = field.get(o);
                    if (x != null) todo.push(x);
                }
            }
        }
        return bytes;
    }
    private static List<Field> references(Class<?> type) {
        var list = new ArrayList<Field>();
        for (var c=type; c!=null; c=c.getSuperclass()) {
            if (c == java.lang.ref.Reference.class) break;
            for (var f : c.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.getType().isPrimitive()) continue;
                f.setAccessible(true);
                list.add(f);
            }
        }
        return list;
    }
}
