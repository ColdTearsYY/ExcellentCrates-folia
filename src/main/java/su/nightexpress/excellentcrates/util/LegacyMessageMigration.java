package su.nightexpress.excellentcrates.util;

import org.bukkit.Sound;
import org.bukkit.configuration.file.YamlConfiguration;
import su.nightexpress.excellentcrates.CratesPlugin;
import su.nightexpress.excellentcrates.config.Lang;
import su.nightexpress.nightcore.locale.LangRegistry;
import su.nightexpress.nightcore.locale.entry.MessageLocale;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Repairs both pre-migration messages_ files and already migrated lang_ files. */
public final class LegacyMessageMigration {
    private static final Pattern TAG = Pattern.compile("<(noprefix|papi)>|<(sound|output):\\s*(['\"])(.*?)\\3>", Pattern.CASE_INSENSITIVE);
    private static final Pattern OPTION = Pattern.compile("(\\w+)=\"([^\"]*)\"");
    private LegacyMessageMigration() {}

    public static void migrate(CratesPlugin plugin) {
        plugin.extractResources(LangRegistry.DIRECTORY);
        Set<String> paths = new HashSet<>();
        LangRegistry.getElements(Lang.class).forEach(element -> {
            if (element instanceof MessageLocale message) paths.add(message.getPath());
        });
        Path directory = plugin.dataPath().resolve("lang");
        try (var files = Files.list(directory)) {
            for (Path file : files.filter(Files::isRegularFile).filter(path -> path.getFileName().toString().matches("(?:messages|lang)_.+\\.yml")).toList()) {
                if (migrateFile(file, paths, LegacyMessageMigration::soundKey)) plugin.info("Updated legacy message parameters in " + file.getFileName());
            }
        }
        catch (Exception error) { throw new IllegalStateException("Could not migrate language messages safely", error); }
    }

    public static boolean migrateFile(Path file, Set<String> paths, UnaryOperator<String> soundNames) throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().parseComments(true);
        yaml.load(file.toFile());
        boolean changed = false;
        for (String path : paths) {
            Object value = yaml.get(path);
            boolean list = value instanceof List<?>;
            if (!(value instanceof String) && !list) continue;
            List<String> before = list ? yaml.getStringList(path) : List.of((String) value);
            List<String> after = convert(before, soundNames);
            if (before.equals(after)) continue;
            yaml.set(path, list ? after : String.join("\n", after));
            changed = true;
        }
        if (!changed) return false;
        Path backup = file.resolveSibling(file.getFileName() + ".legacy-tags.backup");
        if (!Files.exists(backup)) Files.copy(file, backup);
        Path temporary = file.resolveSibling(file.getFileName() + ".migration.tmp");
        Files.writeString(temporary, yaml.saveToString(), StandardCharsets.UTF_8);
        try { Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
        catch (AtomicMoveNotSupportedException ignored) { Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING); }
        return true;
    }

    static List<String> convert(List<String> lines, UnaryOperator<String> soundNames) {
        if (lines.isEmpty() || lines.stream().noneMatch(line -> TAG.matcher(line).find())) return lines;
        Map<String, String> parameters = new LinkedHashMap<>();
        List<String> content = new ArrayList<>(lines);
        String first = content.getFirst();
        if (first.startsWith("[") && first.contains("]")) {
            int end = first.indexOf(']');
            Matcher options = OPTION.matcher(first.substring(1, end));
            while (options.find()) parameters.put(options.group(1).toLowerCase(Locale.ROOT), options.group(2));
            if (!parameters.isEmpty()) content.set(0, first.substring(end + 1));
        }
        List<String> output = new ArrayList<>();
        for (String line : content) {
            Matcher tags = TAG.matcher(line);
            StringBuilder text = new StringBuilder();
            boolean removed = false;
            while (tags.find()) {
                String simple = tags.group(1);
                if (simple != null) parameters.putIfAbsent(simple.equalsIgnoreCase("noprefix") ? "prefix" : "placeholders", simple.equalsIgnoreCase("noprefix") ? "false" : "true");
                else if (tags.group(2).equalsIgnoreCase("sound")) {
                    String value = tags.group(4);
                    Matcher numbers = Pattern.compile("^(.*?)(?::([+-]?[0-9]+(?:\\.[0-9]+)?))(?::([+-]?[0-9]+(?:\\.[0-9]+)?))?$").matcher(value);
                    String name = value;
                    String volume = "0.8", pitch = "1.0";
                    if (numbers.matches()) {
                        name = numbers.group(1);
                        volume = numbers.group(2);
                        if (numbers.group(3) != null) pitch = numbers.group(3);
                    }
                    parameters.putIfAbsent("sound", soundNames.apply(name) + ";" + volume + ";" + pitch);
                }
                else {
                    String value = tags.group(4).toLowerCase(Locale.ROOT);
                    if (value.startsWith("titles:")) {
                        parameters.putIfAbsent("type", "title");
                        parameters.putIfAbsent("title_times", value.substring(7));
                    }
                    else parameters.putIfAbsent("type", switch (value) { case "none" -> "silent"; case "titles" -> "title"; case "actionbar" -> "action_bar"; default -> value; });
                }
                removed = true;
                tags.appendReplacement(text, "");
            }
            tags.appendTail(text);
            if (removed && text.toString().isBlank()) continue;
            output.add(text.toString());
        }
        // A former metadata-only first line is consumed, not rendered as a blank message line.
        if (!output.isEmpty() && output.getFirst().isEmpty() && first.startsWith("[")) output.removeFirst();
        String metadata = "[" + String.join(",", parameters.entrySet().stream().map(e -> e.getKey() + "=\"" + e.getValue() + "\"").toList()) + "]";
        if (output.isEmpty()) output.add(metadata);
        else output.set(0, metadata + output.getFirst());
        return output;
    }

    private static String soundKey(String name) {
        if (name.contains(":")) return name;
        if (name.contains(".")) return "minecraft:" + name;
        try { return Sound.valueOf(name.toUpperCase(Locale.ROOT)).getKey().toString(); }
        catch (IllegalArgumentException ignored) { return name; }
    }
}
