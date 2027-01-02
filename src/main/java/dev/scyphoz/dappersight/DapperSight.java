package dev.scyphoz.dappersight;

import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.server.core.HytaleServer;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;
import com.hypixel.hytale.server.core.event.events.player.PlayerConnectEvent;
import com.hypixel.hytale.server.core.event.events.player.PlayerDisconnectEvent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import dev.scyphoz.dappersight.commands.DapperSightCommand;
import dev.scyphoz.dappersight.config.DapperSightSettingsStore;
import dev.scyphoz.dappersight.config.IntegrationConfig;
import dev.scyphoz.dappersight.hud.LookAtHudService;
import dev.scyphoz.dappersight.hud.PlayerLookSystem;
import dev.scyphoz.dappersight.icons.EntityIcons;
import dev.scyphoz.dappersight.permissions.DapperSightPermissions;

import javax.annotation.Nonnull;

/**
 * DapperSight — plugin entry point.
 *
 * Shows an on-screen HUD describing whatever the player is currently looking
 * at, based on the centre-screen crosshair / interaction point. When the
 * crosshair is over an entity, its name and health are shown; when it is over
 * a block, its name, icon, position, source, bench tier and contents are shown.
 * Each player chooses what appears, in which colours and where on screen.
 *
 * <p>Registers:
 * <ul>
 *   <li>{@link PlayerLookSystem} — tick that resolves look-at targets</li>
 *   <li>{@link DapperSightCommand} — commands for the toggle, colours, settings page and server defaults</li>
 * </ul>
 */
public class DapperSight extends JavaPlugin {

    public static final HytaleLogger LOGGER = HytaleLogger.forEnclosingClass();

    private static volatile DapperSightSettingsStore settings;

    public DapperSight(@Nonnull JavaPluginInit init) {
        super(init);
    }

    @Override
    protected void setup() {
        super.setup();

        // Loads the server defaults; each player's settings load when they connect.
        settings = new DapperSightSettingsStore(this.getDataDirectory());

        // Which other mods DapperSight may read from, server-wide (the Integrations tab).
        IntegrationConfig.load(this.getDataDirectory());

        // Creature and player pictures drawn by this mod are kept here between restarts.
        EntityIcons.start(this.getDataDirectory().resolve("icon-cache"));

        // Permission nodes must exist before the commands that check them.
        DapperSightPermissions.register();

        // Register the player command tree (/dappersight, /ds).
        this.getCommandRegistry().registerCommand(
                new DapperSightCommand("dappersight", "Manage DapperSight HUD settings."));

        // Ticks every player entity and refreshes the look-at HUD.
        this.getEntityStoreRegistry().registerSystem(new PlayerLookSystem());

        // Read a player's settings while they connect, so the world tick needn't touch the disk.
        this.getEventRegistry().registerGlobal(PlayerConnectEvent.class,
                event -> settings.get(event.getPlayerRef().getUuid()));

        // Forget players who leave. Settings are saved whenever they change, so not here.
        this.getEventRegistry().registerGlobal(PlayerDisconnectEvent.class, event -> {
            LookAtHudService.markLeft(event.getPlayerRef());
            forget(event.getPlayerRef());
        });

        LOGGER.atInfo().log("DapperSight look-at HUD system registered.");
    }

    @Override
    protected void shutdown() {
        // Plugin unloaded or reloaded while the server keeps running: take the
        // HUD off players' screens, or it stays there. On server shutdown the
        // clients disconnect anyway, so nothing is sent. Mirrors DapperMap's
        // shutdown; see docs/DECISIONS.md.
        boolean serverStopping;
        try {
            serverStopping = HytaleServer.get().isShuttingDown();
        } catch (RuntimeException failure) {
            serverStopping = true; // Universe unavailable: assume nothing to clear.
        }
        LookAtHudService.clearAll(!serverStopping);
        // Writes queued for the settings I/O thread are finished here, so a
        // reload never loses the last change a player made.
        settings.shutdown();
        EntityIcons.stop();
    }

    /** Drops everything held in memory for a player who left. */
    public static void forget(PlayerRef player) {
        LookAtHudService.release(player);
        settings.forget(player.getUuid());
        EntityIcons.forget(player.getUuid());
    }

    /** Every player's settings and the server defaults. Set during plugin setup. */
    public static DapperSightSettingsStore settings() {
        return settings;
    }
}
