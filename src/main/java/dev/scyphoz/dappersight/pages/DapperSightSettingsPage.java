package dev.scyphoz.dappersight.pages;

import com.hypixel.hytale.codec.Codec;
import com.hypixel.hytale.codec.KeyedCodec;
import com.hypixel.hytale.codec.builder.BuilderCodec;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.Color;
import com.hypixel.hytale.protocol.packets.interface_.CustomPageLifetime;
import com.hypixel.hytale.protocol.packets.interface_.CustomUIEventBindingType;
import com.hypixel.hytale.protocol.packets.interface_.Page;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;
import com.hypixel.hytale.server.core.codec.protocol.ColorCodec;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.pages.InteractiveCustomUIPage;
import com.hypixel.hytale.server.core.ui.DropdownEntryInfo;
import com.hypixel.hytale.server.core.ui.LocalizableString;
import com.hypixel.hytale.server.core.ui.builder.EventData;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.scyphoz.dappersight.DapperSight;
import dev.scyphoz.dappersight.config.HudSetting;
import dev.scyphoz.dappersight.config.HudSettings;
import dev.scyphoz.dappersight.config.IntegrationConfig;
import dev.scyphoz.dappersight.hud.DapperSightHud;
import dev.scyphoz.dappersight.hud.LookAtHudService;
import dev.scyphoz.dappersight.hud.LookAtInfo;
import dev.scyphoz.dappersight.hud.LookAtInfo.Line;
import dev.scyphoz.dappersight.hud.LookAtInfo.Stack;
import dev.scyphoz.dappersight.hud.LookAtResolver;
import dev.scyphoz.dappersight.icons.EntityIcons;
import dev.scyphoz.dappersight.integration.ClaimsIntegration;
import dev.scyphoz.dappersight.permissions.DapperSightPermissions;
import dev.scyphoz.dappersight.util.DapperSightUtil;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The settings page: Display (what the HUD shows), Colours and Position, with
 * a preview beside them; administrators also get an Integrations and a
 * Restrictions tab. The same page edits either a player's own settings or, in
 * admin mode, the server defaults that players inherit.
 *
 * <p>Every change goes into a draft that only Apply saves; closing the page any
 * other way discards it — the admin page's restriction switches too. Controls a
 * player lacks permission for are shown disabled, and Apply checks again before
 * saving.
 */
public final class DapperSightSettingsPage extends InteractiveCustomUIPage<DapperSightSettingsPage.PageEvent> {

    private enum Section {
        // The id builds the UI element ids ("#Tab" + id + "Button", "#<id>Section")
        // and the tab event value, so it matches the .ui's capitals.
        DISPLAY("Display", "Choose what the HUD shows about the thing you are looking at."),
        COLOURS("Colours", "Give each part of the HUD its own colour."),
        POSITION("Position", "Place the HUD on your screen and fine-tune where it sits."),
        // The Integrations tab is the administrator page's (DapperMap's Integrations
        // tab): one switch per claims mod DapperSight can read from, saved with Apply.
        // The DapperMap integration has no row: turning it off would make two mods
        // draw the same icons, so it is not the server's choice to make.
        INTEGRATIONS("Integrations", "Switch DapperSight's reading of another mod on or off for the whole server."),
        // The Restrictions tab is the administrator page's (DapperMap's Server Limits
        // tab); its description carries the note the old Settings-tab section showed.
        RESTRICTIONS("Restrictions", "Lock a setting off for every player, whatever their permissions. "
                + "Saved choices are kept and resume when a restriction is lifted.");

        /** Name used in the UI file's element ids and in events. */
        final String id;
        final String description;

        Section(String id, String description) {
            this.id = id;
            this.description = description;
        }

        String title() {
            return id.toUpperCase(Locale.ROOT);
        }
    }

    private static final String ACTIVE_TEXT = "#b8aeff";
    private static final String IDLE_TEXT = "#7f89a3";
    private static final String LOCKED_TEXT = "#555b6d";

    /** The percentages offered by the 3x3 quick placement grid. */
    private static final int[] PLACES = {0, 50, 100};
    private static final String[][] PLACE_NAMES = {
            {"TOP LEFT", "TOP", "TOP RIGHT"},
            {"LEFT", "CENTRE", "RIGHT"},
            {"BOTTOM LEFT", "BOTTOM", "BOTTOM RIGHT"}};

    private static final String X_SLIDER = "#PositionSliders[0]";
    private static final String Y_SLIDER = "#PositionSliders[1]";

    private final PlayerRef playerRef;
    private final boolean adminMode;
    /** Admin mode only: opened from the player's own page, so closing goes back to it. */
    private final boolean returnToPlayerPage;

    private Section section = Section.DISPLAY;
    private HudSetting selectedColour = HudSetting.TITLE_COLOUR;
    /** Unsaved working copy of the settings. */
    private HudSettings draft;
    /**
     * Admin mode only: unsaved restriction switches, one per toggle setting, saved
     * with Apply and dropped on Cancel — DapperMap's server-limits draft applied to
     * the seven restrictions. Null on a player's page, which has no Restrictions tab.
     */
    @Nullable
    private Map<HudSetting, Boolean> draftRestrictions;
    /**
     * Admin mode only: unsaved integration switches, one per supported id in a
     * stable order, saved with Apply and dropped on Cancel, like the restrictions.
     * Null on a player's page, which has no Integrations tab.
     */
    @Nullable
    private Map<String, Boolean> draftIntegrations;

    /**
     * Shortest time between preview updates caused by the target changing. The server ignores
     * clicks while a page update is on its way to the player, so these must stay rare.
     */
    private static final long LIVE_UPDATE_MS = 1000L;

    /**
     * What the preview shows: everything about the target, so a switch can show its line at
     * once. Null until the page is built.
     */
    @Nullable
    private LookAtInfo target;
    private long lastLiveUpdate;

    private DapperSightSettingsPage(PlayerRef playerRef, boolean adminMode, boolean returnToPlayerPage) {
        super(playerRef, CustomPageLifetime.CanDismiss, PageEvent.CODEC);
        this.playerRef = playerRef;
        this.adminMode = adminMode;
        this.returnToPlayerPage = returnToPlayerPage;
        this.draft = saved();
        this.draftRestrictions = adminMode ? restrictionDraft() : null;
        this.draftIntegrations = adminMode ? integrationDraft() : null;
    }

    /** The current restrictions as a mutable draft: one entry per toggle setting. */
    private static Map<HudSetting, Boolean> restrictionDraft() {
        Map<HudSetting, Boolean> draft = new EnumMap<>(HudSetting.class);
        for (HudSetting setting : HudSetting.TOGGLES) {
            draft.put(setting, DapperSight.settings().restricted(setting));
        }
        return draft;
    }

