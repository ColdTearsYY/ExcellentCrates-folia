package su.nightexpress.excellentcrates.ui.menu;

import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MenuType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import su.nightexpress.excellentcrates.CratesPlugin;
import su.nightexpress.excellentcrates.ui.CratesUi;
import su.nightexpress.excellentcrates.ui.MenuBinding;
import su.nightexpress.excellentcrates.ui.SessionMenu;
import su.nightexpress.nightcore.NightPlugin;
import su.nightexpress.nightcore.event.MenuOpenEvent;
import su.nightexpress.nightcore.ui.dialog.Dialog;
import su.nightexpress.nightcore.ui.menu.Menu;
import su.nightexpress.nightcore.ui.menu.MenuViewer;
import su.nightexpress.nightcore.ui.menu.click.ClickResult;
import su.nightexpress.nightcore.ui.menu.item.ItemHandler;
import su.nightexpress.nightcore.ui.menu.item.MenuItem;
import su.nightexpress.nightcore.util.Lists;
import su.nightexpress.nightcore.util.Placeholders;
import su.nightexpress.nightcore.util.bridge.Software;
import su.nightexpress.nightcore.util.bukkit.NightItem;
import su.nightexpress.nightcore.util.text.night.NightMessage;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * ExcellentCrates-owned replacement for NightCore's deprecated {@code AbstractMenu}.
 * <p>
 * Behaviour parity:
 * <ul>
 *     <li>same inventory layout, title/PAPI handling, item priority/visibility rules and click/drag semantics;</li>
 *     <li>open/flush/close run on the <b>player's entity scheduler</b> instead of a location/region task;</li>
 *     <li>viewer/session state lives in the plugin-owned {@link CratesUi} runtime, never in NightCore's static
 *     {@code MenuRegistry};</li>
 *     <li>close and settlement callbacks are exactly-once and stale-session safe.</li>
 * </ul>
 * Every inherited NightCore unsafe path (static registry lookup/assignment, region-scheduled
 * {@code openInventory}, static close termination) is therefore unreachable for EC menus.
 */
public abstract class CratesMenuBase<P extends NightPlugin> implements Menu, SessionMenu {

    protected final P             plugin;
    protected final Set<MenuItem> items;

    protected MenuType menuType;
    protected String   title;
    protected boolean  persistent;
    protected int      autoRefreshInterval;
    protected long     autoRefreshIn;
    protected boolean  applyPlaceholderAPI;

    public CratesMenuBase(@NotNull P plugin, @NotNull MenuType menuType, @NotNull String title) {
        this.plugin = plugin;
        this.items = new HashSet<>();

        this.setMenuType(menuType);
        this.setTitle(title);
        this.setPersistent(true);
        this.setApplyPlaceholderAPI(false);
        this.setAutoRefreshInterval(-1);
        this.setAutoRefreshIn(-1);
    }

    /* -------------------------------------------------------------------------------------------- */
    /* Opening / refreshing                                                                          */
    /* -------------------------------------------------------------------------------------------- */

    protected boolean open(@NotNull Player player, @NotNull Consumer<MenuViewer> onViewSet) {
        if (!this.canOpen(player)) {
            this.close(player);
            return false;
        }

        CratesUi.menus().executeOnOwner(player, () -> this.openNow(player, onViewSet));
        return true;
    }

    public boolean restore(@NotNull Player player, int page) {
        return this.restore(player, viewer -> viewer.setPage(page));
    }

    protected boolean restore(@NotNull Player player, @NotNull Consumer<MenuViewer> prepare) {
        return CratesUi.menus().executeOnOwner(player, () -> {
            if (CratesUi.menus().binding(player) != null || CratesUi.dialogs().isInDialog(player)
                || CratesUi.chatInput().current(player) != null) return;
            if (this.canOpen(player)) this.openNow(player, prepare);
        });
    }

    private void openNow(@NotNull Player player, @NotNull Consumer<MenuViewer> onViewSet) {
        if (!player.isOnline()) return;

        MenuOpenEvent event = new MenuOpenEvent(player, this);
        this.plugin.getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            this.closeNow(player);
            return;
        }

