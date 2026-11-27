package su.nightexpress.excellentcrates.hologram.entity;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import su.nightexpress.excellentcrates.util.pos.WorldPos;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Per-crate container of the entity groups of its linked blocks. */
public class FakeDisplay {

    private final Map<WorldPos, FakeEntityGroup> entityGroups;

    public FakeDisplay() {
        this.entityGroups = new ConcurrentHashMap<>();
    }

    @NotNull
    public FakeEntityGroup getGroupOrCreate(@NotNull WorldPos blockPos) {
        return this.entityGroups.computeIfAbsent(blockPos, FakeEntityGroup::new);
    }

    @Nullable
    public FakeEntityGroup getGroup(@NotNull WorldPos blockPos) {
        return this.entityGroups.get(blockPos);
    }

    @Nullable
    public FakeEntityGroup removeGroup(@NotNull WorldPos blockPos) {
        return this.entityGroups.remove(blockPos);
    }

    /**
     * Removes the group only while it is still the registered one, so a concurrent
     * re-render that already installed a replacement is never detached by a stale task.
     */
    public boolean removeGroup(@NotNull WorldPos blockPos, @NotNull FakeEntityGroup expected) {
        return this.entityGroups.remove(blockPos, expected);
    }

    public boolean isEmpty() {
        return this.entityGroups.isEmpty();
    }

    @NotNull
    public Set<FakeEntityGroup> getGroups() {
        return new HashSet<>(this.entityGroups.values());
    }
}
