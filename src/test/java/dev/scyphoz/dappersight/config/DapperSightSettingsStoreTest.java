package dev.scyphoz.dappersight.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests for saving, loading and the legacy import in
 * {@link DapperSightSettingsStore}, against a temporary folder. Covers the
 * behaviour PROGRESS.md problem 2 will refactor: what ends up on disk, and
 * what a later read returns.
 */
class DapperSightSettingsStoreTest {

    private static final UUID PLAYER = UUID.fromString("0f1e2d3c-4b5a-4978-8796-a5b4c3d2e1f0");

    private static String body(Path file) throws IOException {
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    /**
     * Writes now happen on the settings I/O thread, so a save is not on disk
     * the moment {@code save} returns. Tests wait for the queue to empty.
     * Stops the store afterwards, which also drains anything left over.
     */
    private static void waitForWrites(DapperSightSettingsStore store) {
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
        while (store.hasPendingWrites() && System.nanoTime() < deadline) {
            try {
                Thread.sleep(2);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        store.shutdown();
        assertFalse(store.hasPendingWrites(), "the queue should be empty once the writer has run");
    }

    @Test
    void saveWritesOnlyTheDifference(@TempDir Path folder) throws IOException {
        DapperSightSettingsStore store = new DapperSightSettingsStore(folder);
        HudSettings changed = HudSettings.MOD_DEFAULTS
                .with(HudSetting.POSITION_X, 25)
                .with(HudSetting.TITLE_COLOUR, 0x123456);
        store.save(PLAYER, changed);
        waitForWrites(store);

        Path file = folder.resolve("players").resolve(PLAYER + ".json");
        assertTrue(Files.exists(file), "a changed player should have a file");
        String text = body(file);
        // Only the two changed settings, in the file's own formats.
        assertTrue(text.contains("\"hud-x\": 25"), text);
        assertTrue(text.contains("\"colour-title\": \"#123456\""), text);
        assertFalse(text.contains("show-icon"), "unchanged settings must not be written: " + text);

        // A new store over the same folder reads the values back.
        DapperSightSettingsStore reopened = new DapperSightSettingsStore(folder);
        HudSettings loaded = reopened.get(PLAYER);
        assertEquals(25, loaded.get(HudSetting.POSITION_X));
        assertEquals(0x123456, loaded.get(HudSetting.TITLE_COLOUR));
        // Untouched settings still follow the server defaults.
        assertEquals(HudSettings.MOD_DEFAULTS.get(HudSetting.ENABLED), loaded.get(HudSetting.ENABLED));
    }

    @Test
    void savingDefaultsBackDeletesThePlayerFile(@TempDir Path folder) throws IOException {
        DapperSightSettingsStore store = new DapperSightSettingsStore(folder);
        store.save(PLAYER, HudSettings.MOD_DEFAULTS.with(HudSetting.POSITION_X, 50));
        Path file = folder.resolve("players").resolve(PLAYER + ".json");
        waitForWrites(store);
        assertTrue(Files.exists(file));

        // Reset to the defaults: difference is empty, so the file is deleted.
        store.save(PLAYER, HudSettings.MOD_DEFAULTS);
        waitForWrites(store);
        assertFalse(Files.exists(file), "a player who matches the defaults should have no file");
    }

    @Test
    void adminDefaultsSaveAsDifferenceFromModDefaults(@TempDir Path folder) throws IOException {
        DapperSightSettingsStore store = new DapperSightSettingsStore(folder);
        store.saveServerDefaults(HudSettings.MOD_DEFAULTS.with(HudSetting.SHOW_HEALTH, 0));
        waitForWrites(store);

        Path file = folder.resolve("admin-defaults.json");
        assertTrue(Files.exists(file));
        assertTrue(body(file).contains("\"show-health\": false"), body(file));

        // Back to mod defaults: file deleted, defaults equal the mod's again.
        store.saveServerDefaults(HudSettings.MOD_DEFAULTS);
        waitForWrites(store);
        assertFalse(Files.exists(file));
        assertEquals(HudSettings.MOD_DEFAULTS, store.getServerDefaults());
    }

    @Test
    void unknownKeysAndTogglesInAnyFormatLoad(@TempDir Path folder) throws IOException {
        Path players = Files.createDirectories(folder.resolve("players"));
        Files.writeString(players.resolve(PLAYER + ".json"), """
                {
                  "hud-y": 70,
                  "not-a-real-setting": 99,
                  "show-icon": false,
                  "colour-background": "#0A0B14"
                }
                """, StandardCharsets.UTF_8);

        DapperSightSettingsStore store = new DapperSightSettingsStore(folder);
        HudSettings loaded = store.get(PLAYER);
        assertEquals(70, loaded.get(HudSetting.POSITION_Y));
        assertFalse(loaded.isOn(HudSetting.SHOW_ICON));
        assertEquals(0x0A0B14, loaded.get(HudSetting.BACKGROUND_COLOUR));
    }

    @Test
    void corruptFileChangesNothingButDoesNotBreakTheStore(@TempDir Path folder) throws IOException {
        Path players = Files.createDirectories(folder.resolve("players"));
        Files.writeString(players.resolve(PLAYER + ".json"), "this is not json {{{", StandardCharsets.UTF_8);

        DapperSightSettingsStore store = new DapperSightSettingsStore(folder);
        // No recognised entry: everything follows the server defaults.
        assertEquals(HudSettings.MOD_DEFAULTS, store.get(PLAYER));
    }

    @Test
    void legacyFileImportMapsOneColourOntoAllLines(@TempDir Path folder) throws IOException {
        Files.writeString(folder.resolve("dappersight_colours.json"), """
                {
                  "0f1e2d3c-4b5a-4978-8796-a5b4c3d2e1f0:text": 0xF4F2FF,
                  "0f1e2d3c-4b5a-4978-8796-a5b4c3d2e1f0:border": 0x7B6CFF,
                  "11111111-2222-3333-4444-555555555555:unknown": 0x010203
                }
                """, StandardCharsets.UTF_8);

        DapperSightSettingsStore store = new DapperSightSettingsStore(folder);

        // Legacy file renamed, so the import happens once.
        assertFalse(Files.exists(folder.resolve("dappersight_colours.json")));
        assertTrue(Files.exists(folder.resolve("dappersight_colours.json.imported")));

        HudSettings loaded = store.get(PLAYER);
        // One "text" colour became all five information lines.
        for (HudSetting line : new HudSetting[]{HudSetting.HEALTH_COLOUR, HudSetting.POSITION_COLOUR,
                HudSetting.TIER_COLOUR, HudSetting.SOURCE_COLOUR, HudSetting.CONTENTS_COLOUR}) {
            assertEquals(0xF4F2FF, loaded.get(line), () -> line + " should have the legacy text colour");
        }
        assertEquals(0x7B6CFF, loaded.get(HudSetting.BORDER_COLOUR));
        // "hidden" is not testable here: LEGACY_ENTRY only matches 0xRRGGBB
        // values, so "hidden": 0 never matches and ENABLED stays at its default.
        // A player whose only legacy entry is unknown ends up with an empty
        // map, and write() deletes empty files, so no file is left behind.
        assertFalse(Files.exists(folder.resolve("players").resolve("11111111-2222-3333-4444-555555555555.json")));
    }

    @Test
    void importSkipsPlayersWhoAlreadyHaveAFile(@TempDir Path folder) throws IOException {
        UUID player = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee");
        Path players = Files.createDirectories(folder.resolve("players"));
        Files.writeString(players.resolve(player + ".json"), """
                { "hud-x": 10 }
                """, StandardCharsets.UTF_8);
        Files.writeString(folder.resolve("dappersight_colours.json"), """
                {
                  "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee:title": 0xFF0000
                }
                """, StandardCharsets.UTF_8);

        new DapperSightSettingsStore(folder);
        // The existing per-player file is left alone.
        assertTrue(body(players.resolve(player + ".json")).contains("\"hud-x\": 10"));
        assertFalse(body(players.resolve(player + ".json")).contains("colour-title"));
    }

    /** Several changes before the writer runs collapse into one write of the last values. */
    @Test
    void rapidChangesCollapseIntoOneWriteOfTheLastValues(@TempDir Path folder) throws IOException {
        DapperSightSettingsStore store = new DapperSightSettingsStore(folder);
        store.save(PLAYER, HudSettings.MOD_DEFAULTS.with(HudSetting.POSITION_X, 10));
        store.save(PLAYER, HudSettings.MOD_DEFAULTS.with(HudSetting.POSITION_X, 20));
        store.save(PLAYER, HudSettings.MOD_DEFAULTS.with(HudSetting.POSITION_X, 30));

        // Whatever the writer picked up by now, the memory holds the last change.
        assertEquals(30, store.get(PLAYER).get(HudSetting.POSITION_X));
        waitForWrites(store);

        String text = body(folder.resolve("players").resolve(PLAYER + ".json"));
        assertTrue(text.contains("\"hud-x\": 30"), text);
        assertFalse(text.contains("\"hud-x\": 10"), text);
        assertFalse(text.contains("\"hud-x\": 20"), text);
    }

    /**
     * A change made while a write is already in progress must still reach the
     * file. The writer takes the queued entry and writes it together, so a
     * later change cannot be overtaken and left stranded in the queue. This is
     * the race behind the background colour showing the border's value.
     */
    @Test
    void aChangeDuringAWriteIsNotLost(@TempDir Path folder) throws IOException {
        DapperSightSettingsStore store = new DapperSightSettingsStore(folder);
        Path file = folder.resolve("players").resolve(PLAYER + ".json");
        store.save(PLAYER, HudSettings.MOD_DEFAULTS.with(HudSetting.POSITION_X, 10));
        waitForWrites(store);
        assertTrue(Files.exists(file));

        // Save again, and immediately again with different colours, so the
        // second change lands while the first write is still running.
        store.save(PLAYER, HudSettings.MOD_DEFAULTS
                .with(HudSetting.BACKGROUND_COLOUR, 0xAA0000)
                .with(HudSetting.BORDER_COLOUR, 0x0000BB));
        waitForWrites(store);

        HudSettings loaded = new DapperSightSettingsStore(folder).get(PLAYER);
        assertEquals(0xAA0000, loaded.get(HudSetting.BACKGROUND_COLOUR));
        assertEquals(0x0000BB, loaded.get(HudSetting.BORDER_COLOUR));
    }

    /**
     * A queued save survives a plugin reload: shutdown drains what is still
     * waiting, so the last change is not lost.
     */
    @Test
    void shutdownDrainsQueuedWrites(@TempDir Path folder) throws IOException {
        DapperSightSettingsStore store = new DapperSightSettingsStore(folder);
        store.save(PLAYER, HudSettings.MOD_DEFAULTS.with(HudSetting.POSITION_Y, 42));
        // No waiting: shutdown() itself must write whatever is still queued.
        store.shutdown();

        HudSettings reloaded = new DapperSightSettingsStore(folder).get(PLAYER);
        assertEquals(42, reloaded.get(HudSetting.POSITION_Y));
    }
}