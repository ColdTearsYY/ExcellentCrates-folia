package su.nightexpress.excellentcrates;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.command.CommandSender;
import su.nightexpress.excellentcrates.reload.ReloadGate;
import su.nightexpress.excellentcrates.reload.ReloadFiles;
import su.nightexpress.excellentcrates.reload.ReloadableCommand;
import su.nightexpress.excellentcrates.ui.CratesUi;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.jetbrains.annotations.NotNull;
import su.nightexpress.excellentcrates.api.addon.CratesAddon;
import su.nightexpress.excellentcrates.command.BaseCommands;
import su.nightexpress.excellentcrates.config.Config;
import su.nightexpress.excellentcrates.config.Keys;
import su.nightexpress.excellentcrates.config.Lang;
import su.nightexpress.excellentcrates.config.Perms;
import su.nightexpress.excellentcrates.crate.CrateManager;
import su.nightexpress.excellentcrates.crate.cost.type.impl.EcoCostType;
import su.nightexpress.excellentcrates.data.DataHandler;
import su.nightexpress.excellentcrates.data.DataManager;
import su.nightexpress.excellentcrates.dialog.DialogRegistry;
import su.nightexpress.excellentcrates.editor.EditorManager;
import su.nightexpress.excellentcrates.hologram.HologramManager;
import su.nightexpress.excellentcrates.hooks.impl.PlaceholderHook;
import su.nightexpress.excellentcrates.key.KeyManager;
import su.nightexpress.excellentcrates.opening.OpeningManager;
import su.nightexpress.excellentcrates.opening.ProviderRegistry;
import su.nightexpress.excellentcrates.registry.CratesRegistries;
import su.nightexpress.excellentcrates.user.UserManager;
import su.nightexpress.excellentcrates.util.CratesItemBridge;
import su.nightexpress.nightcore.NightPlugin;
import su.nightexpress.nightcore.commands.command.NightCommand;
import su.nightexpress.nightcore.config.PluginDetails;
import su.nightexpress.nightcore.util.Plugins;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

public class CratesPlugin extends NightPlugin {

    private final List<CratesAddon> addons = new ArrayList<>();
    private volatile boolean stopping;
    private final ReloadGate reloadGate = new ReloadGate();
    private Map<String, Object> startupSettings;
    private ReloadableCommand reloadableCommand;

    private DialogRegistry dialogRegistry;
    private CratesItemBridge itemBridge;

    private DataHandler dataHandler;
    private DataManager dataManager;
    private UserManager userManager;

    private HologramManager hologramManager;
    private OpeningManager  openingManager;
    private KeyManager      keyManager;
    private CrateManager    crateManager;
    private EditorManager   editorManager;

    private CrateLogger crateLogger;

    @Override
    @NotNull
    protected PluginDetails getDefaultDetails() {
        return PluginDetails.create("Crates", new String[]{"crates", "ecrates", "excellentcrates", "crate", "case", "cases"})
            .setConfigClass(Config.class)
            .setPermissionsClass(Perms.class);
    }

    @Override
    protected boolean disableCommandManager() {
        return true;
    }

    @Override
    protected void onStartup() {
        CratesAPI.load(this);
        Keys.load(this);
    }

    @Override
    protected void setupRegistries() {
        su.nightexpress.excellentcrates.util.LegacyMessageMigration.migrate(this);
        super.setupRegistries();
    }

    @Override
    protected void addRegistries() {
        this.registerLang(Lang.class);
    }

    @Override
    public void enable() {
        this.itemBridge = CratesItemBridge.install(this);
        this.crateLogger = new CrateLogger(this);
        this.dialogRegistry = new DialogRegistry(this);

        su.nightexpress.excellentcrates.ui.CratesUi.start(this);

        ProviderRegistry.load();
        CratesRegistries.load(this);
        CratesRegistries.registerCostType(new EcoCostType(this, this.dialogRegistry));
        this.proceedAddons(CratesAddon::onInit);

        this.dataHandler = new DataHandler(this);
        this.dataHandler.setup();

        this.dataManager = new DataManager(this);
        this.dataManager.setup();

        this.userManager = new UserManager(this, this.dataHandler);
        this.userManager.setup();

        if (Config.HOLOGRAMS_ENABLED.get()) {
            this.hologramManager = new HologramManager(this);
            this.hologramManager.setup();
        }

        this.openingManager = new OpeningManager(this);
        this.openingManager.setup();

        this.keyManager = new KeyManager(this, this.dialogRegistry);
        this.keyManager.setup();

        this.crateManager = new CrateManager(this, this.dialogRegistry);
        this.crateManager.setup();

        this.editorManager = new EditorManager(this, this.dialogRegistry);
        this.editorManager.setup();

        this.dataHandler.updateRewardLimits();

        if (Plugins.hasPlaceholderAPI()) {
            PlaceholderHook.setup(this);
        }



        this.loadCommands();
        this.proceedAddons(CratesAddon::onLoad);
        this.startupSettings = ReloadFiles.startupSettings(this.engineConf, this.config);
    }

