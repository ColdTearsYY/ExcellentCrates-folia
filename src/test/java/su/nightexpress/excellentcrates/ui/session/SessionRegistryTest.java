package su.nightexpress.excellentcrates.ui.session;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionRegistryTest {

    @Test
    void replacingSessionInvalidatesOldIdentityAndKeepsNewCurrent() {
        SessionRegistry<String> registry = new SessionRegistry<>();
        UUID playerId = UUID.randomUUID();

        UserSession<String> oldSession = registry.begin(playerId, "old");
        UserSession<String> currentSession = registry.begin(playerId, "new");

        assertTrue(oldSession.isInvalidated());
        assertFalse(registry.isCurrent(oldSession));
        assertTrue(registry.isCurrent(currentSession));
        assertSame(currentSession, registry.current(playerId));
    }

    @Test
    void releasingStaleSessionCannotRemoveItsReplacement() {
        SessionRegistry<String> registry = new SessionRegistry<>();
        UUID playerId = UUID.randomUUID();

        UserSession<String> oldSession = registry.begin(playerId, "old");
        UserSession<String> currentSession = registry.begin(playerId, "new");

        assertFalse(registry.release(oldSession));
        assertSame(currentSession, registry.current(playerId));
        assertTrue(registry.release(currentSession));
        assertTrue(currentSession.isInvalidated());
        assertFalse(registry.isCurrent(currentSession));
    }

    @Test
    void closeCallbackGuardAllowsOnlyOneOwner() {
        UserSession<String> session = new UserSession<>(UUID.randomUUID(), 1L, "menu");

        assertTrue(session.beginClose());
        assertFalse(session.beginClose());
    }

    @Test
    void clearInvalidatesEverySession() {
        SessionRegistry<String> registry = new SessionRegistry<>();
        UserSession<String> first = registry.begin(UUID.randomUUID(), "first");
        UserSession<String> second = registry.begin(UUID.randomUUID(), "second");

        registry.clear();

        assertTrue(first.isInvalidated());
        assertTrue(second.isInvalidated());
        assertTrue(registry.all().isEmpty());
    }

    @Test
    void queuedCloseForOldDialogCannotReleaseReplacementSession() {
        SessionRegistry<String> registry = new SessionRegistry<>();
        UUID playerId = UUID.randomUUID();
        registry.begin(playerId, "old-dialog");
        UserSession<String> captured = registry.current(playerId);
        Runnable queuedClose = () -> registry.release(captured);

        UserSession<String> replacement = registry.begin(playerId, "replacement-dialog");
        queuedClose.run();

        assertSame(replacement, registry.current(playerId));
        assertTrue(registry.isCurrent(replacement));
    }
}
