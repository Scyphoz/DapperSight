package dev.scyphoz.dappersight.config;

import dev.scyphoz.dappersight.hud.LookAtInfo;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Test skeleton for the settings that need no Hytale server: clamping, key
 * lookups and name round-trips in {@link HudSetting}, and value copying in
 * {@link HudSettings}. Deliberately avoids anything that touches the game.
 */
class HudSettingTest {

    @Test
    void toggleClampsAnyNonZeroToOne() {
        assertEquals(0, HudSetting.ENABLED.clamp(0));
        assertEquals(1, HudSetting.ENABLED.clamp(1));
        assertEquals(1, HudSetting.ENABLED.clamp(99));
    }

    @Test
    void percentClampsToZeroHundred() {
        assertEquals(0, HudSetting.POSITION_X.clamp(-5));
        assertEquals(42, HudSetting.POSITION_X.clamp(42));
        assertEquals(100, HudSetting.POSITION_X.clamp(150));
    }

    @Test
    void colourClampsToRgbRange() {
        // Masking keeps the low 24 bits and drops anything above.
        assertEquals(0x345678, HudSetting.TITLE_COLOUR.clamp(0x12345678));
    }

    @Test
    void scaleClampsToTheNearestStop() {
        assertEquals(85, HudSetting.SCALE_PERCENT.clamp(90)); // 85 is nearer than 100
        assertEquals(100, HudSetting.SCALE_PERCENT.clamp(97));
        assertEquals(75, HudSetting.SCALE_PERCENT.clamp(10)); // Below the range: the first stop
        assertEquals(160, HudSetting.SCALE_PERCENT.clamp(200)); // Above the range: the last stop
    }

    @Test
    void nearestScaleStopPicksTheClosestOfTheStops() {
        for (int stop : HudSetting.SCALE_STOPS) {
            assertEquals(stop, HudSetting.nearestScaleStop(stop), () -> stop + " should stay as it is");
        }
        assertEquals(110, HudSetting.nearestScaleStop(114)); // Nearer to 110 than 125
        assertEquals(75, HudSetting.nearestScaleStop(-100));
        assertEquals(160, HudSetting.nearestScaleStop(1000));
    }

    @Test
    void everyLineColourHasItsOwnLabelColour() {
        // The words before the colon on each line are drawn in their own colour,
        // so every line colour must map to a distinct label colour setting.
        assertSame(HudSetting.POSITION_LABEL_COLOUR,
                LookAtInfo.labelColourFor(HudSetting.POSITION_COLOUR));
        assertSame(HudSetting.TIER_LABEL_COLOUR,
                LookAtInfo.labelColourFor(HudSetting.TIER_COLOUR));
        assertSame(HudSetting.SOURCE_LABEL_COLOUR,
                LookAtInfo.labelColourFor(HudSetting.SOURCE_COLOUR));
        assertSame(HudSetting.CONTENTS_LABEL_COLOUR,
                LookAtInfo.labelColourFor(HudSetting.CONTENTS_COLOUR));
        assertSame(HudSetting.HEALTH_LABEL_COLOUR,
                LookAtInfo.labelColourFor(HudSetting.HEALTH_COLOUR));
    }

    @Test
    void labelColoursAreTheirOwnKindAndNamedByTheirKey() {
        assertEquals(HudSetting.Kind.COLOUR, HudSetting.POSITION_LABEL_COLOUR.kind);
        assertEquals("position-label", HudSetting.POSITION_LABEL_COLOUR.colourName());
        assertEquals("contents-label", HudSetting.CONTENTS_LABEL_COLOUR.colourName());
    }

    @Test
    void findReturnsSettingForKeyOrNull() {
        assertSame(HudSetting.SHOW_ICON, HudSetting.find("show-icon"));
        assertNull(HudSetting.find("not-a-setting"));
        assertNull(HudSetting.find(null));
    }

    @Test
    void colourNamesRoundTrip() {
        for (HudSetting colour : HudSetting.COLOURS) {
            assertSame(colour, HudSetting.findColour(colour.colourName()));
        }
    }

    @Test
    void containerContentsStartOff() {
        // Hard constraint: reveals other players' chests, so default off.
        assertEquals(0, HudSetting.SHOW_CONTENTS.defaultValue);
    }

    @Test
    void modDefaultsMatchEachSettingDefault() {
        for (HudSetting setting : HudSetting.values()) {
            assertEquals(setting.defaultValue, HudSettings.MOD_DEFAULTS.get(setting),
                    () -> "MOD_DEFAULTS disagrees with " + setting);
        }
    }

    @Test
    void withReturnsClampedCopyAndKeepsOriginal() {
        HudSettings original = HudSettings.MOD_DEFAULTS;
        HudSettings moved = original.with(HudSetting.POSITION_X, 250);
        assertEquals(100, moved.get(HudSetting.POSITION_X)); // clamped
        assertEquals(0, original.get(HudSetting.POSITION_X)); // original untouched
        // Same value again returns the same instance, by design.
        assertSame(moved, moved.with(HudSetting.POSITION_X, 100));
    }

    @Test
    void showAllTurnsEveryToggleOn() {
        for (HudSetting toggle : HudSetting.TOGGLES) {
            assertEquals(1, HudSettings.SHOW_ALL.get(toggle), () -> toggle + " should be on");
        }
    }
}