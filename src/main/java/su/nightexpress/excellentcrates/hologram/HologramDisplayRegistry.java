package su.nightexpress.excellentcrates.hologram;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import su.nightexpress.excellentcrates.hologram.entity.FakeDisplay;
import su.nightexpress.excellentcrates.util.pos.WorldPos;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

/**
 * Owns every mutable lifecycle token of the crate holograms: the per-crate {@link FakeDisplay}
 * instances, their crate generations, the per-block region epochs and the plugin session token.
 *
 * <p>Every hook that removes, unloads or shuts something down advances the matching token, so
 * region/global/entity tasks that captured an older token can never install, spawn or re-render
 * a display that was already discarded. The class performs no Bukkit access and is therefore
 * unit-testable without a server.
 */
public final class HologramDisplayRegistry {

    private final Map<String, FakeDisplay> displays;
    private final Map<String, AtomicLong> generations;
    private final Map<WorldPos, AtomicLong> regionEpochs;
    private final AtomicLong session;

    /**
     * Guards install, discard and shutdown together with the generation/session checks they make.
     * Because "advance the generation" and "drop the display" happen under this one monitor, an
     * install can no longer interleave between them: a discard either runs completely before the
     * install (which then observes a stale generation) or completely after it (and then removes
     * that very display). Holding it across the session bump also makes a post-shutdown install
     * impossible, because the install re-reads the session under the same monitor.
     */
    private final Object lifecycleLock;

    public HologramDisplayRegistry() {
        this.displays = new ConcurrentHashMap<>();
        this.generations = new ConcurrentHashMap<>();
        this.regionEpochs = new ConcurrentHashMap<>();
        this.session = new AtomicLong();
        this.lifecycleLock = new Object();
    }

    private long advance(@NotNull String crateId) {
        return this.generations.computeIfAbsent(crateId, id -> new AtomicLong()).incrementAndGet();
    }

    /** Returns the plugin session token; it changes on shutdown so queued work becomes inert. */
    public long session() {
        return this.session.get();
    }

    public boolean isSessionCurrent(long session) {
        return this.session.get() == session;
    }

    /** Returns the current lifecycle generation of the crate, creating it on first use. */
    public long capture(@NotNull String crateId) {
        return this.generations.computeIfAbsent(crateId, id -> new AtomicLong()).get();
    }

    public boolean isCurrent(@NotNull String crateId, long generation) {
        AtomicLong current = this.generations.get(crateId);
        return current != null && current.get() == generation;
    }

    @Nullable
    public FakeDisplay get(@NotNull String crateId) {
        return this.displays.get(crateId);
    }

    /** Identity snapshot of all live displays. */
    @NotNull
    public Set<FakeDisplay> getDisplays() {
        return new HashSet<>(this.displays.values());
    }

    /**
     * Returns the region epoch of one crate block, creating it on first use. Chunk/world unload
     * advances it so a region task that was queued for that block aborts instead of rebuilding it.
     */
    public long captureRegion(@NotNull WorldPos blockPos) {
        return this.regionEpochs.computeIfAbsent(blockPos, pos -> new AtomicLong()).get();
    }

    public boolean isRegionCurrent(@NotNull WorldPos blockPos, long epoch) {
        AtomicLong current = this.regionEpochs.get(blockPos);
        return current != null && current.get() == epoch;
    }

    public void invalidateRegion(@NotNull WorldPos blockPos) {
        this.regionEpochs.computeIfAbsent(blockPos, pos -> new AtomicLong()).incrementAndGet();
    }

    /**
     * Advances the epoch of every captured block that matches the filter.
     *
     * <p>Region tokens are tracked per block, not per group, so this also covers positions whose
     * region task has not created a {@link su.nightexpress.excellentcrates.hologram.entity.FakeEntityGroup}
     * yet. Entries are never removed: dropping a token would make a later capture reuse the epoch
     * an older queued task still holds.
     *
     * @return the number of invalidated block tokens.
     */
    public int invalidateRegions(@NotNull Predicate<WorldPos> filter) {
        int invalidated = 0;

        for (Map.Entry<WorldPos, AtomicLong> entry : this.regionEpochs.entrySet()) {
            if (!filter.test(entry.getKey())) continue;

            entry.getValue().incrementAndGet();
            invalidated++;
        }

        return invalidated;
    }

    /** Chunk unload: invalidates every captured block of that chunk, grouped or not. */
    public int invalidateChunk(@NotNull String worldName, int chunkX, int chunkZ) {
        return this.invalidateRegions(pos -> pos.getWorldName().equals(worldName)
            && (pos.getX() >> 4) == chunkX
            && (pos.getZ() >> 4) == chunkZ);
    }

    /** World unload: invalidates every captured block of that world, grouped or not. */
    public int invalidateWorld(@NotNull String worldName) {
        return this.invalidateRegions(pos -> pos.getWorldName().equals(worldName));
    }

    /**
     * Installs the candidate display unless the session or the crate generation was discarded
     * meanwhile. Validation and insertion happen under one monitor together with
     * {@link #discard(String)} / {@link #discardAll()}, so an install can never be rolled back out
     * of a display that a newer pass already owns, and a shutdown can never be followed by a
     * resurrected display.
     *
     * @return the live display (existing or freshly installed), or {@code null} when the caller's
     * session/generation is stale.
     */
    @Nullable
    public FakeDisplay putIfAbsentCurrent(@NotNull String crateId, long session, long generation,
                                          @NotNull FakeDisplay candidate) {
        synchronized (this.lifecycleLock) {
            if (!this.isSessionCurrent(session)) return null;
            if (!this.isCurrent(crateId, generation)) return null;

            FakeDisplay existing = this.displays.putIfAbsent(crateId, candidate);

            return existing == null ? candidate : existing;
        }
    }

    /**
     * Removes the crate display and invalidates its generation in one atomic step.
     *
     * @return the removed display, or {@code null} when there was none.
     */
    @Nullable
    public FakeDisplay discard(@NotNull String crateId) {
        synchronized (this.lifecycleLock) {
            this.advance(crateId);

            return this.displays.remove(crateId);
        }
    }

    /**
     * Removes the given display instance wherever it is registered, invalidating each owning crate.
     *
     * @return {@code true} when the instance was still registered.
     */
    public boolean discard(@NotNull FakeDisplay display) {
        synchronized (this.lifecycleLock) {
            boolean removed = false;

            for (Map.Entry<String, FakeDisplay> entry : this.displays.entrySet()) {
                if (entry.getValue() != display) continue;

                this.advance(entry.getKey());
                // Identity-checked removal keeps a replacement installed by a newer pass intact.
                removed |= this.displays.remove(entry.getKey(), display);
            }

            return removed;
        }
    }

    /**
     * Plugin disable path: advances the session token and drops every display, generation and
     * region epoch under one monitor. Queued work observes the stale session and aborts, and a
     * concurrent install either completes before the clear (and is dropped by it) or sees the
     * stale session afterwards, so no display can resurrect after shutdown.
     *
     * @return the displays that were registered, so the caller can release their viewer references.
     */
    @NotNull
    public Set<FakeDisplay> discardAll() {
        synchronized (this.lifecycleLock) {
            Set<FakeDisplay> removed = new HashSet<>(this.displays.values());

            this.session.incrementAndGet();
            this.displays.clear();
            this.generations.clear();
            this.regionEpochs.clear();

            return removed;
        }
    }

    public boolean isEmpty() {
        return this.displays.isEmpty();
    }
}