    @Override
    public void reload() {
        this.doReload(Bukkit.getConsoleSender());
    }

    @Override
    public void doReload(@NotNull CommandSender sender) {
        if (this.stopping || !this.reloadGate.request()) {
            this.reloadFeedback(sender, this.reloadGate.state() == ReloadGate.State.FAILED
                ? "Reload failed previously; fix the configuration and restart the server."
                : "Reload already in progress or server stopping: " + this.reloadGate.state() + ".");
            return;
        }
        this.reloadFeedback(sender, "Reload requested. Waiting up to 30 seconds for active openings to finish...");
        Bukkit.getGlobalRegionScheduler().run(this, task -> this.awaitReload(sender, System.nanoTime() + TimeUnit.SECONDS.toNanos(30)));
    }

    private void awaitReload(CommandSender sender, long deadline) {
        if (this.stopping || this.reloadGate.state() != ReloadGate.State.DRAINING) return;
        if (System.nanoTime() >= deadline) {
            this.reloadGate.resume();
            this.reloadFeedback(sender, "Reload cancelled: active openings or callbacks are still running. Finish them and retry; existing configuration remains active.");
            return;
        }
        if (!this.openingManager.getOpenings().isEmpty() || !this.reloadGate.freeze()) {
            Bukkit.getGlobalRegionScheduler().runDelayed(this, task -> this.awaitReload(sender, deadline), 2L);
            return;
        }
        if (!this.openingManager.getOpenings().isEmpty()) {
            this.reloadGate.resume();
            this.reloadFeedback(sender, "Reload cancelled: an opening started at the same time. Please retry after it finishes.");
            return;
        }
        try {
            if (!this.addons.isEmpty()) throw new IllegalStateException("Installed ExcellentCrates addons require a full restart.");
            if (this.crateManager.getCrates().stream().anyMatch(su.nightexpress.excellentcrates.crate.impl.Crate::isDirty)
                || this.keyManager.getKeys().stream().anyMatch(su.nightexpress.excellentcrates.key.CrateKey::isDirty)) {
                throw new IllegalStateException("Unsaved editor changes exist. Close editors and wait for Crate.SaveInterval before editing YAML/retrying.");
            }
            ReloadFiles.validate(this.dataPath(), this.startupSettings);
            su.nightexpress.excellentcrates.util.LegacyMessageMigration.migrate(this);
        }
        catch (Exception failure) {
            this.reloadGate.resume();
            this.reloadFeedback(sender, "Reload cancelled; existing configuration remains active. " + failure.getMessage());
            return;
        }
        // These futures never block a Folia tick thread; every close/destroy runs on its owner.
        CompletableFuture<Void> cleanup;
        try {
            cleanup = CratesUi.closeForReload(this);
        }
        catch (Exception failure) {
            this.reloadFailed(sender, failure);
            return;
        }
        cleanup.orTimeout(15, TimeUnit.SECONDS).whenComplete((ignored, failure) -> {
            if (this.stopping) return;
            Bukkit.getGlobalRegionScheduler().run(this, task -> {
                if (this.stopping) return;
                if (failure != null) { this.reloadFailed(sender, failure); return; }
                try {
                    if (this.crateManager.getCrates().stream().anyMatch(su.nightexpress.excellentcrates.crate.impl.Crate::isDirty)
                        || this.keyManager.getKeys().stream().anyMatch(su.nightexpress.excellentcrates.key.CrateKey::isDirty)) {
                        this.reloadGate.resume();
                        this.reloadFeedback(sender, "Reload cancelled: closing an editor produced pending changes. Wait for Crate.SaveInterval, then retry.");
                        return;
                    }
                    ReloadFiles.validate(this.dataPath(), this.startupSettings);
                    CompletableFuture<Void> holograms = this.hologramManager == null ? CompletableFuture.completedFuture(null) : this.hologramManager.closeForReload();
                    holograms.orTimeout(15, TimeUnit.SECONDS).whenComplete((unused, problem) -> {
                        if (this.stopping) return;
                        Bukkit.getGlobalRegionScheduler().run(this, next -> {
                            if (this.stopping) return;
                            if (problem != null) { this.reloadFailed(sender, problem); return; }
                            try {
                                this.reloadContent();
                                this.reloadGate.resume();
                                for (Player player : Bukkit.getOnlinePlayers()) this.runTask(player, () -> this.keyManager.giveKeysOnHold(player));
                                this.reloadFeedback(sender, "ExcellentCrates reloaded successfully: config, language, crates, keys, rewards, menus, animations and holograms. Player data and database connections retained.");
                            }
                            catch (Exception error) { this.reloadFailed(sender, error); }
                        });
                    });
                }
                catch (Exception error) { this.reloadFailed(sender, error); }
            });
        });
    }

