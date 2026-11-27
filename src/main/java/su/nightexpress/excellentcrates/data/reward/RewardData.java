package su.nightexpress.excellentcrates.data.reward;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import su.nightexpress.excellentcrates.api.crate.Reward;
import su.nightexpress.excellentcrates.crate.impl.Crate;
import su.nightexpress.excellentcrates.data.DataManager;
import su.nightexpress.nightcore.util.TimeUtil;

import java.util.Locale;

public class RewardData {

    private final String crateId;
    private final String rewardId;
    private final String holder;
    private int rolls;
    private long cooldownUntil;
    private boolean saveRequired;
    private long revision;
    private volatile Runnable mutationListener = () -> {};

    @NotNull
    public static RewardData create(@NotNull Reward reward, @Nullable Player player) {
        Crate crate = reward.getCrate();
        String holder = DataManager.getHolder(reward, player);
        return new RewardData(crate.getId(), reward.getId(), holder, 0, 0L);
    }

    public RewardData(@NotNull String crateId, @NotNull String rewardId, @NotNull String holder, int rolls, long cooldownUntil) {
        this.crateId = crateId.toLowerCase(Locale.ROOT);
        this.rewardId = rewardId.toLowerCase(Locale.ROOT);
        this.holder = holder.toLowerCase(Locale.ROOT);
        this.rolls = rolls;
        this.cooldownUntil = cooldownUntil;
    }

    public void setMutationListener(@NotNull Runnable listener) {
        this.mutationListener = listener;
    }

    private void changed() {
        this.mutationListener.run();
    }

    public synchronized boolean isSaveRequired() {
        return this.saveRequired;
    }

    public void setSaveRequired(boolean saveRequired) {
        boolean changed;
        synchronized (this) {
            changed = this.saveRequired != saveRequired || saveRequired;
            if (changed) {
                this.saveRequired = saveRequired;
                this.revision++;
            }
        }
        if (changed) this.changed();
    }

    @Nullable
    public synchronized SaveSnapshot snapshotIfSaveRequired() {
        if (!this.saveRequired) return null;
        RewardData snapshot = new RewardData(this.crateId, this.rewardId, this.holder, this.rolls, this.cooldownUntil);
        return new SaveSnapshot(this, snapshot, this.revision);
    }

    public synchronized void clearSaveRequiredIfUnchanged(long savedRevision) {
        if (this.revision == savedRevision) this.saveRequired = false;
    }

    public synchronized long getRevision() {
        return this.revision;
    }

    public boolean replaceSynchronizedDataIfUnchanged(@NotNull RewardData fresh, long expectedRevision) {
        synchronized (this) {
            if (this.revision != expectedRevision || this.saveRequired) return false;
            this.rolls = fresh.getRolls();
            this.cooldownUntil = fresh.getCooldownUntil();
            this.revision++;
        }
        this.changed();
        return true;
    }

    public record SaveSnapshot(@NotNull RewardData source, @NotNull RewardData snapshot, long revision) {}

    public void reset() {
        synchronized (this) {
            this.rolls = 0;
            this.cooldownUntil = 0L;
            this.saveRequired = true;
            this.revision++;
        }
        this.changed();
    }

    public boolean isOnCooldown() {
        return !this.isCooldownExpired();
    }

    public synchronized boolean isCooldownExpired() {
        return this.cooldownUntil > 0L && TimeUtil.isPassed(this.cooldownUntil);
    }

    public void addRoll(int amount) {
        synchronized (this) {
            this.rolls += amount;
            this.saveRequired = true;
            this.revision++;
        }
        this.changed();
    }

    @NotNull
    public String getCrateId() {
        return this.crateId;
    }

    @NotNull
    public String getRewardId() {
        return this.rewardId;
    }

    @NotNull
    public String getHolder() {
        return this.holder;
    }

    public synchronized int getRolls() {
        return this.rolls;
    }

    public void setRolls(int rolls) {
        synchronized (this) {
            this.rolls = rolls;
            this.saveRequired = true;
            this.revision++;
        }
        this.changed();
    }

    public synchronized long getCooldownUntil() {
        return this.cooldownUntil;
    }

    public void setCooldownUntil(long cooldownUntil) {
        synchronized (this) {
            this.cooldownUntil = cooldownUntil;
            this.saveRequired = true;
            this.revision++;
        }
        this.changed();
    }
}
