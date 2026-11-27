package su.nightexpress.excellentcrates.user;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import su.nightexpress.excellentcrates.CratesPlugin;
import su.nightexpress.excellentcrates.data.DataHandler;
import su.nightexpress.nightcore.db.AbstractUserManager;

import java.util.UUID;

public class UserManager extends AbstractUserManager<CratesPlugin, CrateUser> {

    private static final int FETCH_LOCK_COUNT = 64;
    private final Object[] fetchLocks;

    public UserManager(@NotNull CratesPlugin plugin, @NotNull DataHandler dataHandler) {
        super(plugin, dataHandler);
        this.fetchLocks = new Object[FETCH_LOCK_COUNT];
        for (int index = 0; index < this.fetchLocks.length; index++) {
            this.fetchLocks[index] = new Object();
        }
    }

    @Override
    @NotNull
    public CrateUser create(@NotNull UUID uuid, @NotNull String name) {
        return new CrateUser(uuid, name);
    }

    @Override
    @Nullable
    public CrateUser getFromDatabase(@NotNull String name) {
        CrateUser fetched = super.getFromDatabase(name);
        if (fetched == null) return null;

        UUID uuid = fetched.getId();
        Object lock = this.fetchLocks[uuid.hashCode() & (FETCH_LOCK_COUNT - 1)];
        synchronized (lock) {
            return this.getCanonical(fetched);
        }
    }

    @Override
    @Nullable
    public CrateUser getFromDatabase(@NotNull UUID uuid) {
        Object lock = this.fetchLocks[uuid.hashCode() & (FETCH_LOCK_COUNT - 1)];
        synchronized (lock) {
            CrateUser cached = this.getLoaded(uuid);
            if (cached != null) return cached;

            CrateUser fetched = super.getFromDatabase(uuid);
            return fetched == null ? null : this.getCanonical(fetched);
        }
    }

    private CrateUser getCanonical(@NotNull CrateUser fetched) {
        CrateUser cached = this.getLoaded(fetched.getId());
        if (cached != null) return cached;

        this.cacheTemporary(fetched);
        CrateUser canonical = this.getLoaded(fetched.getId());
        return canonical == null ? fetched : canonical;
    }

    @Override
    protected void onShutdown() {
        try {
            this.dataManager.saveUsersFully(this.getLoaded());
        }
        finally {
            super.onShutdown();
        }
    }

}