        MenuBinding binding = CratesUi.menus().bind(this, player);
        MenuViewer viewer = binding.viewer();
        viewer.removeItems();
        onViewSet.accept(viewer);

        InventoryView view = viewer.getView();
        boolean rebuild = view == null || viewer.isRebuildMenu() || !binding.matches(view);

        if (rebuild) {
            String title = this.getTitle(viewer);
            if (this.isApplyPlaceholderAPI()) {
                title = Placeholders.forPlayerWithPAPI(player).apply(title);
            }

            view = Software.get().createView(this.menuType, NightMessage.parse(title), player);
            viewer.assignInventory(view);
            viewer.setRebuildMenu(false);
            // Attach the new view before openInventory(): the close event of the previous inventory then
            // fails the identity check and cannot end the fresh session.
            binding.setView(view);

            player.openInventory(view);
        }
        else {
            binding.setView(view);
            viewer.setRebuildMenu(false);
            view.getTopInventory().clear();
        }

        this.onPrepare(viewer, view);

        Inventory inventory = view.getTopInventory();
        this.getItems(viewer).forEach(menuItem -> this.render(viewer, player, inventory, menuItem));

        this.onReady(viewer, inventory);
    }
    /** Refreshes the existing, still-current view. Caller must already be on the player's entity scheduler. */
    public void refreshBound(@NotNull Player player, @NotNull MenuBinding binding) {
        this.refreshBound(player, binding, viewer -> {});
    }

    public void refreshBound(@NotNull Player player, @NotNull MenuBinding binding, @NotNull Consumer<MenuViewer> consumer) {
        if (CratesUi.menus().binding(this, player) != binding || !player.isOnline()) return;
        InventoryView view = binding.view();
        if (view == null || !binding.matches(view) || player.getOpenInventory() != view) return;

        MenuViewer viewer = binding.viewer();
        viewer.removeItems();
        consumer.accept(viewer);
        if (CratesUi.menus().binding(this, player) != binding || player.getOpenInventory() != view) return;

        view.getTopInventory().clear();
        this.onPrepare(viewer, view);
        this.getItems(viewer).forEach(menuItem -> this.render(viewer, player, view.getTopInventory(), menuItem));
        this.onReady(viewer, view.getTopInventory());

    }
    private void refreshBound(@NotNull MenuBinding binding, @NotNull Consumer<MenuViewer> consumer) {
        Player player = binding.player();
        if (CratesUi.menus().binding(this, player) != binding) return;
        CratesUi.menus().executeOnOwner(player, () -> this.refreshBound(player, binding, consumer));
    }


    private void render(@NotNull MenuViewer viewer, @NotNull Player player, @NotNull Inventory inventory,
                        @NotNull MenuItem menuItem) {
        NightItem item = menuItem.getItem().copy();
        ItemHandler handler = menuItem.getHandler();

        if (this.isApplyPlaceholderAPI()) {
            item.replacement(replacer -> replacer.replacePlaceholderAPI(player));
        }

        if (handler != null && handler.getOptions() != null) {
            handler.getOptions().modifyDisplay(viewer, item);
        }

        this.onItemPrepare(viewer, menuItem, item);

        ItemStack itemStack = item.getItemStack();
        for (int slot : menuItem.getSlots()) {
            if (slot < 0 || slot >= inventory.getSize()) continue;
            inventory.setItem(slot, itemStack);
        }
    }

    /* -------------------------------------------------------------------------------------------- */
    /* Closing                                                                                       */
    /* -------------------------------------------------------------------------------------------- */

    @Override
    public void close() {
        for (MenuBinding binding : CratesUi.menus().bindings(this)) {
            Player player = binding.player();
            CratesUi.menus().executeOnOwner(player, () -> this.closeBinding(binding));
        }
    }

    @Override
    public void close(@NotNull Player player) {
        MenuBinding expected = CratesUi.menus().binding(this, player);
        if (expected != null) CratesUi.menus().executeOnOwner(player, () -> this.closeBinding(expected));
    }

    private void closeBinding(@NotNull MenuBinding binding) {
        if (CratesUi.menus().binding(this, binding.player()) != binding) return;

        this.closeNow(binding.player());
    }

    private void closeNow(@NotNull Player player) {
        MenuBinding binding = CratesUi.menus().binding(this, player);
        if (binding == null) return;

        if (!CratesUi.menus().release(binding)) return;
        binding.beginClose();
        binding.end(); // drop view identity first: the upcoming close event is ignored on purpose
        player.closeInventory();
        this.onClose(binding.viewer());
    }

    /**
     * Quit / disable path: the session is already removed, inventory operations are pointless but the menu
     * still gets its settlement callback exactly once.
     */
    @Override
    public void onSessionEnd(@NotNull MenuViewer viewer) {
        this.onClose(viewer);
    }

    protected void onClose(@NotNull MenuViewer viewer) {
        viewer.removeItems();

        if (this.getViewers().isEmpty() && !this.isPersistent()) {
            this.clear();
        }
    }

    @Override
    public void onClose(@NotNull MenuViewer viewer, @NotNull InventoryCloseEvent event) {
        this.onClose(viewer);
    }

    @Override
    public void clear() {
        this.close();
        this.items.clear();
    }

    /* -------------------------------------------------------------------------------------------- */
    /* Events                                                                                        */
    /* -------------------------------------------------------------------------------------------- */

    @Override
    public void onClick(@NotNull MenuViewer viewer, @NotNull ClickResult result, @NotNull InventoryClickEvent event) {
        event.setCancelled(true);

        if (result.isInventory()) return;

        MenuItem menuItem = this.getItem(viewer, result.getSlot());
        if (menuItem == null) return;

        menuItem.click(viewer, event);
        viewer.setLastClickTime(System.currentTimeMillis());
    }

    @Override
    public void onDrag(@NotNull MenuViewer viewer, @NotNull InventoryDragEvent event) {
        event.setCancelled(true);
    }

    /* -------------------------------------------------------------------------------------------- */
    /* Viewer access (plugin-owned state only)                                                       */
    /* -------------------------------------------------------------------------------------------- */

    @Override
    @NotNull
    public Set<MenuViewer> getViewers() {
        return new HashSet<>(CratesUi.menus().viewers(this));
    }

    @Override
    @Nullable
    public MenuViewer getViewer(@NotNull Player player) {
        MenuBinding binding = CratesUi.menus().binding(this, player);
        return binding == null ? null : binding.viewer();
    }

    @Override
    public boolean isViewer(@NotNull Player player) {
        return CratesUi.menus().isViewer(this, player);
    }

    /* -------------------------------------------------------------------------------------------- */
    /* Refresh / tick                                                                                */
    /* -------------------------------------------------------------------------------------------- */

    @Override
    public void tick() {
        if (this.autoRefreshInterval <= 0) return;

        if (this.autoRefreshIn > 0) {
            this.autoRefreshIn--;
        }
        if (this.autoRefreshIn != 0) return;

        this.setAutoRefreshIn(this.autoRefreshInterval);
        this.flush();
    }

    @Override
    public void flush() {
        for (MenuBinding binding : CratesUi.menus().bindings(this)) {
            this.refreshBound(binding, viewer -> {});
        }
    }

    @Override
    public void flush(@NotNull MenuViewer viewer) {
        MenuBinding binding = CratesUi.menus().binding(this, viewer.getPlayer());
        if (binding == null || binding.viewer() != viewer) return;
        this.refreshBound(binding, currentViewer -> {});
    }
    @Override
    public void flush(@NotNull Player player) {
        this.flush(player, viewer -> {});
    }

    @Override
    public void flush(@NotNull Player player, @NotNull Consumer<MenuViewer> consumer) {
        MenuBinding binding = CratesUi.menus().binding(this, player);
        if (binding == null) return;
        this.refreshBound(binding, consumer);
    }

    @Override
    public void runNextTick(@NotNull Runnable runnable) {
        this.plugin.runTask(runnable);
    }

    @Override
    @Deprecated
    public void handleInput(Dialog.@NotNull Builder builder) {
        CratesUi.chatInput().start(builder);
    }

    /* -------------------------------------------------------------------------------------------- */
    /* Items                                                                                         */
    /* -------------------------------------------------------------------------------------------- */

    @Override
    @NotNull
    public List<MenuItem> getItems(@NotNull MenuViewer viewer) {
        Set<MenuItem> merged = new HashSet<>(viewer.getItems());
        merged.addAll(this.getItems());

        return merged.stream()
            .filter(menuItem -> menuItem.canSee(viewer))
            .sorted(Comparator.comparingInt(MenuItem::getPriority))
            .collect(Collectors.toList());
    }

    @Override
    @Nullable
    public MenuItem getItem(int slot) {
        return this.getItems().stream()
            .filter(item -> Lists.contains(item.getSlots(), slot))
            .max(Comparator.comparingInt(MenuItem::getPriority))
            .orElse(null);
    }

    @Override
    @Nullable
    public MenuItem getItem(@NotNull MenuViewer viewer, int slot) {
        return this.getItems(viewer).stream()
            .filter(menuItem -> Lists.contains(menuItem.getSlots(), slot))
            .max(Comparator.comparingInt(MenuItem::getPriority))
            .orElse(null);
    }

    @Override
    public void addItem(@NotNull MenuViewer viewer, MenuItem.@NotNull Builder builder) {
        this.addItem(viewer, builder.build());
    }

    @Override
    public void addItem(@NotNull MenuViewer viewer, @NotNull MenuItem menuItem) {
        viewer.addItem(menuItem);
    }

    @Override
    public void addItem(MenuItem.@NotNull Builder builder) {
        this.addItem(builder.build());
    }

    @Override
    public void addItem(@NotNull MenuItem menuItem) {
        this.items.add(menuItem);
    }

    @Override
    @NotNull
    public Set<MenuItem> getItems() {
        return this.items;
    }

    /* -------------------------------------------------------------------------------------------- */
    /* Configuration                                                                                 */
    /* -------------------------------------------------------------------------------------------- */

    @Override
    public boolean canOpen(@NotNull Player player) {
        return !player.isSleeping();
    }

    @NotNull
    protected String getTitle(@NotNull MenuViewer viewer) {
        return this.title;
    }

    protected abstract void onPrepare(@NotNull MenuViewer viewer, @NotNull InventoryView view);

    protected abstract void onReady(@NotNull MenuViewer viewer, @NotNull Inventory inventory);

    protected void onItemPrepare(@NotNull MenuViewer viewer, @NotNull MenuItem menuItem, @NotNull NightItem item) {
    }

    @Override
    @NotNull
    public MenuType getMenuType() {
        return this.menuType;
    }

    @Override
    public void setMenuType(@NotNull MenuType menuType) {
        this.menuType = menuType;
    }

    @Override
    @NotNull
    public String getTitle() {
        return this.title;
    }

    @Override
    public void setTitle(@NotNull String title) {
        this.title = title;
    }

    @Override
    public boolean isPersistent() {
        return this.persistent;
    }

    public void setPersistent(boolean persistent) {
        this.persistent = persistent;
    }

    @Override
    public int getAutoRefreshInterval() {
        return this.autoRefreshInterval;
    }

    @Override
    public void setAutoRefreshInterval(int autoRefreshInterval) {
        this.autoRefreshInterval = autoRefreshInterval;
        this.setAutoRefreshIn(autoRefreshInterval);
    }

    @Override
    public long getAutoRefreshIn() {
        return this.autoRefreshIn;
    }

    @Override
    public void setAutoRefreshIn(long autoRefreshIn) {
        this.autoRefreshIn = autoRefreshIn;
    }

    @Override
    public boolean isReadyToRefresh() {
        return this.autoRefreshIn == 0L;
    }

    @Override
    public boolean isApplyPlaceholderAPI() {
        return this.applyPlaceholderAPI;
    }

    @Override
    public void setApplyPlaceholderAPI(boolean applyPlaceholderAPI) {
        this.applyPlaceholderAPI = applyPlaceholderAPI;
    }

    /**
     * Convenience accessor kept for subclasses that need the plugin-typed instance.
     */
    @NotNull
    protected CratesPlugin crates() {
        return (CratesPlugin) this.plugin;
    }
}
