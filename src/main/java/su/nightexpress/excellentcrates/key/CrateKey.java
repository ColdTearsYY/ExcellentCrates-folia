package su.nightexpress.excellentcrates.key;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import su.nightexpress.excellentcrates.CratesPlugin;
import su.nightexpress.excellentcrates.Placeholders;
import su.nightexpress.excellentcrates.config.Keys;
import su.nightexpress.excellentcrates.config.Lang;
import su.nightexpress.excellentcrates.util.ItemHelper;
import su.nightexpress.nightcore.bridge.item.AdaptedItem;
import su.nightexpress.nightcore.config.FileConfig;
import su.nightexpress.nightcore.manager.ConfigBacked;
import su.nightexpress.nightcore.util.ItemUtil;
import su.nightexpress.nightcore.util.PDCUtil;
import su.nightexpress.nightcore.util.bukkit.NightItem;
import su.nightexpress.nightcore.util.problem.ProblemCollector;
import su.nightexpress.nightcore.util.problem.ProblemReporter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.function.UnaryOperator;
import java.util.concurrent.atomic.AtomicBoolean;

public class CrateKey implements ConfigBacked {

    private final Path path;
    private final String id;

    private volatile String      name;
    private volatile boolean     virtual;
    private volatile AdaptedItem item;
    private volatile boolean     itemStackable;

    private final Object saveLock = new Object();
    private final AtomicBoolean dirty = new AtomicBoolean();

    public CrateKey(@NotNull CratesPlugin plugin, @NotNull Path path, @NotNull String id) {
        this.path = path;
        this.id = id;
    }

    public void load() throws IllegalStateException {
        if (!this.hasFile()) {
            // TODO Throw
            return;
        }

        this.loadConfig().edit(this::load);
    }

    private void load(@NotNull FileConfig config) throws IllegalStateException {
        this.setName(config.getString("Name", this.getId()));
        this.setVirtual(config.getBoolean("Virtual"));

        if (config.contains("Item")) {
            NightItem item = config.getCosmeticItem("Item");
            AdaptedItem adaptedItem = ItemHelper.vanilla(item.getItemStack());

            config.remove("Item");
            ItemHelper.write(config, "ItemData", adaptedItem);
        }

        this.setItem(ItemHelper.read(config, "ItemData").orElse(ItemHelper.vanilla(new ItemStack(Material.TRIAL_KEY))));
        this.setItemStackable(config.getBoolean("ItemStackable", true));
    }

    public void saveForce() {
        this.markDirty();
        this.saveIfDirty();
    }

    public void saveIfDirty() {
        synchronized (this.saveLock) {
            if (!this.dirty.getAndSet(false)) return;
            try {
                this.loadConfig().edit(this::write);
            }
            catch (RuntimeException | Error exception) {
                this.dirty.set(true);
                throw exception;
            }
        }
    }
    private void write(@NotNull FileConfig config) {
        String name = this.name;
        boolean virtual = this.virtual;
        AdaptedItem item = this.item;
        boolean itemStackable = this.itemStackable;

        config.set("Name", name);
        config.set("Virtual", virtual);
        ItemHelper.write(config, "ItemData", item);
        config.set("ItemStackable", itemStackable);
    }

    @NotNull
    public UnaryOperator<String> replacePlaceholders() {
        return Placeholders.KEY.replacer(this);
    }

    public ProblemReporter collectProblems() {
        ProblemReporter reporter = new ProblemCollector(this.name, this.path.toString());

        if (!this.item.isValid()) reporter.report(Lang.INSPECTIONS_GENERIC_ITEM.get(false));

        return reporter;
    }

    public boolean isDirty() { return this.dirty.get(); }

    public void markDirty() {
        this.dirty.set(true);
    }

    public boolean hasFile() {
        return Files.exists(this.path);
    }

    public boolean hasProblems() {
        return !this.collectProblems().isEmpty();
    }

    @Override
    @NotNull
    public Path getPath() {
        return this.path;
    }

    @NotNull
    public String getId() {
        return this.id;
    }

    @NotNull
    public String getName() {
        return this.name;
    }

    public void setName(@NotNull String name) {
        this.name = name;
    }

    public boolean isVirtual() {
        return this.virtual;
    }

    public void setVirtual(boolean virtual) {
        this.virtual = virtual;
    }

    @NotNull
    public ItemStack getRawItem() {
        return this.getItemStack(false);
    }

    @NotNull
    public ItemStack getItemStack() {
        return this.getItemStack(true);
    }

    @NotNull
    public ItemStack getItemStack(boolean fullData) {
        ItemStack item = ItemHelper.toItemStack(this.item);
        ItemUtil.editMeta(item, meta -> {
            if (fullData) {
                meta.setMaxStackSize(this.itemStackable ? null : 1);
                PDCUtil.set(meta, Keys.keyId, this.getId());
            }
        });
        return item;
    }

    public boolean isItemStackable() {
        return this.itemStackable;
    }

    public void setItemStackable(boolean itemStackable) {
        this.itemStackable = itemStackable;
    }

    @NotNull
    public AdaptedItem getItem() {
        return this.item;
    }

    public void setItem(@NotNull AdaptedItem item) {
        this.item = item;
    }
}
