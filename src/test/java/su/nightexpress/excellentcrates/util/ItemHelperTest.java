package su.nightexpress.excellentcrates.util;

import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import su.nightexpress.excellentcrates.CratesPlugin;
import su.nightexpress.excellentcrates.crate.CrateManager;
import su.nightexpress.excellentcrates.crate.impl.Crate;
import su.nightexpress.excellentcrates.key.KeyManager;
import su.nightexpress.excellentcrates.key.CrateKey;
import su.nightexpress.nightcore.bridge.item.AdaptedDataItem;
import su.nightexpress.nightcore.bridge.item.AdaptedItem;
import su.nightexpress.nightcore.config.FileConfig;
import su.nightexpress.nightcore.configuration.codec.CodecRegistry;
import su.nightexpress.nightcore.configuration.codec.ConfigCodecs;
import su.nightexpress.nightcore.integration.item.ItemBridge;
import su.nightexpress.nightcore.integration.item.ItemBridgeProvider;
import su.nightexpress.nightcore.integration.item.ItemProvider;
import su.nightexpress.nightcore.integration.item.bukkit.BukkitItem;
import su.nightexpress.nightcore.integration.item.bukkit.BukkitItemProvider;
import su.nightexpress.nightcore.integration.item.codec.BukkitItemCodec;
import su.nightexpress.nightcore.integration.item.codec.IdentifiableItemCodec;
import su.nightexpress.nightcore.integration.item.data.ItemIdData;
import su.nightexpress.nightcore.util.Version;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ItemHelperTest {
    @TempDir Path directory;
    private FileConfig config;
    private ItemBridgeProvider bridge;
    private static final String TAG = "{id:\"minecraft:diamond\",count:3}";

    @BeforeAll
    static void initializeCodecs() {
        ConfigCodecs.init(new CodecRegistry());
    }

    @BeforeEach
    void setup() {
        this.config = new FileConfig(this.directory.resolve("items.yml").toFile());
        this.bridge = new ItemBridgeProvider();
        this.bridge.register(BukkitItemProvider.INSTANCE, BukkitItemCodec.INSTANCE);
        ItemBridge.setProvider(this.bridge);
    }

    @Test
    void existingVanillaDataRoundTripsWithProviderAndNbtVersion() throws Exception {
        this.config.set("Item.Provider", "vanilla");
        this.config.set("Item.Data.Value", TAG);
        this.config.set("Item.Data.DataVersion", 4189);
        BukkitItem item = assertInstanceOf(BukkitItem.class, ItemHelper.read(this.config, "Item").orElseThrow());
        assertEquals(TAG, item.getData().getTag());
        ItemHelper.write(this.config, "Saved", item);
        FileConfig reloaded = this.roundTrip();
        assertEquals("vanilla", reloaded.getString("Saved.Provider"));
        BukkitItem restored = assertInstanceOf(BukkitItem.class, ItemHelper.read(reloaded, "Saved").orElseThrow());
        assertEquals(TAG, restored.getData().getTag());
        assertEquals(4189, restored.getData().getDataVersion());
    }

    @Test
    void legacyItemTagMigratesWithoutLosingNbt() {
        this.config.set("Item.Type", "vanilla");
        this.config.set("Item.ItemTag", TAG);
        BukkitItem item = assertInstanceOf(BukkitItem.class, ItemHelper.read(this.config, "Item").orElseThrow());
        assertEquals(TAG, item.getData().getTag());
        assertEquals(Version.MC_1_21.getDataVersion(), item.getData().getDataVersion());
        assertFalse(this.config.contains("Item.Type"));
        assertFalse(this.config.contains("Item.ItemTag"));
        assertEquals("vanilla", this.config.getString("Item.Provider"));
    }

    @Test
    void legacyVersionedTagKeepsOriginalDataVersion() {
        this.config.set("Item.Type", "vanilla");
        this.config.set("Item.Tag.Value", TAG);
        this.config.set("Item.Tag.DataVersion", 3953);
        BukkitItem item = assertInstanceOf(BukkitItem.class, ItemHelper.read(this.config, "Item").orElseThrow());
        assertEquals(TAG, item.getData().getTag());
        assertEquals(3953, item.getData().getDataVersion());
        assertFalse(this.config.contains("Item.Tag"));
    }

    @Test
    void legacyCustomItemKeepsIdAmountAndProviderAcrossSave() throws Exception {
        this.registerCustom();
        this.config.set("Item.Type", "custom");
        this.config.set("Item.Handler", "test_provider");
        this.config.set("Item.ItemId", "demo:reward");
        this.config.set("Item.Amount", 7);
        AdaptedItem item = ItemHelper.read(this.config, "Item").orElseThrow();
        assertFalse(ItemHelper.isVanilla(item));
        assertEquals(7, item.getAmount());
        ItemHelper.write(this.config, "Saved", item);
        FileConfig reloaded = this.roundTrip();
        assertEquals("test_provider", reloaded.getString("Saved.Provider"));
        assertEquals("demo:reward", reloaded.getString("Saved.Data.ID"));
        assertEquals(7, reloaded.getInt("Saved.Data.Amount"));
        assertFalse(reloaded.contains("Item.Type"));
        assertInstanceOf(TestItem.class, ItemHelper.read(reloaded, "Saved").orElseThrow());
    }

    @Test
    void missingProviderSurvivesListRewriteAndCanBeResolvedLater() throws Exception {
        this.config.set("Rewards.0.Provider", "test_provider");
        this.config.set("Rewards.0.Data.ID", "demo:reward");
        this.config.set("Rewards.0.Data.Amount", 5);
        this.config.set("Rewards.0.Data.Extra.Lines", List.of("one", "two"));
        AdaptedItem unavailable = ItemHelper.read(this.config, "Rewards.0").orElseThrow();
        assertFalse(unavailable.isValid());
        assertTrue(unavailable.itemStack().isEmpty());
        this.config.remove("Rewards");
        ItemHelper.write(this.config, "Rewards.0", unavailable);
        FileConfig reloaded = this.roundTrip();
        assertEquals("demo:reward", reloaded.getString("Rewards.0.Data.ID"));
        assertEquals(List.of("one", "two"), reloaded.getStringList("Rewards.0.Data.Extra.Lines"));
        this.registerCustom();
        TestItem restored = assertInstanceOf(TestItem.class, ItemHelper.read(reloaded, "Rewards.0").orElseThrow());
        assertEquals(5, restored.getAmount());
        assertEquals("demo:reward", restored.getData().getItemId());
    }

    @Test
    void absentOrIncompleteLegacyItemDoesNotCreateDefaultData() {
        assertTrue(ItemHelper.read(this.config, "Absent").isEmpty());
        assertFalse(this.config.contains("Absent"));
        this.config.set("Broken.Type", "vanilla");
        assertTrue(ItemHelper.read(this.config, "Broken").isEmpty());
        assertEquals("vanilla", this.config.getString("Broken.Type"));
        assertFalse(this.config.contains("Broken.Provider"));
    }

    @Test
    void customDetectionAndAdaptationUseRegisteredProvider() {
        ItemStack stack = mock(ItemStack.class);
        TestItem expected = new TestItem(new ItemIdData("demo:reward", 2));
        ItemProvider provider = this.registerCustom();
        when(provider.isProducedBy(stack)).thenReturn(true);
        when(provider.wrapItem(stack)).thenReturn(Optional.of(expected));
        assertTrue(ItemHelper.isCustom(stack));
        assertSame(expected, ItemHelper.adapt(stack));
        this.bridge.unregisterProvider("test_provider");
        assertFalse(ItemHelper.isCustom(stack));
    }
    @ParameterizedTest
    @CsvSource({"excellentcrates_crate,box,CRATE,box", "excellentcrates_key,key,KEY,key",
        "excellentcrates,crate_box,CRATE,box", "excellentcrates,key_key,KEY,key"})
    void legacyCrateReferencesKeepTypeIdAndAmount(String provider, String oldId, String type, String id) throws Exception {
        this.config.set("Item.Provider", provider);
        this.config.set("Item.Data.ID", oldId);
        this.config.set("Item.Data.Amount", 4);
        AdaptedItem item = ItemHelper.read(this.config, "Item").orElseThrow();
        ItemHelper.write(this.config, "Saved", item);
        FileConfig reloaded = this.roundTrip();
        assertEquals("excellent_crates", reloaded.getString("Saved.Provider"));
        assertEquals(type, reloaded.getString("Saved.type"));
        assertEquals(id, reloaded.getString("Saved.item_id"));
        assertEquals(4, reloaded.getInt("Saved.amount"));
        assertFalse(reloaded.contains("Item.Data"));
    }

    @ParameterizedTest
    @CsvSource({"CRATE", "KEY"})
    void forkProviderDetectsAndRestoresReferencesWithoutNewerApi(String type) throws Exception {
        CratesPlugin plugin = mock(CratesPlugin.class);
        CrateManager crates = mock(CrateManager.class);
        KeyManager keys = mock(KeyManager.class);
        when(plugin.getCrateManager()).thenReturn(crates);
        when(plugin.getKeyManager()).thenReturn(keys);
        ItemStack stack = mock(ItemStack.class);
        ItemStack result = mock(ItemStack.class);
        when(stack.getAmount()).thenReturn(4);
        when(stack.clone()).thenReturn(result);
        if (type.equals("CRATE")) {
            Crate crate = mock(Crate.class);
            when(crate.getId()).thenReturn("box");
            when(crate.getItemStack()).thenReturn(stack);
            when(crates.getCrateByItem(stack)).thenReturn(crate);
            when(crates.getCrateById("box")).thenReturn(crate);
        }
        else {
            CrateKey key = mock(CrateKey.class);
            when(key.getId()).thenReturn("box");
            when(key.getItemStack()).thenReturn(stack);
            when(keys.getKeyByItem(stack)).thenReturn(key);
            when(keys.getKeyById("box")).thenReturn(key);
        }
        try (CratesItemBridge provider = CratesItemBridge.install(plugin, this.bridge, List.of())) {
            assertSame(provider, this.bridge.getProvider("excellent_crates"));
            assertTrue(ItemHelper.isCustom(stack));
            AdaptedItem reference = ItemHelper.adapt(stack);
            assertEquals("excellent_crates", reference.getProviderId());
            assertTrue(reference.isChildren(stack));
            assertFalse(reference.isChildren(mock(ItemStack.class)));
            // Also exercise FileConfig.set used by other plugins with the shared bridge.
            this.config.set("Saved", reference);
            FileConfig reloaded = this.roundTrip();
            assertEquals(type, reloaded.getString("Saved.type"));
            assertEquals("box", reloaded.getString("Saved.item_id"));
            AdaptedItem restored = ItemHelper.read(reloaded, "Saved").orElseThrow();
            assertTrue(restored.isValid());
            assertSame(result, restored.itemStack().orElseThrow());
            verify(result).setAmount(4);
            when(plugin.isStopping()).thenReturn(true);
            assertFalse(restored.isValid());
            assertTrue(restored.itemStack().isEmpty());
        }
        assertNull(this.bridge.getProvider("excellent_crates"));
    }

    @Test
    void disabledForkProviderStaysDisabled() {
        try (CratesItemBridge ignored = CratesItemBridge.install(mock(CratesPlugin.class), this.bridge, List.of("excellent_crates"))) {
            assertNull(this.bridge.getProvider("excellent_crates"));
        }
    }

    @Test
    void closingOldBridgeDoesNotRemoveReplacement() {
        CratesItemBridge previous = CratesItemBridge.install(mock(CratesPlugin.class), this.bridge, List.of());
        try (CratesItemBridge replacement = CratesItemBridge.install(mock(CratesPlugin.class), this.bridge, List.of())) {
            previous.close();
            assertSame(replacement, this.bridge.getProvider("excellent_crates"));
        }
    }


    private ItemProvider registerCustom() {
        ItemProvider provider = mock(ItemProvider.class);
        when(provider.getId()).thenReturn("test_provider");
        when(provider.isAvailable()).thenReturn(true);
        this.bridge.register(provider, IdentifiableItemCodec.create(TestItem::new));
        return provider;
    }

    private FileConfig roundTrip() throws Exception {
        FileConfig reloaded = new FileConfig(this.directory.resolve("reloaded.yml").toFile());
        reloaded.loadFromString(this.config.saveToString());
        return reloaded;
    }

    private record TestItem(ItemIdData getData) implements AdaptedItem, AdaptedDataItem<ItemIdData> {
        @Override public String getProviderId() { return "test_provider"; }
        @Override public int getAmount() { return this.getData.getAmount(); }
        @Override public boolean isChildren(ItemStack stack) { return false; }
        @Override public boolean isValid() { return true; }
        @Override public Optional<ItemStack> itemStack() { return Optional.empty(); }
    }
}
