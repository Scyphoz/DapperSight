package dev.scyphoz.dappersight.hud;

import com.hypixel.hytale.server.core.entity.entities.player.hud.CustomUIHud;
import com.hypixel.hytale.server.core.ui.Anchor;
import com.hypixel.hytale.server.core.ui.Value;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import dev.scyphoz.dappersight.config.HudSetting;
import dev.scyphoz.dappersight.config.HudSettings;
import dev.scyphoz.dappersight.hud.LookAtInfo.Line;
import dev.scyphoz.dappersight.hud.LookAtInfo.Stack;
import dev.scyphoz.dappersight.util.DapperSightUtil.TextWidth;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Locale;

import static dev.scyphoz.dappersight.util.DapperSightUtil.escapeUiText;
import static dev.scyphoz.dappersight.util.DapperSightUtil.scaled;
import static dev.scyphoz.dappersight.util.DapperSightUtil.singleLine;

/**
 * The per-player custom HUD that renders the current {@link LookAtInfo}: a
 * picture with the target's name and information lines beside it, and a grid of
 * items below when the target is a container.
 *
 * <p>The markup is built in Java so its size, colours and place on screen can
 * follow the player's {@link HudSettings}. After it has been sent once, only
 * the values that change are sent.
 */
public class DapperSightHud extends CustomUIHud {

    /** Key the HUD is registered under in the player's HudManager. */
    public static final String KEY = "DapperSight_HUD";

    private static final String ROOT = "#DapperSightHud";

    // The frame is drawn from three stretchable textures (nine-slices), so it stays
    // sharp at any HUD size and players can recolour it. Like DapperMap's
    // compass ring, a line that brightens towards its centre sits on a dark backing,
    // which gives the raised look. The backing is much narrower than the ring's, as
    // its wide shadow shows as a step on a flat panel.
    private static final String TEXTURES = "Hud/DapperSight/DapperSightFrame";
    private static final int TEXTURE_BORDER = 16;    // Unstretched corner size in the textures
    private static final String BACKGROUND_ALPHA = "(0.66)"; // DapperMap's Info Panel: 168 of 255

    /** Space kept between the HUD and the screen edges. The border line's centre is 4 further in. */
    private static final int SCREEN_MARGIN = 20;

    // Sizes at 100% Interface Scale. The box has an explicit size computed from
    // these (scaled by the player's scale), so they must match the markup.
    private static final int CONTENT_PADDING = 18;   // Box edge to content: 4 to the border line + 14
    private static final int ICON_SIZE = 56;
    private static final int ICON_GAP = 12;
    private static final int TITLE_FONT_SIZE = 22;
    private static final int TITLE_HEIGHT = 32;
    private static final int LINE_FONT_SIZE = 16;
    private static final int LINE_HEIGHT = 22;
    private static final int LINES_GAP = 2;          // Title + one line = icon height
    private static final int CONTENTS_GAP = 8;
    private static final int CELL_SIZE = 36;
    static final int CONTENTS_PER_ROW = 8;

    /** The Interface Scale the sizes above apply at. */
    private static int scale(HudSettings settings) {
        return settings.get(HudSetting.SCALE_PERCENT);
    }

    /** A size at the player's Interface Scale. */
    private static int size(int value, HudSettings settings) {
        return scaled(value, scale(settings));
    }

    @Nullable
    private LookAtInfo info;
    private HudSettings settings = HudSettings.MOD_DEFAULTS;

    /** What the client's copy of the HUD currently contains; null when it has none. */
    @Nullable
    private LookAtInfo built;
    /** The settings the client's copy was built with. */
    @Nullable
    private HudSettings builtSettings;

    /** Whether the client's copy is showing (it is hidden, not removed, between targets). */
    private boolean visible;

    public DapperSightHud(@Nonnull PlayerRef playerRef) {
        super(playerRef, KEY);
    }

    /** Replace the snapshot and settings; call {@link #showIfChanged()} to push them. */
    public void apply(@Nullable LookAtInfo info, HudSettings settings) {
        this.info = info;
        this.settings = settings;
    }

