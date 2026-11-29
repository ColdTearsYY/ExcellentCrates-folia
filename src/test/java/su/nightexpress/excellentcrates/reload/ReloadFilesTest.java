package su.nightexpress.excellentcrates.reload;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class ReloadFilesTest {
    @TempDir Path root;
    private Map<String, Object> prepare() throws Exception {
        Files.writeString(root.resolve("engine.yml"), "Plugin:\n  Language: en\n  Command_Aliases: crates\nDatabase:\n  Type: SQLITE\n");
        Files.writeString(root.resolve("config.yml"), "Data:\n  SaveInterval: 3\nCrate:\n  SaveInterval: 5\n");
        return ReloadFiles.startupSettings(YamlConfiguration.loadConfiguration(root.resolve("engine.yml").toFile()),
            YamlConfiguration.loadConfiguration(root.resolve("config.yml").toFile()));
    }
    @Test void languageAndContentChangesAreAccepted() throws Exception {
        var startup = prepare();
        Files.writeString(root.resolve("engine.yml"), Files.readString(root.resolve("engine.yml")).replace("Language: en", "Language: cn"));
        Files.createDirectories(root.resolve("crates"));
        Files.writeString(root.resolve("crates/test.yml"), "Name: 中文箱子\n");
        assertDoesNotThrow(() -> ReloadFiles.validate(root, startup));
    }
    @Test void malformedNestedFileIsRejectedWithoutChangingIt() throws Exception {
        var startup = prepare();
        Path file = root.resolve("openings/inventory/broken.yml");
        Files.createDirectories(file.getParent());
        String invalid = "Inventory: [broken\n";
        Files.writeString(file, invalid);
        Exception error = assertThrows(Exception.class, () -> ReloadFiles.validate(root, startup));
        assertTrue(error.getMessage().contains("broken.yml"));
        assertEquals(invalid, Files.readString(file));
    }
    @Test void databaseAndPersistentTaskSettingsRequireRestart() throws Exception {
        var startup = prepare();
        Files.writeString(root.resolve("engine.yml"), Files.readString(root.resolve("engine.yml")).replace("SQLITE", "MYSQL"));
        assertThrows(IllegalArgumentException.class, () -> ReloadFiles.validate(root, startup));
        var original = prepare();
        Files.writeString(root.resolve("config.yml"), "Data:\n  SaveInterval: 30\n");
        assertThrows(IllegalArgumentException.class, () -> ReloadFiles.validate(root, original));
    }
    @Test void missingMainConfigIsRejected() throws Exception {
        var startup = prepare();
        Files.move(root.resolve("config.yml"), root.resolve("config.yml.backup"));
        assertThrows(Exception.class, () -> ReloadFiles.validate(root, startup));
    }
}
