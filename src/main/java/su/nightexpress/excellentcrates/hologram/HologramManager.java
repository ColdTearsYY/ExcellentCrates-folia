package su.nightexpress.excellentcrates.hologram;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import su.nightexpress.excellentcrates.CratesPlugin;
import su.nightexpress.excellentcrates.config.Config;
import su.nightexpress.excellentcrates.crate.impl.Crate;
import su.nightexpress.excellentcrates.hologram.entity.FakeDisplay;
import su.nightexpress.excellentcrates.hologram.entity.FakeEntity;
import su.nightexpress.excellentcrates.hologram.entity.FakeEntityGroup;
import su.nightexpress.excellentcrates.hologram.handler.HologramPacketsHandler;
import su.nightexpress.excellentcrates.hologram.handler.HologramProtocolHandler;
import su.nightexpress.excellentcrates.hologram.listener.HologramListener;
import su.nightexpress.excellentcrates.hooks.HookId;
import su.nightexpress.excellentcrates.util.CrateUtils;
import su.nightexpress.excellentcrates.util.pos.WorldPos;
import su.nightexpress.nightcore.manager.AbstractManager;
import su.nightexpress.nightcore.util.LocationUtil;
import su.nightexpress.nightcore.util.Plugins;
import su.nightexpress.nightcore.util.placeholder.Replacer;

import java.util.*;
import java.util.function.Consumer;

/**
 * Folia-safe lifecycle owner for crate holograms.
 *
 * <p>Threading rules implemented here:
 * <ul>
 *   <li>crate/config state is read on the global region scheduler;</li>
 *   <li>world/block/chunk/nearby-player queries run only inside the region task of the crate block;</li>
 *   <li>every packet write runs on the recipient player's entity scheduler (both backends are
 *       strictly recipient scoped);</li>
 *   <li>all queued work carries the plugin session token, the crate generation and — for region
 *       work — the block region epoch, so a task queued before a remove/unload/shutdown becomes
 *       inert instead of resurrecting the display;</li>
 *   <li>retired callbacks (entity scheduler retired, plugin disabled, generation/region stale)
 *       touch only thread-safe in-memory state: no Bukkit world/entity access and no packets.</li>
 * </ul>
 *
 * <p>The registry itself ({@link HologramDisplayRegistry}) owns the displays and the tokens, so the
 * lifecycle rules are unit-testable without a server.
 */
public class HologramManager extends AbstractManager<CratesPlugin> {
    private final long contentGeneration;

    private final HologramDisplayRegistry registry;

    private volatile HologramHandler handler;
    private volatile boolean active;

    public HologramManager(@NotNull CratesPlugin plugin) {
        super(plugin);
        this.contentGeneration = plugin.reloadGate().generation();
        this.registry = new HologramDisplayRegistry();
    }

    @Override
    protected void onLoad() {
        if (this.detectHandler()) {
            this.active = true;
            this.addListener(new HologramListener(this.plugin, this));
            this.addAsyncTask(this.plugin.guardContent(this::tickHolograms), Config.CRATE_HOLOGRAM_UPDATE_INTERVAL.get());
        }
    }

    /** Frozen reload cleanup: wait for every recipient's destroy batch before replacing the manager. */
    public java.util.concurrent.CompletableFuture<Void> closeForReload() {
        this.active = false;
        HologramHandler packets = this.handler;
        List<java.util.concurrent.CompletableFuture<Void>> pending = new ArrayList<>();
        for (FakeDisplay display : this.registry.discardAll()) {
            for (FakeEntityGroup group : display.getGroups()) {
                Set<Integer> ids = group.getEntityIDs();
                Map<UUID, Player> viewers = group.retire();
                if (packets == null || ids.isEmpty()) continue;
                for (Player player : viewers.values()) {
                    var done = new java.util.concurrent.CompletableFuture<Void>();
                    pending.add(done);
                    try {
                        boolean accepted = player.getScheduler().execute(this.plugin, () -> {
                            try {
                                if (player.isOnline()) packets.sendDestroyEntityPacket(player, ids);
                                done.complete(null);
                            }
                            catch (Exception error) { done.completeExceptionally(error); }
                        }, () -> done.complete(null), 1L);
                        if (!accepted) done.complete(null);
                    }
                    catch (Exception error) { done.completeExceptionally(error); }
                }
            }
        }
        return java.util.concurrent.CompletableFuture.allOf(pending.toArray(java.util.concurrent.CompletableFuture[]::new));
    }

