package su.nightexpress.excellentcrates.ui;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import su.nightexpress.excellentcrates.CratesPlugin;
import su.nightexpress.excellentcrates.reload.ReloadGate;
import su.nightexpress.excellentcrates.ui.session.SessionRegistry;
import su.nightexpress.excellentcrates.ui.session.UserSession;
import su.nightexpress.nightcore.core.CoreConfig;
import su.nightexpress.nightcore.ui.menu.Menu;
import su.nightexpress.nightcore.ui.menu.MenuViewer;
import su.nightexpress.nightcore.ui.menu.click.ClickResult;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Plugin-owned menu runtime.
 * <p>
 * Responsibilities:
 * <ul>
 *     <li>Per-player session registry (concurrent) that replaces NightCore's static {@code MenuRegistry}.</li>
 *     <li>Owner-thread scheduling: every open/close/flush/click/close-callback runs through the player's entity
 *     scheduler instead of a location/region task.</li>
 *     <li>Event routing with session + inventory-view identity checks, so late close/click events of a replaced
 *     inventory can never close or settle the replacement session.</li>
 * </ul>
 * NightCore is used only for immutable value types (MenuViewer, MenuItem, ClickResult) and inventory creation;
 * no EC session is ever inserted into NightCore static state.
 */
public final class MenuRuntime implements Listener {

    private final CratesPlugin plugin;
    private final ReloadGate gate;
    private final long generation;
    private final SessionRegistry<MenuBinding> sessions;
    private volatile boolean shuttingDown;

    public MenuRuntime(@NotNull CratesPlugin plugin) {
        this.plugin = plugin;
        this.gate = plugin.reloadGate();
        this.generation = this.gate.generation();
        this.sessions = new SessionRegistry<>();
    }

    public void start() {
        this.plugin.getPluginManager().registerEvents(this, this.plugin);
    }

    public void shutdown() {
        this.shuttingDown = true;
        HandlerList.unregisterAll(this);
        this.clear();
    }

    /* -------------------------------------------------------------------------------------------- */
    /* Scheduling                                                                                    */
    /* -------------------------------------------------------------------------------------------- */

    /**
     * Runs the action on the player's entity scheduler (Folia owner thread). If the scheduler refuses
     * (player already retired / plugin disabling) the action is skipped instead of being executed from a
     * foreign thread.
     */
    public boolean executeOnOwner(@NotNull Player player, @NotNull Runnable action) {
        return this.executeOnOwner(player, action, () -> {});
    }

    /** Schedules entity-owned work with an explicit retired callback for cleanup-only state changes. */
    public boolean executeOnOwner(@NotNull Player player, @NotNull Runnable action, @NotNull Runnable retired) {
        if (this.shuttingDown) return false;
        try {
            return player.getScheduler().execute(this.plugin,
                () -> { if (!this.shuttingDown) this.gate.run(this.generation, action); }, retired, 0L);
        }
        catch (RuntimeException exception) {
            retired.run();
            return false;
        }
    }

    public void executeOnOwnerDelayed(@NotNull Player player, @NotNull Runnable action, long delayTicks) {
        if (this.shuttingDown) return;
        try {
            player.getScheduler().runDelayed(this.plugin, task -> {
                if (!this.shuttingDown) this.gate.run(this.generation, action);
            }, () -> {}, Math.max(1L, delayTicks));
        }
        catch (RuntimeException ignored) {
        }
    }

    /* -------------------------------------------------------------------------------------------- */
    /* Bindings                                                                                      */
    /* -------------------------------------------------------------------------------------------- */

    @Nullable
    public MenuBinding binding(@NotNull Player player) {
        UserSession<MenuBinding> session = this.sessions.current(player.getUniqueId());
        return session == null ? null : session.owner();
    }

    @Nullable
    public MenuBinding binding(@NotNull Menu menu, @NotNull Player player) {
        MenuBinding binding = this.binding(player);
        return binding != null && binding.menu() == menu ? binding : null;
    }

    @NotNull
    public List<MenuBinding> bindings(@NotNull Menu menu) {
        return this.sessions.matching(session -> session.owner().menu() == menu).stream()
            .map(UserSession::owner)
            .toList();
    }

    /**
     * Returns the live binding for this menu, or allocates a new session + viewer. Must be called on the
     * player's entity scheduler because replacing another menu invokes its owner-thread close callback.
     */
    @NotNull
    public MenuBinding bind(@NotNull Menu menu, @NotNull Player player) {
        CratesUi.cancelChatInput(player);
        MenuBinding existing = this.binding(menu, player);
        if (existing != null) return existing;

        MenuBinding previous = this.binding(player);
        if (previous != null) {
            UserSession<MenuBinding> oldSession = previous.session();
            if (oldSession != null && this.sessions.release(oldSession)) {
                previous.beginClose();
                previous.end();
                if (previous.menu() instanceof SessionMenu sessionMenu) {
                    this.safeSessionEnd(sessionMenu, previous.viewer());
                }
            }
        }

        MenuViewer viewer = new MenuViewer(menu, player);
        MenuBinding binding = new MenuBinding(menu, viewer);
        UserSession<MenuBinding> session = this.sessions.begin(player.getUniqueId(), binding);
        binding.attach(session);
        return binding;
    }

