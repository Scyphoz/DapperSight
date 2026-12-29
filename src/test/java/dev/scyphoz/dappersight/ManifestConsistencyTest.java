package dev.scyphoz.dappersight;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Checks that manifest.json agrees with gradle.properties, which is where mod
 * details are set. The hytale-tools plugin updates the manifest from these
 * properties on build, but a stale hand-edit or a properties change that was
 * never rebuilt would otherwise only surface in game. Catches PROGRESS.md
 * item 4 (description differing between the two files).
 *
 * <p>JSON is read with plain regex, like the settings store, so the test has
 * no extra dependencies and no Hytale classes.
 */
class ManifestConsistencyTest {

    static Properties properties;
    static String manifest;

    @BeforeAll
    static void readFiles() throws IOException {
        Path root = Path.of("").toAbsolutePath();
        // Tests run in the project directory, but walk up in case of surprises.
        while (!Files.exists(root.resolve("gradle.properties"))
                && root.getParent() != null) {
            root = root.getParent();
        }
        properties = new Properties();
        try (var in = Files.newInputStream(root.resolve("gradle.properties"))) {
            properties.load(in);
        }
        manifest = Files.readString(root.resolve("src/main/resources/manifest.json"),
                StandardCharsets.UTF_8);
    }

    /** One quoted top-level string field, e.g. "Name": "DapperSight". */
    private static String manifestString(String field) {
        var found = java.util.regex.Pattern
                .compile("\"" + field + "\"\\s*:\\s*\"([^\"]+)\"")
                .matcher(manifest);
        assertEquals(true, found.find(), "manifest.json has no \"" + field + "\" field");
        return found.group(1);
    }

    private static String property(String key) {
        String value = properties.getProperty(key);
        assertEquals(true, value != null, "gradle.properties has no " + key);
        return value.trim();
    }

    @Test
    void nameAndGroupMatch() {
        assertEquals(property("manifest_group"), manifestString("Group"));
        assertEquals(property("mod_name"), manifestString("Name"));
    }

    @Test
    void versionMatches() {
        assertEquals(property("version"), manifestString("Version"));
    }

    @Test
    void descriptionMatches() {
        assertEquals(property("mod_description"), manifestString("Description"));
    }

    @Test
    void websiteMatches() {
        assertEquals(property("mod_url"), manifestString("Website"));
    }

    @Test
    void mainClassMatches() {
        assertEquals(property("main_class"), manifestString("Main"));
    }

    @Test
    void serverVersionRangeMatches() {
        assertEquals(property("manifestServerVersion"), manifestString("ServerVersion"));
    }

    @Test
    void authorMatches() {
        // gradle.properties holds "Name|Email"; the manifest splits them.
        String[] parts = property("mod_author").split("\\|", 2);
        var found = java.util.regex.Pattern
                .compile("\"Authors\"\\s*:\\s*\\[\\s*\\{\\s*\"Name\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*"
                        + "\"Email\"\\s*:\\s*\"([^\"]+)\"")
                .matcher(manifest);
        assertEquals(true, found.find(), "manifest.json has no first Author with Name and Email");
        assertEquals(parts[0], found.group(1));
        assertEquals(parts[1], found.group(2));
    }

    @Test
    void curseForgeIdMatches() {
        String id = property("curseforgeID");
        var found = java.util.regex.Pattern
                .compile("\"UpdateChecker\"\\s*:\\s*\\{\\s*\"CurseForge\"\\s*:\\s*\"(\\d+)\"")
                .matcher(manifest);
        assertEquals(true, found.find(), "manifest.json has no CurseForge update checker");
        assertEquals(id, found.group(1));
    }

    /** One top-level boolean field, e.g. "DisabledByDefault": false. */
    private static boolean manifestBoolean(String field) {
        var found = java.util.regex.Pattern
                .compile("\"" + field + "\"\\s*:\\s*(true|false)")
                .matcher(manifest);
        assertEquals(true, found.find(), "manifest.json has no boolean \"" + field + "\"");
        return Boolean.parseBoolean(found.group(1));
    }

    @Test
    void booleansMatch() {
        // JSON booleans are unquoted, so they need their own helper.
        assertEquals(Boolean.parseBoolean(property("disabled_by_default")),
                manifestBoolean("DisabledByDefault"));
        assertEquals(Boolean.parseBoolean(property("includes_pack")),
                manifestBoolean("IncludesAssetPack"));
    }

    /** Entries of a manifest object, e.g. "Group:Name": "Version", as "Group:Name=Version" pairs sorted. */
    private static java.util.List<String> manifestObjectEntries(String field) {
        int start = manifest.indexOf("\"" + field + "\"");
        assertEquals(true, start >= 0, "manifest.json has no \"" + field + "\" object");
        int open = manifest.indexOf('{', start);
        int close = manifest.indexOf('}', open);
        var entries = new java.util.ArrayList<String>();
        var pair = java.util.regex.Pattern
                .compile("\"([^\"]+)\"\s*:\s*\"([^\"]+)\"")
                .matcher(manifest.substring(open, close));
        while (pair.find()) {
            entries.add(pair.group(1) + "=" + pair.group(2));
        }
        java.util.Collections.sort(entries);
        return entries;
    }

    /** Entries of a comma-separated properties value, sorted the same way. */
    private static java.util.List<String> propertyEntries(String key) {
        var entries = new java.util.ArrayList<String>();
        for (String entry : property(key).split(",")) {
            entries.add(entry.trim());
        }
        java.util.Collections.sort(entries);
        return entries;
    }

    @Test
    void dependenciesMatch() {
        // Properties: Group:Name=Version,Other=...; manifest: "Group:Name": "Version".
        assertEquals(propertyEntries("manifest_dependencies"), manifestObjectEntries("Dependencies"));
        assertEquals(propertyEntries("manifest_opt_dependencies"), manifestObjectEntries("OptionalDependencies"));
    }
}