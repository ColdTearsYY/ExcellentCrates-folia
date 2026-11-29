package su.nightexpress.excellentcrates.ui.dialog;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import su.nightexpress.excellentcrates.CratesPlugin;
import su.nightexpress.excellentcrates.ui.MenuRuntime;
import su.nightexpress.excellentcrates.ui.session.SessionRegistry;
import su.nightexpress.excellentcrates.ui.session.UserSession;
import su.nightexpress.nightcore.bridge.common.NightNbtHolder;
import su.nightexpress.nightcore.bridge.dialog.response.DialogClickHandler;
import su.nightexpress.nightcore.bridge.dialog.response.DialogClickResult;
import su.nightexpress.nightcore.bridge.dialog.response.DialogResponseHandler;
import su.nightexpress.nightcore.bridge.dialog.wrap.WrappedDialog;
import su.nightexpress.nightcore.util.bridge.Software;

import java.util.List;
import java.util.function.Supplier;

/**
 * Plugin-owned native dialog runtime (ExcellentCrates dialog sessions).
 * <p>
 * Replaces NightCore's {@code Dialogs} static {@code HashMap} adapter:
 * <ul>
 *     <li>sessions are stored in a concurrent, per-player registry with a sequence number;</li>
 *     <li>the click listener is registered by ExcellentCrates itself, so no EC dialog is ever put into
 *     NightCore's static map (and NightCore's namespace filter is not needed);</li>
 *     <li>dialog construction, packet send, click dispatch and callbacks all run on the player's entity
 *     scheduler;</li>
 *     <li>closing/replacing a dialog invalidates the previous session, so late clicks/callbacks of the old
 *     dialog cannot fire the new dialog's callback.</li>
 * </ul>
 */
public final class DialogRuntime implements DialogClickHandler {

    private final CratesPlugin                  plugin;
    private final MenuRuntime                   menus;
    private final SessionRegistry<ActiveDialog> sessions;

    private Listener listener;
    private volatile boolean shuttingDown;

    public DialogRuntime(@NotNull CratesPlugin plugin, @NotNull MenuRuntime menus) {
        this.plugin = plugin;
        this.menus = menus;
        this.sessions = new SessionRegistry<>();
    }

    public void start() {
        this.listener = Software.get().createDialogListener(this);
        this.plugin.getPluginManager().registerEvents(this.listener, this.plugin);
    }

    public void shutdown() {
        this.shuttingDown = true;
        if (this.listener != null) {
            HandlerList.unregisterAll(this.listener);
            this.listener = null;
        }
        this.sessions.clear();
    }

    /**
     * Builds and shows a dialog on the player's own thread. The supplier is invoked on that thread as well,
     * because dialog creation reads live player state (locale, permissions, inventory contents).
     */
    public void show(@NotNull Player player, @NotNull Supplier<WrappedDialog> supplier, @Nullable Runnable callback) {
        if (this.shuttingDown) return;
        this.menus.executeOnOwner(player, () -> this.showNow(player, supplier, callback));
    }

    public void createAndShow(@NotNull Player player,
                              @NotNull java.util.function.Consumer<WrappedDialog.Builder> builder,
                              @Nullable Runnable callback) {
        this.show(player, () -> su.nightexpress.nightcore.ui.dialog.Dialogs.create(builder), callback);
    }

    private void showNow(@NotNull Player player, @NotNull Supplier<WrappedDialog> supplier, @Nullable Runnable callback) {
        if (this.shuttingDown || !player.isOnline()) return;

        WrappedDialog dialog;
        try {
            dialog = DialogTokenRewriter.rewrite(supplier.get(), java.util.UUID.randomUUID().toString());
        }
        catch (RuntimeException exception) {
            this.plugin.error("Failed to build dialog for " + player.getName() + ": " + exception.getMessage());
            exception.printStackTrace();
            return;
        }

        su.nightexpress.excellentcrates.ui.CratesUi.cancelChatInput(player);
        ActiveDialog active = this.bind(player, dialog, callback);
        Software.get().showDialog(player, dialog);
    }

    @NotNull
    private ActiveDialog bind(@NotNull Player player, @NotNull WrappedDialog dialog, @Nullable Runnable callback) {
        ActiveDialog handle = new ActiveDialog(player, dialog, callback);
        UserSession<ActiveDialog> session = this.sessions.begin(player.getUniqueId(), handle);
        handle.attach(session);

        return handle;
    }

    @Nullable
    public ActiveDialog current(@NotNull Player player) {
        UserSession<ActiveDialog> session = this.sessions.current(player.getUniqueId());
        return session == null ? null : session.owner();
    }

    public boolean isInDialog(@NotNull Player player) {
        return this.sessions.current(player.getUniqueId()) != null;
    }

    /**
     * Closes the player's dialog: invalidates the session first, then closes the client view and fires the
     * callback exactly once.
     */
    public void close(@NotNull Player player) {
        this.close(player, true);
    }

    public void close(@NotNull Player player, boolean runCallback) {
        if (this.shuttingDown) return;
        UserSession<ActiveDialog> expected = this.sessions.current(player.getUniqueId());
        if (expected == null) return;
        this.menus.executeOnOwner(player, () -> this.closeNow(player, expected, runCallback));
    }

    private void closeNow(@NotNull Player player, @NotNull UserSession<ActiveDialog> expected, boolean runCallback) {
        if (this.shuttingDown || !this.sessions.release(expected)) return;

        ActiveDialog active = expected.owner();
        active.close();
        if (runCallback) active.callback();
    }

    /** Owner-thread cleanup while the shared reload barrier is frozen; never restores an old menu. */
    public void closeForReload(@NotNull Player player) {
        UserSession<ActiveDialog> session = this.sessions.invalidate(player.getUniqueId());
        if (session != null) session.owner().close();
    }

    public void handleQuit(@NotNull Player player) {
        UserSession<ActiveDialog> session = this.sessions.invalidate(player.getUniqueId());
        if (session == null) return;
    }

    public void clear() {
        this.sessions.clear();
    }

    public int size() {
        return this.sessions.size();
    }

    @Override
    public void handleClick(@NotNull DialogClickResult result) {
        if (this.shuttingDown) return;

        Player player = result.getPlayer();
        UserSession<ActiveDialog> session = this.sessions.current(player.getUniqueId());
        if (session == null) return;

        ActiveDialog active = session.owner();
        NamespacedKey identifier = result.getIdentifier();
        if (!su.nightexpress.nightcore.bridge.dialog.DialogKeys.isRightNamespace(identifier)) return;
        if (!active.respondsTo(identifier)) return;

        DialogResponseHandler handler = active.handler(identifier);
        if (handler == null) return;

        NightNbtHolder nbtHolder = result.getNbtHolder();
        boolean accepted = this.menus.executeOnOwner(player, () -> {
            if (this.shuttingDown || !this.sessions.isCurrent(session)) return;
            if (!this.sessions.release(session)) return;
            active.dispatch(handler, identifier, nbtHolder);
        }, () -> this.sessions.release(session));
        if (!accepted) this.sessions.release(session);
    }
    @NotNull
    public List<ActiveDialog> dialogs() {
        return this.sessions.owners();
    }

}
