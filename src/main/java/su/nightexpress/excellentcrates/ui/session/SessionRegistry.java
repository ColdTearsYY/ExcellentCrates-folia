package su.nightexpress.excellentcrates.ui.session;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

/**
 * Plugin-owned, concurrency-safe registry of active player UI sessions.
 * <p>
 * Replaces NightCore's static {@code MenuRegistry}/{@code Dialogs} maps: entries are keyed by player UUID,
 * guarded by {@link ConcurrentHashMap}, and always carry a monotonically increasing sequence number so owners
 * can tell whether the session they captured is still the live one.
 *
 * @param <T> session owner type.
 */
public final class SessionRegistry<T> {

    private final Map<UUID, UserSession<T>> sessions;
    private final AtomicLong                sequence;

    public SessionRegistry() {
        this.sessions = new ConcurrentHashMap<>();
        this.sequence = new AtomicLong();
    }

    /**
     * Allocates a fresh session for the player. Any previous session of the same player is invalidated
     * immediately, so callbacks holding it become stale on purpose.
     */
    @NotNull
    public UserSession<T> begin(@NotNull UUID playerId, @NotNull T owner) {
        UserSession<T> session = new UserSession<>(playerId, this.sequence.incrementAndGet(), owner);

        UserSession<T> previous = this.sessions.put(playerId, session);
        if (previous != null) {
            previous.invalidate();
        }

        return session;
    }

    @Nullable
    public UserSession<T> current(@NotNull UUID playerId) {
        return this.sessions.get(playerId);
    }

    @Nullable
    public UserSession<T> current(@NotNull UUID playerId, @NotNull T owner) {
        UserSession<T> session = this.sessions.get(playerId);
        return session != null && session.owner().equals(owner) ? session : null;
    }

    public boolean isCurrent(@Nullable UserSession<T> session) {
        if (session == null || session.isInvalidated()) return false;

        return this.sessions.get(session.playerId()) == session;
    }

    /**
     * Removes the session only when it is still the live one.
     *
     * @return true when this call retired the session, false when it was already stale/replaced.
     */
    public boolean release(@Nullable UserSession<T> session) {
        if (session == null) return false;
        if (!this.sessions.remove(session.playerId(), session)) return false;

        session.invalidate();
        return true;
    }

    /**
     * Removes and invalidates the player's session regardless of its owner.
     */
    @Nullable
    public UserSession<T> invalidate(@NotNull UUID playerId) {
        UserSession<T> session = this.sessions.remove(playerId);
        if (session != null) {
            session.invalidate();
        }
        return session;
    }

    @NotNull
    public List<UserSession<T>> byOwner(@NotNull T owner) {
        List<UserSession<T>> result = new ArrayList<>();
        for (UserSession<T> session : this.sessions.values()) {
            if (session.owner().equals(owner)) {
                result.add(session);
            }
        }
        return result;
    }

    @NotNull
    public List<UserSession<T>> matching(@NotNull Predicate<UserSession<T>> predicate) {
        List<UserSession<T>> result = new ArrayList<>();
        for (UserSession<T> session : this.sessions.values()) {
            if (predicate.test(session)) {
                result.add(session);
            }
        }
        return result;
    }

    @NotNull
    public Collection<UserSession<T>> all() {
        return new ArrayList<>(this.sessions.values());
    }

    public int size() {
        return this.sessions.size();
    }

    @NotNull
    public List<T> owners() {
        List<T> owners = new ArrayList<>();
        for (UserSession<T> session : this.sessions.values()) {
            owners.add(session.owner());
        }
        return owners;
    }

    public void clear() {
        for (UserSession<T> session : this.sessions.values()) {
            session.invalidate();
        }
        this.sessions.clear();
    }
}
