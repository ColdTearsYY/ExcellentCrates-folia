package su.nightexpress.excellentcrates.reload;

import org.bukkit.command.CommandSender;
import su.nightexpress.excellentcrates.CratesPlugin;
import su.nightexpress.nightcore.commands.command.HubCommand;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/** Keeps command registration stable; only the parsed command tree changes during reload. */
public final class ReloadableCommand extends HubCommand {
    private final CratesPlugin crates;
    private volatile HubCommand delegate;

    public ReloadableCommand(CratesPlugin plugin, HubCommand delegate) {
        super(plugin, delegate.getRoot(), delegate.getAliases());
        this.crates = plugin;
        this.delegate = delegate;
    }

    public void refresh(HubCommand delegate) { this.delegate = delegate; }

    @Override
    public boolean execute(CommandSender sender, String label, String[] args) {
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) return this.delegate.execute(sender, label, args);
        java.util.concurrent.atomic.AtomicBoolean result = new java.util.concurrent.atomic.AtomicBoolean(true);
        boolean accepted = this.crates.reloadGate().runNew(this.crates.reloadGate().generation(),
            () -> result.set(this.delegate.execute(sender, label, args)));
        if (!accepted) sender.sendMessage("ExcellentCrates is reloading or paused; please try again shortly.");
        return result.get();
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String label, String[] args) {
        AtomicReference<List<String>> result = new AtomicReference<>(List.of());
        this.crates.reloadGate().run(this.crates.reloadGate().generation(), () -> result.set(this.delegate.tabComplete(sender, label, args)));
        return result.get();
    }
}
