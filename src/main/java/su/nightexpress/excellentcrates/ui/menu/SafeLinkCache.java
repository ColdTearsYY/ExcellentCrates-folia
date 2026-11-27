package su.nightexpress.excellentcrates.ui.menu;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import su.nightexpress.nightcore.ui.menu.MenuViewer;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Concurrency-safe replacement for NightCore's {@code LinkCache} (plain {@code HashMap}/{@code HashSet}).
 * <p>
 * Linked menu data is read by click handlers that may run on different region/entity threads, so both the
 * data and the anchor set are guarded collections. The API is intentionally identical to the NightCore cache
 * for the subset ExcellentCrates uses.
 *
 * @param <T> linked object type.
 */
public final class SafeLinkCache<T> {

    private final Map<UUID, T>   links;
    private final Set<UUID>      anchors;

    public SafeLinkCache() {
        this.links = new ConcurrentHashMap<>();
        this.anchors = ConcurrentHashMap.newKeySet();
    }

    public boolean hasAnchor(@NotNull Player player) {
        return this.anchors.contains(player.getUniqueId());
    }

    public void addAnchor(@NotNull Player player) {
        this.anchors.add(player.getUniqueId());
    }

    public void removeAnchor(@NotNull Player player) {
        this.anchors.remove(player.getUniqueId());
    }

    public void set(@NotNull MenuViewer viewer, @NotNull T object) {
        this.set(viewer.getPlayer(), object);
    }

    public void set(@NotNull Player player, @NotNull T object) {
        this.links.put(player.getUniqueId(), object);
    }

    public boolean contains(@NotNull Player player) {
        return this.links.containsKey(player.getUniqueId());
    }

    @Nullable
    public T get(@NotNull MenuViewer viewer) {
        return this.get(viewer.getPlayer());
    }

    @Nullable
    public T get(@NotNull Player player) {
        return this.links.get(player.getUniqueId());
    }

    public void clear(@NotNull MenuViewer viewer) {
        this.clear(viewer.getPlayer());
    }

    public void clear(@NotNull Player player) {
        this.links.remove(player.getUniqueId());
        this.removeAnchor(player);
    }

    public void clear() {
        this.links.clear();
        this.anchors.clear();
    }

    public int size() {
        return this.links.size();
    }
}
