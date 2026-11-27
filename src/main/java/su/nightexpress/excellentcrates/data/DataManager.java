package su.nightexpress.excellentcrates.data;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import su.nightexpress.excellentcrates.CratesPlugin;
import su.nightexpress.excellentcrates.api.crate.Reward;
import su.nightexpress.excellentcrates.config.Config;
import su.nightexpress.excellentcrates.crate.impl.Crate;
import su.nightexpress.excellentcrates.crate.reward.RewardKey;
import su.nightexpress.excellentcrates.data.crate.GlobalCrateData;
import su.nightexpress.excellentcrates.data.reward.RewardData;
import su.nightexpress.nightcore.manager.AbstractManager;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.Function;
import java.util.stream.Collectors;

public class DataManager extends AbstractManager<CratesPlugin> {

    private static final Duration SHUTDOWN_WRITE_TIMEOUT = Duration.ofSeconds(25);

    private final Map<String, GlobalCrateData> crateDataMap;
    private final Map<RewardKey, RewardData> rewardLimitMap;
    private final Map<String, PendingCrateDelete> pendingCrateDeletes;
    private final Map<String, PendingRewardDelete> pendingRewardDeletes;
    private final Object cacheMutationLock;
    private final Object writesLock;
    private final Set<CompletableFuture<Void>> pendingWrites;

    private long crateDataMutationVersion;
    private long rewardLimitMutationVersion;
    private volatile boolean shuttingDown;
    private volatile boolean dataLoaded;

    public DataManager(@NotNull CratesPlugin plugin) {
        super(plugin);
        this.crateDataMap = new ConcurrentHashMap<>();
        this.rewardLimitMap = new ConcurrentHashMap<>();
        this.pendingCrateDeletes = new ConcurrentHashMap<>();
        this.pendingRewardDeletes = new ConcurrentHashMap<>();
        this.cacheMutationLock = new Object();
        this.writesLock = new Object();
        this.pendingWrites = new HashSet<>();
    }

    @Override
    protected void onLoad() {
        this.plugin.runTaskAsync(this::loadData);
        this.addAsyncTask(this::saveCrateDatas, Config.DATA_CRATE_DATA_SAVE_INTERVAL.get());
        this.addAsyncTask(this::saveRewardLimits, Config.DATA_REWARD_LIMITS_SAVE_INTERVAL.get());
    }

    @Override
    protected void onShutdown() {
        synchronized (this.writesLock) {
            this.shuttingDown = true;
        }

        long deadline = System.nanoTime() + SHUTDOWN_WRITE_TIMEOUT.toNanos();
        boolean drained = false;
        for (int attempt = 0; attempt < 3; attempt++) {
            this.saveData(true);
            long remaining = deadline - System.nanoTime();
            drained = remaining > 0L && this.awaitPendingWrites(Duration.ofNanos(remaining));
            if (!drained) break;
            synchronized (this.cacheMutationLock) {
                if (!this.hasUnsavedState()) break;
            }
        }
        synchronized (this.cacheMutationLock) {
            this.dataLoaded = false;
            if (drained && !this.hasUnsavedState()) {
                this.crateDataMap.clear();
                this.rewardLimitMap.clear();
                this.pendingCrateDeletes.clear();
                this.pendingRewardDeletes.clear();
            }
            else {
                this.plugin.error("ExcellentCrates data shutdown did not persist every dirty record; retaining in-memory state until the plugin is unloaded.");
            }
        }
    }

    public void saveData() {
        this.saveData(false);
    }

    private void saveData(boolean duringShutdown) {
        this.saveCrateDatas(duringShutdown);
        this.saveRewardLimits(duringShutdown);
    }

    public void saveCrateDatas() {
        this.saveCrateDatas(false);
    }