    /**
     * The current integrations as a mutable draft: one entry per supported id,
     * sorted like the admin command lists them, so the rows keep a stable order
     * (SUPPORTED is a set, whose iteration order is unspecified).
     */
    private static Map<String, Boolean> integrationDraft() {
        Map<String, Boolean> draft = new LinkedHashMap<>();
        for (String id : IntegrationConfig.SUPPORTED.stream().sorted().toList()) {
            draft.put(id, IntegrationConfig.isEnabled(id));
        }
        return draft;
    }

    /** The page for a player's own settings. */
    public static DapperSightSettingsPage player(PlayerRef playerRef) {
        return new DapperSightSettingsPage(playerRef, false, false);
    }

    /**
     * The page for the server defaults.
     *
     * @param fromPlayerPage opened with the button on the player's own page, so
     *                       closing it goes back there
     */
    public static DapperSightSettingsPage admin(PlayerRef playerRef, boolean fromPlayerPage) {
        return new DapperSightSettingsPage(playerRef, true, fromPlayerPage);
    }

    /** The saved settings this page edits. */
    private HudSettings saved() {
        return adminMode ? DapperSight.settings().getServerDefaults()
                : DapperSight.settings().allowed(playerRef);
    }

    /** What Reset goes back to: the mod's defaults for the server, the server's for a player. */
    private HudSettings defaults() {
        return adminMode ? HudSettings.MOD_DEFAULTS : DapperSight.settings().getServerDefaults();
    }

    private boolean isAdmin() {
        return playerRef.hasPermission(DapperSightPermissions.ADMIN);
    }

    /** Whether this page may change a setting. Administrators may change every server default. */
    private boolean mayChange(HudSetting setting) {
        return adminMode || DapperSightPermissions.mayChange(playerRef, setting);
    }

    /**
     * Whether this page may change a setting: the permission for it, and — on a
     * player's own page — the server has not restricted it. A restriction forces
     * the setting off for everyone while their saved choice survives, so the
     * page must neither edit it nor copy its forced-off draft value over the
     * saved one on Apply/Reset. Server defaults are never restricted, so admin
     * mode is unaffected.
     */
    private boolean canEdit(HudSetting setting) {
        return mayChange(setting) && (adminMode || !DapperSight.settings().restricted(setting));
    }

    private boolean mayReset() {
        return adminMode || playerRef.hasPermission(DapperSightPermissions.RESET);
    }

    private List<HudSetting> editableColours() {
        return HudSetting.COLOURS.stream().filter(this::mayChange).toList();
    }

    // ─── Building the page ───────────────────────────────────────────────

    @Override
    public void build(@Nonnull Ref<EntityStore> ref, @Nonnull UICommandBuilder ui,
                      @Nonnull UIEventBuilder events, @Nonnull Store<EntityStore> store) {
        if (adminMode && !isAdmin()) return;
        if (target == null) target = currentTarget(ref, store);
        ui.append("Pages/DapperSightSettings.ui");

        if (adminMode) {
            ui.set("#Tagline.Text", "Server defaults: what every player starts with until they change it themselves.");
            ui.set("#ResetLabel.Text", "RESET TO MOD DEFAULTS");
            ui.set("#ApplyLabel.Style.TextColor", "#57db8b");
            // The Integrations and Restrictions tabs exist only on the admin page,
            // as in DapperMap.
            ui.set("#TabIntegrationsFrame.Visible", true);
            ui.set("#TabRestrictionsFrame.Visible", true);
        }

        for (Section each : Section.values()) {
            if (canOpen(each)) addButton(ui, events, "#Tab" + each.id + "Button", "tab", each.id);
        }
        buildColours(ui, events);
        buildPosition(ui, events);
        renderSettings(ui, events);
        if (adminMode) {
            renderIntegrations(ui, events);
            renderRestrictions(ui, events);
        }
        renderSection(ui);
        renderPreview(ui);

        if (mayReset()) {
            addButton(ui, events, "#ResetButton", "reset", "");
        } else {
            ui.set("#ResetLabel.Style.TextColor", LOCKED_TEXT);
        }
        addButton(ui, events, "#CancelButton", "cancel", "");
        // Apply also sends what the sliders and picker show at that moment, in case their last
        // change event was dropped while the client was still handling a page update.
        ui.append("#ApplyButton", "Pages/DapperSightButton.ui");
        events.addEventBinding(CustomUIEventBindingType.Activating, "#ApplyButton[0]",
                EventData.of("Action", "apply")
                        .append("@X", X_SLIDER + " #ValueSlider.Value")
                        .append("@Y", Y_SLIDER + " #ValueSlider.Value")
                        .append("@Colour", "#ColourPicker.Color"), false);
        if (!adminMode && isAdmin()) {
            ui.set("#AdminFrame.Visible", true);
            addButton(ui, events, "#AdminButton", "admin", "");
        }
    }

    /** Fills an empty button group with the click target that carries the hover effect. */
    private static void addButton(UICommandBuilder ui, UIEventBuilder events, String slot, String action,
                                  String value) {
        ui.append(slot, "Pages/DapperSightButton.ui");
        events.addEventBinding(CustomUIEventBindingType.Activating, slot + "[0]",
                EventData.of("Action", action).append("Value", value), false);
    }

    private void buildColours(UICommandBuilder ui, UIEventBuilder events) {
        List<HudSetting> colours = editableColours();
        if (colours.isEmpty()) return;
        if (!colours.contains(selectedColour)) selectedColour = colours.getFirst();
        ui.set("#ColourTarget.Entries", colours.stream()
                .map(colour -> new DropdownEntryInfo(LocalizableString.fromString(colour.label), colour.key))
                .toList());
        ui.set("#ColourTarget.Value", selectedColour.key);
        renderColour(ui);
        events.addEventBinding(CustomUIEventBindingType.ValueChanged, "#ColourTarget",
                EventData.of("Action", "colour_target").append("@Value", "#ColourTarget.Value"), false);
        events.addEventBinding(CustomUIEventBindingType.ValueChanged, "#ColourPicker",
                EventData.of("Action", "colour").append("@Colour", "#ColourPicker.Color"), false);
        addButton(ui, events, "#ColourResetButton", "colour_reset", "");
        addButton(ui, events, "#ColourResetAllButton", "colour_reset_all", "");
    }

