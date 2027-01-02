package dev.scyphoz.dappersight.config;

import javax.annotation.Nullable;
import java.util.Arrays;
import java.util.List;

/**
 * Every DapperSight setting: how it is saved, its default, the permission node
 * that guards it and how the settings page describes it. Adding a setting here
 * is enough for it to be stored, inherited from the server defaults, guarded
 * and (for switches and colours) listed on the settings page.
 *
 * <p>Default colours match DapperMap's Info Panel and map edge.
 */
public enum HudSetting {

    ENABLED(Kind.TOGGLE, "enabled", 1, "toggle", "DapperSight HUD", "Show or hide the whole HUD."),
    SHOW_ICON(Kind.TOGGLE, "show-icon", 1, "display.icon", "Icon",
            "Show a picture of the block, creature or player you are looking at."),
    SHOW_HEALTH(Kind.TOGGLE, "show-health", 1, "display.health", "Health",
            "Show the current and maximum health of creatures and players."),
    SHOW_POSITION(Kind.TOGGLE, "show-position", 1, "display.position", "Position",
            "Show the coordinates of the block you are looking at."),
    SHOW_TIER(Kind.TOGGLE, "show-tier", 1, "display.tier", "Bench Tier",
            "Show the upgrade tier of crafting benches."),
    SHOW_SOURCE(Kind.TOGGLE, "show-source", 1, "display.source", "Block Source",
            "Show whether a block comes from Hytale or from a mod."),
    // Off by default: it reveals what is in other players' containers too.
    SHOW_CONTENTS(Kind.TOGGLE, "show-contents", 0, "display.contents", "Container Contents",
            "Show what is inside chests and other containers without opening them."),
    // F8: items dropped on the ground are entity targets without a model, so
    // they need their own switch, like every other piece of information.
    SHOW_DROPPED(Kind.TOGGLE, "show-dropped", 1, "display.dropped", "Dropped Items",
            "Show information about items dropped on the ground."),

    // Interface Scale, like DapperMap's: every HUD size, in percent, from a fixed
    // list of stops (see SCALE_STOPS). The node shares the display prefix, as the
    // scale row lives on the Display tab.
    SCALE_PERCENT(Kind.PERCENT, "hud-scale", 100, "display.scale", "Interface Scale",
            "Make the whole HUD larger or smaller."),

    // Both axes are one choice to a player, so they share a node.
    POSITION_X(Kind.PERCENT, "hud-x", 0, "position", "Horizontal Position", "Move the HUD left or right."),
    POSITION_Y(Kind.PERCENT, "hud-y", 0, "position", "Vertical Position", "Move the HUD up or down."),

