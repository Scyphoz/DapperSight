package dev.scyphoz.dappersight.hud;

import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.hud.HudManager;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.protocol.packets.interface_.CustomHud;
import dev.scyphoz.dappersight.config.HudSettings;
import dev.scyphoz.dappersight.icons.EntityIcons;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Owns one {@link DapperSightHud} per player and keeps it in sync with the
 * latest look-at snapshot. The HUD is attached on first sight and refreshed
 * only when what the player looks at changes.
 */
public final class LookAtHudService {

    private static final Map<PlayerRef, DapperSightHud> HUDS = new ConcurrentHashMap<>();

    /** The last thing each player looked at, for the settings page's preview. */
    private static final Map<PlayerRef, LookAtResolver.Target> LAST_TARGETS = new ConcurrentHashMap<>();

    /**
     * Shortest time between look-ups for one player: about 10 a second. Just under 100 ms, so
     * uneven ticks don't push it to every fourth tick instead of every third.
     */
    private static final long LOOK_INTERVAL_NANOS = 90_000_000L;
    private static final Map<PlayerRef, Long> LAST_LOOKS = new ConcurrentHashMap<>();

    private LookAtHudService() {
    }

    /**
     * Shows {@code info} on the player's HUD, or clears it when null.
     *
     * <p>Hytale empties the player's HudManager and wipes their screen when it
     * resets a player (for example on a world change), so this checks that our
     * HUD is still attached and puts it back when it is not.
     */
    public static void refresh(Player player, PlayerRef playerRef, @Nullable LookAtInfo info,
                               HudSettings settings) {
        DapperSightHud hud = HUDS.get(playerRef);
        if (hud == null) {
            if (info == null) {
                return; // Nothing on screen and nothing to show.
            }
            hud = new DapperSightHud(playerRef);
            HUDS.put(playerRef, hud);
        }
        hud.apply(info, settings);

        HudManager manager = player.getHudManager();
        boolean attached = manager.getCustomHud(DapperSightHud.KEY) == hud;
        if (info != null && info.face() != null) {
            if (!attached) EntityIcons.forgetSent(playerRef.getUuid()); // The reset may have dropped pictures too.
            EntityIcons.send(playerRef, info.face());
        }
        if (attached) {
            hud.showIfChanged();
        } else if (info != null) {
            manager.addCustomHud(playerRef, hud); // Also sends it to the client.
        }
    }

    /**
     * Connections that have ended. Hytale announces a disconnect just before it takes the player
     * out of the world, so they can still be ticked. Weak: entries vanish with the PlayerRef, and
     * a returning player has a new one.
     */
    private static final Set<PlayerRef> LEFT =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<>()));

    public static void markLeft(PlayerRef playerRef) {
        LEFT.add(playerRef);
    }

    static boolean hasLeft(PlayerRef playerRef) {
        return LEFT.contains(playerRef);
    }

    /** Whether it is time to look up a player's target again. Counts as a look-up when it is. */
    static boolean lookDue(PlayerRef playerRef) {
        long now = System.nanoTime();
        Long last = LAST_LOOKS.get(playerRef);
        if (last != null && now - last < LOOK_INTERVAL_NANOS) return false;
        LAST_LOOKS.put(playerRef, now);
        return true;
    }

    static void rememberTarget(PlayerRef playerRef, LookAtResolver.Target target) {
        LAST_TARGETS.put(playerRef, target);
    }

    /** The last thing a player's HUD showed, or null. It may be gone by now. */
    @Nullable
    public static LookAtResolver.Target lastTarget(PlayerRef playerRef) {
        return LAST_TARGETS.get(playerRef);
    }

    /**
     * Clears every player's HUD, for plugin reload or unload while the server
     * keeps running. With {@code sendToClients} each player is sent the same
     * CustomHud clear that {@code HudManager.removeCustomHud} sends, so the
     * HUD leaves their screen. That packet write is safe from any thread and
     * never touches world-thread state, which shutdown needs. Mirrors
     * DapperMap's shutdown clear; see docs/DECISIONS.md.
     */
    public static void clearAll(boolean sendToClients) {
        if (sendToClients) {
            for (PlayerRef playerRef : HUDS.keySet()) {
                try {
                    var handler = playerRef.getPacketHandler();
                    if (handler != null) {
                        handler.writeNoCache(new CustomHud(DapperSightHud.KEY, 0, true, null));
                    }
                } catch (RuntimeException gone) {
                    // Player already left; nothing to clear for them.
                }
            }
        }
        HUDS.clear();
        LAST_TARGETS.clear();
        LAST_LOOKS.clear();
    }

    /**
     * Detaches a player's HUD (for example when they leave). Safe to call for
     * unknown players.
     */
    public static void release(PlayerRef playerRef) {
        HUDS.remove(playerRef);
        LAST_TARGETS.remove(playerRef);
        LAST_LOOKS.remove(playerRef);
    }
}