    /**
     * Brings the client up to date with the latest snapshot, sending as little
     * as possible: nothing when it already matches, otherwise only the values
     * that changed. The HUD is rebuilt only when it needs different elements or
     * the player's settings changed. Returns true when something was sent.
     */
    public boolean showIfChanged() {
        if (info == null && !visible) {
            return false;
        }
        if (visible && info != null && info.equals(built) && settings.equals(builtSettings)) {
            return false; // The usual case: still looking at the same thing.
        }
        if (info != null && (built == null || !settings.equals(builtSettings) || !built.sameStructure(info))) {
            show();
            return true;
        }

        UICommandBuilder changes = new UICommandBuilder();
        if (info == null) {
            changes.set(ROOT + ".Visible", false);
            visible = false;
        } else {
            addChanges(changes, settings, built, info);
            if (!visible) {
                changes.set(ROOT + ".Visible", true);
                visible = true;
            }
            built = info;
        }
        if (changes.getCommands().length == 0) {
            return false;
        }
        update(false, changes);
        return true;
    }

    /** Adds one property update for each displayed value that differs. */
    private static void addChanges(UICommandBuilder ui, HudSettings settings, LookAtInfo from, LookAtInfo to) {
        // Size depends only on the structure and the scale, which are the same here.
        int width = boxWidth(to, settings);
        if (width != boxWidth(from, settings)) {
            Anchor anchor = new Anchor();
            anchor.setWidth(Value.of(width));
            anchor.setHeight(Value.of(boxHeight(to, settings)));
            ui.setObject(ROOT + " #Box.Anchor", anchor);
        }
        if (to.iconItemId() != null && !to.iconItemId().equals(from.iconItemId())) {
            ui.set(ROOT + " #Icon.ItemId", to.iconItemId());
        }
        if (to.face() != null && !to.face().path().equals(from.face().path())) {
            ui.set(ROOT + " #Face.AssetPath", to.face().path());
        }
        if (!from.title().equals(to.title())) {
            ui.set(ROOT + " #Title.Text", singleLine(to.title()));
        }
        for (int i = 0; i < to.lines().size(); i++) {
            Line after = to.lines().get(i);
            Line before = from.lines().get(i);
            // The leading words and the data are separate labels, so each is
            // updated on its own when either changes.
            String label = singleLine(after.prefix());
            if (!label.isEmpty() && !label.equals(singleLine(before.prefix()))) {
                ui.set(ROOT + " #Line" + i + "Label.Text", label);
            }
            String text = singleLine(after.text());
            if (!text.equals(singleLine(before.text()))) {
                ui.set(ROOT + " #Line" + i + "Text.Text", text);
            }
        }
        for (int i = 0; i < to.contents().size(); i++) {
            Stack before = from.contents().get(i);
            Stack after = to.contents().get(i);
            if (!before.itemId().equals(after.itemId())) {
                ui.set(ROOT + " #Item" + i + ".ItemId", after.itemId());
            }
            if (before.quantity() != after.quantity()) {
                ui.set(ROOT + " #Amount" + i + ".Text", amount(after.quantity()));
            }
        }
    }

    /** The full HUD. {@link #showIfChanged()} updates this copy in place afterwards. */
    @Override
    protected void build(@Nonnull UICommandBuilder ui) {
        // Recorded here because every full send, including addCustomHud's, goes through build().
        built = info;
        builtSettings = settings;
        visible = info != null;
        if (info == null) {
            return; // Nothing looked at: send nothing.
        }
        StringBuilder markup = new StringBuilder(2048);
        markup.append("Group ").append(ROOT).append(" { Anchor: (Full: 0); Padding: (Full: ")
                .append(SCREEN_MARGIN).append("); LayoutMode: Full; ");
        appendPlaced(markup, settings, boxHeight(info, settings), boxMarkup(info, settings));
        markup.append("}");
        ui.appendInline(null, markup.toString());
    }

    /**
     * Places {@code box} inside its parent at the player's chosen position. The
     * box keeps its own size and spacers share what is left in proportion to the
     * percentages (as DapperMap does), so it stays fully on screen at any
     * resolution. A HUD on the right also grows leftwards by itself.
     */
    public static void appendPlaced(StringBuilder markup, HudSettings settings, int boxHeight, String box) {
        int x = settings.get(HudSetting.POSITION_X);
        int y = settings.get(HudSetting.POSITION_Y);
        markup.append("Group { Anchor: (Full: 0); LayoutMode: Top; ");
        appendSpacer(markup, y);
        markup.append("Group { Anchor: (Height: ").append(boxHeight).append("); LayoutMode: Left; ");
        appendSpacer(markup, x);
        markup.append(box);
        appendSpacer(markup, 100 - x);
        markup.append("} ");
        appendSpacer(markup, 100 - y);
        markup.append("} ");
    }

    private static void appendSpacer(StringBuilder markup, int weight) {
        if (weight > 0) {
            markup.append("Group { FlexWeight: ").append(weight).append("; } ");
        }
    }

