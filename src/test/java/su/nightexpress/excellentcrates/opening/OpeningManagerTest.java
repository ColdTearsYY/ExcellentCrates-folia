package su.nightexpress.excellentcrates.opening;

import org.junit.jupiter.api.Test;
import su.nightexpress.excellentcrates.api.opening.Opening;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class OpeningManagerTest {

    @Test
    void tickFailureCancelsTickerRetiresOpeningAndLogsCause() {
        UUID playerId = UUID.randomUUID();
        Opening opening = mock(Opening.class);
        RuntimeException failure = new IllegalStateException("provider tick failed");
        doThrow(failure).when(opening).tick();
        Map<UUID, Opening> active = new HashMap<>();
        active.put(playerId, opening);
        AtomicInteger cancellations = new AtomicInteger();
        List<String> errors = new ArrayList<>();

        assertFalse(OpeningManager.tickOpeningSafely(active, playerId, opening, cancellations::incrementAndGet, errors::add));

        assertFalse(active.containsKey(playerId));
        assertEquals(1, cancellations.get());
        verify(opening).abandon();
        assertEquals(1, errors.size());
        assertTrue(errors.getFirst().contains("provider tick failed"));
        assertTrue(errors.getFirst().contains("ticker cancelled and opening abandoned"));
    }

    @Test
    void tickErrorIsRethrownAfterTickerCancellationAndOpeningRetirement() {
        UUID playerId = UUID.randomUUID();
        Opening opening = mock(Opening.class);
        AssertionError failure = new AssertionError("fatal provider tick failure");
        doThrow(failure).when(opening).tick();
        Map<UUID, Opening> active = new HashMap<>();
        active.put(playerId, opening);
        AtomicInteger cancellations = new AtomicInteger();
        List<String> errors = new ArrayList<>();

        AssertionError thrown = assertThrows(AssertionError.class, () -> OpeningManager.tickOpeningSafely(
            active, playerId, opening, cancellations::incrementAndGet, errors::add));

        assertSame(failure, thrown);
        assertTrue(active.isEmpty());
        assertEquals(1, cancellations.get());
        verify(opening).abandon();
        assertEquals(1, errors.size());
        assertTrue(errors.getFirst().contains("fatal provider tick failure"));
    }

    @Test
    void failedRetiredOpeningDoesNotRemoveReplacementAndCleanupErrorsAreSuppressed() {
        UUID playerId = UUID.randomUUID();
        Opening failedOpening = mock(Opening.class);
        Opening replacement = mock(Opening.class);
        RuntimeException failure = new IllegalStateException("provider tick failed");
        RuntimeException cancelFailure = new IllegalStateException("cancel failed");
        RuntimeException abandonFailure = new IllegalStateException("abandon failed");
        doThrow(failure).when(failedOpening).tick();
        doThrow(abandonFailure).when(failedOpening).abandon();
        Map<UUID, Opening> active = new HashMap<>();
        active.put(playerId, replacement);
        List<String> errors = new ArrayList<>();

        assertFalse(OpeningManager.tickOpeningSafely(active, playerId, failedOpening, () -> {
            throw cancelFailure;
        }, errors::add));

        assertSame(replacement, active.get(playerId));
        assertArrayEquals(new Throwable[]{cancelFailure, abandonFailure}, failure.getSuppressed());
        assertEquals(2, errors.size());
        assertTrue(errors.stream().anyMatch(error -> error.contains("provider tick failed")));
        assertTrue(errors.stream().anyMatch(error -> error.contains("abandon failed")));
        verify(failedOpening).abandon();
    }
    @Test
    void shutdownContinuesAbandoningOtherOpeningsAfterProviderCleanupFails() {
        UUID failedId = UUID.randomUUID();
        UUID healthyId = UUID.randomUUID();
        Opening failedOpening = mock(Opening.class);
        Opening healthyOpening = mock(Opening.class);
        doThrow(new IllegalStateException("cleanup failed")).when(failedOpening).abandon();
        Map<UUID, Opening> active = new HashMap<>();
        active.put(failedId, failedOpening);
        active.put(healthyId, healthyOpening);
        List<String> errors = new ArrayList<>();

        OpeningManager.abandonOpenings(active, errors::add);

        assertTrue(active.isEmpty());
        verify(failedOpening).abandon();
        verify(healthyOpening).abandon();
        assertEquals(1, errors.size());
        assertTrue(errors.getFirst().contains("cleanup failed"));
    }
}