    private void saveCrateDatas(boolean duringShutdown) {
        synchronized (this.cacheMutationLock) {
            if (this.shuttingDown && !duringShutdown) return;
            this.retryPendingCrateDeletes(duringShutdown);

            List<GlobalCrateData.SaveSnapshot> snapshots = new ArrayList<>();
            this.crateDataMap.values().forEach(data -> {
                GlobalCrateData.SaveSnapshot snapshot = data.snapshotIfDirty();
                if (snapshot != null) snapshots.add(snapshot);
            });
            if (snapshots.isEmpty()) return;

            Set<GlobalCrateData> dataSet = snapshots.stream()
                .map(GlobalCrateData.SaveSnapshot::snapshot)
                .collect(Collectors.toSet());
            this.submitTrackedWrite(
                () -> this.plugin.getDataHandler().enqueueUpsertCrateDatas(dataSet), duringShutdown, (ignored, failure) -> {
                if (failure != null) return;
                synchronized (this.cacheMutationLock) {
                    snapshots.forEach(snapshot -> snapshot.source().clearDirtyIfUnchanged(snapshot.revision()));
                    this.crateDataMutationVersion++;
                    for (GlobalCrateData.SaveSnapshot snapshot : snapshots) {
                        String crateId = snapshot.source().getCrateId();
                        PendingCrateDelete pending = this.pendingCrateDeletes.get(crateId);
                        if (pending != null && this.crateDataMap.get(crateId) == snapshot.source()) {
                            this.pendingCrateDeletes.remove(crateId, pending);
                        }
                    }
                }
            });
        }
    }

    public void saveRewardLimits() {
        this.saveRewardLimits(false);
    }

    private void saveRewardLimits(boolean duringShutdown) {
        synchronized (this.cacheMutationLock) {
            if (this.shuttingDown && !duringShutdown) return;
            this.retryPendingRewardDeletes(duringShutdown);

            List<RewardData.SaveSnapshot> snapshots = new ArrayList<>();
            this.rewardLimitMap.values().forEach(data -> {
                RewardData.SaveSnapshot snapshot = data.snapshotIfSaveRequired();
                if (snapshot != null) snapshots.add(snapshot);
            });
            if (snapshots.isEmpty()) return;

            Set<RewardData> limits = snapshots.stream()
                .map(RewardData.SaveSnapshot::snapshot)
                .collect(Collectors.toSet());
            this.submitTrackedWrite(
                () -> this.plugin.getDataHandler().enqueueUpsertRewardLimits(limits), duringShutdown, (ignored, failure) -> {
                if (failure != null) return;
                synchronized (this.cacheMutationLock) {
                    snapshots.forEach(snapshot -> snapshot.source().clearSaveRequiredIfUnchanged(snapshot.revision()));
                    this.rewardLimitMutationVersion++;
                }
            });
        }
    }

    public void loadData() {
        if (this.shuttingDown) return;
        this.loadCrateDatas();
        this.loadRewardLimits();
        if (!this.shuttingDown) this.dataLoaded = true;
    }

    public void loadCrateDatas() {
        if (this.shuttingDown) return;
        long queryVersion;
        synchronized (this.cacheMutationLock) {
            queryVersion = this.crateDataMutationVersion;
        }

        List<GlobalCrateData> loaded = this.plugin.getDataHandler().loadCrateDatas();
        synchronized (this.cacheMutationLock) {
            if (this.shuttingDown || queryVersion != this.crateDataMutationVersion) return;
            for (GlobalCrateData data : loaded) {
                if (data == null) continue;
                String crateId = normalize(data.getCrateId());
                if (this.pendingCrateDeletes.containsKey(crateId)) continue;

                GlobalCrateData current = this.crateDataMap.get(crateId);
                if (current == null) {
                    this.bind(data);
                    if (this.crateDataMap.putIfAbsent(crateId, data) == null) {
                        this.crateDataMutationVersion++;
                        continue;
                    }
                    current = this.crateDataMap.get(crateId);
                }
                if (current != null) current.replaceSynchronizedDataIfUnchanged(data, current.getRevision());
            }
        }
    }