    /** One entry per Interface Scale stop, labelled with the percentage. */
    private static List<DropdownEntryInfo> scaleEntries() {
        List<DropdownEntryInfo> entries = new ArrayList<>(HudSetting.SCALE_STOPS.length);
        for (int stop : HudSetting.SCALE_STOPS) {
            entries.add(new DropdownEntryInfo(LocalizableString.fromString(stop + "%"), Integer.toString(stop)));
        }
        return List.copyOf(entries);
    }

    private void buildPosition(UICommandBuilder ui, UIEventBuilder events) {
        boolean allowed = mayChange(HudSetting.POSITION_X);
        HudSetting[] axes = {HudSetting.POSITION_X, HudSetting.POSITION_Y};
        String[] sliders = {X_SLIDER, Y_SLIDER};
        for (int i = 0; i < axes.length; i++) {
            ui.append("#PositionSliders", "Pages/DapperSightSliderRow.ui");
            ui.set(sliders[i] + " #RowLabel.Text", axes[i].label);
            ui.set(sliders[i] + " #RowDescription.Text", axes[i].description);
            if (allowed) {
                events.addEventBinding(CustomUIEventBindingType.ValueChanged, sliders[i] + " #ValueSlider",
                        EventData.of("Action", "slider").append("Value", axes[i].key)
                                .append("@Number", sliders[i] + " #ValueSlider.Value"), false);
            }
        }
        for (int row = 0; row < PLACES.length; row++) {
            for (int column = 0; column < PLACES.length; column++) {
                ui.set("#Place" + row + column + "Label.Text", PLACE_NAMES[row][column]);
                if (allowed) addButton(ui, events, "#Place" + row + column + "Button", "place", row + "," + column);
            }
        }
        renderPosition(ui, true);
        renderPlaces(ui);
    }

    /**
     * Rebuilds the Display section's rows: the main switch, then one row per
     * piece of information. The Container Contents row is disabled while the
     * contents privacy lock is engaged (DECISIONS 032): the lock sits outside
     * the setting, so the row cannot be flipped from the page, its value reads
     * DISABLED, and its description names the claims mod causing it.
     */
    private void renderSettings(UICommandBuilder ui, UIEventBuilder events) {
        ui.clear("#DisplayList");
        int index = 0;
        for (HudSetting setting : HudSetting.TOGGLES) {
            String row = "#DisplayList[" + index++ + "]";
            // The contents privacy lock (DECISIONS 032) hides container contents
            // for everyone while an installed claims mod's integration is off or
            // unreadable, so that setting's row is disabled rather than
            // operational, with a description naming the mod (the owner's
            // refinement 2027-01-01). contentsLockedOff() follows the same
            // thread rules as the admin command's use of it.
            boolean contentsLocked = setting == HudSetting.SHOW_CONTENTS && ClaimsIntegration.contentsLockedOff();
            boolean editable = !contentsLocked && canEdit(setting)
                    && (setting == HudSetting.ENABLED || draft.isOn(HudSetting.ENABLED));
            ui.append("#DisplayList", editable ? "Pages/DapperSightToggleRow.ui" : "Pages/DapperSightDisabledRow.ui");
            ui.set(row + " #RowLabel.Text", setting.label);
            ui.set(row + " #RowDescription.Text", contentsLocked ? contentsLockDescription() : setting.description);
            if (editable) {
                renderToggle(ui, row, setting);
                ui.append(row + " #BtnSlot", "Pages/DapperSightToggleButton.ui");
                events.addEventBinding(CustomUIEventBindingType.Activating, row + " #BtnSlot[0]",
                        EventData.of("Action", "toggle").append("Value", setting.key), false);
            } else if (contentsLocked) {
                // The privacy lock's disabled row reads DISABLED, greyed (the
                // owner's adjustment 2027-01-01): the lock sits outside the
                // setting, so the setting's own state in the value box would
                // mislead about what is disabling the row.
                ui.set(row + " #ValueLabel.Text", "DISABLED");
            } else {
                // Locked rows show the setting's current state, greyed (the owner's
                // ruling 2); rows disabled only by the main switch say so instead.
                ui.set(row + " #ValueLabel.Text", canEdit(setting) ? "HUD is off" : lockedLabel(setting));
            }
            if (setting == HudSetting.ENABLED) {
                // The Interface Scale row follows the main switch, before the
                // INFORMATION heading. Like DapperMap's loop, every appended row
                // takes the next index, so both increment here.
                renderScale(ui, events, index++);
                ui.append("#DisplayList", "Pages/DapperSightSectionRow.ui");
                ui.set("#DisplayList[" + index++ + "] #SectionLabel.Text", "INFORMATION");
            }
        }
    }

    /**
     * The Container Contents row's description while the contents privacy lock
     * is engaged (DECISIONS 032): which claims mod causes it, so the disabled
     * row explains itself instead of looking broken (the owner's refinement
     * 2027-01-01). A mod switched off by an administrator reads "disabled"; one
     * whose API could not be read reads "unavailable", since the lock covers
     * both. With two mods locking at once their names are joined, rare though
     * that is.
     */
    private static String contentsLockDescription() {
        List<String> disabled = new ArrayList<>();
        List<String> unreadable = new ArrayList<>();
        for (String id : IntegrationConfig.SUPPORTED.stream().sorted().toList()) {
            if (!ClaimsIntegration.installed(id)) {
                continue; // A mod that is not installed cannot engage the lock.
            }
            if (!IntegrationConfig.isEnabled(id)) {
                disabled.add(IntegrationConfig.displayName(id));
            } else if (!ClaimsIntegration.apiReadable(id)) {
                unreadable.add(IntegrationConfig.displayName(id));
            }
        }
        if (!disabled.isEmpty()) {
            return "Container Contents is disabled due to claim mod " + String.join(" and ", disabled)
                    + " integration being disabled.";
        }
        if (!unreadable.isEmpty()) {
            return "Container Contents is disabled due to claim mod " + String.join(" and ", unreadable)
                    + " integration being unavailable (its API could not be read).";
        }
        return HudSetting.SHOW_CONTENTS.description; // Lock engaged but unexplained: keep the normal text.
    }

    /**
     * What a locked row shows: the setting's current state, greyed — the owner's
     * ruling 2, replacing "Locked by server". The main switch keeps the page's
     * "HUD is on/off" wording; other switches read ON/OFF; a percentage reads
     * its value, e.g. "100%".
     */
    private String lockedLabel(HudSetting setting) {
        if (setting == HudSetting.ENABLED) {
            return draft.isOn(HudSetting.ENABLED) ? "HUD is on" : "HUD is off";
        }
        return switch (setting.kind) {
            case TOGGLE -> draft.isOn(setting) ? "ON" : "OFF";
            case PERCENT -> draft.get(setting) + "%";
            case COLOUR -> ""; // Colours have no locked rows: the tab closes when none is editable.
        };
    }

