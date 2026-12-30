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
import dev.scyphoz.dappersight.config.HudSettings;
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
 * </ul>
 *
 * Changes show on the HUD by themselves: it notices new settings on the next tick.
 */
public class DapperSightCommand extends AbstractPlayerCommand {

    /** "title|health|...": the names accepted by the colour command. */
    private static final String COLOUR_NAMES = HudSetting.COLOURS.stream()
            .map(HudSetting::colourName).collect(Collectors.joining("|"));

    public DapperSightCommand(String name, String description) {
        super(name, description);
        this.addAliases("ds"); // Short alias.

        // The bare command only reports status. Each sub-command checks its own node.
        this.requireNoPermission();

        // Register sub-commands.
        this.addSubCommand(new ToggleCommand("on", "Show your DapperSight HUD.", true));
        this.addSubCommand(new ToggleCommand("off", "Hide your DapperSight HUD.", false));
        this.addSubCommand(new PageCommand("settings", "Open the DapperSight settings page.", false));
        this.addSubCommand(new PageCommand("admin", "Open the DapperSight server defaults page.", true));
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
        context.sendMessage(Message.raw("Commands: on | off | settings | colour <" + COLOUR_NAMES + "> <#RRGGBB>"
                + " | scale <75-160>" + (playerRef.hasPermission(DapperSightPermissions.ADMIN) ? " | admin" : "")));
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
            change(playerRef, HudSetting.ENABLED, on ? 1 : 0);
            context.sendMessage(Message.raw("DapperSight is " + (on ? "on." : "off.")));
        }
    }

    /** /dappersight settings and /dappersight admin — open the settings page for either use. */
    private static class PageCommand extends AbstractPlayerCommand {

        private final boolean admin;

        PageCommand(String name, String description, boolean admin) {
            super(name, description);
            this.admin = admin;
            this.requirePermission(admin ? DapperSightPermissions.ADMIN : DapperSightPermissions.SETTINGS);
        }

        @Override
        protected void execute(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store,
                               @Nonnull Ref<EntityStore> ref, @Nonnull PlayerRef playerRef, @Nonnull World world) {
            Player player = store.getComponent(ref, Player.getComponentType());
            if (player == null) {
                context.sendMessage(Message.raw("Could not open the settings page."));
                return;
            }
            player.getPageManager().openCustomPage(ref, store, admin
                    ? DapperSightSettingsPage.admin(playerRef, false) : DapperSightSettingsPage.player(playerRef));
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