    public boolean release(@NotNull MenuBinding binding) {
        UserSession<MenuBinding> session = binding.session();
        return session != null && this.sessions.release(session);
    }

    /**
     * Removes all sessions of the player without closing inventories (quit path).
     */
    public void handleQuit(@NotNull Player player) {
        UserSession<MenuBinding> session = this.sessions.invalidate(player.getUniqueId());
        if (session == null) return;

        MenuBinding binding = session.owner();
        if (binding == null) return;
        boolean firstClose = binding.beginClose();
        binding.end();
        if (firstClose && binding.menu() instanceof SessionMenu menu) {
            this.safeSessionEnd(menu, binding.viewer());
        }
    }

    /** Called only on the player owner while the reload gate is frozen. */
    public void closeForReload(@NotNull Player player) {
        MenuBinding binding = this.binding(player);
        if (binding == null || !this.release(binding)) return;
        boolean visible = binding.matches(player.getOpenInventory());
        boolean first = binding.beginClose();
        binding.end();
        if (visible) player.closeInventory();
        if (first && binding.menu() instanceof SessionMenu menu) menu.onSessionEnd(binding.viewer());
    }

    public void clear() {
        for (UserSession<MenuBinding> session : this.sessions.all()) {
            MenuBinding binding = session.owner();
            if (binding != null) binding.end();
        }
        this.sessions.clear();
    }

    private void safeSessionEnd(@NotNull SessionMenu menu, @NotNull MenuViewer viewer) {
        try {
            menu.onSessionEnd(viewer);
        }
        catch (RuntimeException exception) {
            this.plugin.error("Menu session end failed for " + viewer.getPlayer().getName() + ": " + exception.getMessage());
            exception.printStackTrace();
        }
    }

    /* -------------------------------------------------------------------------------------------- */
    /* Event routing                                                                                 */
    /* -------------------------------------------------------------------------------------------- */

    /**
     * Lowest priority so the plugin runtime always sees the event before NightCore's own (deprecated) UIListener
     * and can cancel/finalize it.
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onMenuClick(@NotNull InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;

        MenuBinding binding = this.binding(player);
        if (binding == null) return;

        event.setCancelled(true);

        if (!binding.matches(event.getView())) return;
        if (!binding.viewer().canClickAgain(CoreConfig.MENU_CLICK_COOLDOWN.get())) return;

        Inventory inventory = event.getInventory();
        ItemStack item = event.getCurrentItem();
        int slot = event.getRawSlot();
        boolean isMenu = slot < inventory.getSize();

        ClickResult result = new ClickResult(slot, item, isMenu);
        this.gate.run(this.generation, () -> binding.menu().onClick(binding.viewer(), result, event));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onMenuDrag(@NotNull InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;

        MenuBinding binding = this.binding(player);
        if (binding == null) return;

        event.setCancelled(true);

        if (!binding.matches(event.getView())) return;

        this.gate.run(this.generation, () -> binding.menu().onDrag(binding.viewer(), event));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onMenuClose(@NotNull InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;

        MenuBinding binding = this.binding(player);
        if (binding == null) return;

        // A replaced (stale) view closing must not end the new session.
        if (!binding.matches(event.getView())) return;

        this.gate.run(this.generation, () -> {
            if (!this.release(binding) || !binding.beginClose()) return;
            binding.end();
            binding.menu().onClose(binding.viewer(), event);
        });
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(@NotNull PlayerQuitEvent event) {
        Player player = event.getPlayer();
        this.gate.run(this.generation, () -> this.handleQuit(player));
        CratesUi.handleQuit(player);
    }

    /* -------------------------------------------------------------------------------------------- */
    /* Lookup helpers (used by menus that must not touch NightCore static state)                      */
    /* -------------------------------------------------------------------------------------------- */

    @Nullable
    public MenuViewer viewer(@NotNull Player player) {
        MenuBinding binding = this.binding(player);
        return binding == null ? null : binding.viewer();
    }

    public boolean isViewer(@NotNull Menu menu, @NotNull Player player) {
        return this.binding(menu, player) != null;
    }

    @NotNull
    public List<MenuViewer> viewers(@NotNull Menu menu) {
        return this.bindings(menu).stream().map(MenuBinding::viewer).toList();
    }

    /**
     * Runs a refresh (open/flush) only when the player still owns a live session of this menu.
     */
    public void refresh(@NotNull Menu menu, @NotNull Player player, @NotNull Consumer<MenuViewer> render) {
        MenuBinding binding = this.binding(menu, player);
        if (binding == null) return;

        this.executeOnOwner(player, () -> {
            if (this.binding(menu, player) != binding) return;
            if (menu instanceof su.nightexpress.excellentcrates.ui.menu.CratesMenuBase<?> cratesMenu) {
                cratesMenu.refreshBound(player, binding, render);
            }
            else {
                render.accept(binding.viewer());
            }
        });
    }
}
