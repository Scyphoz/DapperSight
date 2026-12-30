package dev.scyphoz.dappersight.config;

import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import dev.scyphoz.dappersight.permissions.DapperSightPermissions;
import dev.scyphoz.dappersight.util.DapperSightUtil;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Saves settings as small JSON files in the plugin's data folder.
 *
 * <ul>
 *   <li>{@code admin-defaults.json}: the server defaults set by administrators</li>
 *   <li>{@code players/<uuid>.json}: one player's own changes</li>
 * </ul>
 *
 * <p>Each file holds only the values that differ from what it inherits (a player
 * inherits the server defaults, which inherit the mod's). A setting a player
 * never touched therefore keeps following the server defaults, and a player who
 * matches them entirely has no file at all.
 */
public final class DapperSightSettingsStore {

    private static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    private static final String ADMIN_FILE = "admin-defaults.json";
    private static final String PLAYER_FOLDER = "players";
    /** Colours of every player, as saved before settings had a file per player. */
    private static final String LEGACY_FILE = "dappersight_colours.json";

    /** Matches "key": "#RRGGBB", "key": true or "key": 50. */
    private static final Pattern ENTRY =
            Pattern.compile("\"([a-z-]+)\"\\s*:\\s*(?:\"#([0-9A-Fa-f]{6})\"|(true|false)|(\\d{1,9}))");
    /** Matches "uuid:target": 0xRRGGBB in the legacy file. */
    private static final Pattern LEGACY_ENTRY =
            Pattern.compile("\"([0-9a-f-]{36}):([a-z]+)\"\\s*:\\s*0x([0-9A-Fa-f]{6})");

    private final Path folder;
    private volatile HudSettings serverDefaults;

    /** Each online player's own changes. */
    private final Map<UUID, Map<HudSetting, Integer>> changes = new ConcurrentHashMap<>();
    /** Each online player's complete settings: the server defaults plus their own changes. */
    private final Map<UUID, HudSettings> effective = new ConcurrentHashMap<>();

    /** How long a player's permissions are trusted before they are checked again. */
    private static final long PERMISSION_CHECK_MS = 1000L;

    /**
     * One background thread for all settings writes, so no save ever runs on
     * the world thread. Mirrors DapperMap's settings I/O thread; see
     * docs/DECISIONS.md.
     */
    private final ExecutorService writer = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "DapperSight-Settings-IO");
        thread.setDaemon(true);
        return thread;
    });
    /**
     * One queued write per player at most, replaced in place, so several
     * changes before the writer runs collapse into one write of the latest
     * values.
     */
    private final Map<UUID, HudSettings> pendingWrites = new ConcurrentHashMap<>();
    /**
     * Serialises taking a player's queued write and writing its file, so a
     * change made while a write is in progress is never overtaken by it. Only
     * the writer thread and the shutdown path take these, and only briefly:
     * nothing waits on the disk.
     */
    private final Map<UUID, Object> writeLocks = new ConcurrentHashMap<>();
    /** Whether the server defaults have a write queued. */
    private final AtomicBoolean pendingDefaults = new AtomicBoolean();
    /**
     * Attempts made for each queued write, so a failure is retried once. Touched
     * by the writer thread and by the shutdown path, so it is concurrent.
     */
    private final Map<String, Integer> writeAttempts = new ConcurrentHashMap<>();

    /** A result of {@link #allowed}, and what it was worked out from. */
    private record Allowed(HudSettings chosen, HudSettings defaults, long checkedAt, HudSettings result) {
    }
    private final Map<UUID, Allowed> allowed = new ConcurrentHashMap<>();

    public DapperSightSettingsStore(Path folder) {
        this.folder = folder;
        importLegacyFile();
        this.serverDefaults = HudSettings.MOD_DEFAULTS.with(read(folder.resolve(ADMIN_FILE)));
    }

    /**
     * The settings to use for a player: what they chose, except that a setting
     * they may not change follows the server default. Taking a permission away
     * therefore also ends what the player had set with it, within a second. Their
     * choice stays saved and returns with the permission.
     */
    public HudSettings allowed(PlayerRef player) {
        HudSettings chosen = get(player.getUuid());
        HudSettings defaults = serverDefaults;
        long now = System.currentTimeMillis();
        Allowed known = allowed.get(player.getUuid());
        if (known != null && known.chosen() == chosen && known.defaults() == defaults
                && now - known.checkedAt() < PERMISSION_CHECK_MS) {
            return known.result();
        }
        HudSettings result = chosen;
        for (HudSetting setting : HudSetting.values()) {
            if (chosen.get(setting) != defaults.get(setting) && !DapperSightPermissions.mayChange(player, setting)) {
                result = result.with(setting, defaults.get(setting));
            }
        }
        allowed.put(player.getUuid(), new Allowed(chosen, defaults, now, result));
        return result;
    }

    /**
     * Everything a player chose, whether or not they may still change it: for
     * saving. Use {@link #allowed} for what they get to see.
     */
    public HudSettings get(UUID player) {
        HudSettings known = effective.get(player);
        return known != null ? known : effective.computeIfAbsent(player, id ->
                serverDefaults.with(changes.computeIfAbsent(id, unread -> read(playerFile(unread)))));
    }

    /**
     * Saves a player's settings, keeping only what differs from the server
     * defaults. The memory is updated at once; the file is written on the
     * settings I/O thread, so the world thread never waits for the disk.
     */
    public void save(UUID player, HudSettings settings) {
        Map<HudSetting, Integer> own = difference(settings, serverDefaults);
        changes.put(player, own);
        effective.put(player, serverDefaults.with(own));
        enqueue(player, settings);
    }

    /**
     * Queues a file write for one player. Only the first queued change for a
     * player schedules a job; later ones replace its data, so they collapse
     * into a single write of the latest values.
     */
    private void enqueue(UUID player, HudSettings settings) {
        // Replacing a queued change schedules no second job: the one job writes whatever is queued.
        if (pendingWrites.put(player, settings) == null) {
            schedule(() -> flushPlayer(player));
        }
    }

    /**
     * Runs a flush job on the writer thread, or runs it here when the writer
     * has already stopped. Dropping a queued save would lose a player's
     * settings, so there is no path that simply discards one.
     */
    private void schedule(Runnable flush) {
        try {
            writer.execute(flush);
        } catch (RejectedExecutionException stopped) {
            flush.run(); // Shutting down: write here rather than drop the save.
        }
    }

    /**
     * Writes one player's queued settings, or deletes the file when nothing
     * differs. Taking the entry and writing the file happen together under
     * {@code writeLocks}, so a change made while this write runs cannot be
     * written by it and then left stranded in the queue: the next job, or the
     * shutdown drain, writes whatever is left.
     */
    private void flushPlayer(UUID player) {
        synchronized (writeLocks.computeIfAbsent(player, id -> new Object())) {
            HudSettings queued = pendingWrites.remove(player);
            if (queued == null) return; // Nothing queued: an earlier job wrote it.
            // Diffed here rather than when queued, so the file always holds what differs from the
            // defaults in force now, even if the server defaults changed in between.
            flush(() -> write(playerFile(player), difference(queued, serverDefaults)), "player " + player);
            // A change arrived during the write: it scheduled no job of its own, so write it now.
            if (pendingWrites.containsKey(player)) {
                schedule(() -> flushPlayer(player));
            } else {
                writeLocks.remove(player);
            }
        }
    }

    /**
     * Runs one queued file write. A failure is retried once, because a disk
     * problem is often momentary; if that also fails the save is dropped, but
     * with a warning saying the values survive only until the restart.
     */
    private void flush(Runnable writeAction, String who) {
        try {
            writeAction.run();
            writeAttempts.remove(who);
        } catch (RuntimeException failure) {
            int attempts = writeAttempts.merge(who, 1, Integer::sum);
            if (attempts <= 2) {
                LOGGER.atWarning().log("DapperSight could not save settings for %s (attempt %d of 2): %s",
                        who, attempts, failure.getMessage());
                schedule(() -> flush(writeAction, who));
            } else {
                writeAttempts.remove(who);
                LOGGER.atWarning().log("DapperSight gave up saving settings for %s after 2 attempts: %s. "
                        + "The values are held in memory for this session only and will be lost on restart.",
                        who, failure.getMessage());
            }
        }
    }

    /** What players get for every setting they haven't changed themselves. */
    public HudSettings getServerDefaults() {
        return serverDefaults;
    }

    /**
     * Saves the server defaults. Online players see them straight away; the
     * file is written on the settings I/O thread.
     */
    public void saveServerDefaults(HudSettings settings) {
        serverDefaults = settings;
        effective.clear(); // Rebuilt from the new defaults on next use.
        if (pendingDefaults.compareAndSet(false, true)) {
            schedule(this::flushDefaults);
        }
    }

    /** Writes the queued server defaults. */
    private void flushDefaults() {
        if (!pendingDefaults.compareAndSet(true, false)) return; // Already written, or nothing queued.
        Path file = folder.resolve(ADMIN_FILE);
        flush(() -> write(file, difference(serverDefaults, HudSettings.MOD_DEFAULTS)), "admin-defaults");
    }

    /**
     * Writes everything still queued and stops the writer thread. Called on
     * plugin shutdown, so a queued save is never lost on a reload.
     */
    public void shutdown() {
        writer.shutdown();
        try {
            if (!writer.awaitTermination(5, TimeUnit.SECONDS)) {
                writer.shutdownNow();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        // Anything left over: the writer has stopped, so schedule() writes it directly.
        for (UUID player : List.copyOf(pendingWrites.keySet())) {
            flushPlayer(player);
        }
        flushDefaults();
        writeLocks.clear();
    }

    /** Whether anything is still waiting to be written. */
    boolean hasPendingWrites() {
        return !pendingWrites.isEmpty() || pendingDefaults.get();
    }

    /** Forgets a player who left. Their file stays. */
    public void forget(UUID player) {
        allowed.remove(player);
        effective.remove(player);
        changes.remove(player);
    }

    private Path playerFile(UUID player) {
        return folder.resolve(PLAYER_FOLDER).resolve(player + ".json");
    }

    private static Map<HudSetting, Integer> difference(HudSettings settings, HudSettings base) {
        Map<HudSetting, Integer> out = new EnumMap<>(HudSetting.class);
        for (HudSetting setting : HudSetting.values()) {
            if (settings.get(setting) != base.get(setting)) out.put(setting, settings.get(setting));
        }
        return out;
    }

    /** The values in a settings file. A missing or unreadable file, or unknown entry, changes nothing. */
    private static Map<HudSetting, Integer> read(Path file) {
        Map<HudSetting, Integer> out = new EnumMap<>(HudSetting.class);
        if (!Files.exists(file)) return out;
        try {
            Matcher entry = ENTRY.matcher(Files.readString(file, StandardCharsets.UTF_8));
            while (entry.find()) {
                HudSetting setting = HudSetting.find(entry.group(1));
                if (setting == null) continue;
                out.put(setting, entry.group(2) != null ? Integer.parseInt(entry.group(2), 16)
                        : entry.group(3) != null ? (entry.group(3).equals("true") ? 1 : 0)
                        : Integer.parseInt(entry.group(4)));
            }
        } catch (IOException e) {
            LOGGER.atWarning().log("DapperSight could not read %s: %s", file, e.getMessage());
        }
        return out;
    }

    /** Writes a settings file, or deletes it when there is nothing to keep. Throws on failure. */
    private static synchronized void write(Path file, Map<HudSetting, Integer> values) {
        try {
            if (values.isEmpty()) {
                Files.deleteIfExists(file);
                return;
            }
            StringBuilder json = new StringBuilder("{");
            values.forEach((setting, value) -> json.append(json.length() > 1 ? ",\n  \"" : "\n  \"")
                    .append(setting.key).append("\": ").append(switch (setting.kind) {
                        case TOGGLE -> value != 0 ? "true" : "false";
                        case PERCENT -> value.toString();
                        case COLOUR -> "\"" + DapperSightUtil.toHex(value) + "\"";
                    }));
            DapperSightUtil.writeAtomically(file, json.append("\n}\n").toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            // Let the caller decide about retries, instead of dropping the save quietly.
            throw new IllegalStateException("could not save " + file + ": " + e.getMessage(), e);
        }
    }

    /**
     * Moves settings saved by 0.1.0 test builds into a file per player, then
     * renames the old file so this happens once. Its single text colour was used
     * for every information line.
     */
    private void importLegacyFile() {
        Path legacy = folder.resolve(LEGACY_FILE);
        if (!Files.exists(legacy)) return;
        try {
            Map<UUID, Map<HudSetting, Integer>> players = new HashMap<>();
            Matcher entry = LEGACY_ENTRY.matcher(Files.readString(legacy, StandardCharsets.UTF_8));
            while (entry.find()) {
                Map<HudSetting, Integer> own = players.computeIfAbsent(
                        UUID.fromString(entry.group(1)), id -> new EnumMap<>(HudSetting.class));
                int value = Integer.parseInt(entry.group(3), 16);
                switch (entry.group(2)) {
                    case "hidden" -> own.put(HudSetting.ENABLED, 0);
                    case "title" -> own.put(HudSetting.TITLE_COLOUR, value);
                    case "background" -> own.put(HudSetting.BACKGROUND_COLOUR, value);
                    case "border" -> own.put(HudSetting.BORDER_COLOUR, value);
                    case "text" -> {
                        own.put(HudSetting.HEALTH_COLOUR, value);
                        own.put(HudSetting.POSITION_COLOUR, value);
                        own.put(HudSetting.TIER_COLOUR, value);
                        own.put(HudSetting.SOURCE_COLOUR, value);
                        own.put(HudSetting.CONTENTS_COLOUR, value);
                    }
                    default -> { }
                }
            }
            players.forEach((player, own) -> {
                if (!Files.exists(playerFile(player))) write(playerFile(player), own);
            });
            Files.move(legacy, legacy.resolveSibling(LEGACY_FILE + ".imported"));
            LOGGER.atInfo().log("DapperSight imported settings for %d player(s) from %s.", players.size(), LEGACY_FILE);
        } catch (IOException | IllegalArgumentException e) {
            LOGGER.atWarning().log("DapperSight could not import %s: %s", LEGACY_FILE, e.getMessage());
        }
    }
}
