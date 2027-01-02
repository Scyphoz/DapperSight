package dev.scyphoz.dappersight.hud;

import dev.scyphoz.dappersight.config.HudSetting;
import dev.scyphoz.dappersight.config.HudSettings;
import dev.scyphoz.dappersight.icons.EntityIcons;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Everything the HUD shows about one target, as display-ready text. Only what
 * the settings it was made with switch on is included.
 *
 * @param title      name of the block or entity
 * @param iconItemId item whose picture is shown beside the title, or null for none
 * @param face       picture of the creature or player shown there instead, or null for none
 * @param lines      information lines, top to bottom
 * @param contents   items shown as a grid below the lines (containers only)
 */
public record LookAtInfo(String title, @Nullable String iconItemId, @Nullable EntityIcons.Icon face,
                         List<Line> lines, List<Stack> contents) {

    /**
     * One information line: its leading words (drawn in the label colour setting
     * of {@code colour}, when they are not blank), the data after them, and the
     * setting holding the data's colour.
     */
    public record Line(HudSetting colour, String label, String text) {

        /** The words before the colon, always ending in it, such as "Position: ". */
        public String prefix() {
            return label == null ? "" : label;
        }
    }

    /** An item in a container and how many there are of it. */
    public record Stack(String itemId, long quantity) {
    }

    /** This information without the parts {@code settings} switches off. */
    public LookAtInfo limitedTo(HudSettings settings) {
        boolean icon = settings.isOn(HudSetting.SHOW_ICON);
        return new LookAtInfo(title, icon ? iconItemId : null, icon ? face : null,
                lines.stream().filter(line -> settings.isOn(switchFor(line.colour()))).toList(),
                settings.isOn(HudSetting.SHOW_CONTENTS) ? contents : List.of());
    }

    /** The switch that shows or hides the line drawn in this colour. */
    private static HudSetting switchFor(HudSetting colour) {
        return switch (colour) {
            case HEALTH_COLOUR -> HudSetting.SHOW_HEALTH;
            case POSITION_COLOUR -> HudSetting.SHOW_POSITION;
            case TIER_COLOUR -> HudSetting.SHOW_TIER;
            case SOURCE_COLOUR -> HudSetting.SHOW_SOURCE;
            case CONTENTS_COLOUR -> HudSetting.SHOW_CONTENTS;
            case COUNT_COLOUR -> HudSetting.SHOW_DROPPED;
            default -> throw new IllegalArgumentException("Not a line colour: " + colour);
        };
    }

    /** Whether there is a picture beside the title. */
    boolean hasPicture() {
        return iconItemId != null || face != null;
    }

    /**
     * The setting holding the label colour of a line's colour setting: the words
     * before the colon, drawn in their own colour. Every line colour has one, so
     * the label and the data can differ; the title needs none.
     */
    public static HudSetting labelColourFor(HudSetting colour) {
        return switch (colour) {
            case POSITION_COLOUR -> HudSetting.POSITION_LABEL_COLOUR;
            case TIER_COLOUR -> HudSetting.TIER_LABEL_COLOUR;
            case SOURCE_COLOUR -> HudSetting.SOURCE_LABEL_COLOUR;
            case CONTENTS_COLOUR -> HudSetting.CONTENTS_LABEL_COLOUR;
            case HEALTH_COLOUR -> HudSetting.HEALTH_LABEL_COLOUR;
            case COUNT_COLOUR -> HudSetting.COUNT_LABEL_COLOUR;
            default -> throw new IllegalArgumentException("Not a line colour: " + colour);
        };
    }

    /**
     * Whether both would be drawn with the same elements, so one can turn into
     * the other by changing values in place.
     */
    boolean sameStructure(LookAtInfo other) {
        if ((iconItemId == null) != (other.iconItemId == null)
                || (face == null) != (other.face == null)
                || lines.size() != other.lines.size()
                || contents.size() != other.contents.size()) {
            return false;
        }
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).colour() != other.lines.get(i).colour()) return false;
        }
        return true;
    }
}
