package su.nightexpress.excellentcrates.hologram.entity;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import su.nightexpress.excellentcrates.util.pos.WorldPos;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * Holds the fake entities of one crate block together with the players that currently see them.
 *
 * <p>All viewer bookkeeping is guarded by the group monitor so that a per-player packet task can
 * decide "may I still spawn/update?" atomically against retirement, disabling, newer update
 * passes and a per-viewer revocation (player quit). The per-viewer epoch makes the quit path
 * precise: revoking one player invalidates only that player's queued work instead of cancelling
 * the whole group. Every method below only touches in-memory state; no Bukkit/world access
 * happens here, which keeps the lifecycle rules unit-testable.
 */
public class FakeEntityGroup {

    private final WorldPos blockPos;
    private final List<FakeEntity> entities;
    private final Map<UUID, Player> humanViewers;
    private final Map<UUID, Long> viewerEpochs;
    private final AtomicLong updateRevision;

    private long viewerEpochSequence;

    /**
     * Token of the pending destroy batch. Eviction hands it to the delayed destroy task, and any
     * later re-enable or successful claim advances it, so a destroy queued before a re-enable can
     * no longer remove the entities that the re-enable just spawned for the same ids.
     */
    private long destroyEpoch;

    private volatile boolean disabled;
    private volatile boolean retired;

    public FakeEntityGroup(@NotNull WorldPos blockPos) {
        this.blockPos = blockPos;
        this.entities = new CopyOnWriteArrayList<>();
        this.humanViewers = new ConcurrentHashMap<>();
        this.viewerEpochs = new ConcurrentHashMap<>();
        this.updateRevision = new AtomicLong();
        this.disabled = false;
        this.retired = false;
    }

    /** Result of one render pass: the viewers known at pass start, their epochs and the epoch it owns. */
    public record ViewerPass(@NotNull Map<UUID, Player> viewers, @NotNull Map<UUID, Long> viewerEpochs,
                             long revision) {

        /** The token a per-player task must present to still be allowed to send packets. */
        public long epochOf(@NotNull UUID viewerId) {
            return this.viewerEpochs.getOrDefault(viewerId, 0L);
        }
    }

    /** Result of a non-terminal eviction: released viewers plus the token of the destroy it may send. */
    public record Eviction(@NotNull Map<UUID, Player> released, long destroyToken) {
    }

    public synchronized void addViewer(@NotNull Player player) {
        if (this.retired || this.disabled) return;

        this.humanViewers.put(player.getUniqueId(), player);
    }

    /**
     * Adds or refreshes a viewer reference; returns true only when it was not already tracked.
     * Retired or disabled groups never accept viewers again, so a stale task cannot resurrect them.
     */
    public synchronized boolean addViewerIfAbsent(@NotNull Player player) {
        if (this.retired || this.disabled) return false;

        return this.humanViewers.put(player.getUniqueId(), player) == null;
    }

    /**
     * Removes the viewer only while this very instance owns the entry. A reconnected player is a
     * different {@link Player} object under the same UUID, so a stale instance must never drop the
     * viewer slot of the new one.
     */
    public synchronized boolean removeViewer(@NotNull Player player) {
        UUID viewerId = player.getUniqueId();
        if (this.humanViewers.get(viewerId) != player) return false;

        return this.humanViewers.remove(viewerId) != null;
    }

    public synchronized boolean removeViewer(@NotNull UUID viewerId) {
        return this.humanViewers.remove(viewerId) != null;
    }

    public boolean isViewer(@NotNull Player player) {
        return this.isViewer(player.getUniqueId());
    }

    public synchronized boolean isViewer(@NotNull UUID viewerId) {
        return this.humanViewers.containsKey(viewerId);
    }

    /** Current revocation token of a viewer; {@code 0} means "never revoked". */
    public synchronized long viewerEpoch(@NotNull UUID viewerId) {
        return this.viewerEpochs.getOrDefault(viewerId, 0L);
    }

    /**
     * Drops one viewer and advances only that viewer's epoch, so a task already queued for the
     * player becomes inert while work for the other viewers of the same group stays valid.
     * Used for player quit: no packet may be sent because the entity scheduler is retiring.
     *
     * <p>Instance aware: when the tracked viewer is another {@link Player} object (the player
     * reconnected and claimed the group again), this call is a no-op and the new instance keeps
     * both its viewer entry and its epoch.
     */
    public synchronized boolean revokeViewer(@NotNull Player player) {
        UUID viewerId = player.getUniqueId();
        if (this.humanViewers.get(viewerId) != player) return false;

        this.viewerEpochs.put(viewerId, ++this.viewerEpochSequence);

        return this.humanViewers.remove(viewerId) != null;
    }

    /**
     * Unconditional revocation by id. Callers that hold a {@link Player} instance must use
     * {@link #revokeViewer(Player)} so a retired instance cannot revoke a reconnected one.
     */
    public synchronized boolean revokeViewer(@NotNull UUID viewerId) {
        this.viewerEpochs.put(viewerId, ++this.viewerEpochSequence);

        return this.humanViewers.remove(viewerId) != null;
    }

    /**
     * Snapshots the current viewers and advances the update epoch in one atomic step.
     * Work queued by an older pass observes a stale revision and must not send anything.
     */
    @NotNull
    public synchronized ViewerPass beginViewerPass() {
        long revision = this.updateRevision.incrementAndGet();

        return new ViewerPass(Map.copyOf(this.humanViewers), Map.copyOf(this.viewerEpochs), revision);
    }

