package su.nightexpress.excellentcrates.util;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class LegacyMessageMigrationTest {
    @TempDir Path root;
    @Test void chineseBroadcastPreservesTextAndSound() {
        var result = LegacyMessageMigration.convert(List.of("<noprefix><sound:'block_note_block_bell'>", "恭喜 <green>%player_name%</green> 获奖！"), name -> "minecraft:block.note_block.bell");
        assertEquals(List.of("[prefix=\"false\",sound=\"minecraft:block.note_block.bell;0.8;1.0\"]恭喜 <green>%player_name%</green> 获奖！"), result);
        assertEquals(result, LegacyMessageMigration.convert(result, name -> fail("Repeated migration")));
    }
    @Test void doubleQuotedTitleKeepsTimingAndBody() {
        assertEquals(List.of("[type=\"title\",title_times=\"20:80:20\"]中奖", "钻石"),
            LegacyMessageMigration.convert(List.of("<output:\"titles:20:80:20\">中奖", "钻石"), name -> name));
    }
    @Test void modernOptionsWinWhileResidualTagsAreRemoved() {
        var input = List.of("[prefix=\"false\",sound=\"custom:bell;0.5;2.0\"]<sound:'block_note_block_bell'>", "正文");
        assertEquals(List.of("[prefix=\"false\",sound=\"custom:bell;0.5;2.0\"]正文"), LegacyMessageMigration.convert(input, name -> name));
    }
    @Test void namespacedLegacySoundKeepsVolumeAndPitch() {
        assertEquals(List.of("[sound=\"minecraft:block.note_block.bell;0.8;1.2\"]正文"),
            LegacyMessageMigration.convert(List.of("<sound:'minecraft:block.note_block.bell:0.8:1.2'>正文"), name -> name));
    }
    @Test void unrelatedFormattingAndLiteralBracketsArePreserved() {
        var text = List.of("[奖励] <red>正文</red>", "", "第三行");
        assertSame(text, LegacyMessageMigration.convert(text, name -> name));
        assertEquals(List.of("[placeholders=\"true\"][奖励] <red>正文</red>"),
            LegacyMessageMigration.convert(List.of("[奖励] <papi><red>正文</red>"), name -> name));
    }
    @Test void bothFileNamesAreBackedUpAndRepeatRunDoesNotWrite() throws Exception {
        for (String name : List.of("lang_cn.yml", "messages_cn.yml")) {
            Path file = root.resolve(name);
            String original = "# User translation\nBroadcast:\n- \"<noprefix><sound:'block_note_block_bell'>\"\n- 中文正文\nUnrelated: keep\n";
            Files.writeString(file, original);
            assertTrue(LegacyMessageMigration.migrateFile(file, Set.of("Broadcast"), sound -> "minecraft:block.note_block.bell"));
            assertEquals(original, Files.readString(root.resolve(name + ".legacy-tags.backup")));
            String migrated = Files.readString(file);
            assertTrue(migrated.contains("中文正文"));
            assertTrue(migrated.contains("Unrelated: keep"));
            assertFalse(LegacyMessageMigration.migrateFile(file, Set.of("Broadcast"), sound -> sound));
            assertEquals(migrated, Files.readString(file));
        }
    }
}
