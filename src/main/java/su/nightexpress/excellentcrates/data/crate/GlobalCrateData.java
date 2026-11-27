package su.nightexpress.excellentcrates.data.crate;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import su.nightexpress.excellentcrates.api.crate.Reward;
import su.nightexpress.excellentcrates.crate.impl.Crate;

import java.util.Locale;
import java.util.UUID;

public class GlobalCrateData {

    private final String crateId;
    private UUID latestOpenerId;
    private String latestOpenerName;
    private String latestRewardId;
    private boolean dirty;
    private long revision;
    private volatile Runnable mutationListener = () -> {};

    @NotNull
    public static GlobalCrateData create(@NotNull Crate crate) {
        return new GlobalCrateData(crate.getId(), null, null, null);
    }

    public GlobalCrateData(@NotNull String crateId, @Nullable UUID latestOpenerId,
                           @Nullable String latestOpenerName, @Nullable String latestRewardId) {
        this.crateId = crateId.toLowerCase(Locale.ROOT);
        this.latestOpenerId = latestOpenerId;
        this.latestOpenerName = latestOpenerName;
        this.latestRewardId = latestRewardId;
    }

    public void setMutationListener(@NotNull Runnable listener) {
        this.mutationListener = listener;
    }

    private void changed() {
        this.mutationListener.run();
    }

    public synchronized boolean isDirty() {
        return this.dirty;
    }

    public void setDirty(boolean dirty) {
        boolean changed;
        synchronized (this) {
            changed = this.dirty != dirty || dirty;
            if (changed) {
                this.dirty = dirty;
                this.revision++;
            }
        }
        if (changed) this.changed();
    }

    public synchronized SaveSnapshot snapshotIfDirty() {
        if (!this.dirty) return null;
        GlobalCrateData snapshot = new GlobalCrateData(this.crateId, this.latestOpenerId, this.latestOpenerName, this.latestRewardId);
        return new SaveSnapshot(this, snapshot, this.revision);
    }

    public synchronized void clearDirtyIfUnchanged(long savedRevision) {
        if (this.revision == savedRevision) this.dirty = false;
    }

    public synchronized long getRevision() {
        return this.revision;
    }

    public boolean replaceSynchronizedDataIfUnchanged(@NotNull GlobalCrateData fresh, long expectedRevision) {
        synchronized (this) {
            if (this.revision != expectedRevision || this.dirty) return false;
            this.latestOpenerId = fresh.getLatestOpenerId();
            this.latestOpenerName = fresh.getLatestOpenerName();
            this.latestRewardId = fresh.getLatestRewardId();
            this.revision++;
        }
        this.changed();
        return true;
    }

    public void setLatestOpener(@NotNull Player player) {
        synchronized (this) {
            this.latestOpenerId = player.getUniqueId();
            this.latestOpenerName = player.getName();
            this.dirty = true;
            this.revision++;
        }
        this.changed();
    }

    public void setLatestReward(@NotNull Reward reward) {
        synchronized (this) {
            this.latestRewardId = reward.getId();
            this.dirty = true;
            this.revision++;
        }
        this.changed();
    }

    public record SaveSnapshot(@NotNull GlobalCrateData source, @NotNull GlobalCrateData snapshot, long revision) {}

    @NotNull
    public String getCrateId() {
        return this.crateId;
    }

    @Nullable
    public synchronized UUID getLatestOpenerId() {
        return this.latestOpenerId;
    }

    @Nullable
    public synchronized String getLatestOpenerName() {
        return this.latestOpenerName;
    }

    @Nullable
    public synchronized String getLatestRewardId() {
        return this.latestRewardId;
    }
}