    @Override
    protected void onShutdown() {
        // Bump the session first: every queued global/region/entity task becomes inert, then the
        // remaining displays can be released without any packet or world access.
        this.active = false;
        this.handler = null;

        Set<FakeDisplay> displays = this.registry.discardAll();
        displays.forEach(display -> display.getGroups().forEach(FakeEntityGroup::retire));
    }

    private boolean detectHandler() {
        if (Plugins.isInstalled(HookId.PACKET_EVENTS)) {
            this.handler = new HologramPacketsHandler();
        }
        else if (Plugins.isInstalled(HookId.PROTOCOL_LIB)) {
            this.handler = new HologramProtocolHandler();
        }
        else {
            this.plugin.warn("*".repeat(25));
            this.plugin.warn("You have no packet library plugins installed for the Holograms feature to work.");
            this.plugin.warn("Please install one of the following plugins to enable crate holograms: " + HookId.PACKET_EVENTS + " or " + HookId.PROTOCOL_LIB);
            this.plugin.warn("*".repeat(25));
        }

        return this.hasHandler();
    }

    private void tickHolograms() {
        if (!this.plugin.reloadGate().acceptsNewOperations()) return;
        if (!this.active) return;

        // The asynchronous timer only hands work to Folia's global scheduler. Crate state is
        // enumerated there; world/block/player access is deferred to the owning schedulers below.
        this.onGlobal(() -> {
            long session = this.registry.session();

            for (Crate crate : this.plugin.getCrateManager().getCrates()) {
                if (!crate.isHologramEnabled()) {
                    if (this.registry.get(crate.getId()) != null) this.discard(crate);
                    continue;
                }
                this.renderOnGlobal(crate, this.registry.capture(crate.getId()), session);
            }
        });
    }

    public boolean hasHandler() {
        return this.handler != null;
    }

    /** Runs the action on the global region scheduler when the caller only holds plugin state. */
    private void onGlobal(@NotNull Runnable action) {
        Bukkit.getGlobalRegionScheduler().run(this.plugin, task -> this.plugin.reloadGate().run(this.contentGeneration, () -> {
            if (!this.active) return;
            action.run();
        }));
    }

    @Nullable
    private FakeDisplay getDisplay(@NotNull Crate crate) {
        return this.registry.get(crate.getId());
    }

    public void disableBlockHologram(@NotNull Crate crate, @NotNull WorldPos blockPos) {
        this.toggleBlockHologram(crate, blockPos, false);
    }

    public void enableBlockHologram(@NotNull Crate crate, @NotNull WorldPos blockPos) {
        this.toggleBlockHologram(crate, blockPos, true);
    }

    private void toggleBlockHologram(@NotNull Crate crate, @NotNull WorldPos blockPos, boolean enabled) {
        FakeDisplay display = this.getDisplay(crate);
        if (display == null) return;

        FakeEntityGroup group = display.getGroup(blockPos);
        if (group == null) return;

        group.setDisabled(!enabled);
        if (group.isDisabled()) {
            this.evictGroup(group);
        }
        else {
            this.render(crate);
        }
    }

    /**
     * Player quit/retirement path. Only thread-safe in-memory state is touched: the player's entity
     * scheduler is about to be retired, so no packet and no entity access is attempted. The
     * per-viewer epoch makes any task already queued for this player inert without cancelling the
     * work of the other viewers of the group.
     */
    public void onViewerQuit(@NotNull Player player) {
        // Instance aware: a retired Player object must never revoke the viewer entry that the
        // reconnected instance owns under the same UUID.
        this.registry.getDisplays().forEach(display -> display.getGroups().forEach(group -> group.revokeViewer(player)));
    }

    public void discard(@NotNull Crate crate) {
        FakeDisplay display = this.registry.discard(crate.getId());
        if (display != null) this.releaseDisplay(display);
    }

