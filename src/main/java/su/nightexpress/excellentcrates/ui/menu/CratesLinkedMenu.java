package su.nightexpress.excellentcrates.ui.menu;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MenuType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import su.nightexpress.nightcore.NightPlugin;
import su.nightexpress.nightcore.language.entry.LangItem;
import su.nightexpress.nightcore.language.entry.LangUIButton;
import su.nightexpress.nightcore.locale.entry.IconLocale;
import su.nightexpress.nightcore.ui.menu.MenuViewer;
import su.nightexpress.nightcore.ui.menu.data.LinkHandler;
import su.nightexpress.nightcore.ui.menu.item.ItemClick;
import su.nightexpress.nightcore.ui.menu.item.ItemHandler;
import su.nightexpress.nightcore.ui.menu.item.ItemOptions;
import su.nightexpress.nightcore.ui.menu.item.MenuItem;
import su.nightexpress.nightcore.util.bukkit.NightItem;

import java.util.function.Consumer;

/**
 * Plugin-owned linked menu base: same public surface as NightCore's deprecated {@code LinkedMenu}, but
 * <ul>
 *     <li>link data lives in a {@link SafeLinkCache} (concurrent maps instead of plain HashMap/HashSet);</li>
 *     <li>open/flush/close keep using the {@link CratesMenuBase} entity-scheduled, session-keyed paths;</li>
 *     <li>a link is kept only while the owning session is alive, so replace/refresh never resurrects a
 *     removed object.</li>
 * </ul>
 *
 * @param <P> plugin type.
 * @param <T> linked object type.
 */
public abstract class CratesLinkedMenu<P extends NightPlugin, T> extends CratesMenuBase<P> {

    protected final SafeLinkCache<T> cache;

    public CratesLinkedMenu(@NotNull P plugin, @NotNull MenuType menuType, @NotNull String title) {
        super(plugin, menuType, title);

        this.cache = new SafeLinkCache<>();
    }

    @Override
    public void clear() {
        super.clear();
        this.cache.clear();
    }

    @NotNull
    public SafeLinkCache<T> getCache() {
        return this.cache;
    }

    public boolean isCached(@NotNull Player player) {
        return this.cache.contains(player);
    }

    @NotNull
    public T getLink(@NotNull MenuViewer viewer) {
        return this.getLink(viewer.getPlayer());
    }

    @NotNull
    public T getLink(@NotNull Player player) {
        T object = this.cache.get(player);
        if (object == null) {
            throw new IllegalStateException("No linked object for " + player.getName() + " in menu " + this.getClass().getSimpleName());
        }
        return object;
    }

    @NotNull
    public ItemClick manageLink(@NotNull LinkHandler<T> handler) {
        return (viewer, event) -> handler.handle(viewer, event, this.getLink(viewer));
    }

    @Override
    public void flush(@NotNull Player player, @NotNull Consumer<MenuViewer> consumer) {
        if (!this.cache.contains(player)) {
            this.plugin.warn("Null link reference in menu: " + player.getName() + " / " + this);
            this.close(player);
            return;
        }
        super.flush(player, consumer);
    }

    public boolean open(@NotNull Player player, @NotNull T obj) {
        return this.open(player, obj, viewer -> {
        });
    }

    public boolean open(@NotNull Player player, @NotNull T obj, @NotNull Consumer<MenuViewer> onViewSet) {
        return this.open(player, viewer -> {
            this.cache.set(player, obj);
            onViewSet.accept(viewer);
        });
    }

    @SuppressWarnings("unchecked")
    public boolean restore(@NotNull Player player, @NotNull Object linkedObject, int page) {
        return this.restore(player, viewer -> {
            this.cache.set(player, (T) linkedObject);
            viewer.setPage(page);
        });
    }

    @Override
    protected void onClose(@NotNull MenuViewer viewer) {
        Player player = viewer.getPlayer();

        if (this.cache.hasAnchor(player)) {
            this.cache.removeAnchor(player);
        }
        else {
            this.cache.clear(player);
        }

        super.onClose(viewer);
    }

    /* -------------------------------------------------------------------------------------------- */
    /* Item helpers (same overloads ExcellentCrates menus rely on)                                    */
    /* -------------------------------------------------------------------------------------------- */

    public void addItem(@NotNull Material material, @NotNull IconLocale locale, int slot,
                        @NotNull LinkHandler<T> handler) {
        this.addItem(material, locale, slot, handler, null);
    }