    /** The HUD box alone, also used by the settings page as its preview. */
    public static String boxMarkup(LookAtInfo info, HudSettings settings) {
        int scale = scale(settings);
        StringBuilder markup = new StringBuilder(2048);
        // LayoutMode Full makes every child below fill the box, so the layers line up.
        markup.append("Group #Box { Anchor: (Width: ").append(boxWidth(info, settings))
                .append(", Height: ").append(boxHeight(info, settings)).append("); LayoutMode: Full; ");
        appendFrame(markup, settings);

        markup.append("Group #Panel { Anchor: (Full: 0); Padding: (Full: ").append(size(CONTENT_PADDING, settings))
                .append("); LayoutMode: Top; ");

        // Picture on the left (when there is one), then the title and lines stacked beside it.
        int iconSize = size(ICON_SIZE, settings);
        markup.append("Group #Main { Anchor: (Height: ").append(mainHeight(info, settings)).append("); LayoutMode: Left; ");
        if (info.hasPicture()) {
            markup.append("Group { Anchor: (Width: ").append(iconSize).append(", Height: ").append(iconSize)
                    .append("); LayoutMode: Full; ");
            if (info.face() != null) {
                markup.append("AssetImage #Face { Anchor: (Left: 0, Top: 0, Width: ").append(iconSize)
                        .append(", Height: ").append(iconSize).append("); AssetPath: \"")
                        .append(info.face().path()).append("\"; } ");
            } else {
                appendItem(markup, "Icon", info.iconItemId(), iconSize);
            }
            markup.append("} ");
        }
        markup.append("Group #Info { ");
        if (info.hasPicture()) {
            markup.append("Anchor: (Left: ").append(size(ICON_GAP, settings)).append("); ");
        }
        markup.append("LayoutMode: Top; ");
        appendLabel(markup, "Title", info.title(), size(TITLE_HEIGHT, settings), size(TITLE_FONT_SIZE, settings),
                settings.hex(HudSetting.TITLE_COLOUR));
        markup.append("Group { Anchor: (Height: ").append(size(LINES_GAP, settings)).append("); } ");
        int lineHeight = size(LINE_HEIGHT, settings);
        for (int i = 0; i < info.lines().size(); i++) {
            Line line = info.lines().get(i);
            String label = singleLine(line.prefix());
            if (label.isEmpty()) {
                // No words of its own: the whole line is one label, as before.
                appendLabel(markup, "Line" + i + "Text", line.text(), lineHeight, size(LINE_FONT_SIZE, settings),
                        settings.hex(line.colour()));
                continue;
            }
            // The leading words and the data are separate labels, so they can have
            // different colours (the label's own colour setting, then the line's).
            markup.append("Group { Anchor: (Height: ").append(lineHeight).append("); LayoutMode: Left; ");
            appendLabel(markup, "Line" + i + "Label", label, lineHeight, size(LINE_FONT_SIZE, settings),
                    settings.hex(LookAtInfo.labelColourFor(line.colour())));
            appendLabel(markup, "Line" + i + "Text", line.text(), lineHeight, size(LINE_FONT_SIZE, settings),
                    settings.hex(line.colour()));
            markup.append("} ");
        }
        markup.append("} } ");

        appendContents(markup, info, settings);
        return markup.append("} } ").toString();
    }

    /** Frame layers, bottom to top: background colour, fixed shading, border colour. */
    public static void appendFrame(StringBuilder markup, HudSettings settings) {
        appendFrameLayer(markup, "Fill", settings.hex(HudSetting.BACKGROUND_COLOUR) + BACKGROUND_ALPHA);
        appendFrameLayer(markup, "Shade", null);
        appendFrameLayer(markup, "Glow", settings.hex(HudSetting.BORDER_COLOUR));
    }

    /** Adds one full-size frame texture, tinted with {@code colour} unless it is null. */
    private static void appendFrameLayer(StringBuilder markup, String layer, @Nullable String colour) {
        markup.append("Group { Anchor: (Full: 0); Background: (TexturePath: \"")
                .append(TEXTURES).append(layer).append(".png\", Border: ").append(TEXTURE_BORDER);
        if (colour != null) {
            markup.append(", Color: ").append(colour);
        }
        markup.append("); } ");
    }

