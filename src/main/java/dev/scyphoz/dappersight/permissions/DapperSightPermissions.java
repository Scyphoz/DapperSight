package dev.scyphoz.dappersight.permissions;

import com.hypixel.hytale.server.core.permissions.PermissionQuery;
import com.hypixel.hytale.server.core.permissions.PermissionsModule;
import com.hypixel.hytale.server.core.permissions.provider.HytalePermissionsProvider;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import dev.scyphoz.dappersight.config.HudSetting;
import dev.scyphoz.dappersight.config.HudSettings;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * DapperSight's permission nodes, in two branches that share no prefix beyond
 * {@code dappersight}, so a grant aimed at one never reaches the other:
 *
 * <ul>
 *   <li>{@code dappersight.command.<path>}: one node per setting, plus
 *       {@code settings} (the page) and {@code reset}. Every player has them by
 *       default, except those in {@link #ADMIN_ONLY}, and an administrator can deny
 *       any one, e.g. {@code -dappersight.command.display.health}. Each node is named
 *       after the setting it guards — the same path {@link HudSetting#permission} holds,
 *       which for most settings is also its command path — so
 *       {@code dappersight.command.<tab>.*} covers a whole tab. The HUD switch keeps its
 *       historic {@code toggle} node (as 1.1.0 shipped it and as DapperMap's main switch
 *       does), even though its commands are {@code /dappersight on} and {@code off}.</li>
 *   <li>{@code dappersight.admin}: the whole administrator subtree — the server
 *       defaults page, the integrations switch and the server-wide restrictions.
 *       One node gates it all, as DapperMap's admin tree does, so there are no
 *       separate per-control admin nodes. Administrators only.</li>
 * </ul>
 *
 * <p>The {@link #SETTING_NODES} table is the one place the nodes live; the settings
 * page, the commands and {@link #merge} all read it, so a node can't drift between
 * them. To add a setting: give it a {@link HudSetting} (with its permission path) and
 * a row here. {@link #register} checks at start-up that every setting has a node, so
 * a missing one fails at start-up rather than in play.
 *
 * <p>Don't use {@code AbstractCommand.setPermissionGroups(...)} for this: it
 * skips the node check, so explicit denies would be ignored.
 */
public final class DapperSightPermissions {

    private static final String COMMAND_ROOT = "dappersight.command.";

    /** Open the settings page. */
    public static final PermissionQuery SETTINGS = PermissionQuery.of(COMMAND_ROOT + "settings");

    /** Put settings back to the server defaults. */
    public static final PermissionQuery RESET = PermissionQuery.of(COMMAND_ROOT + "reset");

    /**
     * The single node for the whole administrator subtree: the server defaults
     * page, the integrations switch and the server-wide restrictions. Like
     * DapperMap's admin tree, one node gates every admin command, so there are no
     * separate per-control admin nodes. Administrators only.
     */
    public static final PermissionQuery ADMIN = PermissionQuery.of("dappersight.admin");

    /**
     * Settings only administrators may change unless the server grants the node to
     * others. Container contents would let players look into each other's chests.
     */
    private static final Set<HudSetting> ADMIN_ONLY = EnumSet.of(HudSetting.SHOW_CONTENTS);

    /** One setting node: its path below {@code dappersight.command}, and the settings it guards. */
    private record Node(String path, HudSetting[] settings) { }

    /** Every node that guards a setting, in settings-page order. */
    private static final List<Node> SETTING_NODES = new ArrayList<>();
    /** Node path -> query, built once (avoids string building per check). */
    private static final Map<String, PermissionQuery> BY_PATH = new java.util.HashMap<>();
    /** Every player node path (settings plus the utility commands), for registration. */
    private static final Set<String> ALL_PATHS;

    static {
        // Root-level: the HUD switch (/dappersight on, off). The node keeps its historic
        // "toggle" name — HudSetting.ENABLED.permission — the name 1.1.0 shipped and the
        // one DapperMap uses for its main switch (dappermap.command.toggle). The table
        // must use the permission path, never a fresh name, or register() fails at start-up.
        node("toggle", HudSetting.ENABLED);
        // Display tab: one node per piece of information.
        node("display.icon", HudSetting.SHOW_ICON);
        node("display.health", HudSetting.SHOW_HEALTH);
        node("display.position", HudSetting.SHOW_POSITION);
        node("display.tier", HudSetting.SHOW_TIER);
        node("display.source", HudSetting.SHOW_SOURCE);
        node("display.contents", HudSetting.SHOW_CONTENTS);
        node("display.dropped", HudSetting.SHOW_DROPPED);
        // Interface Scale also sits under the display prefix, its row living on the
        // Display tab. Position has both axes behind one node.
        node("display.scale", HudSetting.SCALE_PERCENT);
        node("position", HudSetting.POSITION_X, HudSetting.POSITION_Y);
        // Colours: one node per colour, copying only that colour.
        for (HudSetting colour : HudSetting.COLOURS) {
            node("colours." + colour.colourName(), colour);
        }
        Set<String> all = new LinkedHashSet<>();
        for (Node node : SETTING_NODES) all.add(node.path());
        Collections.addAll(all, "settings", "reset");
        ALL_PATHS = Collections.unmodifiableSet(all);
    }

    /** Adds a node for the given settings and records its query. */
    private static void node(String path, HudSetting... settings) {
        SETTING_NODES.add(new Node(path, settings));
        // COMMAND_ROOT already ends in a dot; adding another here would build
        // "dappersight.command..display.icon", a node no grant can ever match.
        BY_PATH.put(path, PermissionQuery.of(COMMAND_ROOT + path));
    }

    private DapperSightPermissions() {
    }

    /** Every player node path, setting and utility nodes alike (registered once at start-up). */
    public static Set<String> allPaths() {
        return ALL_PATHS;
    }

    /** True when {@code path} is one of DapperSight's player nodes. */
    public static boolean isNode(String path) {
        return ALL_PATHS.contains(path);
    }

    /**
     * Query for one node path, e.g. {@code query("display.icon")}. Only paths in
     * {@link #SETTING_NODES} (plus {@code settings} and {@code reset}) exist; anything
     * else is a programming error and throws, so a typo can never leave a command
     * checking a node nobody can be granted.
     */
    public static PermissionQuery query(String path) {
        PermissionQuery query = BY_PATH.get(path);
        if (query == null) throw new IllegalArgumentException("Unknown DapperSight permission node: " + path);
        return query;
    }

    /** The node that guards changing a setting. */
    public static PermissionQuery of(HudSetting setting) {
        return query(setting.permission);
    }

    /** Whether a player may change a setting for themselves. */
    public static boolean mayChange(PlayerRef player, HudSetting setting) {
        return player.hasPermission(of(setting));
    }

    /** Whether a setting is one only administrators may change unless the node is granted (container contents). */
    public static boolean isAdminOnly(HudSetting setting) {
        return ADMIN_ONLY.contains(setting);
    }

    /** Permission check for a real player against the player command tree. */
    public static Predicate<String> forPlayer(PlayerRef player) {
        return path -> path == null || player.hasPermission(query(path));
    }

    /** True when at least one colour may be changed (opens the Colours tab and editor). */
    public static boolean anyColour(Predicate<String> allowed) {
        for (HudSetting colour : HudSetting.COLOURS) {
            if (allowed.test("colours." + colour.colourName())) return true;
        }
        return false;
    }

    /** True when every setting may be edited, i.e. a full reset may drop the player override. */
    public static boolean hasAll(Predicate<String> allowed) {
        for (Node node : SETTING_NODES) {
            if (!allowed.test(node.path())) return false;
        }
        return true;
    }

    /**
     * Copies into {@code target} only the values from {@code source} that {@code allowed}
     * permits, then clamps. Denied settings keep the target's current value, so a
     * permission taken away while a page was open is respected and a saved choice
     * survives until the node returns. Mirrors DapperMap's {@code SettingPermissions.merge}.
     */
    public static HudSettings merge(Predicate<String> allowed, HudSettings target, HudSettings source) {
        HudSettings result = target;
        for (Node node : SETTING_NODES) {
            if (allowed.test(node.path())) {
                for (HudSetting setting : node.settings()) {
                    result = result.with(setting, source.get(setting));
                }
            }
        }
        return result; // with() clamps each value, so the result is normalised.
    }

    /**
     * Registers every node with its default group. Must run during plugin setup:
     * Hytale applies default-group grants once, afterwards. Also checks that every
     * setting has a node, so a missing one fails here at start-up, not in play.
     */
    public static void register() {
        for (HudSetting setting : HudSetting.values()) {
            if (!isNode(setting.permission)) {
                throw new IllegalStateException("DapperSight setting " + setting.name()
                        + " (node " + setting.permission + ") has no entry in the permission table");
            }
        }
        PermissionsModule.registerPermission(ADMIN.getId(), HytalePermissionsProvider.GROUP_ADMIN);
        PermissionsModule.registerPermission(SETTINGS.getId(), HytalePermissionsProvider.DEFAULT_GROUP);
        PermissionsModule.registerPermission(RESET.getId(), HytalePermissionsProvider.DEFAULT_GROUP);
        BY_PATH.forEach((path, node) -> PermissionsModule.registerPermission(node.getId(),
                groupFor(path)));
    }

    /** The default group a node is registered with: administrators for admin-only settings, everyone else. */
    private static String groupFor(String path) {
        for (Node node : SETTING_NODES) {
            if (node.path().equals(path)) {
                for (HudSetting setting : node.settings()) {
                    if (isAdminOnly(setting)) return HytalePermissionsProvider.GROUP_ADMIN;
                }
            }
        }
        return HytalePermissionsProvider.DEFAULT_GROUP;
    }
}