    public void discard(@NotNull FakeDisplay display) {
        this.registry.discard(display);
        this.releaseDisplay(display);
    }

    /** Releases every group of a removed display: detach, retire and send destroy packets per viewer. */
    private void releaseDisplay(@NotNull FakeDisplay display) {
        display.getGroups().forEach(group -> {
            if (!display.removeGroup(group.getBlockPosition(), group)) return;

            this.destroyGroup(group);
        });
    }

    /**
     * Non-terminal eviction: drops viewer references and everything queued for the group, but the
     * group stays registered so a later enable pass reuses its entity ids.
     */
    private void evictGroup(@NotNull FakeEntityGroup group) {
        Set<Integer> entityIds = group.getEntityIDs();
        FakeEntityGroup.Eviction eviction = group.evictViewers();

        this.scheduleDestroy(group, entityIds, eviction.released());
    }

    /** Terminal retirement of a group: no pass can claim it again. */
    private void destroyGroup(@NotNull FakeEntityGroup group) {
        Set<Integer> entityIds = group.getEntityIDs();
        Map<UUID, Player> released = group.retire();

        this.scheduleDestroy(group, entityIds, released);
    }

    /**
     * Sends the destroy batch on each recipient's entity scheduler. A new claim suppresses only
     * that recipient's pending destroy. Session shutdown and scheduler rejection do local cleanup.
     */
    private void scheduleDestroy(@NotNull FakeEntityGroup group,
                                 @NotNull Set<Integer> entityIds, @NotNull Map<UUID, Player> viewers) {
        HologramHandler packetHandler = this.handler;
        if (packetHandler == null || entityIds.isEmpty()) return;

        long session = this.registry.session();

        viewers.values().forEach(player -> {
            Runnable retired = () -> group.revokeViewer(player);

            try {
                var scheduled = player.getScheduler().runDelayed(this.plugin, task -> {
                    // Guarded per-player work on the player's own entity scheduler.
                    if (this.plugin.isStopping() || !player.isOnline()) return;
                    group.runDestroyBatch(player, () -> packetHandler.sendDestroyEntityPacket(player, entityIds));
                }, retired, 1L);

                if (scheduled == null) {
                    // Rejected without queueing: drop this instance's local reference.
                    group.revokeViewer(player);
                }
            } catch (RuntimeException exception) {
                // Scheduler refused the task (retired): no packet, local cleanup only.
                group.revokeViewer(player);
            }
        });
    }

    public void render(@NotNull Crate crate) {
        if (!this.active || !this.hasHandler()) return;

        long generation = this.registry.capture(crate.getId());
        long session = this.registry.session();

        this.onGlobal(() -> this.renderOnGlobal(crate, generation, session));
    }

    private void renderOnGlobal(@NotNull Crate crate, long generation, long session) {
        String crateId = crate.getId();
        if (!this.active || !this.registry.isSessionCurrent(session) || !this.registry.isCurrent(crateId, generation)) return;
        if (!crate.isHologramEnabled()) return;

        List<String> originText = crate.getHologramText();
        if (originText.isEmpty()) {
            if (this.registry.get(crateId) != null) this.discard(crate);
            return;
        }

        List<String> text = new ArrayList<>(Replacer.create().replace(crate.replacePlaceholders()).apply(originText.reversed()));
        if (text.isEmpty()) {
            if (this.registry.get(crateId) != null) this.discard(crate);
            return;
        }

        double yOffset = crate.getHologramYOffset() + 0.2;
        double lineGap = Config.CRATE_HOLOGRAM_LINE_GAP.get();
        Set<WorldPos> blockPositions = crate.getBlockPositions();
        for (WorldPos blockPosition : blockPositions) {
            long regionEpoch = this.registry.captureRegion(blockPosition);
            this.dispatchRegion(blockPosition, world ->
                this.renderAtRegion(crate, blockPosition, world, generation, session, regionEpoch, text, yOffset, lineGap));
        }
    }

