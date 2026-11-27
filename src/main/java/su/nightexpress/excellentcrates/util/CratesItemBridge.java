package su.nightexpress.excellentcrates.util;

import org.bukkit.inventory.ItemStack;
import su.nightexpress.excellentcrates.CratesPlugin;
import su.nightexpress.excellentcrates.crate.impl.Crate;
import su.nightexpress.excellentcrates.key.CrateKey;
import su.nightexpress.nightcore.bridge.item.AdaptedItem;
import su.nightexpress.nightcore.config.FileConfig;
import su.nightexpress.nightcore.config.Writeable;
import su.nightexpress.nightcore.configuration.codec.ConfigCodec;
import su.nightexpress.nightcore.core.CoreConfig;
import su.nightexpress.nightcore.integration.item.ItemBridge;
import su.nightexpress.nightcore.integration.item.ItemBridgeProvider;
import su.nightexpress.nightcore.integration.item.ItemProvider;
import su.nightexpress.nightcore.integration.item.ItemProviderKeys;

import java.util.Collection;
import java.util.Optional;

/** Bridges NightCore 2.16.7's item registry to the ExcellentCrates 6.x API. */
public final class CratesItemBridge implements ItemProvider, AutoCloseable {
    private final CratesPlugin plugin;
    private final ItemBridgeProvider bridge;

    private CratesItemBridge(CratesPlugin plugin, ItemBridgeProvider bridge) {
        this.plugin = plugin;
        this.bridge = bridge;
    }

    public static CratesItemBridge install(CratesPlugin plugin) {
        return install(plugin, ItemBridge.get(), CoreConfig.ITEMS_DISABLED_PROVIDERS.get());
    }

    static CratesItemBridge install(CratesPlugin plugin, ItemBridgeProvider bridge, Collection<String> disabled) {
        CratesItemBridge provider = new CratesItemBridge(plugin, bridge);
        if (!disabled.contains(provider.getId())) {
            // The bundled provider links to the newer ExcellentCratesAPI, absent in this 6.x fork.
            bridge.register(provider, ConfigCodec.of(
                (config, path) -> new Reference(provider, config.getString(path + ".item_id", "null"),
                    config.getString(path + ".type", "CRATE"), config.getInt(path + ".amount", 1)),
                (config, path, item) -> item.write(config, path)));
        }
        return provider;
    }

    @Override
    public String getId() { return ItemProviderKeys.EXCELLENT_CRATES; }

    @Override
    public boolean isAvailable() {
        return !this.plugin.isStopping() && this.plugin.getCrateManager() != null && this.plugin.getKeyManager() != null;
    }

    @Override
    public boolean isProducedBy(ItemStack stack) {
        return this.wrapItem(stack).isPresent();
    }

    @Override
    public Optional<AdaptedItem> wrapItem(ItemStack stack) {
        if (!this.isAvailable()) return Optional.empty();
        Crate crate = this.plugin.getCrateManager().getCrateByItem(stack);
        if (crate != null) return Optional.of(new Reference(this, crate.getId(), "CRATE", stack.getAmount()));
        CrateKey key = this.plugin.getKeyManager().getKeyByItem(stack);
        return key == null ? Optional.empty() : Optional.of(new Reference(this, key.getId(), "KEY", stack.getAmount()));
    }

    @Override
    public void close() {
        if (this.bridge.getProvider(this.getId()) == this) this.bridge.unregisterProvider(this.getId());
    }

    private record Reference(CratesItemBridge owner, String id, String type, int getAmount) implements AdaptedItem, Writeable {
        @Override
        public String getProviderId() { return this.owner.getId(); }

        @Override
        public boolean isValid() {
            if (!this.owner.isAvailable()) return false;
            if ("KEY".equalsIgnoreCase(this.type)) return this.owner.plugin.getKeyManager().getKeyById(this.id) != null;
            if ("CRATE".equalsIgnoreCase(this.type)) return this.owner.plugin.getCrateManager().getCrateById(this.id) != null;
            return false;
        }

        @Override
        public Optional<ItemStack> itemStack() {
            if (!this.isValid()) return Optional.empty();
            ItemStack stack = "KEY".equalsIgnoreCase(this.type)
                ? this.owner.plugin.getKeyManager().getKeyById(this.id).getItemStack()
                : this.owner.plugin.getCrateManager().getCrateById(this.id).getItemStack();
            stack = stack.clone();
            stack.setAmount(this.getAmount);
            return Optional.of(stack);
        }

        @Override
        public boolean isChildren(ItemStack stack) {
            return this.owner.wrapItem(stack).filter(item -> item instanceof Reference other
                && this.type.equalsIgnoreCase(other.type) && this.id.equals(other.id)).isPresent();
        }

        @Override
        public void write(FileConfig config, String path) {
            config.set(path + ".Provider", this.getProviderId());
            config.set(path + ".item_id", this.id);
            config.set(path + ".type", this.type);
            config.set(path + ".amount", this.getAmount);
        }
    }
}
