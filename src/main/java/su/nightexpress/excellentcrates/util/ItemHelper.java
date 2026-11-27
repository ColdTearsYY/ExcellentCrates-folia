package su.nightexpress.excellentcrates.util;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import su.nightexpress.nightcore.bridge.item.AdaptedItem;
import su.nightexpress.nightcore.config.FileConfig;
import su.nightexpress.nightcore.integration.item.ItemBridge;
import su.nightexpress.nightcore.integration.item.ItemProviderKeys;
import su.nightexpress.nightcore.integration.item.bukkit.BukkitItem;
import su.nightexpress.nightcore.integration.item.codec.AdaptedItemCodec;
import su.nightexpress.nightcore.integration.item.dummy.DummyItem;
import su.nightexpress.nightcore.util.ItemTag;
import su.nightexpress.nightcore.util.Version;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

public class ItemHelper {

    @NotNull
    public static AdaptedItem readOrPlaceholder(@NotNull FileConfig config, @NotNull String path) {
        return read(config, path).orElseGet(() -> vanilla(CrateUtils.getQuestionStack()));
    }

    @NotNull
    public static Optional<AdaptedItem> read(@NotNull FileConfig config, @NotNull String path) {
        String oldType = config.getString(path + ".Type");
        if (oldType != null) {
            if (oldType.equalsIgnoreCase("vanilla")) {
                String itemTag = config.getString(path + ".ItemTag");
                ItemTag tag;
                if (itemTag != null) {
                    tag = new ItemTag(itemTag, Version.MC_1_21.getDataVersion());
                }
                else if (config.contains(path + ".Tag")) {
                    tag = ItemTag.read(config, path + ".Tag");
                }
                else {
                    return Optional.empty();
                }
                config.set(path + ".Provider", ItemProviderKeys.BUKKIT);
                tag.write(config, path + ".Data");
                config.remove(path + ".ItemTag");
                config.remove(path + ".Tag");
            }
            else if (oldType.equalsIgnoreCase("custom")) {
                config.set(path + ".Provider", config.getString(path + ".Handler", "null"));
                config.set(path + ".Data.ID", config.getString(path + ".ItemId", "null"));
                config.set(path + ".Data.Amount", config.getInt(path + ".Amount"));
                config.remove(path + ".Handler");
                config.remove(path + ".ItemId");
                config.remove(path + ".Amount");
            }
            else {
                return Optional.empty();
            }
            config.remove(path + ".Type");
        }

        if (!config.contains(path + ".Provider")) return Optional.empty();
        migrateCrateReference(config, path);
        AdaptedItem item = AdaptedItemCodec.read(config, path);
        if (item instanceof DummyItem) {
            // Keep missing-provider data when a reward list is rewritten by the editor.
            Map<String, Object> values = new LinkedHashMap<>();
            ConfigurationSection section = config.getConfigurationSection(path);
            if (section != null) {
                section.getValues(true).forEach((key, value) -> {
                    if (!(value instanceof ConfigurationSection)) values.put(key, value);
                });
            }
            item = new UnavailableItem(config.getString(path + ".Provider", "null"), values);
        }
        return Optional.of(item);
    }

    private static void migrateCrateReference(FileConfig config, String path) {
        String provider = config.getString(path + ".Provider", "");
        String id = config.getString(path + ".Data.ID");
        if (id == null) return;
        String type;
        if (provider.equalsIgnoreCase("excellentcrates_crate")) type = "CRATE";
        else if (provider.equalsIgnoreCase("excellentcrates_key")) type = "KEY";
        else if (provider.equalsIgnoreCase("excellentcrates") && id.startsWith("crate_")) {
            type = "CRATE";
            id = id.substring("crate_".length());
        }
        else if (provider.equalsIgnoreCase("excellentcrates") && id.startsWith("key_")) {
            type = "KEY";
            id = id.substring("key_".length());
        }
        else return;
        config.set(path + ".Provider", ItemProviderKeys.EXCELLENT_CRATES);
        config.set(path + ".item_id", id);
        config.set(path + ".type", type);
        config.set(path + ".amount", config.getInt(path + ".Data.Amount"));
        config.remove(path + ".Data");
    }

    public static void write(@NotNull FileConfig config, @NotNull String path, @NotNull AdaptedItem item) {
        if (item instanceof UnavailableItem unavailable) {
            unavailable.values.forEach((key, value) -> config.set(path + "." + key, value));
        }
        else {
            // Concrete provider codecs alone don't write the provider discriminator in 2.16.7.
            AdaptedItemCodec.write(config, path, item);
        }
    }

    @NotNull
    public static ItemStack toItemStack(@NotNull AdaptedItem item) {
        return item.itemStack().orElseGet(CrateUtils::getQuestionStack);
    }

    public static boolean isVanilla(@NotNull AdaptedItem item) {
        return ItemProviderKeys.BUKKIT.equalsIgnoreCase(item.getProviderId());
    }

    public static boolean isCustom(@NotNull ItemStack itemStack) {
        return !ItemBridge.get().isBukkitOnly(itemStack);
    }

    @NotNull
    public static AdaptedItem vanilla(@NotNull ItemStack itemStack) {
        return new BukkitItem(ItemTag.of(itemStack));
    }

    @NotNull
    public static AdaptedItem adapt(@NotNull ItemStack itemStack) {
        return ItemBridge.get().adapt(itemStack).orElseGet(() -> vanilla(itemStack));
    }

    @NotNull
    public static AdaptedItem adapt(@NotNull ItemStack itemStack, boolean allowCustoms) {
        return allowCustoms ? adapt(itemStack) : vanilla(itemStack);
    }

    private record UnavailableItem(String getProviderId, Map<String, Object> values) implements AdaptedItem {
        @Override
        public int getAmount() {
            Object amount = this.values.get("Data.Amount");
            return amount instanceof Number number ? number.intValue() : 0;
        }

        @Override
        public boolean isChildren(ItemStack itemStack) { return false; }

        @Override
        public boolean isValid() { return false; }

        @Override
        public Optional<ItemStack> itemStack() { return Optional.empty(); }
    }
}