    /**
     * Chooses the owning region lane for the block. Only the world handle is resolved here (it is
     * plugin/world registry state); chunk, block and player data stay inside the region callback.
     */
    private void dispatchRegion(@NotNull WorldPos blockPosition, @NotNull Consumer<World> callback) {
        World world = Bukkit.getWorld(blockPosition.getWorldName());
        if (world == null) return;

        int chunkX = blockPosition.getX() >> 4;
        int chunkZ = blockPosition.getZ() >> 4;

        Bukkit.getRegionScheduler().run(this.plugin, world, chunkX, chunkZ, task -> this.plugin.reloadGate().run(this.contentGeneration, () -> {
            if (!this.active) return;
            callback.accept(world);
        }));
    }

    private void renderAtRegion(@NotNull Crate crate, @NotNull WorldPos blockPosition, @NotNull World world,
                                long generation, long session, long regionEpoch,
                                @NotNull List<String> text, double yOffset, double lineGap) {
        String crateId = crate.getId();
        if (!this.active
            || !this.registry.isSessionCurrent(session)
            || !this.registry.isCurrent(crateId, generation)
            || !this.registry.isRegionCurrent(blockPosition, regionEpoch)
            || !crate.isHologramEnabled()) {
            return;
        }

        int chunkX = blockPosition.getX() >> 4;
        int chunkZ = blockPosition.getZ() >> 4;
        FakeDisplay display = this.registry.get(crateId);

        if (!world.isChunkLoaded(chunkX, chunkZ)) {
            if (display != null) this.retireGroup(display, blockPosition);
            return;
        }

        Block block = world.getBlockAt(blockPosition.getX(), blockPosition.getY(), blockPosition.getZ());

        if (display == null) {
            // A display removed between the global scan and this region task must not come back.
            display = this.registry.putIfAbsentCurrent(crateId, session, generation, new FakeDisplay());
            if (display == null) return;
        }

        FakeEntityGroup group = display.getGroupOrCreate(blockPosition);
        if (group.isRetired()) return;

        List<FakeEntity> entities = group.getEntities();
        if (entities.isEmpty()) {
            double height = block.getBoundingBox().getHeight() / 2D + yOffset;
            Location baseLocation = LocationUtil.setCenter3D(block.getLocation());
            List<FakeEntity> newEntities = new ArrayList<>(text.size());
            for (int index = 0; index < text.size(); index++) {
                Location location = baseLocation.clone().add(0, height + lineGap * index, 0);
                newEntities.add(FakeEntity.create(location));
            }
            newEntities.forEach(group::addEntity);
            entities = group.getEntities();
        }

        if (group.isDisabled() || entities.isEmpty()) return;

        Location displayLocation = entities.getFirst().getLocation();
        Set<Player> players = Collections.newSetFromMap(new IdentityHashMap<>());
        players.addAll(world.getNearbyPlayers(displayLocation, Config.CRATE_EFFECTS_VISIBILITY_DISTANCE.get()));

        FakeEntityGroup.ViewerPass pass = group.beginViewerPass();
        List<FakeEntity> entitySnapshot = List.copyOf(entities);
        Set<Integer> entityIds = group.getEntityIDs();

        players.addAll(pass.viewers().values());

        for (Player player : players) {
            this.scheduleViewerUpdate(crateId, blockPosition, group, player,
                pass.epochOf(player.getUniqueId()), displayLocation, text, entitySnapshot, entityIds,
                generation, session, regionEpoch, pass.revision());
        }
    }

