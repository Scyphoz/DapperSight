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
}