package su.nightexpress.excellentcrates.opening;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import su.nightexpress.excellentcrates.CratesPlugin;
import su.nightexpress.excellentcrates.api.opening.Opening;
import su.nightexpress.excellentcrates.api.opening.OpeningProvider;
import su.nightexpress.excellentcrates.api.opening.ProviderLoader;
import su.nightexpress.excellentcrates.api.opening.ProviderSupplier;
import su.nightexpress.excellentcrates.config.Config;
import su.nightexpress.excellentcrates.crate.cost.Cost;
import su.nightexpress.excellentcrates.crate.impl.Crate;
import su.nightexpress.excellentcrates.crate.impl.CrateSource;
import su.nightexpress.excellentcrates.opening.world.provider.DummyProvider;
import su.nightexpress.nightcore.config.FileConfig;
import su.nightexpress.nightcore.manager.AbstractManager;
import su.nightexpress.nightcore.util.FileUtil;

import java.io.File;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

public class OpeningManager extends AbstractManager<CratesPlugin> {

    private final Map<String, OpeningProvider> providerByIdMap;
    private final Map<UUID, Opening> openingByPlayerMap;
    private volatile boolean shuttingDown;
    private final long generation;
    private final DummyProvider dummyProvider;

    public OpeningManager(@NotNull CratesPlugin plugin) {
        super(plugin);
        this.generation = plugin.reloadGate().generation();
        this.providerByIdMap = new HashMap<>();
        this.openingByPlayerMap = new ConcurrentHashMap<>();
        this.dummyProvider = new DummyProvider(plugin);
    }

    @Override
    protected void onLoad() {
        this.loadDefaults();
        this.loadProviders();
        this.addListener(new OpeningListener(this.plugin, this));
    }

    protected void onShutdown() {
        this.shuttingDown = true;
        abandonOpenings(this.openingByPlayerMap, this.plugin::error);
        this.openingByPlayerMap.clear();
        this.providerByIdMap.clear();
    }

    private String getDirectoryPath(@NotNull String dirName) {
        return this.plugin.getDataFolder() + dirName;
    }

    private void loadDefaults() {
        File dir = new File(this.getDirectoryPath(Config.DIR_OPENINGS));
        if (dir.exists()) return;

        this.loadProvider("csgo", Config.DIR_OPENINGS_INVENTORY, OpeningUtils::setupCSGO);
        this.loadProvider("enclosing", Config.DIR_OPENINGS_INVENTORY, OpeningUtils::setupEnclosing);
        this.loadProvider("mystery", Config.DIR_OPENINGS_INVENTORY, OpeningUtils::setupMystery);
        this.loadProvider("roulette", Config.DIR_OPENINGS_INVENTORY, OpeningUtils::setupRoulette);
        this.loadProvider("storm", Config.DIR_OPENINGS_INVENTORY, OpeningUtils::setupStorm);
        this.loadProvider("simple_roll", Config.DIR_OPENINGS_SIMPLE_ROLL, OpeningUtils::createSimpleRoll);
        this.loadProvider("selective_1", Config.DIR_OPENINGS_SELECTABLE, OpeningUtils::createSelectableSingle);
        this.loadProvider("selective_3", Config.DIR_OPENINGS_SELECTABLE, OpeningUtils::createSelectableTriple);
    }

    public void loadProviders() {
        for (ProviderLoader loader : ProviderRegistry.getLoaders()) {
            this.loadProviders(loader);
        }
        for (OpeningProvider provider : ProviderRegistry.getProviders()) {
            this.loadProvider(provider);
        }
        this.plugin.info("Loaded " + this.providerByIdMap.size() + " crate openings.");
    }

    public void loadProviders(@NotNull ProviderLoader loader) {
        String dirName = loader.getDirectory();
        ProviderSupplier supplier = loader.getSupplier();
        for (File file : FileUtil.getConfigFiles(this.getDirectoryPath(dirName))) {
            this.loadProvider(file, supplier);
        }
    }

