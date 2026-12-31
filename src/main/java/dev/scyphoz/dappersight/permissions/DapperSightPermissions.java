package dev.scyphoz.dappersight.permissions;

import com.hypixel.hytale.server.core.permissions.PermissionQuery;
import com.hypixel.hytale.server.core.permissions.PermissionsModule;
import com.hypixel.hytale.server.core.permissions.provider.HytalePermissionsProvider;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import dev.scyphoz.dappersight.config.HudSetting;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * DapperSight's permission nodes, in two branches that share no prefix beyond
 * {@code dappersight}, so a grant aimed at one never reaches the other:
 *
 * <ul>
 *   <li>{@code dappersight.command.<path>}: one node per setting, plus
 *       {@code settings} (the page) and {@code reset}. Every player has them by
 *       default, except those in {@link #ADMIN_ONLY}, and an administrator can deny
 *       any one, e.g. {@code -dappersight.command.display.health}.</li>
 *   <li>{@code dappersight.admin}: the server defaults. Administrators only.</li>
 * </ul>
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

    /** View and change the server defaults. */
    public static final PermissionQuery ADMIN = PermissionQuery.of("dappersight.admin");

    /**
     * Switch integrations (other mods DapperSight may read from) on or off for
     * the whole server. Administrators only: one server-wide setting about
     * another mod's data is not something every player should decide.
     */
    public static final PermissionQuery INTEGRATIONS = PermissionQuery.of("dappersight.admin.integrations");

    /**
     * Settings only administrators may change unless the server grants the node to
     * others. Container contents would let players look into each other's chests.
     */
    private static final Set<HudSetting> ADMIN_ONLY = EnumSet.of(HudSetting.SHOW_CONTENTS);

    private static final Map<HudSetting, PermissionQuery> BY_SETTING = new EnumMap<>(HudSetting.class);

    static {
        for (HudSetting setting : HudSetting.values()) {
            BY_SETTING.put(setting, PermissionQuery.of(COMMAND_ROOT + setting.permission));
        }
    }

    private DapperSightPermissions() {
    }

    /** The node that guards changing a setting. */
    public static PermissionQuery of(HudSetting setting) {
        return BY_SETTING.get(setting);
    }

    /** Whether a player may change a setting for themselves. */
    public static boolean mayChange(PlayerRef player, HudSetting setting) {
        return player.hasPermission(of(setting));
    }

    /**
     * Registers every node with its default group. Must run during plugin setup:
     * Hytale applies default-group grants once, afterwards.
     */
    public static void register() {
        PermissionsModule.registerPermission(ADMIN.getId(), HytalePermissionsProvider.GROUP_ADMIN);
        PermissionsModule.registerPermission(INTEGRATIONS.getId(), HytalePermissionsProvider.GROUP_ADMIN);
        PermissionsModule.registerPermission(SETTINGS.getId(), HytalePermissionsProvider.DEFAULT_GROUP);
        PermissionsModule.registerPermission(RESET.getId(), HytalePermissionsProvider.DEFAULT_GROUP);
        BY_SETTING.forEach((setting, node) -> PermissionsModule.registerPermission(node.getId(),
                ADMIN_ONLY.contains(setting) ? HytalePermissionsProvider.GROUP_ADMIN
                        : HytalePermissionsProvider.DEFAULT_GROUP));
    }
}
