package dev.scyphoz.dappersight.integration;

import com.hypixel.hytale.server.core.universe.PlayerRef;
import org.joml.Vector3i;

import javax.annotation.Nullable;

/**
 * Claims integrations: whether a block sits inside a claim, who owns it, and
 * whether the viewer may use containers there.
 *
 * <p>Each claims mod has its own file here ({@link SimpleClaimsIntegration},
 * {@link BetterClaimIntegration}), so a change to how one mod is read stays in
 * that file. This class is the thin front they answer through: consumers ask
 * one question and stay unchanged when another claims mod is added. SimpleClaims
 * is asked first, then BetterClaim, and the first answer that is not null wins.
 * A server with no claims mod, or with no answer for the block, gets null and
 * the HUD behaves as without the integration.
 *
 * <p>World thread only: look-ups read the claims mods' in-memory maps, which
 * do no I/O, but their results are only valid on the thread that resolved the
 * look-at.
 */
public final class ClaimsIntegration {

    /**
     * What the HUD shows about a claimed block: its owner's party, if it can be
     * named, and whether the viewer may use containers there (the question the
     * claims mod itself asks before it stops someone opening a chest).
     * Immutable, so it is safe to hold between look-ups. A claim with no party
     * any more has no owner to show; the claim itself still counts.
     */
    public record ClaimInfo(@Nullable String ownerName, boolean containerAccess) {

        /** The name to show, whatever the party's state: a missing name is not hidden. */
        public String display() {
            return ownerName != null ? ownerName : "Unknown party";
        }
    }

    private ClaimsIntegration() {
    }

    /**
     * What the HUD shows about the claim covering a block, or null when the
     * block is not claimed, no claims mod is installed or switched on, or its
     * API has moved. Each mod checks its own integration setting and caches its
     * own answers; a change to a setting clears the caches so the next look-up
     * obeys it.
     */
    @Nullable
    public static ClaimInfo claimAt(PlayerRef viewer, String worldName, Vector3i block) {
        ClaimInfo simpleClaims = SimpleClaimsIntegration.claimAt(viewer, worldName, block);
        if (simpleClaims != null) {
            return simpleClaims;
        }
        return BetterClaimIntegration.claimAt(viewer, worldName, block);
    }

    /** Forgets every cached answer from every claims mod, so the next look-up asks afresh. */
    public static void clearCache() {
        SimpleClaimsIntegration.clearCache();
        BetterClaimIntegration.clearCache();
    }

    /**
     * Whether container contents must be hidden server-wide because an installed
     * claims mod's gating cannot be honoured: its integration is switched off, or
     * its API could not be read. This is the contents privacy lock. It sits
     * outside the Show Contents setting and the server restrictions, so neither
     * can override it, and the only way back is to switch the integration on
     * again or remove the mod. With no claims mod installed and enabled it is
     * false, and contents behave as without the integration. If two claims mods
     * are installed, either one being unavailable engages the lock, so contents
     * are never shown while any installed mod's verdict is not being honoured.
     * World thread only.
     */
    public static boolean contentsLockedOff() {
        return SimpleClaimsIntegration.gatingUnavailable()
                || BetterClaimIntegration.gatingUnavailable();
    }

    /**
     * Whether the claims mod behind an integration id is installed and enabled on
     * the server, so an administrator switching that integration off can be told
     * whether the contents privacy lock will engage. A PluginManager lookup only.
     */
    public static boolean installed(String id) {
        return switch (id) {
            case "simpleclaims" -> SimpleClaimsIntegration.installed();
            case "betterclaim" -> BetterClaimIntegration.installed();
            default -> false;
        };
    }

    /**
     * Whether DapperSight can actually read the claims mod behind an integration
     * id: the mod is installed, enabled, and its API matches what the look-up
     * needs. A mod whose API has moved returns false even when it is installed,
     * so the Integrations tab can grey its row out and the Container Contents
     * row can explain the privacy lock. Follows the same thread rules as
     * {@link #contentsLockedOff()}, which the page and the admin command already
     * call from their server-side handling.
     */
    public static boolean apiReadable(String id) {
        return switch (id) {
            case "simpleclaims" -> SimpleClaimsIntegration.apiReadable();
            case "betterclaim" -> BetterClaimIntegration.apiReadable();
            default -> false;
        };
    }
}