package su.nightexpress.excellentcrates.ui;

import org.jetbrains.annotations.NotNull;
import su.nightexpress.nightcore.ui.menu.MenuViewer;

/**
 * Implemented by ExcellentCrates menus so the plugin runtime can end an owner-thread session without knowing
 * the concrete menu class or touching NightCore internals. Shutdown cleanup must not invoke player callbacks
 * from the global lifecycle thread.
 */
public interface SessionMenu {

    /**
     * Called exactly once when a session ends off the inventory-close path (quit or owner-thread replacement).
     * Implementations must be idempotent; global plugin shutdown invalidates sessions without invoking this callback.
     */
    void onSessionEnd(@NotNull MenuViewer viewer);
}