    TITLE_COLOUR(Kind.COLOUR, "colour-title", 0x57D8D0, "colours.title", "Title",
            "The name of what you are looking at."),
    HEALTH_COLOUR(Kind.COLOUR, "colour-health", 0xF4F2FF, "colours.health", "Health", "The health line."),
    // The words before the colon on each line, in their own colour. The data after
    // the colon keeps the line's own colour, so the two can differ.
    HEALTH_LABEL_COLOUR(Kind.COLOUR, "colour-health-label", 0xF4F2FF, "colours.health-label", "Health Label",
            "The words at the start of the health line."),
    POSITION_COLOUR(Kind.COLOUR, "colour-position", 0xF4F2FF, "colours.position", "Position", "The position line."),
    POSITION_LABEL_COLOUR(Kind.COLOUR, "colour-position-label", 0xF4F2FF, "colours.position-label", "Position Label",
            "The words at the start of the position line."),
    TIER_COLOUR(Kind.COLOUR, "colour-tier", 0xF4F2FF, "colours.tier", "Bench Tier", "The bench tier line."),
    TIER_LABEL_COLOUR(Kind.COLOUR, "colour-tier-label", 0xF4F2FF, "colours.tier-label", "Bench Tier Label",
            "The words at the start of the bench tier line."),
    SOURCE_COLOUR(Kind.COLOUR, "colour-source", 0xF4F2FF, "colours.source", "Block Source", "The block source line."),
    SOURCE_LABEL_COLOUR(Kind.COLOUR, "colour-source-label", 0xF4F2FF, "colours.source-label", "Block Source Label",
            "The words at the start of the block source line."),
    CONTENTS_COLOUR(Kind.COLOUR, "colour-contents", 0xF4F2FF, "colours.contents", "Container Contents",
            "The container line and the item amounts below it."),
    CONTENTS_LABEL_COLOUR(Kind.COLOUR, "colour-contents-label", 0xF4F2FF, "colours.contents-label", "Container Contents Label",
            "The words at the start of the container contents line."),
    // The count line on a dropped item (F8): how many are in the stack.
    COUNT_COLOUR(Kind.COLOUR, "colour-count", 0xF4F2FF, "colours.count", "Count",
            "The count line on dropped items."),
    COUNT_LABEL_COLOUR(Kind.COLOUR, "colour-count-label", 0xF4F2FF, "colours.count-label", "Count Label",
            "The words at the start of the count line."),
    BACKGROUND_COLOUR(Kind.COLOUR, "colour-background", 0x111426, "colours.background", "Background",
            "The translucent HUD background."),
    BORDER_COLOUR(Kind.COLOUR, "colour-border", 0x7B6CFF, "colours.border", "Border",
            "The bright line around the HUD.");

    public enum Kind { TOGGLE, PERCENT, COLOUR }

    /** The Interface Scale stops the settings page offers, percent. 100 is the HUD's own size. */
    public static final int[] SCALE_STOPS = {75, 85, 100, 110, 125, 140, 160};

    /** The colour settings, in the order the settings page lists them. */
    public static final List<HudSetting> COLOURS = ofKind(Kind.COLOUR);
    /** The on/off settings, in the order the settings page lists them. */
    public static final List<HudSetting> TOGGLES = ofKind(Kind.TOGGLE);

    public final Kind kind;
    /** Name in settings files and page events. Changing one loses players' saved values. */
    public final String key;
    public final int defaultValue;
    /** Permission node, below {@code dappersight.command.}. */
    public final String permission;
    public final String label;
    public final String description;

    HudSetting(Kind kind, String key, int defaultValue, String permission, String label, String description) {
        this.kind = kind;
        this.key = key;
        this.defaultValue = defaultValue;
        this.permission = permission;
        this.label = label;
        this.description = description;
    }

    /** The nearest value this setting allows. */
    int clamp(int value) {
        // Interface Scale keeps the nearest stop, so a saved value is always one
        // the settings page and the command agree on.
        if (this == SCALE_PERCENT) {
            return nearestScaleStop(value);
        }
        return switch (this.kind) {
            case TOGGLE -> value == 0 ? 0 : 1;
            // The Position axes: 0 to 100 percent of the screen.
            case PERCENT -> Math.clamp(value, 0, 100);
            case COLOUR -> value & 0xFFFFFF;
        };
    }

    /** The Interface Scale stop nearest a percentage, clamped to the 75-160 range. */
    public static int nearestScaleStop(int percent) {
        int best = SCALE_STOPS[0];
        for (int stop : SCALE_STOPS) {
            if (Math.abs(stop - percent) < Math.abs(best - percent)) best = stop;
        }
        return best;
    }

    /** The setting with this key, or null. */
    @Nullable
    public static HudSetting find(@Nullable String key) {
        for (HudSetting setting : values()) {
            if (setting.key.equals(key)) return setting;
        }
        return null;
    }

    /** The colour named in {@code /dappersight colour <name>}, or null. */
    @Nullable
    public static HudSetting findColour(String name) {
        return find("colour-" + name);
    }

    /** A colour's name in {@code /dappersight colour <name>}. */
    public String colourName() {
        return key.substring("colour-".length());
    }

    private static List<HudSetting> ofKind(Kind kind) {
        return Arrays.stream(values()).filter(setting -> setting.kind == kind).toList();
    }
}
