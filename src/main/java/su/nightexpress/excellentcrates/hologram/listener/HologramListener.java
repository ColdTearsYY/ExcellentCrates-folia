package su.nightexpress.excellentcrates.hologram.listener;

import org.bukkit.Chunk;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.jetbrains.annotations.NotNull;
import su.nightexpress.excellentcrates.CratesPlugin;
import su.nightexpress.excellentcrates.hologram.HologramManager;
import su.nightexpress.nightcore.manager.AbstractListener;

public class HologramListener extends AbstractListener<CratesPlugin> {

    private final HologramManager manager;

    public HologramListener(@NotNull CratesPlugin plugin, @NotNull HologramManager manager) {
        super(plugin);
        this.manager = manager;
    }

    @EventHandler(priority = EventPriority.NORMAL)
    public void onQuit(PlayerQuitEvent event) {
        // The player's entity scheduler is retiring: drop the viewer token only, no packet work.
        this.manager.onViewerQuit(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChunkUnload(ChunkUnloadEvent event) {
        Chunk chunk = event.getChunk();
        this.manager.onChunkUnload(chunk.getWorld().getName(), chunk.getX(), chunk.getZ());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onWorldUnload(WorldUnloadEvent event) {
        this.manager.onWorldUnload(event.getWorld().getName());
    }
}
