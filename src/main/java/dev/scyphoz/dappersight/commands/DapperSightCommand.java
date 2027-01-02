package dev.scyphoz.dappersight.commands;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.AbstractCommand;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.CommandSender;
import com.hypixel.hytale.server.core.command.system.arguments.system.RequiredArg;
import com.hypixel.hytale.server.core.command.system.arguments.types.ArgTypes;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractPlayerCommand;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.scyphoz.dappersight.DapperSight;
import dev.scyphoz.dappersight.config.HudSetting;
import dev.scyphoz.dappersight.config.IntegrationConfig;
import dev.scyphoz.dappersight.config.HudSettings;
import dev.scyphoz.dappersight.integration.ClaimsIntegration;
import dev.scyphoz.dappersight.pages.DapperSightSettingsPage;
import dev.scyphoz.dappersight.permissions.DapperSightPermissions;
import dev.scyphoz.dappersight.util.DapperSightUtil;

import javax.annotation.Nonnull;
import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * Command tree for DapperSight. Registered as "/dappersight" with alias "/ds".
 *
 * <p>Sub-commands:
 * <ul>
 *   <li>{@code /dappersight} — shows current status</li>
 *   <li>{@code /dappersight on|off} — switch your own HUD on or off</li>
 *   <li>{@code /dappersight settings} — opens the settings page</li>
 *   <li>{@code /dappersight colour <target> <#hex>} — change a colour directly</li>
 *   <li>{@code /dappersight scale <percent>} — change the interface scale</li>
 *   <li>{@code /dappersight admin} — opens the server defaults page (administrators)</li>
 *   <li>{@code /dappersight admin integration <id> <on|off>} — switches an integration</li>
 *   <li>{@code /dappersight admin restrict <setting> <on|off>} — locks a toggle setting
 *       off server-wide</li>
 * </ul>
 *
 * Changes show on the HUD by themselves: it notices new settings on the next tick.
 */
public class DapperSightCommand extends AbstractPlayerCommand {

    /** "title|health|...": the names accepted by the colour command. */
    private static final String COLOUR_NAMES = HudSetting.COLOURS.stream()
            .map(HudSetting::colourName).collect(Collectors.joining("|"));

    /** "enabled|show-icon|...": the keys accepted by the restrict command, one per toggle. */
    private static final String TOGGLE_KEYS = HudSetting.TOGGLES.stream()
            .map(setting -> setting.key).collect(Collectors.joining("|"));

    public DapperSightCommand(String name, String description) {
        super(name, description);
        this.addAliases("ds"); // Short alias.

        // The bare command only reports status. Each sub-command checks its own node.
        this.requireNoPermission();

        // Register sub-commands. The administrator controls live under "admin"
        // (its own dispatch command), as in DapperMap, not at the root.
        this.addSubCommand(new ToggleCommand("on", "Show your DapperSight HUD.", true));
        this.addSubCommand(new ToggleCommand("off", "Hide your DapperSight HUD.", false));
        this.addSubCommand(new PageCommand("settings", "Open the DapperSight settings page."));
        this.addSubCommand(new AdminCommand());
        this.addSubCommand(new ColourCommand());
        this.addSubCommand(new ScaleCommand());
    }

    /**
     * Bare /dappersight: shows whether the HUD is on and lists the commands.
     */
    @Override
    protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store,
                           @Nonnull Ref<EntityStore> ref, @Nonnull PlayerRef playerRef, @Nonnull World world) {
        boolean on = DapperSight.settings().allowed(playerRef).isOn(HudSetting.ENABLED);
        context.sendMessage(Message.raw("DapperSight is " + (on ? "on." : "off.")));
        // The admin controls (integrations, restrictions) sit under "admin" now, so
        // they are listed there, behind the one admin node.
        context.sendMessage(Message.raw("Commands: on | off | settings | colour <" + COLOUR_NAMES + "> <#RRGGBB>"
                + " | scale <75-160>"
                + (playerRef.hasPermission(DapperSightPermissions.ADMIN)
                        // Sorted, like the list and error message below: a Set's order is
                        // not stable between restarts, and the help text should not flicker.
                        ? " | admin | admin integration <"
                                + IntegrationConfig.SUPPORTED.stream().sorted().collect(Collectors.joining("|"))
                                + "> <on|off> | admin restrict <" + TOGGLE_KEYS + "> <on|off>"
                        : "")));
    }

    /** Changes one of the player's own settings and saves it. */
    private static void change(PlayerRef playerRef, HudSetting setting, int value) {
        HudSettings current = DapperSight.settings().get(playerRef.getUuid());
        DapperSight.settings().save(playerRef.getUuid(), current.with(setting, value));
    }

    // ─── Sub-commands ────────────────────────────────────────────────────

    /** /dappersight on|off — switches the HUD on or off for this player. */
    private static class ToggleCommand extends AbstractPlayerCommand {

        private final boolean on;

        ToggleCommand(String name, String description, boolean on) {
            super(name, description);
            this.on = on;
            this.requirePermission(DapperSightPermissions.of(HudSetting.ENABLED));
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store,
                               @Nonnull Ref<EntityStore> ref, @Nonnull PlayerRef playerRef, @Nonnull World world) {
            // A server restriction forces the HUD off for everyone, so the switch answers
            // with the reason instead of saving a value that cannot apply.
            if (on && DapperSight.settings().restricted(HudSetting.ENABLED)) {
                context.sendMessage(Message.raw("The DapperSight HUD is locked off server-wide."));
                return;
            }
            change(playerRef, HudSetting.ENABLED, on ? 1 : 0);
            context.sendMessage(Message.raw("DapperSight is " + (on ? "on." : "off.")));
        }
    }

    /** /dappersight settings — opens the player's own settings page. */
    private static class PageCommand extends AbstractPlayerCommand {

        PageCommand(String name, String description) {
            super(name, description);
            this.requirePermission(DapperSightPermissions.SETTINGS);
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store,
                               @Nonnull Ref<EntityStore> ref, @Nonnull PlayerRef playerRef, @Nonnull World world) {
            Player player = store.getComponent(ref, Player.getComponentType());
            if (player == null) {
                context.sendMessage(Message.raw("Could not open the settings page."));
                return;
            }
            player.getPageManager().openCustomPage(ref, store, DapperSightSettingsPage.player(playerRef));
        }
    }

    /**
     * /dappersight admin — the administrator dispatch, as in DapperMap. Bare, it
     * opens the server defaults page; its sub-commands switch server-wide state
     * (integrations and restrictions). Gated on the single {@code dappersight.admin}
     * node, which covers the whole subtree.
     *
     * <p>No own-node-only {@code hasPermission} override is needed here, unlike
     * DapperMap's GatedCommand. Hytale's default check recurses up the command tree
     * and re-checks every parent's node, but in this subtree every command is gated
     * by the same {@code dappersight.admin} node and the root command requires none,
     * so an administrator passes every ancestor check. DapperMap needed the override
     * because its root required {@code toggle} and its group commands had {@code help}
     * nodes, which the recursion would pull in as unintended dependencies.
     */
    private static class AdminCommand extends AbstractPlayerCommand {

        AdminCommand() {
            super("admin", "Open the DapperSight server defaults page.");
            this.requirePermission(DapperSightPermissions.ADMIN);
            this.addSubCommand(new IntegrationCommand());
            this.addSubCommand(new RestrictCommand());
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store,
                               @Nonnull Ref<EntityStore> ref, @Nonnull PlayerRef playerRef, @Nonnull World world) {
            Player player = store.getComponent(ref, Player.getComponentType());
            if (player == null) {
                context.sendMessage(Message.raw("Could not open the settings page."));
                return;
            }
            player.getPageManager().openCustomPage(ref, store, DapperSightSettingsPage.admin(playerRef, false));
        }
    }

    /**
     * /dappersight colour [target] [hex] — changes a HUD colour directly.
     *
     * Uses trailing-argument parsing (DapperMap pattern) instead of typed RequiredArgs,
     * because Hytale's argument parser can strip or misinterpret '#' in hex values like
     * #FFFFFF. The raw input string is split manually after the command name.
     */
    private static class ColourCommand extends AbstractPlayerCommand {

        ColourCommand() {
            super("colour", "Change a DapperSight HUD colour.");
            this.requireNoPermission(); // Checked below: one node per colour.
            // Allow extra arguments so we get the raw "#RRGGBB" without parsing issues.
            this.setAllowsExtraArguments(true);
        }

        /** Usable with any one colour's node; the chosen colour's own node is checked when it runs. */
        @Override
        public boolean hasPermission(@Nonnull CommandSender sender) {
            return HudSetting.COLOURS.stream()
                    .anyMatch(colour -> sender.hasPermission(DapperSightPermissions.of(colour)));
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store,
                               @Nonnull Ref<EntityStore> ref, @Nonnull PlayerRef playerRef, @Nonnull World world) {
            // Extract arguments after "/dappersight colour" from the raw input.
            String args = trailingArguments(context, this);
            if (args.isBlank()) {
                context.sendMessage(Message.raw("Usage: /dappersight colour <" + COLOUR_NAMES + "> <#RRGGBB>"));
                return;
            }

            // Split into target and hex value.
            String[] parts = args.trim().split("\\s+", 2);
            String target = parts[0].toLowerCase(Locale.ROOT);
            HudSetting colour = HudSetting.findColour(target);
            if (colour == null) {
                context.sendMessage(Message.raw("Unknown colour. Use one of: " + COLOUR_NAMES.replace("|", ", ") + "."));
                return;
            }
            if (!DapperSightPermissions.mayChange(playerRef, colour)) {
                context.sendMessage(Message.raw("You do not have permission to change that colour."));
                return;
            }
            int rgb = DapperSightUtil.parseHex(parts.length > 1 ? parts[1].trim() : "");
            if (rgb < 0) {
                context.sendMessage(Message.raw("Invalid colour format. Use #RRGGBB (e.g. #FF00AA)."));
                return;
            }

            change(playerRef, colour, rgb);
            context.sendMessage(Message.raw("DapperSight " + target + " colour set to " + DapperSightUtil.toHex(rgb) + "."));
        }
    }

    /** /dappersight scale <percent> — changes the Interface Scale to the nearest stop. */
    private static class ScaleCommand extends AbstractPlayerCommand {

        private final RequiredArg<Integer> percent;

        ScaleCommand() {
            super("scale", "Change the size of the DapperSight HUD.");
            this.requirePermission(DapperSightPermissions.of(HudSetting.SCALE_PERCENT));
            this.percent = this.withRequiredArg("percent", HudSetting.SCALE_STOPS[0] + "-" + HudSetting.SCALE_STOPS[HudSetting.SCALE_STOPS.length - 1], ArgTypes.INTEGER);
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store,
                               @Nonnull Ref<EntityStore> ref, @Nonnull PlayerRef playerRef, @Nonnull World world) {
            // Hytale's parser hands over the typed argument, so nothing has to be split
            // out of the raw input the way the colour command does.
            int value = this.percent.get(context);
            if (value < HudSetting.SCALE_STOPS[0] || value > HudSetting.SCALE_STOPS[HudSetting.SCALE_STOPS.length - 1]) {
                context.sendMessage(Message.raw("Scale must be between " + HudSetting.SCALE_STOPS[0]
                        + " and " + HudSetting.SCALE_STOPS[HudSetting.SCALE_STOPS.length - 1] + "."));
                return;
            }
            // The nearest stop is saved, so the page, the command and the saved file agree.
            int stop = HudSetting.nearestScaleStop(value);
            change(playerRef, HudSetting.SCALE_PERCENT, stop);
            context.sendMessage(Message.raw("DapperSight interface scale set to " + stop + "."));
        }
    }

    /**
     * /dappersight admin integration <id> <on|off> — switches an integration for
     * the whole server. Bare, it lists the integrations and their state, so an
     * administrator can see what exists before changing anything.
     */
    private static class IntegrationCommand extends AbstractPlayerCommand {

        IntegrationCommand() {
            super("integration", "Switch a DapperSight integration on or off.");
            this.requirePermission(DapperSightPermissions.ADMIN);
            // No typed arguments are declared, so the parser would reject any input
            // beyond the bare command ("expected 0 parameters"). Allowing extra
            // arguments lets the bare list and the two-token switch through, and the
            // raw input is parsed below, as the colour command does.
            this.setAllowsExtraArguments(true);
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store,
                               @Nonnull Ref<EntityStore> ref, @Nonnull PlayerRef playerRef, @Nonnull World world) {
            String[] parts = Arrays.stream(context.getInputString().trim().split("\\s+"))
                    .skip(this.countParents() + 1L)
                    .map(part -> part.toLowerCase(Locale.ROOT))
                    .toArray(String[]::new);
            if (parts.length == 0) {
                context.sendMessage(Message.raw("Integrations (server-wide):"));
                for (String id : IntegrationConfig.SUPPORTED.stream().sorted().toList()) {
                    context.sendMessage(Message.raw("  " + id + ": "
                            + (IntegrationConfig.isEnabled(id) ? "on" : "off")));
                }
                // The contents privacy lock is not obvious from the on/off states
                // alone: an installed mod whose integration is off, or whose API
                // could not be read, hides container contents for everyone.
                if (ClaimsIntegration.contentsLockedOff()) {
                    context.sendMessage(Message.raw("Note: an installed claims mod's gating is off or unreadable,"
                            + " so container contents are hidden for every player."));
                }
                context.sendMessage(Message.raw("Use /dappersight admin integration <id> <on|off> to change one."));
                return;
            }
            if (parts.length < 2) {
                context.sendMessage(Message.raw("Usage: /dappersight admin integration <id> <on|off>"));
                return;
            }
            if (!IntegrationConfig.SUPPORTED.contains(parts[0])) {
                context.sendMessage(Message.raw("Unknown integration. Use one of: "
                        + String.join(", ", IntegrationConfig.SUPPORTED.stream().sorted().toList()) + "."));
                return;
            }
            Boolean enabled = switch (parts[1]) {
                case "on" -> Boolean.TRUE;
                case "off" -> Boolean.FALSE;
                default -> null;
            };
            if (enabled == null) {
                context.sendMessage(Message.raw("Use on or off."));
                return;
            }
            IntegrationConfig.setEnabled(parts[0], enabled);
            context.sendMessage(Message.raw("DapperSight " + parts[0] + " integration is "
                    + (enabled ? "on." : "off.")));
            // Switching an installed mod's integration off engages the contents
            // privacy lock, so the administrator is told the consequence rather
            // than left to find hidden contents a mystery.
            if (!enabled && ClaimsIntegration.installed(parts[0])) {
                context.sendMessage(Message.raw("Note: " + parts[0] + " is installed on this server,"
                        + " so container contents are now hidden for everyone until you switch it back on."));
            }
        }
    }

    /**
     * /dappersight admin restrict [<setting> <on|off>] — locks a toggle setting off
     * for the whole server, whatever a player's permissions (the admin page's
     * Restrictions tab switches the same settings). Bare, it lists the toggle
     * settings and their state, so an administrator can see what exists
     * before changing anything.
     */
    private static class RestrictCommand extends AbstractPlayerCommand {

        RestrictCommand() {
            super("restrict", "Lock a DapperSight setting off for the whole server.");
            this.requirePermission(DapperSightPermissions.ADMIN);
            // As the integration command: no typed arguments are declared, so the raw
            // input carries the bare list and the two-token switch (see above).
            this.setAllowsExtraArguments(true);
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store,
                               @Nonnull Ref<EntityStore> ref, @Nonnull PlayerRef playerRef, @Nonnull World world) {
            String[] parts = Arrays.stream(context.getInputString().trim().split("\\s+"))
                    .skip(this.countParents() + 1L)
                    .map(part -> part.toLowerCase(Locale.ROOT))
                    .toArray(String[]::new);
            if (parts.length == 0) {
                context.sendMessage(Message.raw("Server restrictions (RESTRICTED = locked off for everyone):"));
                for (HudSetting setting : HudSetting.TOGGLES) {
                    context.sendMessage(Message.raw("  " + setting.key + ": "
                            + (DapperSight.settings().restricted(setting) ? "RESTRICTED" : "AVAILABLE")));
                }
                context.sendMessage(Message.raw("Use /dappersight admin restrict <setting> <on|off> to change one."));
                return;
            }
            if (parts.length < 2) {
                context.sendMessage(Message.raw("Usage: /dappersight admin restrict <setting> <on|off>"));
                return;
            }
            HudSetting setting = HudSetting.find(parts[0]);
            if (setting == null || setting.kind != HudSetting.Kind.TOGGLE) {
                context.sendMessage(Message.raw("Unknown setting. Use one of: " + TOGGLE_KEYS.replace("|", ", ") + "."));
                return;
            }
            Boolean on = switch (parts[1]) {
                case "on" -> Boolean.TRUE;
                case "off" -> Boolean.FALSE;
                default -> null;
            };
            if (on == null) {
                context.sendMessage(Message.raw("Use on or off."));
                return;
            }
            DapperSight.settings().setRestricted(setting, on);
            context.sendMessage(Message.raw("DapperSight " + setting.key + " is "
                    + (on ? "RESTRICTED." : "AVAILABLE.")));
        }
    }

    /**
     * Extracts arguments after the command name from the raw input string.
     * Follows DapperMap's pattern: skips the command path tokens and returns
     * everything remaining as a single string.
     */
    private static String trailingArguments(CommandContext context, AbstractCommand command) {
        String input = context.getInputString();
        if (input == null) return "";
        input = input.trim();
        if (input.startsWith("/")) input = input.substring(1);
        String[] tokens = input.split("\\s+");
        // Skip: "dappersight" + "colour" = 2 tokens (command path depth).
        int skip = command.countParents() + 1;
        if (tokens.length <= skip) return "";
        return String.join(" ", Arrays.copyOfRange(tokens, skip, tokens.length));
    }
}