    public void addItem(@NotNull Material material, @NotNull IconLocale locale, int slot,
                        @NotNull LinkHandler<T> handler, @Nullable ItemOptions options) {
        this.addItem(new NightItem(material).localized(locale), slot, handler, options);
    }

    public void addItem(@NotNull ItemStack itemStack, @NotNull IconLocale locale, int slot,
                        @NotNull LinkHandler<T> handler) {
        this.addItem(itemStack, locale, slot, handler, null);
    }

    public void addItem(@NotNull ItemStack itemStack, @NotNull IconLocale locale, int slot,
                        @NotNull LinkHandler<T> handler, @Nullable ItemOptions options) {
        this.addItem(new NightItem(itemStack).localized(locale), slot, handler, options);
    }

    public void addItem(@NotNull NightItem item, @NotNull IconLocale locale, int slot,
                        @NotNull LinkHandler<T> handler) {
        this.addItem(item, locale, slot, handler, null);
    }

    public void addItem(@NotNull NightItem item, @NotNull IconLocale locale, int slot,
                        @NotNull LinkHandler<T> handler, @Nullable ItemOptions options) {
        this.addItem(item.localized(locale), slot, handler, options);
    }

    @Deprecated
    public void addItem(@NotNull Material material, @NotNull LangItem locale, int slot,
                        @NotNull LinkHandler<T> handler) {
        this.addItem(material, locale, slot, handler, null);
    }

    @Deprecated
    public void addItem(@NotNull Material material, @NotNull LangItem locale, int slot,
                        @NotNull LinkHandler<T> handler, @Nullable ItemOptions options) {
        this.addItem(new NightItem(material).localized(locale), slot, handler, options);
    }

    @Deprecated
    public void addItem(@NotNull NightItem item, @NotNull LangItem locale, int slot,
                        @NotNull LinkHandler<T> handler) {
        this.addItem(item, locale, slot, handler, null);
    }

    @Deprecated
    public void addItem(@NotNull NightItem item, @NotNull LangItem locale, int slot,
                        @NotNull LinkHandler<T> handler, @Nullable ItemOptions options) {
        this.addItem(item.localized(locale), slot, handler, options);
    }

    @Deprecated
    public void addItem(@NotNull Material material, @NotNull LangUIButton locale, int slot,
                        @NotNull LinkHandler<T> handler) {
        this.addItem(material, locale, slot, handler, null);
    }

    @Deprecated
    public void addItem(@NotNull Material material, @NotNull LangUIButton locale, int slot,
                        @NotNull LinkHandler<T> handler, @Nullable ItemOptions options) {
        this.addItem(new NightItem(material).localized(locale), slot, handler, options);
    }

    @Deprecated
    public void addItem(@NotNull NightItem item, @NotNull LangUIButton locale, int slot,
                        @NotNull LinkHandler<T> handler) {
        this.addItem(item, locale, slot, handler, null);
    }

    @Deprecated
    public void addItem(@NotNull NightItem item, @NotNull LangUIButton locale, int slot,
                        @NotNull LinkHandler<T> handler, @Nullable ItemOptions options) {
        this.addItem(item.localized(locale), slot, handler, options);
    }

    public void addItem(@NotNull NightItem item, int slot, @NotNull LinkHandler<T> handler) {
        this.addItem(item, slot, handler, null);
    }

    public void addItem(@NotNull NightItem item, int slot, @NotNull LinkHandler<T> handler,
                        @Nullable ItemOptions options) {
        MenuItem menuItem = item
            .hideAllComponents()
            .toMenuItem()
            .setPriority(MenuItem.HIGH_PRIORITY)
            .setSlots(slot)
            .setHandler(new ItemHandler(this.handlerName(handler), this.manageLink(handler), options))
            .build();

        this.addItem(menuItem);
    }

    private @NotNull String handlerName(@NotNull LinkHandler<T> handler) {
        return "link_" + this.getClass().getSimpleName().toLowerCase(java.util.Locale.ROOT) + "_" + handler.hashCode();
    }

    /**
     * Delegate used by subclasses that need a raw linked click.
     */
    protected void handleLink(@NotNull MenuViewer viewer, @NotNull InventoryClickEvent event,
                              @NotNull LinkHandler<T> handler) {
        handler.handle(viewer, event, this.getLink(viewer));
    }
}
