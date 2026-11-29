package su.nightexpress.excellentcrates.ui;

import org.jetbrains.annotations.NotNull;
import org.bukkit.entity.Player;
import su.nightexpress.excellentcrates.CratesPlugin;
import su.nightexpress.excellentcrates.ui.chat.ChatInputRuntime;
import su.nightexpress.excellentcrates.ui.dialog.DialogRuntime;

import java.util.Objects;

/** Owns the Folia-safe menu, native-dialog and chat-input runtimes for one plugin lifecycle. */
public final class CratesUi {

    private static volatile MenuRuntime menus;
    private static volatile DialogRuntime dialogs;
    private static volatile ChatInputRuntime chatInput;

    private CratesUi() {
    }

    public static synchronized void start(@NotNull CratesPlugin plugin) {
        shutdown();

        MenuRuntime menuRuntime = new MenuRuntime(plugin);
        DialogRuntime dialogRuntime = new DialogRuntime(plugin, menuRuntime);
        ChatInputRuntime chatInputRuntime = new ChatInputRuntime(plugin, menuRuntime);

        menus = menuRuntime;
        dialogs = dialogRuntime;
        chatInput = chatInputRuntime;
        try {
            menuRuntime.start();
            dialogRuntime.start();
            chatInputRuntime.start();
        }
        catch (RuntimeException | Error failure) {
            shutdown();
            throw failure;
        }
    }

    public static synchronized void shutdown() {
        ChatInputRuntime chat = chatInput;
        DialogRuntime dialog = dialogs;
        MenuRuntime menu = menus;
        // Managers still clear their menus after this call. Keep the stopped, empty runtimes
        // accessible until the plugin classloader is released (or start() replaces them).
        if (chat != null) chat.shutdown();
        if (dialog != null) dialog.shutdown();
        if (menu != null) menu.shutdown();
    }

    public static java.util.concurrent.CompletableFuture<Void> closeForReload(CratesPlugin plugin) {
        MenuRuntime menu = menus;
        DialogRuntime dialog = dialogs;
        ChatInputRuntime chat = chatInput;
        java.util.List<java.util.concurrent.CompletableFuture<Void>> pending = new java.util.ArrayList<>();
        for (Player player : org.bukkit.Bukkit.getOnlinePlayers()) {
            var done = new java.util.concurrent.CompletableFuture<Void>();
            pending.add(done);
            try {
                boolean accepted = player.getScheduler().execute(plugin, () -> {
                    try {
                        chat.handleQuit(player);
                        dialog.closeForReload(player);
                        menu.closeForReload(player);
                        done.complete(null);
                    }
                    catch (Exception error) { done.completeExceptionally(error); }
                }, () -> done.complete(null), 1L);
                if (!accepted) done.complete(null);
            }
            catch (Exception error) { done.completeExceptionally(error); }
        }
        return java.util.concurrent.CompletableFuture.allOf(pending.toArray(java.util.concurrent.CompletableFuture[]::new));
    }

    public static void handleQuit(@NotNull Player player) {
        ChatInputRuntime chat = chatInput;
        DialogRuntime dialog = dialogs;
        if (chat != null) chat.handleQuit(player);
        if (dialog != null) dialog.handleQuit(player);
    }

    public static void cancelChatInput(@NotNull Player player) {
        ChatInputRuntime chat = chatInput;
        if (chat != null) chat.handleQuit(player);
    }

    @NotNull
    public static MenuRuntime menus() {
        return Objects.requireNonNull(menus, "ExcellentCrates UI runtime is not started");
    }

    @NotNull
    public static DialogRuntime dialogs() {
        return Objects.requireNonNull(dialogs, "ExcellentCrates UI runtime is not started");
    }

    @NotNull
    public static ChatInputRuntime chatInput() {
        return Objects.requireNonNull(chatInput, "ExcellentCrates UI runtime is not started");
    }
}