    /**
     * The admin page's Restrictions tab: a switch per toggle setting that locks it
     * off for every player at once, independent of permissions (DapperMap's Cave
     * Map restriction, generalised to all seven switches). The switches are drafted
     * like the rest of the page — saved with Apply, dropped on Cancel — and leave
     * the server defaults alone, which the Display tab edits. The whole admin
     * subtree sits behind the one {@code dappersight.admin} node, as in DapperMap,
     * so every administrator who opens this page may flip every restriction.
     */
    private void renderRestrictions(UICommandBuilder ui, UIEventBuilder events) {
        ui.clear("#RestrictionsList");
        int index = 0;
        for (HudSetting setting : HudSetting.TOGGLES) {
            String row = "#RestrictionsList[" + index++ + "]";
            boolean restricted = draftRestrictions.get(setting);
            ui.append("#RestrictionsList", "Pages/DapperSightToggleRow.ui");
            ui.set(row + " #RowLabel.Text", setting.label);
            ui.set(row + " #RowDescription.Text", setting.description);
            // The switch on means the restriction is on: locked off for everyone.
            ui.set(row + " #ToggleOn.Visible", restricted);
            ui.set(row + " #ToggleOff.Visible", !restricted);
            ui.set(row + " #StateLabel.Text", restricted ? "RESTRICTED" : "AVAILABLE");
            ui.append(row + " #BtnSlot", "Pages/DapperSightToggleButton.ui");
            events.addEventBinding(CustomUIEventBindingType.Activating, row + " #BtnSlot[0]",
                    EventData.of("Action", "restrict").append("Value", setting.key), false);
        }
    }

    /**
     * The admin page's Integrations tab: one switch per claims mod DapperSight
     * can read from, drafted like the restrictions — saved with Apply, dropped
     * on Cancel. Each row says whether the mod is installed, and switching an
     * installed mod off warns that its container contents will hide for
     * everyone: the contents privacy lock, the page's version of the admin
     * command's warning. A mod that is not installed, or whose API could not be
     * read, gets a disabled row: DISABLED shown greyed in the value box,
     * with no switch to flip and no button to press (the owner's refinement
     * 2027-01-01, superseding this entry's earlier keep-the-switch-usable
     * rule; staging a state before adding the mod stays possible through the
     * command). The value reading DISABLED rather than the saved state is the
     * owner's adjustment later the same day. The DapperMap integration deliberately has no row: turning it
     * off would make two mods draw the same creature and player icons, so it is
     * not a server-wide choice.
     */
    private void renderIntegrations(UICommandBuilder ui, UIEventBuilder events) {
        if (draftIntegrations == null) return;
        ui.clear("#IntegrationsList");
        int index = 0;
        for (Map.Entry<String, Boolean> entry : draftIntegrations.entrySet()) {
            String id = entry.getKey();
            boolean on = entry.getValue();
            String row = "#IntegrationsList[" + index++ + "]";
            // A mod DapperSight cannot read — not installed, or installed with
            // its API moved — gets the disabled row: no switch, no button and
            // no event, only its saved state greyed in the value box, with the
            // description explaining why (the owner's refinement 2027-01-01).
            boolean readable = ClaimsIntegration.apiReadable(id);
            ui.append("#IntegrationsList", readable ? "Pages/DapperSightToggleRow.ui" : "Pages/DapperSightDisabledRow.ui");
            ui.set(row + " #RowLabel.Text", IntegrationConfig.displayName(id));
            ui.set(row + " #RowDescription.Text", integrationDescription(id, on));
            if (readable) {
                ui.set(row + " #ToggleOn.Visible", on);
                ui.set(row + " #ToggleOff.Visible", !on);
                ui.set(row + " #StateLabel.Text", on ? "ON" : "OFF");
                ui.append(row + " #BtnSlot", "Pages/DapperSightToggleButton.ui");
                events.addEventBinding(CustomUIEventBindingType.Activating, row + " #BtnSlot[0]",
                        EventData.of("Action", "integration").append("Value", id), false);
            } else {
                // The disabled row's value box reads DISABLED, greyed (the
                // owner's adjustment 2027-01-01, replacing the saved state the
                // round-1 version showed there): the row cannot be used, and
                // the description already says why.
                ui.set(row + " #ValueLabel.Text", "DISABLED");
            }
        }
    }

    /**
     * A row's description: whether the mod is installed and readable, and —
     * when an installed mod is switched off in the draft — the contents
     * privacy lock it engages, so the consequence is seen before Apply.
     */
    private static String integrationDescription(String id, boolean on) {
        if (!ClaimsIntegration.installed(id)) {
            // The row is disabled for a missing mod (the owner's refinement
            // 2027-01-01): its saved state takes effect if the mod is added
            // later, and the command can stage that state in the meantime.
            return "Not installed. Its saved state takes effect if the mod is added later.";
        }
        if (!ClaimsIntegration.apiReadable(id)) {
            return "Installed, but DapperSight cannot read its API (version mismatch), so no claim data is read.";
        }
        return on
                ? "Installed. DapperSight reads its claim data to honour container gating."
                : "Installed. With it off, container contents hide for every player until it is switched back on.";
    }

    /**
     * Adds the Interface Scale row at this index in {@link #renderSettings}' list,
     * following DapperMap's pattern: the dropdown row file while it can be changed,
     * the disabled row file when it cannot. {@link #scale} checks again, as it must
     * not trust what the page looked like when the player opened it.
     */
    private void renderScale(UICommandBuilder ui, UIEventBuilder events, int index) {
        HudSetting setting = HudSetting.SCALE_PERCENT;
        String row = "#DisplayList[" + index + "]";
        boolean editable = canEdit(setting) && draft.isOn(HudSetting.ENABLED);
        ui.append("#DisplayList", editable
                ? "Pages/DapperSightDropdownRow.ui"
                : "Pages/DapperSightDisabledDropdownRow.ui");
        ui.set(row + " #RowLabel.Text", setting.label);
        ui.set(row + " #RowDescription.Text", setting.description);
        if (editable) {
            String dropdown = row + " #ValueDropdown";
            ui.set(dropdown + ".Entries", scaleEntries());
            ui.set(dropdown + ".Value", Integer.toString(draft.get(setting)));
            events.addEventBinding(CustomUIEventBindingType.ValueChanged, dropdown,
                    EventData.of("Action", "scale").append("@Value", dropdown + ".Value"), false);
        } else {
            // Locked rows show the setting's current state, greyed (ruling 2): "100%" and the like.
            ui.set(row + " #ValueLabel.Text", canEdit(setting) ? "HUD is off" : lockedLabel(setting));
        }
    }