    /**
     * Queues a packet pass on the recipient's entity scheduler. Late work validates, in this order,
     * the plugin session, the crate generation, the block region epoch, the group registration,
     * the group pass revision and the per-viewer epoch; if any token is stale it sends nothing.
     */
    private void scheduleViewerUpdate(@NotNull String crateId, @NotNull WorldPos blockPosition,
                                     @NotNull FakeEntityGroup group, @NotNull Player player,
                                     long viewerEpoch, @NotNull Location displayLocation,
                                     @NotNull List<String> text, @NotNull List<FakeEntity> entities,
                                     @NotNull Set<Integer> entityIds, long generation, long session,
                                     long regionEpoch, long revision) {
        HologramHandler packetHandler = this.handler;
        if (packetHandler == null) return;

        try {
            var scheduled = player.getScheduler().runDelayed(this.plugin, task -> this.plugin.reloadGate().run(this.contentGeneration, () -> {
                // Inert path: plugin gone, session invalid or player unavailable -> local state only.
                if (!this.active || !this.registry.isSessionCurrent(session) || !player.isOnline()) return;

                if (!this.registry.isCurrent(crateId, generation)
                    || !this.registry.isRegionCurrent(blockPosition, regionEpoch)
                    || !this.isCurrentGroup(crateId, blockPosition, group)) {
                    group.revokeViewer(player);
                    return;
                }

                if (!CrateUtils.isInEffectRange(player, displayLocation)) {
                    if (group.removeViewer(player) && !entityIds.isEmpty()) {
                        packetHandler.sendDestroyEntityPacket(player, entityIds);
                    }
                    return;
                }

                // Placeholder expansion happens before the monitor is taken: it may call into other
                // plugins (PAPI) and must never run while the lifecycle monitor is held.
                List<String> hologramText = Replacer.create().replacePlaceholderAPI(player).apply(text);

                // Claim and packet batch are one critical section with retire()/evict, so a group
                // retired on another thread can never be re-shown by this task.
                group.runClaimedBatch(player, revision, viewerEpoch, needSpawn -> {
                    for (int index = 0; index < entities.size(); index++) {
                        String line = index >= hologramText.size() ? "" : hologramText.get(index);
                        packetHandler.sendHologramPackets(player, entities.get(index), needSpawn, line);
                    }
                });
            }), () -> {
                // Entity scheduler retired: thread-safe local cleanup only, never Bukkit/entity access.
                // Instance aware, so a retired instance cannot revoke a reconnected one.
                group.revokeViewer(player);
            }, 1L);

            if (scheduled == null) {
                // Rejected without queueing (entity retired): no packet may be sent, only the local
                // viewer reference of this instance is dropped.
                group.revokeViewer(player);
            }
        } catch (RuntimeException exception) {
            // The scheduler refused the task: nothing was queued, so only local state is cleaned.
            group.revokeViewer(player);
        }
    }

    private boolean isCurrentGroup(@NotNull String crateId, @NotNull WorldPos blockPosition, @NotNull FakeEntityGroup group) {
        FakeDisplay display = this.registry.get(crateId);

        return display != null && display.getGroup(blockPosition) == group;
    }

    private void retireGroup(@NotNull FakeDisplay display, @NotNull WorldPos blockPosition) {
        FakeEntityGroup group = display.getGroup(blockPosition);
        if (group == null) return;

        this.retireAt(display, group);
    }

    /**
     * Chunk unload: invalidates every captured region token of the chunk first, so a region task
     * queued for a block whose group does not exist yet can no longer create one. Only afterwards
     * are the groups that already exist detached and retired.
     */
    public void onChunkUnload(@NotNull String worldName, int chunkX, int chunkZ) {
        this.registry.invalidateChunk(worldName, chunkX, chunkZ);

        this.registry.getDisplays().forEach(display -> display.getGroups().forEach(group -> {
            WorldPos position = group.getBlockPosition();
            if (position.getWorldName().equals(worldName)
                && (position.getX() >> 4) == chunkX
                && (position.getZ() >> 4) == chunkZ) {
                this.retireAt(display, group);
            }
        }));
    }

    /** World unload: same as {@link #onChunkUnload} for every captured block of the world. */
    public void onWorldUnload(@NotNull String worldName) {
        this.registry.invalidateWorld(worldName);

        this.registry.getDisplays().forEach(display -> display.getGroups().forEach(group -> {
            WorldPos position = group.getBlockPosition();
            if (position.getWorldName().equals(worldName)) {
                this.retireAt(display, group);
            }
        }));
    }

    /** Detaches the group only if it is still the registered one, so a stale unload cannot detach a replacement. */
    private void retireAt(@NotNull FakeDisplay display, @NotNull FakeEntityGroup group) {
        if (display.removeGroup(group.getBlockPosition(), group)) {
            this.destroyGroup(group);
        }
    }
}
