package su.nightexpress.excellentcrates.ui.dialog;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import su.nightexpress.excellentcrates.ui.session.UserSession;
import su.nightexpress.nightcore.bridge.common.NightNbtHolder;
import su.nightexpress.nightcore.bridge.dialog.DialogViewer;
import su.nightexpress.nightcore.bridge.dialog.response.DialogResponseHandler;
import su.nightexpress.nightcore.bridge.dialog.wrap.WrappedDialog;
import su.nightexpress.nightcore.util.bridge.Software;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Plugin-owned native dialog handle. Replaces NightCore's {@code DialogUser}/{@code Dialogs} static map entry
 * and adds the session identity plus an exactly-once callback guard.
 */
public final class ActiveDialog implements DialogViewer {

    private final Player    player;
    private final WrappedDialog dialog;
    private final Runnable  callback;
    private final AtomicBoolean callbackRan;

    private UserSession<ActiveDialog> session;

    ActiveDialog(@NotNull Player player, @NotNull WrappedDialog dialog, @Nullable Runnable callback) {
        this.player = player;
        this.dialog = dialog;
        this.callback = callback;
        this.callbackRan = new AtomicBoolean(false);
    }

    void attach(@NotNull UserSession<ActiveDialog> session) {
        this.session = session;
    }

    @Nullable
    public UserSession<ActiveDialog> session() {
        return this.session;
    }

    public boolean respondsTo(@NotNull NamespacedKey identifier) {
        return this.dialog.responseHandlers().containsKey(identifier.getKey());
    }

    @Nullable
    public DialogResponseHandler handler(@NotNull NamespacedKey identifier) {
        return this.dialog.responseHandlers().get(identifier.getKey());
    }

    /**
     * Dispatches one response. Must be called on the player's entity thread.
     */
    public void dispatch(@NotNull DialogResponseHandler handler, @NotNull NamespacedKey identifier,
                         @NotNull NightNbtHolder nbtHolder) {
        handler.handle(this, identifier, nbtHolder);
    }

    @Override
    public void close() {
        Software.get().closeDialog(this.player);
    }

    @Override
    public void closeFully() {
        this.close();
        this.callback();
    }

    @Override
    public void callback() {
        if (!this.callbackRan.compareAndSet(false, true)) return;
        if (this.callback != null) {
            this.callback.run();
        }
    }

    @Override
    @NotNull
    public Player getPlayer() {
        return this.player;
    }

    @Override
    @NotNull
    public WrappedDialog getDialog() {
        return this.dialog;
    }

    @Override
    @Nullable
    public Runnable getCallback() {
        return this.callback;
    }
}
