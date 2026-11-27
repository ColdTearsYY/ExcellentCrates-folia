package su.nightexpress.excellentcrates.ui.menu;

import org.bukkit.entity.Player;
import org.bukkit.inventory.MenuType;
import org.jetbrains.annotations.NotNull;
import su.nightexpress.nightcore.NightPlugin;

/**
 * Plugin-owned equivalent of NightCore's deprecated {@code NormalMenu}.
 */
public abstract class CratesNormalMenu<P extends NightPlugin> extends CratesMenuBase<P> {

    public CratesNormalMenu(@NotNull P plugin, @NotNull MenuType menuType, @NotNull String title) {
        super(plugin, menuType, title);
    }

    public boolean open(@NotNull Player player) {
        return this.open(player, viewer -> {
        });
    }
}