    /** Where a switch's row sits in the list built by {@link #renderSettings}. */
    private static String toggleRow(HudSetting setting) {
        int index = HudSetting.TOGGLES.indexOf(setting);
        // After the main switch sit the Interface Scale row and the INFORMATION
        // heading, so every later switch is two places further along.
        return "#DisplayList[" + (index == 0 ? 0 : index + 2) + "]";
    }

    private void renderToggle(UICommandBuilder ui, String row, HudSetting setting) {
        boolean on = draft.isOn(setting);
        ui.set(row + " #ToggleOn.Visible", on);
        ui.set(row + " #ToggleOff.Visible", !on);
        ui.set(row + " #StateLabel.Text", on ? "ENABLED" : "DISABLED");
    }

    private boolean canOpen(Section target) {
        return switch (target) {
            case DISPLAY -> true;
            case COLOURS -> !editableColours().isEmpty();
            case POSITION -> mayChange(HudSetting.POSITION_X);
            case INTEGRATIONS -> adminMode; // The Integrations tab exists only on the admin page.
            case RESTRICTIONS -> adminMode; // The Restrictions tab exists only on the admin page.
        };
    }

    /** Shows the open section, or a notice in its place while the HUD is switched off. */
    private void renderSection(UICommandBuilder ui) {
        // Integrations and restrictions are independent of the server-defaults
        // draft, so their tabs are usable even while the draft HUD is off.
        boolean usable = section == Section.DISPLAY || section == Section.INTEGRATIONS
                || section == Section.RESTRICTIONS || draft.isOn(HudSetting.ENABLED);
        for (Section each : Section.values()) {
            boolean active = each == section;
            ui.set("#Tab" + each.id + "Active.Visible", active);
            ui.set("#Tab" + each.id + "Label.Style.TextColor",
                    active ? ACTIVE_TEXT : canOpen(each) ? IDLE_TEXT : LOCKED_TEXT);
            ui.set("#" + each.id + "Section.Visible", active && usable);
        }
        ui.set("#SectionTitle.Text", section.title());
        ui.set("#SectionDescription.Text", section.description);
        ui.set("#SectionNotice.Visible", !usable);
        ui.set("#SectionNotice.Text", "TURN ON THE DAPPERSIGHT HUD TO EDIT ITS " + section.title());
    }

    /** Points the colour editor at the selected colour. */
    private void renderColour(UICommandBuilder ui) {
        ui.set("#ColourDescription.Text", selectedColour.description);
        ui.set("#ColourHex.Text", draft.hex(selectedColour));
        ui.set("#ColourPicker.Color", draft.hex(selectedColour));
    }

    /** @param moveSliders false while the player is dragging one: it already shows its value */
    private void renderPosition(UICommandBuilder ui, boolean moveSliders) {
        int x = draft.get(HudSetting.POSITION_X);
        int y = draft.get(HudSetting.POSITION_Y);
        ui.set(X_SLIDER + " #ValueLabel.Text", x + "%");
        ui.set(Y_SLIDER + " #ValueLabel.Text", y + "%");
        ui.set("#PositionSummary.Text", PLACE_NAMES[nearestPlace(y)][nearestPlace(x)] + "   •   " + x + "% / " + y + "%");
        if (moveSliders) {
            ui.set(X_SLIDER + " #ValueSlider.Value", x);
            ui.set(Y_SLIDER + " #ValueSlider.Value", y);
        }
    }

    /** Highlights the quick placement button nearest the current position. */
    private void renderPlaces(UICommandBuilder ui) {
        int activeRow = nearestPlace(draft.get(HudSetting.POSITION_Y));
        int activeColumn = nearestPlace(draft.get(HudSetting.POSITION_X));
        for (int row = 0; row < PLACES.length; row++) {
            for (int column = 0; column < PLACES.length; column++) {
                boolean active = row == activeRow && column == activeColumn;
                ui.set("#Place" + row + column + "Active.Visible", active);
                ui.set("#Place" + row + column + "Label.Style.TextColor", active ? ACTIVE_TEXT : IDLE_TEXT);
            }
        }
    }

    /** Index in {@link #PLACES} of the stop nearest a percentage. */
    private static int nearestPlace(int percent) {
        return percent < 25 ? 0 : percent > 75 ? 2 : 1;
    }

    // ─── Preview ─────────────────────────────────────────────────────────

    /** Space between the preview's frame and what it shows. */
    private static final int PREVIEW_PADDING = 20;
    /** Height of the "PREVIEW" title and the gap below it. */
    private static final int PREVIEW_TITLE_HEIGHT = 34;
    /** Widest preview: #PreviewStage in DapperSightSettings.ui (460) without the frame's padding. */
    private static final int PREVIEW_WIDTH = 420;
    /** Puts the frame in the middle of the stage. */
    private static final HudSettings CENTRED = HudSettings.MOD_DEFAULTS
            .with(HudSetting.POSITION_X, 50).with(HudSetting.POSITION_Y, 50);

    /** Width and height of the Position preview's miniature screen. */
    private static final int SCREEN_WIDTH = PREVIEW_WIDTH;
    private static final int SCREEN_HEIGHT = 236;