    public void loadRewardLimits() {
        if (this.shuttingDown) return;
        long queryVersion;
        synchronized (this.cacheMutationLock) {
            queryVersion = this.rewardLimitMutationVersion;
        }

        List<RewardData> loaded = this.plugin.getDataHandler().loadRewardLimits();
        synchronized (this.cacheMutationLock) {
            if (this.shuttingDown || queryVersion != this.rewardLimitMutationVersion) return;
            for (RewardData limit : loaded) {
                if (limit != null) this.mergeRewardLimit(limit);
            }
        }
    }

    private void mergeRewardLimit(@NotNull RewardData limit) {
        RewardKey key = getRewardKey(limit);
        if (this.isRewardDeletePending(key)) return;

        RewardData current = this.rewardLimitMap.get(key);
        if (current == null) {
            this.bind(limit);
            if (this.rewardLimitMap.putIfAbsent(key, limit) == null) {
                this.rewardLimitMutationVersion++;
                return;
            }
            current = this.rewardLimitMap.get(key);
        }
        if (current != null) current.replaceSynchronizedDataIfUnchanged(limit, current.getRevision());
    }

    public void handleSynchronization() {
        if (!this.isDataLoaded() || this.shuttingDown) return;
        if (Config.isCrateDataSynchronized()) this.loadCrateDatas();
        if (Config.isRewardLimitsSynchronized()) this.loadRewardLimits();
    }

    public void handleCrateRemoval(@NotNull Crate crate) {
        if (Config.isCrateDataSynchronized()) this.deleteCrateData(crate);
        if (Config.isRewardLimitsSynchronized()) this.deleteRewardLimits(crate);
    }

    public void handleRewardRemoval(@NotNull Reward reward) {
        if (Config.isRewardLimitsSynchronized()) this.deleteRewardLimits(reward);
    }

    public boolean isDataLoaded() {
        return this.dataLoaded;
    }

    @NotNull
    public Set<GlobalCrateData> getCrateDatas() {
        return new HashSet<>(this.crateDataMap.values());
    }

    @Nullable
    public GlobalCrateData getCrateData(@NotNull String crateId) {
        return this.crateDataMap.get(normalize(crateId));
    }

    @NotNull
    public GlobalCrateData getCrateDataOrCreate(@NotNull Crate crate) {
        String crateId = normalize(crate.getId());
        synchronized (this.cacheMutationLock) {
            if (this.shuttingDown) throw new IllegalStateException("Data manager is shutting down");
            GlobalCrateData current = this.crateDataMap.get(crateId);
            if (current != null) return current;

            this.pendingCrateDeletes.remove(crateId);
            GlobalCrateData fresh = GlobalCrateData.create(crate);
            this.bind(fresh);
            fresh.setDirty(true);
            this.crateDataMap.put(crateId, fresh);
            this.crateDataMutationVersion++;
            this.enqueueCrateSnapshot(fresh, false);
            return fresh;
        }
    }

    private void bind(@NotNull GlobalCrateData data) {
        data.setMutationListener(() -> {
            synchronized (this.cacheMutationLock) {
                this.crateDataMutationVersion++;
            }
        });
    }

    public void deleteCrateData(@NotNull Crate crate) {
        String crateId = normalize(crate.getId());
        synchronized (this.cacheMutationLock) {
            if (this.shuttingDown) return;
            this.crateDataMutationVersion++;
            PendingCrateDelete request = new PendingCrateDelete(crate);
            this.pendingCrateDeletes.put(crateId, request);
            this.crateDataMap.remove(crateId);
            this.enqueueCrateDelete(crateId, request, false);
        }
    }