    private void reloadContent() throws Exception {
        // Revalidate after asynchronous owner cleanup, before replacing any content module.
        ReloadFiles.validate(this.dataPath(), this.startupSettings);
        this.reloadGate.advance();
        CratesUi.shutdown();
        this.editorManager.shutdown();
        this.openingManager.shutdown();
        this.keyManager.shutdown();
        this.crateManager.shutdown();
        if (this.hologramManager != null) this.hologramManager.shutdown();
        this.hologramManager = null;
        this.dialogRegistry.clear();
        this.langRegistry.shutdown();
        CratesRegistries.clear();
        this.postLoaders = new ArrayList<>();
        this.setupConfig();
        this.setupRegistries();
        this.crateLogger = new CrateLogger(this);
        this.dialogRegistry = new DialogRegistry(this);
        CratesUi.start(this);
        CratesRegistries.load(this);
        CratesRegistries.registerCostType(new EcoCostType(this, this.dialogRegistry));
        if (Config.HOLOGRAMS_ENABLED.get()) {
            this.hologramManager = new HologramManager(this);
            this.hologramManager.setup();
        }
        this.openingManager = new OpeningManager(this);
        this.openingManager.setup();
        this.keyManager = new KeyManager(this, this.dialogRegistry);
        this.keyManager.setup();
        this.crateManager = new CrateManager(this, this.dialogRegistry);
        this.crateManager.setup();
        this.editorManager = new EditorManager(this, this.dialogRegistry);
        this.editorManager.setup();
        this.postLoad();
        this.langRegistry.complete();
        this.config.saveChanges();
        this.engineConf.saveChanges();
        this.reloadableCommand.refresh(NightCommand.forPlugin(this, builder -> new BaseCommands(this).load(builder)));
        this.dataManager.saveData();
    }

    private void reloadFailed(CommandSender sender, Throwable failure) {
        this.reloadGate.fail();
        this.error("Content reload failed. Crate operations remain paused; fix the configuration and restart the server.", failure);
        this.reloadFeedback(sender, "Reload failed. Crate operations are paused to protect player data; see console and restart after fixing the problem.");
    }

    private void reloadFeedback(CommandSender sender, String text) {
        this.info(text);
        if (sender instanceof Player player) player.getScheduler().execute(this, () -> player.sendMessage(text), null, 1L);
        else if (sender != Bukkit.getConsoleSender()) sender.sendMessage(text);
    }

    public ReloadGate reloadGate() { return this.reloadGate; }
    public Runnable guardContent(Runnable action) { return this.reloadGate.guard(action); }
    public boolean isReloading() { return this.reloadGate.state() == ReloadGate.State.FROZEN; }