    /**
     * Redraws the preview from the draft: the HUD for what the player is looking
     * at, drawn by the real HUD's own code or, on Position, a miniature screen
     * showing where it goes. Its frame takes the size of what is inside.
     */
    private void renderPreview(UICommandBuilder ui) {
        StringBuilder content = new StringBuilder(4096);
        int width;
        int height;
        if (!draft.isOn(HudSetting.ENABLED)) {
            width = 200;
            height = 60;
            content.append("Label { Anchor: (Width: 200, Height: 60); Text: \"HUD IS OFF\"; Style: (FontSize: 10, "
                    + "TextColor: #8491a4, HorizontalAlignment: Center, VerticalAlignment: Center); } ");
        } else if (section == Section.POSITION) {
            width = SCREEN_WIDTH;
            height = SCREEN_HEIGHT;
            appendScreen(content);
        } else {
            LookAtInfo info = shortened(target.limitedTo(draft), draft);
            if (info.face() != null) EntityIcons.send(playerRef, info.face());
            width = DapperSightHud.boxWidth(info, draft);
            height = DapperSightHud.boxHeight(info, draft);
            content.append(DapperSightHud.boxMarkup(info, draft));
        }

        int frameWidth = width + PREVIEW_PADDING * 2;
        int frameHeight = height + PREVIEW_TITLE_HEIGHT + PREVIEW_PADDING * 2;
        String frame = "Group { Anchor: (Width: " + frameWidth + ", Height: " + frameHeight + "); "
                + "Background: (TexturePath: \"Pages/DapperSightGlassPanel.png\", Border: 12); "
                + "Padding: (Full: " + PREVIEW_PADDING + "); LayoutMode: Top; "
                + "Label { Anchor: (Height: 14); Text: \"P R E V I E W\"; Style: (FontSize: 10, TextColor: #bdb4dd, "
                + "HorizontalAlignment: Center, VerticalAlignment: Center); } "
                + "Group { Anchor: (Height: " + (PREVIEW_TITLE_HEIGHT - 14) + "); } "
                // The row lets the content keep its own width.
                + "Group { Anchor: (Height: " + height + "); LayoutMode: Left; " + content + "} } ";
        StringBuilder markup = new StringBuilder(4096);
        DapperSightHud.appendPlaced(markup, CENTRED, frameHeight, frame);
        ui.clear("#PreviewStage");
        ui.appendInline("#PreviewStage", markup.toString());
    }

    /** The miniature screen: centre lines and a small stand-in for the HUD at its chosen place. */
    private void appendScreen(StringBuilder markup) {
        markup.append("Group { Anchor: (Width: ").append(SCREEN_WIDTH).append(", Height: ").append(SCREEN_HEIGHT)
                .append("); Background: #0a0b18(0.87); Padding: (Full: 6); LayoutMode: Full; ");
        markup.append("Group { Anchor: (Left: 203, Top: 0, Width: 1, Height: 224); Background: #5adbd3(0.2); } "
                + "Group { Anchor: (Left: 0, Top: 111, Width: 408, Height: 1); Background: #5adbd3(0.2); } ");
        StringBuilder box = new StringBuilder("Group { Anchor: (Width: 96, Height: 38); LayoutMode: Full; ");
        DapperSightHud.appendFrame(box, draft);
        appendBar(box, 12, 12, 14, 14, "#74758e");
        appendBar(box, 32, 13, 50, 5, draft.hex(HudSetting.TITLE_COLOUR));
        appendBar(box, 32, 22, 34, 3, draft.hex(HudSetting.POSITION_COLOUR));
        box.append("} ");
        DapperSightHud.appendPlaced(markup, draft, 38, box.toString());
        markup.append("} ");
    }

    private static void appendBar(StringBuilder markup, int left, int top, int width, int height, String colour) {
        markup.append("Group { Anchor: (Left: ").append(left).append(", Top: ").append(top).append(", Width: ")
                .append(width).append(", Height: ").append(height).append("); Background: ").append(colour).append("; } ");
    }

    /** The same information with text too long for the preview panel cut short. The real HUD never cuts text. */
    private static LookAtInfo shortened(LookAtInfo info, HudSettings settings) {
        if (DapperSightHud.boxWidth(info, settings) <= PREVIEW_WIDTH) return info;
        String title = info.title();
        List<Line> lines = new ArrayList<>(info.lines());
        LookAtInfo result = info;
        while (DapperSightHud.boxWidth(result, settings) > PREVIEW_WIDTH && (title.length() > 8
                || lines.stream().anyMatch(line -> line.text().length() > 8))) {
            // Shorten whichever text is widest, one letter at a time.
            int widest = -1;
            int width = title.length() > 8
                    ? DapperSightHud.boxWidth(textOnly(title, null), settings) : 0;
            for (int i = 0; i < lines.size(); i++) {
                int lineWidth = lines.get(i).text().length() > 8
                        ? DapperSightHud.boxWidth(textOnly("", lines.get(i)), settings) : 0;
                if (lineWidth > width) {
                    width = lineWidth;
                    widest = i;
                }
            }
            if (widest < 0) {
                title = cutOne(title);
            } else {
                Line line = lines.get(widest);
                lines.set(widest, new Line(line.colour(), line.prefix(), cutOne(line.text())));
            }
            result = new LookAtInfo(title, info.iconItemId(), info.face(), List.copyOf(lines), info.contents());
        }
        return result;
    }

    private static LookAtInfo textOnly(String title, @Nullable Line line) {
        return new LookAtInfo(title, null, null, line == null ? List.of() : List.of(line), List.of());
    }

    /** "Ancient Guardian" -> "Ancient Guardi..." -> "Ancient Guard..." */
    private static String cutOne(String text) {
        String kept = text.endsWith("...") ? text.substring(0, text.length() - 3) : text;
        return kept.substring(0, kept.offsetByCodePoints(kept.length(), -1)).stripTrailing() + "...";
    }

    /**
     * What to preview when the page opens: whatever is under the crosshair, else
     * the last thing the player looked at, else a made-up block.
     */
    private LookAtInfo currentTarget(Ref<EntityStore> ref, Store<EntityStore> store) {
        LookAtInfo info = LookAtResolver.describe(
                LookAtResolver.find(ref, store, store, HudSettings.SHOW_ALL), store, playerRef, HudSettings.SHOW_ALL);
        LookAtResolver.Target last = info == null ? LookAtHudService.lastTarget(playerRef) : null;
        if (last != null && LookAtResolver.isShownTo(ref, last, store)) {
            info = LookAtResolver.describe(last, store, playerRef, HudSettings.SHOW_ALL);
        }
        return info != null ? info : exampleBlock();
    }

    /** Hands this page's target to the page replacing it, so the preview doesn't jump. */
    private DapperSightSettingsPage keepingTarget(DapperSightSettingsPage next) {
        next.target = target;
        return next;
    }

    /** Whether it is time to look at the target again. */
    public boolean wantsTarget() {
        return target != null && System.currentTimeMillis() - lastLiveUpdate >= LIVE_UPDATE_MS;
    }

    /**
     * Follows the target while the page is open: the game goes on, so a creature
     * can lose health or walk away, and its picture may only just be ready.
     * World thread, from the tick.
     *
     * @param info everything about what is under the crosshair now; null keeps
     *             the last target, so the preview never goes empty
     */
    public void showTarget(@Nullable LookAtInfo info) {
        if (info == null || info.equals(target)) return;
        LookAtInfo before = target.limitedTo(draft);
        target = info;
        // Nothing to send when only hidden parts changed, or the preview isn't showing the target.
        if (section == Section.POSITION || !draft.isOn(HudSetting.ENABLED)
                || before.equals(info.limitedTo(draft))) {
            return;
        }
        lastLiveUpdate = System.currentTimeMillis();
        UICommandBuilder ui = new UICommandBuilder();
        renderPreview(ui);
        this.sendUpdate(ui, new UIEventBuilder(), false);
    }

