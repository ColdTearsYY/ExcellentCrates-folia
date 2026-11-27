package su.nightexpress.excellentcrates.ui;

import org.bukkit.entity.Player;
import org.bukkit.inventory.InventoryView;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import su.nightexpress.excellentcrates.ui.session.UserSession;
import su.nightexpress.nightcore.ui.menu.Menu;
import su.nightexpress.nightcore.ui.menu.MenuViewer;

/**
 * Binds a menu instance, its per-player {@link MenuViewer} and the plugin-owned session that owns them.
 * The binding is the only place that knows which inventory view is currently valid for the player.
 */
public final class MenuBinding {

    private final Menu     menu;
    private final MenuViewer viewer;

    private UserSession<MenuBinding> session;
    private InventoryView            view;

    MenuBinding(@NotNull Menu menu, @NotNull MenuViewer viewer) {
        this.menu = menu;
        this.viewer = viewer;
    }

    void attach(@NotNull UserSession<MenuBinding> session) {
        this.session = session;
    }

    @NotNull
    public Menu menu() {
        return this.menu;
    }

    @NotNull
    public MenuViewer viewer() {
        return this.viewer;
    }

    @NotNull
    public Player player() {
        return this.viewer.getPlayer();
    }

    @Nullable
    public UserSession<MenuBinding> session() {
        return this.session;
    }

    @Nullable
    public InventoryView view() {
        return this.view;
    }

    public void setView(@Nullable InventoryView view) {
        this.view = view;
        if (this.session != null) {
            this.session.setViewToken(view);
        }
    }

    /**
     * Stale-event guard: only the inventory view that was attached last may receive click/close callbacks.
     */
    public boolean matches(@Nullable InventoryView other) {
        return other != null && other == this.view;
    }

    public boolean beginClose() {
        return this.session == null || this.session.beginClose();
    }

    public void end() {
        if (this.session != null) {
            this.session.invalidate();
            this.session.setViewToken(null);
        }
        this.view = null;
    }
}
