package dev.scyphoz.dappersight.config;

import dev.scyphoz.dappersight.util.DapperSightUtil;

import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * One complete, immutable set of {@link HudSetting} values: a player's
 * settings, the server defaults, or a settings page's unsaved draft.
 */
public final class HudSettings {

    /** The mod's own defaults, before any server or player changes. */
    public static final HudSettings MOD_DEFAULTS = new HudSettings(
            Arrays.stream(HudSetting.values()).mapToInt(setting -> setting.defaultValue).toArray());

    /** Every piece of information switched on, for the settings page to choose from. */
    public static final HudSettings SHOW_ALL = MOD_DEFAULTS.with(
            HudSetting.TOGGLES.stream().collect(Collectors.toMap(setting -> setting, setting -> 1)));

    private final int[] values;

    private HudSettings(int[] values) {
        this.values = values;
    }

    public int get(HudSetting setting) {
        return values[setting.ordinal()];
    }

    /** Whether an on/off setting is on. */
    public boolean isOn(HudSetting setting) {
        return get(setting) != 0;
    }

    /** A colour as "#RRGGBB". */
    public String hex(HudSetting colour) {
        return DapperSightUtil.toHex(get(colour));
    }

    /** A copy with one value changed (limited to what the setting allows). */
    public HudSettings with(HudSetting setting, int value) {
        return with(Map.of(setting, value));
    }

    /** A copy with several values changed. */
    public HudSettings with(Map<HudSetting, Integer> changes) {
        int[] copy = values.clone();
        changes.forEach((setting, value) -> copy[setting.ordinal()] = setting.clamp(value));
        return Arrays.equals(copy, values) ? this : new HudSettings(copy);
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof HudSettings settings && Arrays.equals(values, settings.values);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(values);
    }
}