    private void enqueueCrateSnapshot(@NotNull GlobalCrateData data, boolean duringShutdown) {
        GlobalCrateData.SaveSnapshot snapshot = data.snapshotIfDirty();
        if (snapshot == null) return;
        Set<GlobalCrateData> batch = Set.of(snapshot.snapshot());
        this.submitTrackedWrite(
            () -> this.plugin.getDataHandler().enqueueUpsertCrateDatas(batch), duringShutdown, (ignored, failure) -> {
            if (failure != null) return;
            synchronized (this.cacheMutationLock) {
                snapshot.source().clearDirtyIfUnchanged(snapshot.revision());
                this.crateDataMutationVersion++;
                String crateId = snapshot.source().getCrateId();
                if (this.crateDataMap.get(crateId) == snapshot.source()) {
                    PendingCrateDelete pending = this.pendingCrateDeletes.get(crateId);
                    if (pending != null) this.pendingCrateDeletes.remove(crateId, pending);
                }
            }
        });
    }

    private void enqueueCrateDelete(@NotNull String crateId, @NotNull PendingCrateDelete request, boolean duringShutdown) {
        if (!request.inFlight.compareAndSet(false, true)) return;
        this.submitTrackedWrite(
            () -> this.plugin.getDataHandler().enqueueDeleteCrateData(request.crate), duringShutdown, (ignored, failure) -> {
            request.inFlight.set(false);
            if (failure != null) return;
            synchronized (this.cacheMutationLock) {
                this.pendingCrateDeletes.remove(crateId, request);
                this.crateDataMutationVersion++;
            }
        });
    }

    @NotNull
    public RewardData getRewardLimitOrCreate(@NotNull Reward reward, @Nullable Player player) {
        RewardKey key = getRewardKey(reward, player);
        synchronized (this.cacheMutationLock) {
            if (this.shuttingDown) throw new IllegalStateException("Data manager is shutting down");
            RewardData current = this.rewardLimitMap.get(key);
            if (current != null) return current;

            this.preservePendingRewardDeletes(key);
            RewardData fresh = RewardData.create(reward, player);
            this.bind(fresh);
            fresh.setSaveRequired(true);
            this.rewardLimitMap.put(key, fresh);
            this.rewardLimitMutationVersion++;
            this.enqueueRewardSnapshot(fresh, false);
            return fresh;
        }
    }

    @Nullable
    public RewardData getRewardLimit(@NotNull Reward reward, @Nullable Player player) {
        return this.rewardLimitMap.get(getRewardKey(reward, player));
    }

    @NotNull
    public Set<RewardData> getRewardLimits() {
        return new HashSet<>(this.rewardLimitMap.values());
    }

    private void bind(@NotNull RewardData data) {
        data.setMutationListener(() -> {
            synchronized (this.cacheMutationLock) {
                this.rewardLimitMutationVersion++;
            }
        });
    }

    public void deleteRewardLimit(@NotNull RewardData limit) {
        RewardKey key = getRewardKey(limit);
        synchronized (this.cacheMutationLock) {
            if (this.shuttingDown) return;
            this.rewardLimitMutationVersion++;
            RewardData target = new RewardData(limit.getCrateId(), limit.getRewardId(), limit.getHolder(), limit.getRolls(), limit.getCooldownUntil());
            this.addPendingRewardDelete("limit:" + key, candidate -> candidate.equals(key),
                preserved -> this.plugin.getDataHandler().enqueueDeleteRewardLimit(target));
            this.rewardLimitMap.remove(key);
        }
    }

    public void deleteRewardLimits(@NotNull Crate crate) {
        String crateId = normalize(crate.getId());
        synchronized (this.cacheMutationLock) {
            if (this.shuttingDown) return;
            this.rewardLimitMutationVersion++;
            this.addPendingRewardDelete("crate:" + crateId, key -> key.crateId().equals(crateId),
                preserved -> this.plugin.getDataHandler().enqueueDeleteRewardLimits(crate, preserved));
            this.rewardLimitMap.keySet().removeIf(key -> key.crateId().equals(crateId));
        }
    }