    /** A made-up container that has every kind of block information. */
    private static LookAtInfo exampleBlock() {
        List<Stack> contents = new ArrayList<>();
        addExampleItem(contents, "Rock_Stone", 64);
        addExampleItem(contents, "Soil_Grass", 12);
        addExampleItem(contents, "Ingredient_Bar_Copper", 5);
        return new LookAtInfo("Example Block", existingItem("Rock_Marble"), null, List.of(
                new Line(HudSetting.POSITION_COLOUR, "Position: ", "67, 123, 181"),
                new Line(HudSetting.TIER_COLOUR, "Tier: ", "2"),
                new Line(HudSetting.SOURCE_COLOUR, "Source: ", "Hytale"),
                new Line(HudSetting.CONTENTS_COLOUR, "Contents: ", "3 / 18 slots")), contents);
    }

    private static void addExampleItem(List<Stack> contents, String itemId, int quantity) {
        if (existingItem(itemId) != null) contents.add(new Stack(itemId, quantity));
    }

    /** The item id, or null when this server has no such item. */
    @Nullable
    private static String existingItem(String itemId) {
        return Item.getAssetMap().getAsset(itemId) != null ? itemId : null;
    }

    // ─── Events ──────────────────────────────────────────────────────────

    /** Carries out one click or change. Only the parts of the page it affects are sent back. */
    @Override
    public void handleDataEvent(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store,
                                @Nonnull PageEvent event) {
        if (adminMode && !isAdmin()) return; // Lost the permission while the page was open.
        UICommandBuilder ui = new UICommandBuilder();
        UIEventBuilder events = new UIEventBuilder();
        switch (event.action) {
            case "cancel" -> {
                leave(ref, store);
                return;
            }
            case "apply" -> {
                apply(event);
                leave(ref, store);
                return;
            }
            case "admin" -> {
                if (!adminMode && isAdmin()) open(ref, store, keepingTarget(admin(playerRef, true)));
                return;
            }
            case "tab" -> openSection(ui, event.value);
            case "toggle" -> toggle(ui, events, HudSetting.find(event.value));
            case "restrict" -> restrict(ui, events, HudSetting.find(event.value));
            case "integration" -> integration(ui, events, event.value);
            case "colour_target" -> selectColour(ui, HudSetting.find(event.value));
            case "colour" -> pickColour(ui, event.colour);
            case "colour_reset" -> {
                if (change(selectedColour, defaults().get(selectedColour))) {
                    renderColour(ui);
                    renderPreview(ui);
                }
            }
            case "colour_reset_all" -> {
                editableColours().forEach(colour -> change(colour, defaults().get(colour)));
                renderColour(ui);
                renderPreview(ui);
            }
            case "place" -> place(ui, event.value);
            case "slider" -> slide(ui, HudSetting.find(event.value), event.number);
            case "scale" -> scale(ui, event.value);
            case "reset" -> reset(ui, events);
            default -> { }
        }
        // The client waits for each page update, so an empty one is never sent.
        if (ui.getCommands().length > 0 || events.getEvents().length > 0) {
            this.sendUpdate(ui, events, false);
        }
    }

    /** Changes one value in the draft. Returns false when it isn't permitted or is already that value. */
    private boolean change(HudSetting setting, int value) {
        if (!canEdit(setting)) return false; // Restricted settings keep their saved value (see canEdit).
        HudSettings changed = draft.with(setting, value);
        if (changed.equals(draft)) return false;
        draft = changed;
        return true;
    }

    private void openSection(UICommandBuilder ui, String id) {
        for (Section each : Section.values()) {
            if (!each.id.equals(id) || each == section || !canOpen(each)) continue;
            // Position has its own preview; the other sections share one.
            boolean otherPreview = each == Section.POSITION || section == Section.POSITION;
            section = each;
            renderSection(ui);
            if (otherPreview) renderPreview(ui);
            return;
        }
    }

    private void toggle(UICommandBuilder ui, UIEventBuilder events, @Nullable HudSetting setting) {
        if (setting == null || setting.kind != HudSetting.Kind.TOGGLE
                || setting != HudSetting.ENABLED && !draft.isOn(HudSetting.ENABLED)
                || !change(setting, draft.isOn(setting) ? 0 : 1)) {
            return;
        }
        if (setting == HudSetting.ENABLED) {
            renderSettings(ui, events); // Every other row changes between usable and disabled.
        } else {
            renderToggle(ui, toggleRow(setting), setting);
        }
        renderPreview(ui);
    }

    /**
     * Flips one restriction in the page draft, saved with Apply and dropped on
     * Cancel, like DapperMap's server limits: restrictions are server-wide state,
     * not a server default, and the Display tab's rows are left as they are. The
     * whole list is rebuilt so the flipped row shows its new state and every row
     * is re-bound.
     */
    private void restrict(UICommandBuilder ui, UIEventBuilder events, @Nullable HudSetting setting) {
        // No separate permission check: the admin subtree is gated by the one
        // dappersight.admin node, and handleDataEvent already refuses events from
        // a player who is not an administrator while this admin-mode page is open.
        if (!adminMode || draftRestrictions == null || setting == null || setting.kind != HudSetting.Kind.TOGGLE) {
            return;
        }
        draftRestrictions.put(setting, !draftRestrictions.get(setting));
        renderRestrictions(ui, events);
    }

    /**
     * Flips one integration in the page draft, saved with Apply and dropped on
     * Cancel, like the restrictions: integrations are server-wide state, not a
     * server default. The whole list is rebuilt so the flipped row shows its
     * new state, its description changes with the privacy-lock warning, and
     * every row is re-bound.
     */
    private void integration(UICommandBuilder ui, UIEventBuilder events, @Nullable String id) {
        if (!adminMode || draftIntegrations == null || id == null || !draftIntegrations.containsKey(id)) {
            return;
        }
        draftIntegrations.put(id, !draftIntegrations.get(id));
        renderIntegrations(ui, events);
    }

    private void selectColour(UICommandBuilder ui, @Nullable HudSetting colour) {
        if (colour == null || colour == selectedColour || !editableColours().contains(colour)) return;
        selectedColour = colour;
        renderColour(ui);
    }

    private void pickColour(UICommandBuilder ui, @Nullable Color picked) {
        if (picked == null || !change(selectedColour, DapperSightUtil.rgb(picked))) return;
        ui.set("#ColourHex.Text", draft.hex(selectedColour)); // The picker already shows it.
        renderPreview(ui);
    }