    /**
     * Atomically validates the caller's tokens and registers this viewer.
     *
     * @return {@code null} when the pass is stale, the group is retired or disabled, or the viewer
     * was revoked meanwhile; {@code true} when the viewer still needs its spawn packets;
     * {@code false} when it was tracked already.
     */
    @Nullable
    public synchronized Boolean claimViewer(@NotNull Player player, long revision, long viewerEpoch) {
        return this.claimViewerLocked(player, revision, viewerEpoch);
    }

    /**
     * Runs one packet batch for a viewer while holding the group monitor, so the claim and the
     * packets it authorizes form one critical section with {@link #retire()}, {@link #setDisabled}
     * and eviction. A retire therefore either happens before the claim (which then fails) or after
     * the batch finished, and can never destroy entities between the claim and their spawn packets.
     *
     * <p>The batch must stay short and must not call into other plugins: placeholder expansion
     * happens before this method, never while the monitor is held.
     *
     * @param batch receives {@code true} when spawn packets are required, {@code false} for a
     *              metadata-only update.
     * @return {@code false} when the claim was rejected and nothing was sent.
     */
    public synchronized boolean runClaimedBatch(@NotNull Player player, long revision, long viewerEpoch,
                                                @NotNull Consumer<Boolean> batch) {
        Boolean needSpawn = this.claimViewerLocked(player, revision, viewerEpoch);
        if (needSpawn == null) return false;

        batch.accept(needSpawn);

        return true;
    }

    @Nullable
    private Boolean claimViewerLocked(@NotNull Player player, long revision, long viewerEpoch) {
        if (this.retired || this.disabled) return null;
        if (this.updateRevision.get() != revision) return null;

        UUID viewerId = player.getUniqueId();
        if (this.viewerEpochs.getOrDefault(viewerId, 0L) != viewerEpoch) return null;

        Boolean needSpawn = this.humanViewers.put(viewerId, player) == null;

        // Any accepted claim owns the entity ids now: a destroy queued by an earlier eviction must
        // not delete them any more.
        this.destroyEpoch++;

        return needSpawn;
    }

    /** Advances the update epoch so queued per-player work cannot restore stale visibility. */
    public synchronized long invalidateViewers() {
        return this.updateRevision.incrementAndGet();
    }

    public long getViewerRevision() {
        return this.updateRevision.get();
    }

    @NotNull
    public synchronized Map<UUID, Player> getViewerSnapshot() {
        return Map.copyOf(this.humanViewers);
    }

    /**
     * Drops every viewer reference and returns the released viewers. Callers that own a packet
     * pipeline schedule the destroy packets themselves; shutdown paths simply ignore the result.
     */
    @NotNull
    public synchronized Map<UUID, Player> releaseViewers() {
        Map<UUID, Player> released = Map.copyOf(this.humanViewers);
        this.humanViewers.clear();

        return released;
    }

    /**
     * Non-terminal eviction: invalidates queued passes, drops the viewer references and hands out
     * the token of the destroy batch that may follow. The group stays usable so a re-enable can
     * claim the same entity ids again; that claim advances the token and voids the destroy.
     */
    @NotNull
    public synchronized Eviction evictViewers() {
        this.updateRevision.incrementAndGet();

        Map<UUID, Player> released = Map.copyOf(this.humanViewers);
        this.humanViewers.clear();

        return new Eviction(released, this.destroyEpoch);
    }

    /** Token a destroy batch has to present before it may send; see {@link #isDestroyCurrent(long)}. */
    public synchronized long captureDestroyToken() {
        return this.destroyEpoch;
    }

    /** {@code false} once a re-enable or a newer claim took ownership of the entity ids. */
    public synchronized boolean isDestroyCurrent(long destroyToken) {
        return this.destroyEpoch == destroyToken;
    }

    /** A newer claim only suppresses destruction for that recipient, never for other viewers. */
    public synchronized boolean runDestroyBatch(@NotNull Player player, @NotNull Runnable batch) {
        if (this.humanViewers.containsKey(player.getUniqueId())) return false;
        batch.run();
        return true;
    }

    /**
     * Marks this group terminal, advances the epoch and releases all viewer references.
     *
     * @return the viewers that still need a destroy packet.
     */
    @NotNull
    public synchronized Map<UUID, Player> retire() {
        this.retired = true;
        this.updateRevision.incrementAndGet();
        this.destroyEpoch++;

        Map<UUID, Player> released = Map.copyOf(this.humanViewers);
        this.humanViewers.clear();
        this.viewerEpochs.clear();

        return released;
    }

    public boolean isRetired() {
        return this.retired;
    }

    public void addEntity(@NotNull FakeEntity entity) {
        this.entities.add(entity);
    }

    @NotNull
    public List<FakeEntity> getEntities() {
        return List.copyOf(this.entities);
    }

    @NotNull
    public Set<Integer> getEntityIDs() {
        return this.entities.stream().map(FakeEntity::getId).collect(Collectors.toSet());
    }

    @NotNull
    public WorldPos getBlockPosition() {
        return this.blockPos;
    }

    public boolean isDisabled() {
        return this.disabled;
    }

    /**
     * Toggles visibility and invalidates queued work so no stale pass spawns or destroys afterwards.
     * The destroy token advances too: a destroy queued while the group was hidden must not remove
     * the entities a re-enable is about to show again.
     */
    public synchronized void setDisabled(boolean disabled) {
        this.disabled = disabled;
        this.updateRevision.incrementAndGet();
        this.destroyEpoch++;
    }
}
