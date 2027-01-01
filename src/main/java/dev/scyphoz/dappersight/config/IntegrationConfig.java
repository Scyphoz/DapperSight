package dev.scyphoz.dappersight.config;

import com.hypixel.hytale.logger.HytaleLogger;
import dev.scyphoz.dappersight.integration.ClaimsIntegration;
import dev.scyphoz.dappersight.util.DapperSightUtil;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Which other mods DapperSight may read from, server-wide, saved in a small
 * JSON file in the plugin's data folder: {@code integrations.json}.
 *
 * <p>Every integration is on unless an entry says otherwise, so a server with
 * no file has the documented default behaviour. The Integrations tab and the
 * admin integration command change this: it is a server-wide decision about
 * another mod's data, so it is not a per-player setting. Changes are rare and
 * made from the command thread, so this class reads and writes synchronously; a
 * failed write is reported rather than retried, and the session still obeys the
 * change.
 */
public final class IntegrationConfig {

    /**
     * The integrations DapperSight knows how to talk to. Each entry pairs an id
     * with its name as the Integrations tab shows it.
     */
    public static final Set<String> SUPPORTED = Set.of("simpleclaims", "betterclaim");
    /** What each id means, for the Integrations tab. */
    public static final String SIMPLE_CLAIMS_NAME = "SimpleClaims";
    public static final String BETTER_CLAIM_NAME = "BetterClaim";

    private static final HytaleLogger LOGGER = HytaleLogger.get("DapperSight");

    private static final String FILE_NAME = "integrations.json";
    /** Matches "id": false (only turning an integration off is ever saved). */
    private static final Pattern DISABLED = Pattern.compile("\"([a-z]+)\"\\s*:\\s*false");

    private static volatile Path file;
    /** Ids explicitly switched off. Empty means everything supported is on. */
    private static volatile Set<String> disabled = Set.of();

    private IntegrationConfig() {
    }

    /** Reads the saved file, if there is one. Called once when the plugin starts. */
    public static void load(Path dataDirectory) {
        file = dataDirectory.resolve(FILE_NAME);
        disabled = read(file);
    }

    /** Whether DapperSight may read from an integration. Unknown ids are off. */
    public static boolean isEnabled(String id) {
        return SUPPORTED.contains(id) && !disabled.contains(id);
    }

    /**
     * The integration's name as the Integrations tab shows it. Unknown ids fall
     * back to the id itself, so a stray value is never shown as an empty label.
     */
    public static String displayName(String id) {
        return switch (id) {
            case "simpleclaims" -> SIMPLE_CLAIMS_NAME;
            case "betterclaim" -> BETTER_CLAIM_NAME;
            default -> id;
        };
    }

    /**
     * Switches an integration on or off and saves the result. Only ids in
     * {@link #SUPPORTED} change; anything else is refused, so a stray value can
     * never end up in the file. Returns whether the id was known.
     */
    public static boolean setEnabled(String id, boolean enabled) {
        if (!SUPPORTED.contains(id)) return false;
        Set<String> updated = enabled ? remove(disabled, id) : add(disabled, id);
        if (updated == disabled) return true; // Nothing changed: no write needed.
        disabled = updated; // Visible at once, so the next look-up obeys the change.
        // Old answers were worked out under the old setting: drop them.
        ClaimsIntegration.clearCache();
        Path known = file;
        if (known == null) return true; // Nothing to save to; the session still obeys the change.
        try {
            DapperSightUtil.writeAtomically(known, json(updated).getBytes(StandardCharsets.UTF_8));
        } catch (IOException failure) {
            LOGGER.atWarning().log("DapperSight could not save %s: %s. The change holds until "
                    + "the restart.", FILE_NAME, failure.getMessage());
        }
        return true;
    }

    private static Set<String> read(Path path) {
        if (!Files.exists(path)) return Set.of();
        try {
            Set<String> off = new HashSet<>();
            var entry = DISABLED.matcher(Files.readString(path, StandardCharsets.UTF_8));
            while (entry.find()) {
                off.add(entry.group(1));
            }
            return Set.copyOf(off);
        } catch (IOException e) {
            // An unreadable file must not stop the mod: fall back to the default of everything on.
            LOGGER.atWarning().log("DapperSight could not read %s: %s. All integrations "
                    + "default to on.", FILE_NAME, e.getMessage());
            return Set.of();
        }
    }

    private static Set<String> add(Set<String> known, String id) {
        if (known.contains(id)) return known;
        HashSet<String> out = new HashSet<>(known);
        out.add(id);
        return Set.copyOf(out);
    }

    private static Set<String> remove(Set<String> known, String id) {
        if (!known.contains(id)) return known;
        HashSet<String> out = new HashSet<>(known);
        out.remove(id);
        return Set.copyOf(out);
    }

    /** The file's text: only what differs from the default, as with the other settings files. */
    private static String json(Set<String> disabledIds) {
        StringBuilder out = new StringBuilder("{\n");
        boolean first = true;
        for (String id : disabledIds.stream().sorted().toList()) {
            out.append(first ? "  " : ",\n  ").append("\"").append(id).append("\": false");
            first = false;
        }
        return out.append(first ? "}\n" : "\n}\n").toString();
    }
}