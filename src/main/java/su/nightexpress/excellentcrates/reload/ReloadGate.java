package su.nightexpress.excellentcrates.reload;

import java.util.function.BooleanSupplier;

/** Non-blocking lifecycle barrier. Never holds a monitor while running Bukkit/user code. */
public final class ReloadGate {
    public enum State { RUNNING, DRAINING, FROZEN, FAILED, STOPPED }

    private State state = State.RUNNING;
    private long generation;
    private int active;

    public synchronized State state() { return this.state; }
    public synchronized long generation() { return this.generation; }
    public synchronized boolean acceptsNewOperations() { return this.state == State.RUNNING; }

    public synchronized boolean request() {
        if (this.state != State.RUNNING) return false;
        this.state = State.DRAINING;
        return true;
    }

    public synchronized boolean freeze() {
        if (this.state != State.DRAINING || this.active != 0) return false;
        this.state = State.FROZEN;
        return true;
    }

    public synchronized void resume() {
        if (this.state == State.DRAINING || this.state == State.FROZEN) this.state = State.RUNNING;
    }

    /** Invalidate queued work before constructing the next generation, while still frozen. */
    public synchronized void advance() {
        if (this.state != State.FROZEN || this.active != 0) throw new IllegalStateException("Reload barrier is not drained");
        this.generation++;
    }

    public synchronized void fail() { this.state = State.FAILED; }
    public synchronized void stop() { this.state = State.STOPPED; this.generation++; }

    public boolean run(long expected, Runnable action) {
        return this.call(expected, () -> { action.run(); return true; });
    }
    public boolean runNew(long expected, Runnable action) {
        return this.call(expected, false, () -> { action.run(); return true; });
    }

    public synchronized Pending pending(long expected, Runnable action) {
        if (expected != this.generation || (this.state != State.RUNNING && this.state != State.DRAINING)) return null;
        this.active++;
        return new Pending(action);
    }

    public final class Pending implements Runnable {
        private final Runnable action;
        private final java.util.concurrent.atomic.AtomicBoolean claimed = new java.util.concurrent.atomic.AtomicBoolean();
        private Pending(Runnable action) { this.action = action; }
        @Override public void run() {
            if (!this.claimed.compareAndSet(false, true)) return;
            try { this.action.run(); }
            finally { synchronized (ReloadGate.this) { active--; } }
        }
        public void retire() {
            if (this.claimed.compareAndSet(false, true)) synchronized (ReloadGate.this) { active--; }
        }
    }

    public boolean call(long expected, BooleanSupplier action) {
        return this.call(expected, true, action);
    }

    private boolean call(long expected, boolean allowDraining, BooleanSupplier action) {
        synchronized (this) {
            if (expected != this.generation || (this.state != State.RUNNING && !(allowDraining && this.state == State.DRAINING))) return false;
            this.active++;
        }
        try { return action.getAsBoolean(); }
        finally { synchronized (this) { this.active--; } }
    }

    public Runnable guard(Runnable action) {
        long expected = this.generation();
        return () -> this.run(expected, action);
    }
}