    public void loadProvider(@NotNull String id, @NotNull String dirName, @NotNull ProviderSupplier supplier) {
        File file = new File(this.getDirectoryPath(dirName), FileConfig.withExtension(id));
        this.loadProvider(file, supplier);
    }

    public void loadProvider(@NotNull File file, @NotNull ProviderSupplier supplier) {
        FileConfig config = new FileConfig(file);
        String name = FileConfig.getName(file);
        OpeningProvider provider = supplier.supply(this.plugin, name);
        provider.load(config);
        config.saveChanges();
        this.loadProvider(provider);
    }

    public void loadProvider(@NotNull OpeningProvider provider) {
        this.providerByIdMap.put(provider.getId(), provider);
    }

    @NotNull
    public Map<String, OpeningProvider> getProviderByIdMap() {
        return this.providerByIdMap;
    }

    @NotNull
    public Set<OpeningProvider> getProviders() {
        return new HashSet<>(this.providerByIdMap.values());
    }

    @NotNull
    public Set<String> getProviderIds() {
        return new HashSet<>(this.providerByIdMap.keySet());
    }

    @Nullable
    public OpeningProvider getProviderById(@NotNull String id) {
        return this.providerByIdMap.get(id.toLowerCase(java.util.Locale.ROOT));
    }

    @NotNull
    public Map<UUID, Opening> getOpeningByPlayerIdMap() {
        return this.openingByPlayerMap;
    }

    @NotNull
    public Set<Opening> getOpenings() {
        return new HashSet<>(this.openingByPlayerMap.values());
    }

    @Nullable
    public Opening getOpening(@NotNull Player player) {
        return this.openingByPlayerMap.get(player.getUniqueId());
    }

    public void tickOpenings() {
        // Kept for addon compatibility; active openings own their entity scheduler.
    }

    public boolean isOpening(@NotNull Player player) {
        return this.getOpening(player) != null;
    }

    public boolean isShuttingDown() {
        return this.shuttingDown;
    }

    public void runOpeningAction(@NotNull Runnable action) {
        this.plugin.reloadGate().run(this.generation, action);
    }

    public void stopOpening(@NotNull Player player) {
        this.runOpeningAction(() -> {
            Opening opening = this.removeOpening(player);
            if (opening != null) opening.stop();
        });
    }

    @Nullable
    public Opening removeOpening(@NotNull Player player) {
        return this.openingByPlayerMap.remove(player.getUniqueId());
    }

    public boolean removeOpening(@NotNull Player player, @NotNull Opening expected) {
        return this.openingByPlayerMap.remove(player.getUniqueId(), expected);
    }

    public boolean tryStartOpening(@NotNull Player player, @NotNull Opening opening, boolean instaRoll) {
        return this.plugin.reloadGate().call(this.generation, () -> this.tryStartOpeningNow(player, opening, instaRoll));
    }

    private boolean tryStartOpeningNow(@NotNull Player player, @NotNull Opening opening, boolean instaRoll) {
        if (!this.plugin.reloadGate().acceptsNewOperations()) return false;
        if (this.shuttingDown) return false;
        UUID playerId = player.getUniqueId();
        if (this.openingByPlayerMap.putIfAbsent(playerId, opening) != null) return false;

        if (this.shuttingDown || this.openingByPlayerMap.get(playerId) != opening) {
            this.retireOpening(playerId, opening, null);
            return false;
        }

        try {
            opening.start();
            if (this.shuttingDown || this.openingByPlayerMap.get(playerId) != opening) {
                this.retireOpening(playerId, opening, null);
                return false;
            }
            if (instaRoll) opening.instaRoll();
        }
        catch (RuntimeException | Error exception) {
            this.openingByPlayerMap.remove(playerId, opening);
            abandonSafely(playerId, opening, this.plugin::error, exception);
            throw exception;
        }

        if (!opening.isRunning()) {
            this.openingByPlayerMap.remove(playerId, opening);
            return opening.isCompletionPaid();
        }

        try {
            var task = player.getScheduler().runAtFixedRate(this.plugin, scheduledTask -> this.plugin.reloadGate().run(this.generation, () -> {
                if (this.openingByPlayerMap.get(playerId) != opening) {
                    scheduledTask.cancel();
                    return;
                }
                if (!tickOpeningSafely(this.openingByPlayerMap, playerId, opening, scheduledTask::cancel, this.plugin::error)) return;
                if (!opening.isRunning()) {
                    this.openingByPlayerMap.remove(playerId, opening);
                    scheduledTask.cancel();
                }
            }), () -> this.retireOpening(playerId, opening, null), 1L, 1L);

            if (task == null || this.shuttingDown || this.openingByPlayerMap.get(playerId) != opening) {
                if (task != null) task.cancel();
                this.retireOpening(playerId, opening, null);
                return false;
            }
        }
        catch (RuntimeException | Error failure) {
            this.openingByPlayerMap.remove(playerId, opening);
            abandonSafely(playerId, opening, this.plugin::error, failure);
            this.plugin.error("Could not schedule opening ticker for player " + playerId + ": " + failure);
            if (failure instanceof Error error) throw error;
            return false;
        }

        return true;
    }