    public void deleteRewardLimits(@NotNull Reward reward) {
        String crateId = normalize(reward.getCrate().getId());
        String rewardId = normalize(reward.getId());
        synchronized (this.cacheMutationLock) {
            if (this.shuttingDown) return;
            this.rewardLimitMutationVersion++;
            this.addPendingRewardDelete("reward:" + crateId + ":" + rewardId,
                key -> key.crateId().equals(crateId) && key.rewardId().equals(rewardId),
                preserved -> this.plugin.getDataHandler().enqueueDeleteRewardLimits(reward, preserved));
            this.rewardLimitMap.keySet().removeIf(key -> key.crateId().equals(crateId) && key.rewardId().equals(rewardId));
        }
    }

    public void deleteRewardLimits(@NotNull UUID playerId) {
        String holder = playerId.toString().toLowerCase(Locale.ROOT);
        synchronized (this.cacheMutationLock) {
            if (this.shuttingDown) return;
            this.rewardLimitMutationVersion++;
            this.addPendingRewardDelete("player:" + holder, key -> key.holder().equals(holder),
                preserved -> this.plugin.getDataHandler().enqueueDeleteRewardLimits(playerId, preserved));
            this.rewardLimitMap.keySet().removeIf(key -> key.holder().equals(holder));
        }
    }

    private void addPendingRewardDelete(@NotNull String id, @NotNull Predicate<RewardKey> matches,
                                       @NotNull Function<Set<RewardKey>, CompletableFuture<Void>> submit) {
        PendingRewardDelete request = new PendingRewardDelete(matches, submit);
        this.pendingRewardDeletes.put(id, request);
        this.enqueueRewardDelete(id, request, false);
    }

    private void enqueueRewardSnapshot(@NotNull RewardData data, boolean duringShutdown) {
        RewardData.SaveSnapshot snapshot = data.snapshotIfSaveRequired();
        if (snapshot == null) return;
        Set<RewardData> batch = Set.of(snapshot.snapshot());
        this.submitTrackedWrite(
            () -> this.plugin.getDataHandler().enqueueUpsertRewardLimits(batch), duringShutdown, (ignored, failure) -> {
            if (failure != null) return;
            synchronized (this.cacheMutationLock) {
                snapshot.source().clearSaveRequiredIfUnchanged(snapshot.revision());
                this.rewardLimitMutationVersion++;
            }
        });
    }

    private void enqueueRewardDelete(@NotNull String id, @NotNull PendingRewardDelete request, boolean duringShutdown) {
        if (!request.inFlight.compareAndSet(false, true)) return;
        Set<RewardKey> preserved = Set.copyOf(request.preserved);
        this.submitTrackedWrite(() -> request.submit.apply(preserved), duringShutdown, (ignored, failure) -> {
            request.inFlight.set(false);
            if (failure != null) return;
            synchronized (this.cacheMutationLock) {
                this.pendingRewardDeletes.remove(id, request);
                this.rewardLimitMutationVersion++;
            }
        });
    }

    private void retryPendingCrateDeletes(boolean duringShutdown) {
        this.pendingCrateDeletes.forEach((crateId, request) -> this.enqueueCrateDelete(crateId, request, duringShutdown));
    }

    private void retryPendingRewardDeletes(boolean duringShutdown) {
        this.pendingRewardDeletes.forEach((id, request) -> this.enqueueRewardDelete(id, request, duringShutdown));
    }

    private void preservePendingRewardDeletes(@NotNull RewardKey key) {
        for (Map.Entry<String, PendingRewardDelete> entry : this.pendingRewardDeletes.entrySet()) {
            PendingRewardDelete request = entry.getValue();
            if (!request.matches.test(key)) continue;
            if (entry.getKey().equals("limit:" + key)) {
                this.pendingRewardDeletes.remove(entry.getKey(), request);
            }
            else {
                request.preserved.add(key);
            }
        }
    }

    private boolean isRewardDeletePending(@NotNull RewardKey key) {
        return this.pendingRewardDeletes.values().stream().anyMatch(request -> request.matches.test(key));
    }

