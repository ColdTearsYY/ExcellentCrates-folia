package su.nightexpress.excellentcrates.user;

import org.jetbrains.annotations.NotNull;
import su.nightexpress.excellentcrates.crate.impl.Crate;
import su.nightexpress.excellentcrates.data.crate.UserCrateData;
import su.nightexpress.excellentcrates.key.CrateKey;
import su.nightexpress.nightcore.db.AbstractUser;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class CrateUser extends AbstractUser {

    private final Map<String, Integer> keys;
    private final Map<String, Integer> keysOnHold;
    private final Map<String, UserCrateData> crateDataMap;
    private long revision;

    public CrateUser(@NotNull UUID uuid, @NotNull String name) {
        this(uuid, name, System.currentTimeMillis(), System.currentTimeMillis(), Map.of(), Map.of(), Map.of());
    }

    public CrateUser(@NotNull UUID uuid, @NotNull String name, long dateCreated, long lastOnline,
                     @NotNull Map<String, Integer> keys, @NotNull Map<String, Integer> keysOnHold,
                     @NotNull Map<String, UserCrateData> crateDataMap) {
        super(uuid, name, dateCreated, lastOnline);
        this.keys = new ConcurrentHashMap<>(keys);
        this.keysOnHold = new ConcurrentHashMap<>(keysOnHold);
        this.crateDataMap = new ConcurrentHashMap<>();
        crateDataMap.forEach((id, data) -> {
            String crateId = id.toLowerCase(java.util.Locale.ROOT);
            this.crateDataMap.put(crateId, this.bind(crateId, data.snapshot()));
        });
    }

    private UserCrateData bind(@NotNull String crateId, @NotNull UserCrateData data) {
        data.setMutationOwner(this, () -> this.changed(crateId, data));
        return data;
    }

    private synchronized void changed(@NotNull String crateId, @NotNull UserCrateData data) {
        // A caller can hold a child object while a sync snapshot removes its empty map entry.
        // Reattach that object atomically with its first later mutation.
        this.crateDataMap.putIfAbsent(crateId, data);
        this.revision++;
    }

    private synchronized void changed() {
        this.revision++;

    }

    public synchronized long getRevision() {
        return this.revision;
    }

    @NotNull
    public synchronized Map<String, UserCrateData> getCrateDataMap() {
        return Collections.unmodifiableMap(this.snapshotCrateDataMap());
    }

    /** Creates a detached, deep snapshot for serialization on the SQL writer thread. */
    @NotNull
    public synchronized CrateUser snapshotForPersistence() {
        return new CrateUser(this.getId(), this.getName(), this.getDateCreated(), this.getLastOnline(),
            this.snapshotKeysMap(), this.snapshotKeysOnHold(), this.snapshotCrateDataMap());
    }
    public synchronized Map<String, UserCrateData> snapshotCrateDataMap() {
        Map<String, UserCrateData> snapshot = new HashMap<>();
        this.crateDataMap.forEach((id, data) -> snapshot.put(id, data.snapshot()));
        return snapshot;
    }

    @NotNull
    public synchronized UserCrateData getCrateData(@NotNull Crate crate) {
        return this.getCrateData(crate.getId());
    }

    @NotNull
    public synchronized UserCrateData getCrateData(@NotNull String id) {
        return this.crateDataMap.computeIfAbsent(id.toLowerCase(java.util.Locale.ROOT), key -> this.bind(key, new UserCrateData()));
    }

    @NotNull
    public synchronized Map<String, Integer> getKeysMap() {
        return Collections.unmodifiableMap(this.snapshotKeysMap());
    }

    @NotNull
    public synchronized Map<String, Integer> getKeysOnHold() {
        return Collections.unmodifiableMap(this.snapshotKeysOnHold());
    }

    @NotNull
    public synchronized Map<String, Integer> snapshotKeysMap() {
        return new HashMap<>(this.keys);
    }

    @NotNull
    public synchronized Map<String, Integer> snapshotKeysOnHold() {
        return new HashMap<>(this.keysOnHold);
    }

    public synchronized boolean replaceSynchronizedDataIfUnchanged(@NotNull CrateUser fresh, long expectedRevision) {
        if (this.revision != expectedRevision) return false;
        this.replaceSynchronizedData(fresh);
        return true;
    }

    public synchronized void replaceSynchronizedData(@NotNull CrateUser fresh) {
        Map<String, Integer> freshKeys = fresh.snapshotKeysMap();
        this.keys.keySet().removeIf(id -> !freshKeys.containsKey(id));
        this.keys.putAll(freshKeys);

        Map<String, Integer> freshKeysOnHold = fresh.snapshotKeysOnHold();
        this.keysOnHold.keySet().removeIf(id -> !freshKeysOnHold.containsKey(id));
        this.keysOnHold.putAll(freshKeysOnHold);

        Map<String, UserCrateData> freshCrateData = fresh.snapshotCrateDataMap();
        this.crateDataMap.keySet().removeIf(id -> !freshCrateData.containsKey(id));
        freshCrateData.forEach((id, data) -> this.crateDataMap.compute(id, (key, current) -> {
            if (current == null) return this.bind(id, data);
            current.copyFrom(data);
            return current;
        }));
        this.changed();
    }

    public synchronized void addKeys(@NotNull String id, int amount) {
        this.setKeys(id, this.countKeys(id) + amount);
    }

    public synchronized void takeKeys(@NotNull String id, int amount) {
        this.addKeys(id, -amount);
    }

    public synchronized void setKeys(@NotNull String id, int amount) {
        this.keys.put(id.toLowerCase(java.util.Locale.ROOT), Math.max(0, amount));
        this.changed();
    }

    @Deprecated
    public int getKeys(@NotNull String id) {
        return this.countKeys(id);
    }

    public boolean hasKeys(@NotNull CrateKey key) {
        return this.hasKeys(key.getId());
    }

    public boolean hasKeys(@NotNull String id) {
        return this.countKeys(id) > 0;
    }

    public int countKeys(@NotNull CrateKey key) {
        return this.countKeys(key.getId());
    }

    public synchronized int countKeys(@NotNull String id) {
        return this.keys.getOrDefault(id.toLowerCase(java.util.Locale.ROOT), 0);
    }

    public synchronized void addKeysOnHold(@NotNull String id, int amount) {
        String keyId = id.toLowerCase(java.util.Locale.ROOT);
        this.keysOnHold.compute(keyId, (key, current) -> Math.max(0, (current == null ? 0 : current) + amount));
        this.changed();
    }

    public synchronized int getKeysOnHold(@NotNull String id) {
        return this.keysOnHold.getOrDefault(id.toLowerCase(java.util.Locale.ROOT), 0);
    }

    public synchronized void cleanKeysOnHold() {
        this.keysOnHold.clear();
        this.changed();
    }
}
