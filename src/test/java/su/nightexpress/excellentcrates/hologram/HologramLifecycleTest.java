package su.nightexpress.excellentcrates.hologram;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import su.nightexpress.excellentcrates.hologram.entity.FakeDisplay;
import su.nightexpress.excellentcrates.hologram.entity.FakeEntityGroup;
import su.nightexpress.excellentcrates.util.pos.WorldPos;

import java.lang.reflect.Proxy;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Deterministic unit tests for the hologram lifecycle tokens. No server is started: the registry
 * and the entity group are the only owners of mutable state and perform no Bukkit access.
 *
 * <p>Players are JDK dynamic proxies: the group only reads {@code getUniqueId()}, so no Bukkit
 * runtime is needed and no mocking library is involved.
 */
class HologramLifecycleTest {

    private static Player player(UUID id) {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
            (proxy, method, args) -> switch (method.getName()) {
                case "getUniqueId" -> id;
                case "isOnline" -> true;
                case "equals" -> proxy == args[0];
                case "hashCode" -> System.identityHashCode(proxy);
                case "toString" -> "TestPlayer[" + id + "]";
                default -> defaultValue(method.getReturnType());
            });
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive() || type == void.class) return null;
        if (type == boolean.class) return false;
        if (type == long.class) return 0L;
        if (type == double.class) return 0D;
        if (type == float.class) return 0F;
        if (type == char.class) return '\0';
        if (type == byte.class) return (byte) 0;
        if (type == short.class) return (short) 0;

        return 0;
    }

    private static WorldPos pos(int x, int y, int z) {
        return new WorldPos("world", x, y, z);
    }

    private static void await(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void reclaimByOneViewerDoesNotCancelDestroyForAnother() {
        FakeEntityGroup group = new FakeEntityGroup(pos(0, 64, 0));
        Player returned = player(UUID.randomUUID());
        Player departed = player(UUID.randomUUID());
        group.addViewer(returned);
        group.addViewer(departed);
        group.setDisabled(true);
        group.evictViewers();
        group.setDisabled(false);
        FakeEntityGroup.ViewerPass pass = group.beginViewerPass();
        assertTrue(group.runClaimedBatch(returned, pass.revision(), pass.epochOf(returned.getUniqueId()), spawn -> assertTrue(spawn)));
        AtomicBoolean sent = new AtomicBoolean();
        assertFalse(group.runDestroyBatch(returned, () -> fail("newly spawned viewer must survive")));
        assertTrue(group.runDestroyBatch(departed, () -> sent.set(true)));
        assertTrue(sent.get());
    }

    @Test
    void staleCreateAfterDiscardCannotResurrectDisplay() {
        HologramDisplayRegistry registry = new HologramDisplayRegistry();
        String crateId = "crate";

        long generation = registry.capture(crateId);
        FakeDisplay installed = registry.putIfAbsentCurrent(crateId, registry.session(), generation, new FakeDisplay());
        assertNotNull(installed);
        assertSame(installed, registry.get(crateId));

        FakeDisplay removed = registry.discard(crateId);
        assertNotNull(removed);
        assertNull(registry.get(crateId));
        assertFalse(registry.isCurrent(crateId, generation));

        // A region task that captured the pre-discard generation must be inert.
        assertNull(registry.putIfAbsentCurrent(crateId, registry.session(), generation, new FakeDisplay()));
        assertNull(registry.get(crateId));
    }

    @Test
    void staleGenerationInstallKeepsTheDisplayOfTheNewerGeneration() {
        HologramDisplayRegistry registry = new HologramDisplayRegistry();
        String crateId = "crate";

        long staleGeneration = registry.capture(crateId);
        registry.discard(crateId);

        // Re-enabled crate: a new pass captured the advanced generation and installed its display.
        long freshGeneration = registry.capture(crateId);
        FakeDisplay freshDisplay = registry.putIfAbsentCurrent(crateId, registry.session(), freshGeneration, new FakeDisplay());
        assertNotNull(freshDisplay);

        // The stale install must not replace or roll back the display the newer pass owns.
        assertNull(registry.putIfAbsentCurrent(crateId, registry.session(), staleGeneration, new FakeDisplay()));
        assertSame(freshDisplay, registry.get(crateId));
    }

    @Test
    void installWithStaleSessionCannotResurrectAfterShutdown() {
        HologramDisplayRegistry registry = new HologramDisplayRegistry();
        String crateId = "crate";

        long generation = registry.capture(crateId);
        long session = registry.session();

        registry.discardAll();

        // A task queued after the clear captures the same numeric generation again: the generation
        // alone cannot tell it apart from the pre-shutdown token, only the session can.
        assertEquals(generation, registry.capture(crateId));

        assertNull(registry.putIfAbsentCurrent(crateId, session, generation, new FakeDisplay()));
        assertNull(registry.get(crateId));
        assertTrue(registry.isEmpty());
    }

    @Test
    void discardOfDisplayAdvancesOwningCrateGeneration() {
        HologramDisplayRegistry registry = new HologramDisplayRegistry();
        long generation = registry.capture("crate");
        FakeDisplay display = registry.putIfAbsentCurrent("crate", registry.session(), generation, new FakeDisplay());
        assertNotNull(display);

        assertTrue(registry.discard(display));
        assertFalse(registry.isCurrent("crate", generation));
        assertNull(registry.get("crate"));
        // A second discard of the same instance is a no-op and must not throw.
        assertFalse(registry.discard(display));
    }

    @Test
    void shutdownInvalidatesSessionSoQueuedWorkBecomesInert() {
        HologramDisplayRegistry registry = new HologramDisplayRegistry();
        long session = registry.session();
        long generation = registry.capture("crate");
        registry.putIfAbsentCurrent("crate", session, generation, new FakeDisplay());

        assertTrue(registry.isSessionCurrent(session));
        assertFalse(registry.isEmpty());

        assertFalse(registry.discardAll().isEmpty());
        assertTrue(registry.isEmpty());
        assertFalse(registry.isSessionCurrent(session));
        assertNull(registry.get("crate"));
    }

    @Test
    void chunkUnloadInvalidatesRegionEpochForThatBlockOnly() {
        HologramDisplayRegistry registry = new HologramDisplayRegistry();
        WorldPos unloaded = pos(16, 64, 32);
        WorldPos other = pos(400, 64, 400);

        long unloadedEpoch = registry.captureRegion(unloaded);
        long otherEpoch = registry.captureRegion(other);

        registry.invalidateRegion(unloaded);

        assertFalse(registry.isRegionCurrent(unloaded, unloadedEpoch));
        assertTrue(registry.isRegionCurrent(other, otherEpoch));
    }

    /**
     * Region tokens are captured before the region task runs, so a queued block has no group yet.
     * The unload hook has to invalidate the block token itself, not only the existing groups.
     */
    @Test
    void chunkAndWorldUnloadInvalidateCapturedTokensWithoutAnyGroup() {
        HologramDisplayRegistry registry = new HologramDisplayRegistry();
        WorldPos queued = pos(16, 64, 32);
        WorldPos otherChunk = pos(400, 64, 400);
        WorldPos otherWorld = new WorldPos("nether", 16, 64, 32);

        long queuedEpoch = registry.captureRegion(queued);
        long otherChunkEpoch = registry.captureRegion(otherChunk);
        long otherWorldEpoch = registry.captureRegion(otherWorld);

        // No display and no group exist for any captured block.
        assertEquals(1, registry.invalidateChunk("world", 1, 2));

        assertFalse(registry.isRegionCurrent(queued, queuedEpoch));
        assertTrue(registry.isRegionCurrent(otherChunk, otherChunkEpoch));
        assertTrue(registry.isRegionCurrent(otherWorld, otherWorldEpoch));

        assertEquals(1, registry.invalidateWorld("nether"));

        assertFalse(registry.isRegionCurrent(otherWorld, otherWorldEpoch));
        assertTrue(registry.isRegionCurrent(otherChunk, otherChunkEpoch));
    }

    @Test
    void evictionDestroyStaysValidUntilTheGroupIsClaimedAgain() {
        UUID viewerId = UUID.randomUUID();
        Player viewer = player(viewerId);
        FakeEntityGroup group = new FakeEntityGroup(pos(0, 64, 0));

        group.addViewer(viewer);

        FakeEntityGroup.Eviction eviction = group.evictViewers();
        long destroyToken = eviction.destroyToken();

        assertTrue(eviction.released().containsKey(viewerId));
        assertFalse(group.isViewer(viewerId));
        // Still hidden and unclaimed: the delayed destroy must be allowed to clean up.
        assertTrue(group.isDestroyCurrent(destroyToken));
    }

    /**
     * Eviction keeps the group registered and reuses its entity ids, so the delayed destroy packet
     * would erase a hologram that was re-enabled and re-claimed in the meantime.
     */
    @Test
    void lateEvictionDestroyIsVoidedByReEnableAndNewClaim() {
        UUID viewerId = UUID.randomUUID();
        Player viewer = player(viewerId);
        FakeEntityGroup group = new FakeEntityGroup(pos(0, 64, 0));

        group.addViewer(viewer);
        long destroyToken = group.evictViewers().destroyToken();

        group.setDisabled(false);
        FakeEntityGroup.ViewerPass pass = group.beginViewerPass();
        assertEquals(Boolean.TRUE, group.claimViewer(viewer, pass.revision(), pass.epochOf(viewerId)));

        assertFalse(group.isDestroyCurrent(destroyToken));
    }

    /**
     * The claim and the packets it authorizes must be one critical section: a retire that landed
     * between them would destroy the entities and leave the viewer without a spawn packet.
     */
    @Test
    void retireWaitsForTheClaimedPacketBatch() throws InterruptedException {
        UUID viewerId = UUID.randomUUID();
        Player viewer = player(viewerId);
        FakeEntityGroup group = new FakeEntityGroup(pos(0, 64, 0));
        FakeEntityGroup.ViewerPass pass = group.beginViewerPass();

        CountDownLatch inBatch = new CountDownLatch(1);
        CountDownLatch releaseBatch = new CountDownLatch(1);
        CountDownLatch retired = new CountDownLatch(1);
        AtomicBoolean batchCompleted = new AtomicBoolean();

        Thread owner = new Thread(() -> group.runClaimedBatch(viewer, pass.revision(), pass.epochOf(viewerId), needSpawn -> {
            inBatch.countDown();
            await(releaseBatch);
            batchCompleted.set(true);
        }));
        owner.start();

        assertTrue(inBatch.await(5, TimeUnit.SECONDS));

        Thread retiring = new Thread(() -> {
            group.retire();
            retired.countDown();
        });
        retiring.start();

        // retire() blocks on the group monitor while the packet batch is in flight.
        assertFalse(retired.await(250, TimeUnit.MILLISECONDS));

        releaseBatch.countDown();

        assertTrue(retired.await(5, TimeUnit.SECONDS));
        owner.join(5000);
        assertTrue(batchCompleted.get());
        assertTrue(group.isRetired());
    }

    @Test
    void rejectedClaimedBatchSendsNothing() {
        UUID viewerId = UUID.randomUUID();
        Player viewer = player(viewerId);
        FakeEntityGroup group = new FakeEntityGroup(pos(0, 64, 0));
        FakeEntityGroup.ViewerPass pass = group.beginViewerPass();
        AtomicBoolean batchRan = new AtomicBoolean();

        group.retire();

        assertFalse(group.runClaimedBatch(viewer, pass.revision(), pass.epochOf(viewerId), needSpawn -> batchRan.set(true)));
        assertFalse(batchRan.get());
    }

    @Test
    void retiredGroupRejectsLateClaimAndReleasesViewers() {
        UUID viewerId = UUID.randomUUID();
        Player viewer = player(viewerId);
        FakeEntityGroup group = new FakeEntityGroup(pos(0, 64, 0));

        group.addViewer(viewer);
        FakeEntityGroup.ViewerPass pass = group.beginViewerPass();

        assertEquals(java.util.Map.of(viewerId, viewer), group.retire());
        assertTrue(group.isRetired());

        // Late entity-scheduler task captured the pass before retirement: it must send nothing.
        assertNull(group.claimViewer(viewer, pass.revision(), pass.epochOf(viewerId)));
        assertFalse(group.addViewerIfAbsent(viewer));
    }

    @Test
    void newerPassInvalidatesOlderPassWork() {
        UUID viewerId = UUID.randomUUID();
        Player viewer = player(viewerId);
        FakeEntityGroup group = new FakeEntityGroup(pos(0, 64, 0));

        FakeEntityGroup.ViewerPass first = group.beginViewerPass();
        FakeEntityGroup.ViewerPass second = group.beginViewerPass();

        assertNull(group.claimViewer(viewer, first.revision(), first.epochOf(viewerId)));
        assertEquals(Boolean.TRUE, group.claimViewer(viewer, second.revision(), second.epochOf(viewerId)));
    }

    @Test
    void revokingOneViewerInvalidatesOnlyThatViewer() {
        UUID quittingId = UUID.randomUUID();
        UUID stayingId = UUID.randomUUID();
        Player quitting = player(quittingId);
        Player staying = player(stayingId);
        FakeEntityGroup group = new FakeEntityGroup(pos(0, 64, 0));

        group.addViewer(quitting);
        group.addViewer(staying);
        FakeEntityGroup.ViewerPass pass = group.beginViewerPass();

        assertTrue(group.revokeViewer(quittingId));
        assertFalse(group.isViewer(quittingId));

        // The quitting player's queued packet task is inert...
        assertNull(group.claimViewer(quitting, pass.revision(), pass.epochOf(quittingId)));
        // ...while the remaining viewer keeps a valid claim (false = already tracked, metadata only).
        assertEquals(Boolean.FALSE, group.claimViewer(staying, pass.revision(), pass.epochOf(stayingId)));
        assertTrue(group.isViewer(stayingId));
    }

    /**
     * A reconnect is a new {@link Player} object under the same UUID. The retired instance must not
     * drop the viewer slot (or the epoch) of the instance that is online now.
     */
    @Test
    void retiredPlayerInstanceCannotRevokeReconnectedInstance() {
        UUID viewerId = UUID.randomUUID();
        Player oldInstance = player(viewerId);
        Player newInstance = player(viewerId);
        FakeEntityGroup group = new FakeEntityGroup(pos(0, 64, 0));

        group.addViewer(oldInstance);
        assertTrue(group.revokeViewer(oldInstance));

        group.addViewer(newInstance);
        long newInstanceEpoch = group.viewerEpoch(viewerId);

        // Late cleanup of the old instance (retired entity scheduler) must be a no-op.
        assertFalse(group.revokeViewer(oldInstance));
        assertFalse(group.removeViewer(oldInstance));
        assertTrue(group.isViewer(viewerId));
        assertTrue(group.isViewer(newInstance));
        assertEquals(newInstanceEpoch, group.viewerEpoch(viewerId));
    }

    @Test
    void disabledGroupRejectsClaimsUntilReEnabled() {
        UUID viewerId = UUID.randomUUID();
        Player viewer = player(viewerId);
        FakeEntityGroup group = new FakeEntityGroup(pos(0, 64, 0));

        group.setDisabled(true);
        FakeEntityGroup.ViewerPass pass = group.beginViewerPass();
        assertNull(group.claimViewer(viewer, pass.revision(), pass.epochOf(viewerId)));
        assertFalse(group.addViewerIfAbsent(viewer));

        group.setDisabled(false);
        FakeEntityGroup.ViewerPass reEnabled = group.beginViewerPass();
        assertEquals(Boolean.TRUE, group.claimViewer(viewer, reEnabled.revision(), reEnabled.epochOf(viewerId)));
    }
}
