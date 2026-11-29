package su.nightexpress.excellentcrates.reload;

import org.junit.jupiter.api.Test;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

class ReloadGateTest {
    @Test void inFlightActionPreventsFreezeWithoutBlockingCaller() throws Exception {
        ReloadGate gate = new ReloadGate();
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        Thread worker = Thread.ofPlatform().start(() -> gate.run(0, () -> {
            entered.countDown();
            try { assertTrue(release.await(5, TimeUnit.SECONDS)); }
            catch (InterruptedException e) { throw new AssertionError(e); }
        }));
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            assertTrue(gate.request());
            assertFalse(gate.acceptsNewOperations());
            assertFalse(gate.freeze());
            assertFalse(gate.request());
        }
        finally { release.countDown(); worker.join(5000); }
        assertFalse(worker.isAlive());
        assertTrue(gate.freeze());
    }

    @Test void oldQueuedActionsNeverRunInNewGeneration() {
        ReloadGate gate = new ReloadGate();
        AtomicInteger calls = new AtomicInteger();
        Runnable old = gate.guard(calls::incrementAndGet);
        assertTrue(gate.request());
        old.run(); // Existing operations may finish while draining.
        assertTrue(gate.freeze());
        old.run();
        gate.advance();
        Runnable replacement = gate.guard(calls::incrementAndGet);
        gate.resume();
        old.run();
        replacement.run();
        assertEquals(2, calls.get());
    }

    @Test void cancelledReloadKeepsExistingGenerationUsable() {
        ReloadGate gate = new ReloadGate();
        AtomicInteger calls = new AtomicInteger();
        Runnable old = gate.guard(calls::incrementAndGet);
        gate.request(); gate.freeze(); gate.resume(); old.run();
        assertEquals(1, calls.get());
        assertEquals(0, gate.generation());
    }

    @Test void callbackFailureReleasesBarrierAndFailureCannotResume() {
        ReloadGate gate = new ReloadGate();
        assertThrows(IllegalStateException.class, () -> gate.run(0, () -> { throw new IllegalStateException(); }));
        gate.request();
        assertTrue(gate.freeze());
        gate.fail(); gate.resume();
        assertFalse(gate.request());
        assertFalse(gate.run(0, () -> fail("Failed generation ran")));
    }

    @Test void stopInvalidatesQueuedWorkAndPreventsReload() {
        ReloadGate gate = new ReloadGate();
        Runnable old = gate.guard(() -> fail("Stopped callback ran"));
        gate.stop(); old.run();
        assertFalse(gate.request());
        assertThrows(IllegalStateException.class, gate::advance);
    }
    @Test void queuedPayoutMustFinishBeforeFreezeAndRetiresOnlyOnce() {
        ReloadGate gate = new ReloadGate();
        AtomicInteger calls = new AtomicInteger();
        var queued = gate.pending(0, calls::incrementAndGet);
        assertNotNull(queued);
        gate.request();
        assertFalse(gate.freeze());
        queued.run(); queued.retire(); queued.run();
        assertEquals(1, calls.get());
        assertTrue(gate.freeze());
        assertNull(gate.pending(0, () -> fail("Frozen enqueue")));
    }

    @Test void retiredPlayerReleasesQueuedWorkWithoutRunningIt() {
        ReloadGate gate = new ReloadGate();
        var queued = gate.pending(0, () -> fail("Retired task ran"));
        gate.request(); queued.retire(); queued.retire(); queued.run();
        assertTrue(gate.freeze());
    }

    @Test void newCommandAdmissionIsRejectedWhileExistingWorkDrains() {
        ReloadGate gate = new ReloadGate();
        gate.request();
        assertFalse(gate.runNew(0, () -> fail("New command admitted")));
        assertTrue(gate.run(0, () -> {}));
    }
}