    /** The grid of item pictures with their amounts, in rows of {@link #CONTENTS_PER_ROW}. */
    private static void appendContents(StringBuilder markup, LookAtInfo info, HudSettings settings) {
        int count = info.contents().size();
        if (count == 0) {
            return;
        }
        String colour = settings.hex(HudSetting.CONTENTS_COLOUR);
        int cell = size(CELL_SIZE, settings);
        markup.append("Group { Anchor: (Height: ").append(size(CONTENTS_GAP, settings)).append("); } ");
        for (int start = 0; start < count; start += CONTENTS_PER_ROW) {
            markup.append("Group { Anchor: (Height: ").append(cell).append("); LayoutMode: Left; ");
            for (int i = start; i < Math.min(count, start + CONTENTS_PER_ROW); i++) {
                Stack stack = info.contents().get(i);
                markup.append("Group { Anchor: (Width: ").append(cell).append(", Height: ").append(cell)
                        .append("); LayoutMode: Full; ");
                appendItem(markup, "Item" + i, stack.itemId(), cell - size(4, settings));
                // Over the bottom of the picture, like the game's own inventory slots.
                markup.append("Label #Amount").append(i).append(" { Anchor: (Left: 0, Top: ").append(cell - size(17, settings))
                        .append(", Width: ").append(cell - size(3, settings)).append(", Height: ").append(size(17, settings)).append(");");
                markup.append(" Text: \"").append(amount(stack.quantity()))
                        .append("\"; Style: (FontSize: ").append(size(12, settings)).append(", RenderBold: true, TextColor: ")
                        .append(colour).append(", HorizontalAlignment: End, VerticalAlignment: Center); } } ");
            }
            markup.append("} ");
        }
    }

    private static void appendItem(StringBuilder markup, String id, String itemId, int size) {
        markup.append("ItemIcon #").append(id).append(" { Anchor: (Left: 0, Top: 0, Width: ").append(size)
                .append(", Height: ").append(size).append("); ItemId: \"").append(escapeUiText(itemId)).append("\"; } ");
    }

    private static void appendLabel(StringBuilder markup, String id, String text, int height, int fontSize,
                                    String colour) {
        markup.append("Label #").append(id).append(" { Anchor: (Height: ").append(height).append("); Text: \"")
                .append(escapeUiText(text)).append("\"; Style: (FontSize: ").append(fontSize)
                .append(", TextColor: ").append(colour).append("); } ");
    }

    /** Height of the icon, title and lines. */
    private static int mainHeight(LookAtInfo info, HudSettings settings) {
        int text = size(TITLE_HEIGHT + LINES_GAP, settings) + info.lines().size() * size(LINE_HEIGHT, settings);
        return info.hasPicture() ? Math.max(text, size(ICON_SIZE, settings)) : text;
    }

    /** Height of the whole HUD box, including its frame. */
    public static int boxHeight(LookAtInfo info, HudSettings settings) {
        int rows = Math.ceilDiv(info.contents().size(), CONTENTS_PER_ROW);
        return size(CONTENT_PADDING * 2, settings) + mainHeight(info, settings)
                + (rows > 0 ? size(CONTENTS_GAP, settings) + rows * size(CELL_SIZE, settings) : 0);
    }

    /** Width of the whole HUD box: its widest line of text or row of items, plus padding. */
    public static int boxWidth(LookAtInfo info, HudSettings settings) {
        int fontSize = size(TITLE_FONT_SIZE, settings);
        int text = TextWidth.of(info.title(), fontSize);
        for (Line line : info.lines()) {
            // Measured at the size the client draws it, so the box still fits its words.
            // The label and the data are drawn as two labels side by side, so the
            // box must fit their combined width, not the data alone.
            text = Math.max(text, TextWidth.of(line.prefix() + line.text(), size(LINE_FONT_SIZE, settings)));
        }
        int main = text + (info.hasPicture() ? size(ICON_SIZE + ICON_GAP, settings) : 0);
        int contents = Math.min(info.contents().size(), CONTENTS_PER_ROW) * size(CELL_SIZE, settings);
        return size(CONTENT_PADDING * 2, settings) + Math.max(main, contents);
    }

    /** An item amount that fits its cell: "" for one, "64", "1.2k", "15k", "3.4M". */
    static String amount(long quantity) {
        if (quantity <= 1) return "";
        if (quantity < 1_000) return Long.toString(quantity);
        boolean millions = quantity >= 1_000_000;
        long tenths = quantity / (millions ? 100_000 : 100); // Rounded down: never shows more than there is.
        String number = tenths >= 100 ? Long.toString(tenths / 10)
                : String.format(Locale.ROOT, "%d.%d", tenths / 10, tenths % 10);
        return number + (millions ? "M" : "k");
    }
}