    @Override public void runTask(@NotNull Runnable action) {
        long expected = this.reloadGate.generation();
        ReloadGate.Pending pending = this.reloadGate.pending(expected, action);
        if (pending == null) { this.deferContent(expected, () -> this.runTask(action)); return; }
        try { Bukkit.getGlobalRegionScheduler().run(this, task -> pending.run()); }
        catch (RuntimeException error) { pending.retire(); throw error; }
    }
    @Override public void runTask(@NotNull Entity entity, @NotNull Runnable action) {
        long expected = this.reloadGate.generation();
        ReloadGate.Pending pending = this.reloadGate.pending(expected, action);
        if (pending == null) { this.deferContent(expected, () -> this.runTask(entity, action)); return; }
        try {
            if (!entity.getScheduler().execute(this, pending, pending::retire, 1L)) pending.retire();
        }
        catch (RuntimeException error) { pending.retire(); throw error; }
    }
    @Override public void runTask(@NotNull Location location, @NotNull Runnable action) {
        long expected = this.reloadGate.generation();
        ReloadGate.Pending pending = this.reloadGate.pending(expected, action);
        if (pending == null) { this.deferContent(expected, () -> this.runTask(location, action)); return; }
        try { Bukkit.getRegionScheduler().run(this, location, task -> pending.run()); }
        catch (RuntimeException error) { pending.retire(); throw error; }
    }
    @Override public void runTaskLater(@NotNull Runnable action, long delay) { super.runTaskLater(this.guardContent(action), delay); }

    private void deferContent(long expected, Runnable schedule) {
        if (this.reloadGate.state() != ReloadGate.State.FROZEN || this.stopping) return;
        Bukkit.getGlobalRegionScheduler().runDelayed(this, task -> {
            if (this.stopping || expected != this.reloadGate.generation()) return;
            if (this.reloadGate.state() == ReloadGate.State.FROZEN) this.deferContent(expected, schedule);
            else if (this.reloadGate.state() == ReloadGate.State.RUNNING || this.reloadGate.state() == ReloadGate.State.DRAINING) schedule.run();
        }, 1L);
    }

    @Override
    public void disable() {
        this.stopping = true;
        this.reloadGate.stop();
        su.nightexpress.excellentcrates.ui.CratesUi.shutdown();
        if (this.editorManager != null) this.editorManager.shutdown();
        if (this.openingManager != null) this.openingManager.shutdown();
        if (this.keyManager != null) this.keyManager.shutdown();
        if (this.crateManager != null) this.crateManager.shutdown();
        //if (this.menuManager != null) this.menuManager.shutdown();
        if (this.hologramManager != null) this.hologramManager.shutdown();
        if (this.userManager != null) this.userManager.shutdown();
        if (this.dataManager != null) this.dataManager.shutdown();
        if (this.dataHandler != null) this.dataHandler.shutdown();
        if (this.dialogRegistry != null) this.dialogRegistry.clear();
        if (this.itemBridge != null) this.itemBridge.close();

        if (Plugins.hasPlaceholderAPI()) {
            PlaceholderHook.shutdown();
        }

        CratesRegistries.clear();
        ProviderRegistry.clear();
    }

    @Override
    protected void onShutdown() {
        super.onShutdown();
        Keys.clear();
        CratesAPI.clear();
    }

    private void loadCommands() {
        this.reloadableCommand = new ReloadableCommand(this, NightCommand.forPlugin(this, builder -> new BaseCommands(this).load(builder)));
        this.rootCommand = this.reloadableCommand;
    }

    public void registerAddon(@NotNull CratesAddon addon) {
        this.addons.add(addon);
    }

    private void proceedAddons(@NotNull Consumer<CratesAddon> consumer) {
        this.addons.forEach(consumer);
    }

    @NotNull
    public List<CratesAddon> getAddons() {
        return this.addons;
    }

    public boolean hasHolograms() {
        return this.hologramManager != null && this.hologramManager.hasHandler();
    }

    @NotNull
    public Optional<HologramManager> getHologramManager() {
        return Optional.ofNullable(this.hologramManager);
    }

    @NotNull
    public CrateLogger getCrateLogger() {
        return this.crateLogger;
    }

    public boolean isStopping() {
        return this.stopping;
    }

    @NotNull
    public DataHandler getDataHandler() {
        return this.dataHandler;
    }

    @NotNull
    public DataManager getDataManager() {
        return this.dataManager;
    }

    @NotNull
    public UserManager getUserManager() {
        return this.userManager;
    }

    @NotNull
    public OpeningManager getOpeningManager() {
        return this.openingManager;
    }

    @NotNull
    public EditorManager getEditorManager() {
        return this.editorManager;
    }

    @NotNull
    public KeyManager getKeyManager() {
        return this.keyManager;
    }

    @NotNull
    public CrateManager getCrateManager() {
        return this.crateManager;
    }
}
