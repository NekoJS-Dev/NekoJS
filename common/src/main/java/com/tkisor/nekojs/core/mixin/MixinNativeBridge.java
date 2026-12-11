package com.tkisor.nekojs.core.mixin;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Early-load ABI: JDK-only, nullable, and never creates the script runtime. */
public final class MixinNativeBridge {
    public static final int ABI = 1;
    private static final int MAX_REPORTED_FAILURES = 64;
    private static final Set<String> REPORTED_FAILURES = ConcurrentHashMap.newKeySet();
    private static volatile Lease current;
    private MixinNativeBridge() {}
    public interface Sink {
        boolean enabled(String plan, String id);
        Decision invoke(String plan, String id, Object self, Object[] args, Object original);
    }
    public record Decision(boolean changed, Object value) {
        public static final Decision PASS = new Decision(false, null);
    }
    public static final class Lease implements AutoCloseable {
        private final Sink sink;
        private Lease(Sink sink) { this.sink = sink; }
        @Override public void close() {
            synchronized (MixinNativeBridge.class) { if (current == this) current = null; }
        }
    }
    public static synchronized Lease attach(Sink sink) {
        if (sink == null || current != null) throw new IllegalStateException("[NEKO-4091] Native bridge already owned or sink missing");
        REPORTED_FAILURES.clear();
        return current = new Lease(sink);
    }
    public static boolean enabled(String plan, String id) {
        Lease lease = current;
        try { return lease != null && lease.sink.enabled(plan, id); }
        catch (RuntimeException | LinkageError failure) {
            reportFailure("enabled", id, failure);
            return false;
        }
    }
    public static Decision invoke(String plan, String id, Object self, Object[] args, Object original) {
        Lease lease = current;
        try {
            Decision decision = lease == null ? Decision.PASS : lease.sink.invoke(plan, id, self, args, original);
            return decision == null ? Decision.PASS : decision;
        } catch (RuntimeException | LinkageError failure) {
            reportFailure("invoke", id, failure);
            return Decision.PASS;
        }
    }
    private static void reportFailure(String phase, String id, Throwable failure) {
        try {
            String key = phase + ":" + id + ":" + failure.getClass().getName();
            if (REPORTED_FAILURES.size() < MAX_REPORTED_FAILURES && REPORTED_FAILURES.add(key)) {
                System.err.println("[NEKO-4092] Mixin native bridge " + phase + " failed for hook=" + id
                        + " (" + failure.getClass().getName() + ": " + failure.getMessage() + ")");
            }
        } catch (Throwable ignored) {
            // Never allow diagnostic reporting to disrupt fail-open bridge semantics.
        }
    }
}
