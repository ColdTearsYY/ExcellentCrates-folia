package su.nightexpress.excellentcrates.data.crate;

import su.nightexpress.nightcore.util.TimeUtil;

public class UserCrateData {

    private long cooldownTimestamp;
    private int openingStreak;
    private int openings;
    private int milestone;

    // Gson may instantiate this object without running field initializers; lock() repairs null state.
    private transient volatile Object mutationOwner = this;
    private transient volatile Runnable changeListener = () -> {};

    public UserCrateData() {
        this(0L, 0, 0, 0);
    }

    public UserCrateData(long cooldownTimestamp, int openingStreak, int openings, int milestone) {
        this.cooldownTimestamp = cooldownTimestamp;
        this.openingStreak = Math.max(0, openingStreak);
        this.openings = Math.max(0, openings);
        this.milestone = Math.max(0, milestone);
    }

    private Object lock() {
        Object current = this.mutationOwner;
        if (current != null) return current;
        synchronized (this) {
            if (this.mutationOwner == null) this.mutationOwner = this;
            return this.mutationOwner;
        }
    }

    public void setMutationOwner(Object owner, Runnable listener) {
        Object previous = this.lock();
        synchronized (previous) {
            this.mutationOwner = owner == null ? this : owner;
            this.changeListener = listener == null ? () -> {} : listener;
        }
    }

    private void changed() {
        Runnable listener = this.changeListener;
        if (listener != null) listener.run();
    }

    public UserCrateData snapshot() {
        synchronized (this.lock()) {
            return new UserCrateData(this.cooldownTimestamp, this.openingStreak, this.openings, this.milestone);
        }
    }

    public void copyFrom(UserCrateData other) {
        UserCrateData snapshot = other.snapshot();
        synchronized (this.lock()) {
            this.cooldownTimestamp = snapshot.cooldownTimestamp;
            this.openingStreak = snapshot.openingStreak;
            this.openings = snapshot.openings;
            this.milestone = snapshot.milestone;
            this.changed();
        }
    }

    public void resetCooldownAndStreak() {
        synchronized (this.lock()) {
            this.setCooldownTimestamp(0L);
            this.setOpeningStreak(0);
        }
    }

    private void queryStreak() {
        if (this.cooldownTimestamp > 0 && TimeUtil.isPassed(this.cooldownTimestamp)) this.resetCooldownAndStreak();
    }

    public int queryOpeningStreak() {
        synchronized (this.lock()) {
            this.queryStreak();
            return this.openingStreak;
        }
    }

    public long queryCooldownTimestamp() {
        synchronized (this.lock()) {
            this.queryStreak();
            return this.cooldownTimestamp;
        }
    }

    public void setCooldown(long seconds) {
        this.setCooldownTimestamp(TimeUtil.createFutureTimestamp(seconds));
    }

    public boolean isOnCooldown() {
        return this.queryCooldownTimestamp() != 0;
    }

    public boolean isCooldownPermanent() {
        synchronized (this.lock()) {
            return this.cooldownTimestamp < 0;
        }
    }

    public void addOpeningStreak(int amount) {
        synchronized (this.lock()) {
            this.setOpeningStreak(this.openingStreak + Math.abs(amount));
        }
    }

    public void addOpenings(int amount) {
        synchronized (this.lock()) {
            this.setOpenings(this.openings + Math.abs(amount));
        }
    }

    public void addMilestones(int amount) {
        synchronized (this.lock()) {
            this.setMilestone(this.milestone + Math.abs(amount));
        }
    }

    public long getCooldownTimestamp() {
        synchronized (this.lock()) {
            return this.cooldownTimestamp;
        }
    }

    public void setCooldownTimestamp(long value) {
        synchronized (this.lock()) {
            this.cooldownTimestamp = value;
            this.changed();
        }
    }

    public int getOpeningStreak() {
        synchronized (this.lock()) {
            return this.openingStreak;
        }
    }

    public void setOpeningStreak(int value) {
        synchronized (this.lock()) {
            this.openingStreak = Math.max(0, value);
            this.changed();
        }
    }

    public int getOpenings() {
        synchronized (this.lock()) {
            return this.openings;
        }
    }

    public void setOpenings(int value) {
        synchronized (this.lock()) {
            this.openings = Math.max(0, value);
            this.changed();
        }
    }

    public int getMilestone() {
        synchronized (this.lock()) {
            return this.milestone;
        }
    }

    public void setMilestone(int value) {
        synchronized (this.lock()) {
            this.milestone = Math.max(0, value);
            this.changed();
        }
    }
}
