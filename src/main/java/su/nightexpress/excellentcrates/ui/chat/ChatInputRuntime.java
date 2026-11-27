package su.nightexpress.excellentcrates.ui.chat;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import su.nightexpress.excellentcrates.CratesPlugin;
import su.nightexpress.excellentcrates.ui.CratesUi;
import su.nightexpress.excellentcrates.ui.MenuBinding;
import su.nightexpress.excellentcrates.ui.MenuRuntime;
import su.nightexpress.excellentcrates.ui.menu.CratesLinkedMenu;
import su.nightexpress.excellentcrates.ui.menu.CratesMenuBase;
import su.nightexpress.excellentcrates.ui.session.SessionRegistry;
import su.nightexpress.excellentcrates.ui.session.UserSession;
import su.nightexpress.nightcore.ui.dialog.Dialog;
import su.nightexpress.nightcore.ui.dialog.DialogInput;

/** Plugin-owned replacement for NightCore's Folia-unsafe chat dialog manager. */
public final class ChatInputRuntime implements Listener {

    public static final String EXIT = "#exit";
    public static final String VALUES = "#values";

    private final CratesPlugin plugin;
    private final MenuRuntime menus;
    private final SessionRegistry<ChatInput> sessions;
    private volatile boolean shuttingDown;

    public ChatInputRuntime(@NotNull CratesPlugin plugin, @NotNull MenuRuntime menus) {
        this.plugin = plugin;
        this.menus = menus;
        this.sessions = new SessionRegistry<>();
    }

    public void start() {
        if (!this.shuttingDown) this.plugin.getPluginManager().registerEvents(this, this.plugin);
    }

    public void shutdown() {
        this.shuttingDown = true;
        HandlerList.unregisterAll(this);
        this.sessions.clear();
    }

    public void start(@NotNull Dialog.@NotNull Builder builder) {
        if (this.shuttingDown) return;
        Player player = builder.getPlayer();
        this.menus.executeOnOwner(player, () -> this.startNow(player, builder.build()));
    }

    private void startNow(@NotNull Player player, @NotNull Dialog dialog) {
        if (this.shuttingDown || !player.isOnline()) return;

        MenuBinding binding = this.menus.binding(player);
        Object linkedObject = null;
        int page = 1;
        if (binding != null) {
            page = binding.viewer().getPage();
            if (binding.menu() instanceof CratesLinkedMenu<?, ?> linked) {
                linkedObject = linked.getLink(player);
            }
            dialog.setLastMenu(binding.menu());
            dialog.setLastPage(page);
        }

        ChatInput input = new ChatInput(dialog, binding, linkedObject, page);
        UserSession<ChatInput> session = this.sessions.begin(player.getUniqueId(), input);
        input.attach(session);
        player.closeInventory();

        this.displayPrompt(player, dialog);
        this.displaySuggestions(player, dialog, 1);
        su.nightexpress.nightcore.core.CoreLang.DIALOG_INFO_EXIT.getMessage().send(player);

        long timeoutTicks = Math.max(1L, (long) dialog.getLifetime() * 20L);
        this.menus.executeOnOwnerDelayed(player, () -> this.expire(player, session), timeoutTicks);
    }

    private void expire(@NotNull Player player, @NotNull UserSession<ChatInput> session) {
        if (this.shuttingDown || !this.sessions.release(session)) return;
        this.restoreMenu(player, session.owner());
    }

    @Nullable
    public ChatInput current(@NotNull Player player) {
        UserSession<ChatInput> session = this.sessions.current(player.getUniqueId());
        return session == null ? null : session.owner();
    }

    public void handleQuit(@NotNull Player player) {
        this.sessions.invalidate(player.getUniqueId());
    }

    public void clear() {
        this.sessions.clear();
    }

    private int parsePage(@NotNull String raw) {
        try {
            return Math.max(1, Integer.parseInt(raw.trim()));
        }
        catch (NumberFormatException ignored) {
            return 1;
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(@NotNull AsyncPlayerChatEvent event) {
        if (this.shuttingDown) return;
        Player player = event.getPlayer();
        UserSession<ChatInput> session = this.sessions.current(player.getUniqueId());
        if (session == null) return;

        event.setCancelled(true);
        event.getRecipients().clear();

        String message = event.getMessage();
        boolean accepted = this.menus.executeOnOwner(player, () -> this.handleInput(player, session, message),
            () -> this.sessions.release(session));
        if (!accepted) this.sessions.release(session);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCommand(@NotNull PlayerCommandPreprocessEvent event) {
        if (this.shuttingDown) return;
        Player player = event.getPlayer();
        UserSession<ChatInput> session = this.sessions.current(player.getUniqueId());
        if (session == null) return;

        event.setCancelled(true);
        String raw = event.getMessage();
        String message = raw.startsWith("/") ? raw.substring(1) : raw;

        if (message.startsWith(VALUES)) {
            if (!this.sessions.isCurrent(session)) return;
            String[] split = message.split(" ");
            int page = split.length >= 2 ? this.parsePage(split[1]) : 1;
            this.displaySuggestions(player, session.owner().dialog(), page);
            return;
        }

        this.menus.executeOnOwner(player, () -> this.handleInput(player, session, message),
            () -> this.sessions.release(session));
    }

    private void handleInput(@NotNull Player player, @NotNull UserSession<ChatInput> session, @NotNull String message) {
        if (this.shuttingDown || !this.sessions.isCurrent(session)) return;

        Dialog dialog = session.owner().dialog();
        boolean finished = message.equalsIgnoreCase(EXIT);
        if (!finished) finished = dialog.getHandler().handle(new DialogInput(message));
        if (!finished) return;

        if (!this.sessions.release(session)) return;
        this.restoreMenu(player, session.owner());
    }

    private void restoreMenu(@NotNull Player player, @NotNull ChatInput input) {
        MenuBinding original = input.originalBinding();
        if (original == null || this.shuttingDown || !player.isOnline()) return;
        if (!shouldRestore(this.menus.binding(player) != null, CratesUi.dialogs().isInDialog(player))) return;

        if (original.menu() instanceof CratesLinkedMenu<?, ?> linked) {
            if (input.linkedObject() != null) linked.restore(player, input.linkedObject(), input.page());
            return;
        }
        if (original.menu() instanceof CratesMenuBase<?> menu) {
            menu.restore(player, input.page());
        }
    }

    static boolean shouldRestore(boolean replacementMenu, boolean activeDialog) {
        return !replacementMenu && !activeDialog;
    }

    private void displayPrompt(@NotNull Player player, @NotNull Dialog dialog) {
        player.sendActionBar(dialog.getPrompt());
    }

    private void displaySuggestions(@NotNull Player player, @NotNull Dialog dialog, int page) {
        su.nightexpress.nightcore.ui.dialog.DialogManager.displaySuggestions(dialog, page);
    }
}
