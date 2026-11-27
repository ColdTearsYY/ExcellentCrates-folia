package su.nightexpress.excellentcrates.hologram;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import su.nightexpress.excellentcrates.hologram.entity.FakeEntity;

import java.util.Set;

/**
 * Packet backend for crate holograms.
 *
 * <p>Every method is strictly recipient-scoped: the caller has to be on that player's entity
 * scheduler (Folia), which owns the player's packet stream. There is intentionally no global or
 * broadcast send entry point, because a plugin-wide send would bypass the entity schedulers and
 * create cross-region packet writes.
 */
public interface HologramHandler {

    void sendHologramPackets(@NotNull Player player, @NotNull FakeEntity entity, boolean needSpawn, @NotNull String textLine);

    void sendDestroyEntityPacket(@NotNull Player player, @NotNull Set<Integer> idList);
}
