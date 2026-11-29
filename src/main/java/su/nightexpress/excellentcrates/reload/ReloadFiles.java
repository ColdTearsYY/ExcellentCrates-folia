package su.nightexpress.excellentcrates.reload;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Strict preflight: unlike loadConfiguration(), malformed YAML is never replaced by defaults. */
public final class ReloadFiles {
    private static final List<String> DIRECTORIES = List.of("lang", "crates", "keys", "openings", "previews", "ui", "menu");
    private ReloadFiles() {}

    public static Map<String, Object> startupSettings(ConfigurationSection engine, ConfigurationSection config) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (String path : engine.getKeys(true)) {
            if ((path.startsWith("Database.") || path.startsWith("UserData.") || path.equals("Plugin.Command_Aliases"))
                && !engine.isConfigurationSection(path)) result.put("engine:" + path, engine.get(path));
        }
        for (String path : config.getKeys(true)) {
            if (path.startsWith("Data.") && !config.isConfigurationSection(path)) result.put("config:" + path, config.get(path));
        }
        return result;
    }

    public static void validate(Path directory, Map<String, Object> startup) throws Exception {
        YamlConfiguration engine = read(directory.resolve("engine.yml"));
        YamlConfiguration config = read(directory.resolve("config.yml"));
        if (!startup.equals(startupSettings(engine, config))) {
            throw new IllegalArgumentException("Database, UserData, Data or command aliases changed; these settings require a server restart.");
        }
        DateTimeFormatter.ofPattern(config.getString("Logs.DateFormat", "dd/MM/yyyy HH:mm:ss"));
        for (String path : List.of("Crate.SaveInterval", "Crate.Holograms.Update_Interval")) {
            if (config.getInt(path, 1) < 1) throw new IllegalArgumentException(path + " must be at least 1.");
        }
        for (String name : DIRECTORIES) {
            Path root = directory.resolve(name);
            if (!Files.isDirectory(root)) continue;
            try (var files = Files.walk(root)) {
                for (Path file : files.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(".yml")).toList()) {
                    read(file);
                    if ((name.equals("crates") || name.equals("keys")) && !file.getFileName().toString().matches("[a-zA-Z0-9_\\-]+\\.yml")) {
                        throw new IllegalArgumentException("Invalid crate/key file name: " + file.getFileName());
                    }
                }
            }
        }
        Path milestones = directory.resolve("milestones.yml");
        if (Files.exists(milestones)) read(milestones);
    }

    private static YamlConfiguration read(Path path) throws Exception {
        if (!Files.isRegularFile(path)) throw new IOException("Missing configuration: " + path);
        YamlConfiguration yaml = new YamlConfiguration();
        try { yaml.load(path.toFile()); }
        catch (Exception failure) { throw new IOException("Invalid YAML in " + path.getFileName() + ": " + failure.getMessage(), failure); }
        return yaml;
    }
}
