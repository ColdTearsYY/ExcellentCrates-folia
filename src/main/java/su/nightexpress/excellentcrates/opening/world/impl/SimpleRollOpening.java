package su.nightexpress.excellentcrates.opening.world.impl;

import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import su.nightexpress.excellentcrates.CratesPlugin;
import su.nightexpress.excellentcrates.api.crate.Reward;
import su.nightexpress.excellentcrates.crate.cost.Cost;
import su.nightexpress.excellentcrates.crate.impl.CrateSource;
import su.nightexpress.excellentcrates.opening.OpeningUtils;
import su.nightexpress.excellentcrates.opening.world.WorldOpening;
import su.nightexpress.excellentcrates.util.pos.WorldPos;
import su.nightexpress.nightcore.util.EntityUtil;
import su.nightexpress.nightcore.util.LocationUtil;
import su.nightexpress.nightcore.util.sound.VanillaSound;

public class SimpleRollOpening extends WorldOpening {

    private final int spinsRequired;
    private final long spinInterval;
    private final Reward reward;
    private long spinCount;
    private long finishDelay;

    // Only visual state crosses from the player's scheduler to the fixed world region.
    private final Object visualLock = new Object();
    private Item rewardDisplay;
    private volatile Location displayLocation;
    private boolean preparing;
    private boolean visualsStopped;

    public SimpleRollOpening(@NotNull CratesPlugin plugin, @NotNull Player player,
                             @NotNull CrateSource source, @Nullable Cost cost,
                             int spinsRequired, long spinInterval, long finishDelay) {
        super(plugin, player, source, cost);
        this.spinsRequired = spinsRequired;
        this.spinInterval = Math.max(1L, spinInterval);
        this.finishDelay = finishDelay;
        this.reward = source.getCrate().rollReward(player);
    }

    private void prepareDisplay() {
        this.preparing = true;
        WorldPos blockPos = this.source.getBlockPos();
        if (blockPos == null) {
            Location location = this.player.getEyeLocation().clone();
            location.add(location.getDirection().multiply(3));
            this.displayLocation = LocationUtil.setCenter3D(location);
            return;
        }

        double offset = Math.max(0, this.crate.getHologramYOffset());
        Runnable stopOnPlayer = () -> this.plugin.runTask(this.player, () -> {
            if (this.isRunning()) this.stop();
        });
        this.plugin.runTask(() -> {
            Location location = blockPos.toLocation();
            if (location == null) {
                stopOnPlayer.run();
                return;
            }

            this.plugin.runTask(location, () -> {
                boolean invalid = false;
                synchronized (this.visualLock) {
                    if (this.visualsStopped) return;
                    var world = location.getWorld();
                    if (world == null || !world.isChunkLoaded(location.getBlockX() >> 4, location.getBlockZ() >> 4)) {
                        invalid = true;
                    }
                    else {
                        Block block = location.getBlock();
                        this.displayLocation = LocationUtil.setCenter2D(location.clone())
                            .add(0, block.getBoundingBox().getHeight() + offset, 0);
                    }
                }
                if (invalid) stopOnPlayer.run();
            });
        });
    }

    @Override
    public long getInterval() {
        return 1L;
    }

    @Override
    public void instaRoll() {
        this.setRefundable(false);
        this.spinCount = this.spinsRequired;
        this.finishDelay = 0L;
        if (this.tickCount > 0 && this.displayLocation != null) this.displayReward();
        this.stop();
    }

    @Override
    protected void onStart() {
    }

    @Override
    protected void onTick() {
        if (!this.preparing) this.prepareDisplay();
        if (this.displayLocation == null) return;
        if (this.isSpinsCompleted()) {
            if (this.finishDelay > 0) this.finishDelay--;
            return;
        }
        if (this.isRefundable()) {
            this.setRefundable(false);
            WorldPos blockPos = this.source.getBlockPos();
            if (blockPos != null) this.hideHologram(blockPos);
        }
        if (this.spinCount == 0 || this.tickCount % this.spinInterval == 0) {
            this.spinCount++;
            this.displayReward();
        }
    }

    @Override
    protected void onComplete() {
    }

    @Override
    protected void onStop() {
        this.addReward(this.reward);
        this.stopVisuals();
        WorldPos blockPos = this.source.getBlockPos();
        if (blockPos != null) this.showHologram(blockPos);
        super.onStop();
    }

    @Override
    protected void onAbandon() {
        this.stopVisuals();
        WorldPos blockPos = this.source.getBlockPos();
        if (blockPos != null) this.showHologram(blockPos);
    }

    private void stopVisuals() {
        Item display;
        synchronized (this.visualLock) {
            this.visualsStopped = true;
            display = this.rewardDisplay;
            this.rewardDisplay = null;
        }
        if (display != null && this.plugin.isEnabled()) {
            display.getScheduler().run(this.plugin, task -> display.remove(), null);
        }
    }

    @Override
    public boolean isCompleted() {
        return this.isSpinsCompleted() && this.finishDelay <= 0;
    }

    private boolean isSpinsCompleted() {
        return this.spinCount >= this.spinsRequired;
    }

    private void displayReward() {
        // Resolve player-dependent reward data before leaving the player's scheduler.
        Reward selected = this.isSpinsCompleted() ? this.reward : this.crate.rollReward(this.player);
        ItemStack icon = selected.getPreviewItem().clone();
        String name = selected.getName();
        boolean completed = this.isSpinsCompleted();
        Location location = this.displayLocation.clone();
        this.plugin.runTask(location, () -> {
            synchronized (this.visualLock) {
                if (this.visualsStopped) return;
                if (this.rewardDisplay == null) {
                    this.rewardDisplay = location.getWorld().spawn(location, Item.class, item -> {
                        item.setVelocity(new Vector());
                        item.setPersistent(false);
                        item.setCustomNameVisible(true);
                        item.setGravity(false);
                        item.setPickupDelay(Integer.MAX_VALUE);
                        item.setUnlimitedLifetime(true);
                        item.setInvulnerable(true);
                        item.setItemStack(icon);
                        EntityUtil.setCustomName(item, name);
                    });
                }
                else {
                    Item display = this.rewardDisplay;
                    display.getScheduler().run(this.plugin, task -> {
                        synchronized (this.visualLock) {
                            if (this.visualsStopped) return;
                            display.setItemStack(icon);
                            EntityUtil.setCustomName(display, name);
                        }
                    }, null);
                }
                VanillaSound.of(Sound.UI_BUTTON_CLICK, 0.5f).play(location);
                VanillaSound.of(Sound.BLOCK_NOTE_BLOCK_BELL, 0.5f).play(location);
                if (completed) {
                    VanillaSound.of(Sound.ENTITY_GENERIC_EXPLODE, 0.7f).play(location);
                    OpeningUtils.createFirework(location);
                }
            }
        });
    }
}
