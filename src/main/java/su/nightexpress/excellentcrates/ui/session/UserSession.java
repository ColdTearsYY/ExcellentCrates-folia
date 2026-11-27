package su.nightexpress.excellentcrates.ui.session;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A player-owned UI session (menu, native dialog or chat input).
 * <p>
 * Sessions are immutable identities: every (re)open allocates a new sequence number, so a callback that
 * captured an older session can detect that it has been superseded and must not close, refresh or settle
 * the replacement session.
 *
 * @param <T> owner type (menu instance, dialog handle, etc).
 */
public final class UserSession<T> {

    private final UUID          playerId;
    private final long          sequence;
    private final T             owner;
    private final AtomicBoolean closeHandled;

    private volatile Object  viewToken;
    private volatile boolean invalidated;

    public UserSession(@NotNull UUID playerId, long sequence, @NotNull T owner) {
        this.playerId = playerId;
        this.sequence = sequence;
        this.owner = owner;
        this.closeHandled = new AtomicBoolean(false);
    }

    @NotNull
    public UUID playerId() {
        return this.playerId;
    }

    public long sequence() {
        return this.sequence;
    }

    @NotNull
    public T owner() {
        return this.owner;
    }

    @Nullable
    public Object viewToken() {
        return this.viewToken;
    }

    public void setViewToken(@Nullable Object viewToken) {
        this.viewToken = viewToken;
    }

    /**
     * Identity check used to reject click/close events and scheduled callbacks that belong to a previous
     * inventory view of the same player.
     */
    public boolean matchesView(@Nullable Object token) {
        return token != null && token == this.viewToken;
    }

    public boolean isInvalidated() {
        return this.invalidated;
    }

    public void invalidate() {
        this.invalidated = true;
    }

    /**
     * @return true only for the first caller, so close/settlement callbacks stay exactly-once even when a
     * close event races an explicit close.
     */
    public boolean beginClose() {
        return this.closeHandled.compareAndSet(false, true);
    }

    public boolean isCloseHandled() {
        return this.closeHandled.get();
    }

    @Override
    public String toString() {
        return "UserSession{" + this.playerId + "#" + this.sequence + " -> " + this.owner + '}';
    }
}