    private void retireOpening(@NotNull UUID playerId, @NotNull Opening opening, @Nullable Throwable failure) {
        this.plugin.reloadGate().run(this.generation, () -> {
            if (!this.openingByPlayerMap.remove(playerId, opening)) return;
            abandonSafely(playerId, opening, this.plugin::error, failure);
        });
    }

    public void abandonOpening(@NotNull Player player) {
        Opening opening = this.getOpening(player);
        if (opening != null) this.retireOpening(player.getUniqueId(), opening, null);
    }

    static void abandonOpenings(@NotNull Map<UUID, Opening> activeOpenings, @NotNull Consumer<String> errorLogger) {
        for (Map.Entry<UUID, Opening> entry : new HashMap<>(activeOpenings).entrySet()) {
            UUID playerId = entry.getKey();
            Opening opening = entry.getValue();
            if (activeOpenings.remove(playerId, opening)) abandonSafely(playerId, opening, errorLogger, null);
        }
    }

    private static void abandonSafely(@NotNull UUID playerId, @NotNull Opening opening,
                                      @NotNull Consumer<String> errorLogger, @Nullable Throwable primaryFailure) {
        try {
            opening.abandon();
        }
        catch (RuntimeException | Error abandonFailure) {
            if (primaryFailure != null) primaryFailure.addSuppressed(abandonFailure);
            errorLogger.accept("Could not abandon opening for player " + playerId + " (" + opening.getClass().getName() + "): " + abandonFailure);
        }
    }

    static boolean tickOpeningSafely(@NotNull Map<UUID, Opening> activeOpenings, @NotNull UUID playerId,
                                     @NotNull Opening opening, @NotNull Runnable cancelTicker,
                                     @NotNull Consumer<String> errorLogger) {
        try {
            opening.tick();
            return true;
        }
        catch (RuntimeException | Error failure) {
            try {
                cancelTicker.run();
            }
            catch (RuntimeException | Error cancelFailure) {
                failure.addSuppressed(cancelFailure);
            }
            activeOpenings.remove(playerId, opening);
            abandonSafely(playerId, opening, errorLogger, failure);
            errorLogger.accept("Opening ticker failed for player " + playerId + " in " + opening.getClass().getName()
                + "; ticker cancelled and opening abandoned. Cause: " + failure);
            if (failure instanceof Error error) throw error;
            return false;
        }
    }



    public boolean isOpeningAvailable(@NotNull Player player) {
        return !this.isOpening(player);
    }

    @NotNull
    public Opening createOpening(@NotNull Player player, @NotNull CrateSource source, @Nullable Cost cost) {
        Crate crate = source.getCrate();
        OpeningProvider provider = crate.isOpeningEnabled() ? this.getProviderById(crate.getOpeningId()) : null;
        if (provider == null) provider = this.dummyProvider;
        return provider.createOpening(player, source, cost);
    }

    public void startOpening(@NotNull Player player, @NotNull Opening opening, boolean instaRoll) {
        this.tryStartOpening(player, opening, instaRoll);
    }

}