    private void place(UICommandBuilder ui, String rowAndColumn) {
        if (!rowAndColumn.matches("[0-2],[0-2]")) return;
        boolean moved = change(HudSetting.POSITION_Y, PLACES[rowAndColumn.charAt(0) - '0'])
                | change(HudSetting.POSITION_X, PLACES[rowAndColumn.charAt(2) - '0']);
        if (!moved) return;
        renderPosition(ui, true);
        renderPlaces(ui);
        renderPreview(ui);
    }

    private void slide(UICommandBuilder ui, @Nullable HudSetting axis, @Nullable Integer percent) {
        if (axis == null || axis.kind != HudSetting.Kind.PERCENT || percent == null) return;
        int before = nearestPlace(draft.get(axis));
        if (!change(axis, percent)) return;
        renderPosition(ui, false);
        if (nearestPlace(draft.get(axis)) != before) renderPlaces(ui);
        renderPreview(ui);
    }

    /** The Interface Scale dropdown: the chosen stop goes into the draft, and the preview resizes. */
    private void scale(UICommandBuilder ui, @Nullable String value) {
        if (value == null || !mayChange(HudSetting.SCALE_PERCENT) || !draft.isOn(HudSetting.ENABLED)) return;
        int stop;
        try {
            stop = HudSetting.nearestScaleStop(Integer.parseInt(value.trim()));
        } catch (NumberFormatException notANumber) {
            return;
        }
        if (!change(HudSetting.SCALE_PERCENT, stop)) return;
        // The row always sits right after the main switch, so its selector is fixed.
        ui.set("#DisplayList[1] #ValueDropdown.Value", Integer.toString(stop)); // It already shows it.
        renderPreview(ui);
    }

    /** Puts the draft back to its defaults, except for settings this player may not change. */
    private void reset(UICommandBuilder ui, UIEventBuilder events) {
        if (!mayReset()) return;
        for (HudSetting setting : HudSetting.values()) change(setting, defaults().get(setting));
        renderSettings(ui, events);
        renderSection(ui);
        renderColour(ui);
        renderPosition(ui, true);
        renderPlaces(ui);
        renderPreview(ui);
    }

    /**
     * Saves the draft. The HUD picks up new settings by itself on the next tick.
     * Only permitted settings are copied over the saved ones, so a permission
     * taken away while the page was open is respected.
     */
    private void apply(PageEvent event) {
        if (draft.isOn(HudSetting.ENABLED)) {
            if (event.x != null) change(HudSetting.POSITION_X, event.x);
            if (event.y != null) change(HudSetting.POSITION_Y, event.y);
            if (event.colour != null) change(selectedColour, DapperSightUtil.rgb(event.colour));
        }
        // Starts from everything the player chose, so choices they may not change now
        // stay saved. Restricted settings are skipped for the same reason: the draft
        // holds their forced-off value, and copying it would destroy the saved choice.
        HudSettings result = adminMode ? saved() : DapperSight.settings().get(playerRef.getUuid());
        for (HudSetting setting : HudSetting.values()) {
            if (canEdit(setting)) result = result.with(setting, draft.get(setting));
        }
        if (adminMode) {
            DapperSight.settings().saveServerDefaults(result);
            saveRestrictions();
            saveIntegrations();
        } else {
            DapperSight.settings().save(playerRef.getUuid(), result);
        }
    }

    /**
     * Saves the restriction draft, one store update per switch that actually
     * changed, so untouched restrictions cause no file write — DapperMap's
     * saveLimitsIfChanged, for the seven locks.
     */
    private void saveRestrictions() {
        if (draftRestrictions == null) return;
        for (HudSetting setting : HudSetting.TOGGLES) {
            boolean wanted = draftRestrictions.get(setting);
            if (wanted != DapperSight.settings().restricted(setting)) {
                DapperSight.settings().setRestricted(setting, wanted);
            }
        }
    }

    /**
     * Saves the integration draft, one write per switch that actually changed,
     * so untouched integrations cause no file write — as with the restrictions.
     * setEnabled clears the claims cache, so the next look-up obeys the change;
     * Reset does not touch integrations, like the restrictions.
     */
    private void saveIntegrations() {
        if (draftIntegrations == null) return;
        for (Map.Entry<String, Boolean> entry : draftIntegrations.entrySet()) {
            if (entry.getValue() != IntegrationConfig.isEnabled(entry.getKey())) {
                IntegrationConfig.setEnabled(entry.getKey(), entry.getValue());
            }
        }
    }

    /** Closes the page, going back to the player's own page when this one was opened from there. */
    private void leave(Ref<EntityStore> ref, Store<EntityStore> store) {
        if (returnToPlayerPage) {
            open(ref, store, keepingTarget(player(playerRef)));
            return;
        }
        Player player = store.getComponent(ref, Player.getComponentType());
        if (player != null) player.getPageManager().setPage(ref, store, Page.None);
    }

    private static void open(Ref<EntityStore> ref, Store<EntityStore> store, DapperSightSettingsPage page) {
        Player player = store.getComponent(ref, Player.getComponentType());
        if (player != null) player.getPageManager().openCustomPage(ref, store, page);
    }

    /** What the client sends for a click or change. Keys starting with "@" hold a control's current value. */
    public static final class PageEvent {

        public static final BuilderCodec<PageEvent> CODEC = BuilderCodec.builder(PageEvent.class, PageEvent::new)
                .append(new KeyedCodec<>("Action", Codec.STRING, true),
                        (event, value) -> event.action = value, event -> event.action).add()
                .append(new KeyedCodec<>("Value", Codec.STRING, true),
                        (event, value) -> event.value = value, event -> event.value).add()
                .append(new KeyedCodec<>("@Value", Codec.STRING, true),
                        (event, value) -> event.value = value, event -> null).add()
                .append(new KeyedCodec<>("@Number", Codec.INTEGER, true),
                        (event, value) -> event.number = value, event -> event.number).add()
                .append(new KeyedCodec<>("@X", Codec.INTEGER, true),
                        (event, value) -> event.x = value, event -> event.x).add()
                .append(new KeyedCodec<>("@Y", Codec.INTEGER, true),
                        (event, value) -> event.y = value, event -> event.y).add()
                .append(new KeyedCodec<>("@Colour", new ColorCodec(), true),
                        (event, value) -> event.colour = value, event -> event.colour).add()
                .build();

        private String action = "";
        private String value = "";
        private Integer number;
        private Integer x;
        private Integer y;
        private Color colour;
    }
}