    private void submitTrackedWrite(@NotNull Supplier<CompletableFuture<Void>> submit, boolean duringShutdown,
                                    @NotNull java.util.function.BiConsumer<Void, Throwable> acknowledge) {
        CompletableFuture<Void> acknowledged = new CompletableFuture<>();
        CompletableFuture<Void> sql;
        synchronized (this.writesLock) {
            if (this.shuttingDown && !duringShutdown) {
                sql = CompletableFuture.failedFuture(new IllegalStateException("Data manager is shutting down"));
            }
            else {
                try {
                    sql = java.util.Objects.requireNonNull(submit.get(), "SQL submission returned no future");
                }
                catch (Throwable failure) {
                    sql = CompletableFuture.failedFuture(failure);
                }
            }
            this.pendingWrites.add(acknowledged);
        }
        sql.whenComplete((ignored, failure) -> {
            try {
                acknowledge.accept(null, failure);
                if (failure == null) acknowledged.complete(null);
                else acknowledged.completeExceptionally(failure);
            }
            catch (Throwable callbackFailure) {
                acknowledged.completeExceptionally(callbackFailure);
                this.plugin.error("SQL acknowledgement failed: " + callbackFailure);
            }
            finally {
                synchronized (this.writesLock) {
                    this.pendingWrites.remove(acknowledged);
                }
            }
        });
    }

    private boolean awaitPendingWrites(@NotNull Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (true) {
            List<CompletableFuture<Void>> current;
            synchronized (this.writesLock) {
                if (this.pendingWrites.isEmpty()) return true;
                current = List.copyOf(this.pendingWrites);
            }

            long remaining = deadline - System.nanoTime();
            if (remaining <= 0L) return false;
            try {
                CompletableFuture.allOf(current.toArray(CompletableFuture[]::new))
                    .get(remaining, TimeUnit.NANOSECONDS);
            }
            catch (ExecutionException ignored) {
                // Failed writes are removed from the tracked set; dirty records and delete tombstones remain for retry.
            }
            catch (TimeoutException exception) {
                return false;
            }
            catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    private boolean hasUnsavedState() {
        return !this.pendingCrateDeletes.isEmpty()
            || !this.pendingRewardDeletes.isEmpty()
            || this.crateDataMap.values().stream().anyMatch(GlobalCrateData::isDirty)
            || this.rewardLimitMap.values().stream().anyMatch(RewardData::isSaveRequired);
    }

    @NotNull
    private static String normalize(@NotNull String value) {
        return value.toLowerCase(Locale.ROOT);
    }

    @NotNull
    public static String getHolder(@NotNull Reward reward, @Nullable Player player) {
        return normalize(player == null ? reward.getCrate().getId() : player.getUniqueId().toString());
    }

    @NotNull
    public static RewardKey getRewardKey(@NotNull Reward reward, @Nullable Player player) {
        return new RewardKey(getHolder(reward, player), reward.getCrate().getId(), reward.getId());
    }

    @NotNull
    public static RewardKey getRewardKey(@NotNull RewardData limit) {
        return new RewardKey(limit.getHolder(), limit.getCrateId(), limit.getRewardId());
    }

    private static final class PendingCrateDelete {
        private final Crate crate;
        private final AtomicBoolean inFlight = new AtomicBoolean();

        private PendingCrateDelete(@NotNull Crate crate) {
            this.crate = crate;
        }
    }

    private static final class PendingRewardDelete {
        private final Predicate<RewardKey> matches;
        private final Function<Set<RewardKey>, CompletableFuture<Void>> submit;
        private final Set<RewardKey> preserved = new HashSet<>();
        private final AtomicBoolean inFlight = new AtomicBoolean();

        private PendingRewardDelete(@NotNull Predicate<RewardKey> matches,
                                    @NotNull Function<Set<RewardKey>, CompletableFuture<Void>> submit) {
            this.matches = matches;
            this.submit = submit;
        }
    }
}
