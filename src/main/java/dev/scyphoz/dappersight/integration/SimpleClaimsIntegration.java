package dev.scyphoz.dappersight.integration;

import com.hypixel.hytale.common.plugin.PluginIdentifier;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.plugin.PluginBase;
import com.hypixel.hytale.server.core.plugin.PluginManager;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import dev.scyphoz.dappersight.config.IntegrationConfig;
import dev.scyphoz.dappersight.util.DapperSightUtil;
import org.joml.Vector3i;

import javax.annotation.Nullable;
import java.lang.reflect.Method;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Predicate;

/**
 * Optional link to the SimpleClaims mod (Buuz135): whether a block sits inside
 * a claim, who owns it, and whether the viewer may use containers there.
 *
 * <p>Like {@link DapperMapIntegration}, DapperSight never needs the mod. Its
 * classes are found by name while the server runs, every method here returns
 * false or null when it is missing or its API has moved, and a mismatch is
 * logged once. Signatures were verified against SimpleClaims 1.0.41 with
 * javap; see the version matrix in docs/DECISIONS.md.
 *
 * <p>World thread only: the look-up asks SimpleClaims' in-memory claim map,
 * which does no I/O, but its result is only valid on the thread that resolved
 * the look-at.
 */
public final class SimpleClaimsIntegration {

    private static final PluginIdentifier SIMPLE_CLAIMS = new PluginIdentifier("Buuz135", "SimpleClaims");
    private static final String MANAGER_CLASS = "com.buuz135.simpleclaims.claim.ClaimManager";
    private static final String CHUNK_CLASS = "com.buuz135.simpleclaims.claim.chunk.ChunkInfo";
    private static final String PARTY_CLASS = "com.buuz135.simpleclaims.claim.party.PartyInfo";
    /**
     * The permission SimpleClaims checks for using a chest: the exact key its own
     * interaction handling uses and its party permission GUI writes. Both of
     * SimpleClaims' ally rules (isPlayerAllied and isPartyAllied) are decided by
     * an explicit override stored under this exact string, so a shortened name
     * like "chest" never matches and allies always lose the check.
     */
    private static final String CHEST_PERMISSION = "simpleclaims.party.protection.interact.chest";

    /** SimpleClaims' methods, for the class loader they came from (a reloaded mod has a new one). */
    private record Api(ClassLoader loader,
                       @Nullable Method getInstance,
                       @Nullable Method chunkRawCoords,
                       @Nullable Method allowedToInteract,
                       @Nullable Method chunkPartyOwner,
                       @Nullable Method partyById,
                       @Nullable Method partyName) {
    }

    /**
     * Whether every method the claim look-up needs was found. A method that has
     * moved leaves its slot null and makes the whole look-up unusable, so the
     * contents privacy lock can tell an installed but unreadable mod from a
     * working integration.
     */
    private static boolean usable(Api api) {
        return api != null && api.getInstance() != null && api.chunkRawCoords() != null
                && api.allowedToInteract() != null && api.chunkPartyOwner() != null
                && api.partyById() != null && api.partyName() != null;
    }

    @Nullable
    private static volatile Api api;

    private SimpleClaimsIntegration() {
    }

    private record Key(UUID viewer, String world, int chunkX, int chunkZ) {
    }

    /** A cached answer, and when it was worked out. */
    private record Answer(ClaimsIntegration.ClaimInfo info, long at) {
    }

    /**
     * Last answer per chunk, viewer and world. The look-up reads SimpleClaims'
     * in-memory claim map, but caching keeps it cheap on the world tick. A
     * cached answer is only as fresh as its age: claims can change while the
     * server runs, so each one is re-read after {@link #CACHE_TTL_MS}.
     */
    private static final ConcurrentMap<Key, Answer> CACHE = new ConcurrentHashMap<>();
    /** Kept small: one entry per chunk a player has looked at, and players come and go. */
    private static final int CACHE_LIMIT = 2048;
    /** How long an answer is trusted before the claim map is asked again. */
    private static final long CACHE_TTL_MS = 30_000L;

    /**
     * What the HUD shows about the claim covering a block, or null when the
     * block is not claimed, the mod is missing or switched off, or its API has
     * moved. The result is cached per chunk and viewer; a change to the
     * integration setting clears the cache so the next look-up obeys it.
     */
    @Nullable
    public static ClaimsIntegration.ClaimInfo claimAt(PlayerRef viewer, String worldName, Vector3i block) {
        if (!IntegrationConfig.isEnabled("simpleclaims")) {
            return null;
        }
        Key key = new Key(viewer.getUuid(), worldName,
                ChunkUtil.chunkCoordinate(block.x), ChunkUtil.chunkCoordinate(block.z));
        Answer known = CACHE.get(key);
        if (known != null && System.currentTimeMillis() - known.at() < CACHE_TTL_MS) {
            return known.info();
        }
        Api found = find();
        if (!usable(found)) {
            return null;
        }
        try {
            Object manager = found.getInstance().invoke(null);
            // SimpleClaims converts raw block coordinates to a chunk itself, so the
            // block position goes in as-is; passing chunk coordinates would convert twice.
            Object chunk = found.chunkRawCoords().invoke(manager, worldName, block.x, block.z);
            if (chunk == null) {
                // Not claimed: null keeps the resolver's claim gate shut, so no Claim line
                // shows and contents behave as without the integration. Cached like any answer.
                return cache(key, null);
            }
            if (!chunk.getClass().getName().equals(CHUNK_CLASS)) {
                return null; // SimpleClaims' chunk type has moved: degrade instead of guessing.
            }
            // The same question SimpleClaims asks before it stops a player using a chest.
            // Same raw block coordinates as the look-up above, for the same reason.
            Object allowed = found.allowedToInteract().invoke(manager, viewer.getUuid(), worldName,
                    block.x, block.z, alwaysFalse(), CHEST_PERMISSION);
            boolean access = Boolean.TRUE.equals(allowed);
            UUID owner = (UUID) found.chunkPartyOwner().invoke(chunk);
            Object party = owner == null ? null : found.partyById().invoke(manager, owner);
            if (party != null && !party.getClass().getName().equals(PARTY_CLASS)) {
                return null; // SimpleClaims' party type has moved: degrade instead of guessing.
            }
            Object rawName = party == null ? null : found.partyName().invoke(party);
            return cache(key, new ClaimsIntegration.ClaimInfo(
                    rawName instanceof String name && !name.isBlank() ? name : null, access));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failed) {
            Throwable cause = failed.getCause() != null ? failed.getCause() : failed;
            DapperSightUtil.logInfoOnce("claims-failed",
                    "DapperSight: SimpleClaims could not answer a claim look-up (%s); no claim line shown.", cause);
            return null; // Failures are not cached: a fixed API should work again next tick.
        }
    }

    /** Remembers one look-up, dropping the cache when it outgrows its limit. */
    @Nullable
    private static ClaimsIntegration.ClaimInfo cache(Key key, ClaimsIntegration.ClaimInfo info) {
        if (CACHE.size() >= CACHE_LIMIT) {
            CACHE.clear(); // Rare, and only loses answers that the next look-up restores.
        }
        CACHE.put(key, new Answer(info, System.currentTimeMillis()));
        return info;
    }

    /** Forgets every cached answer, so the next look-up asks SimpleClaims afresh. */
    public static void clearCache() {
        CACHE.clear();
    }

    /**
     * Whether SimpleClaims is installed and enabled on the server. A PluginManager
     * lookup only, with no reflection, so it is safe from the command thread as
     * well as the world thread. Used to tell an administrator whether switching
     * the integration off will engage the contents privacy lock.
     */
    public static boolean installed() {
        try {
            PluginManager plugins = PluginManager.get();
            PluginBase plugin = plugins == null ? null : plugins.getPlugin(SIMPLE_CLAIMS);
            return plugin != null && plugin.isEnabled();
        } catch (RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    /**
     * Whether SimpleClaims is installed and enabled but DapperSight cannot honour
     * its claim verdict: the integration is switched off, or its API could not be
     * read. When true, container contents must stay hidden for everyone, because
     * showing them would reveal what the claim protects without the claim's own
     * access check. This is the contents privacy lock, which sits outside the
     * Show Contents setting and the server restrictions. World thread only: it
     * reads the cached API.
     */
    public static boolean gatingUnavailable() {
        Api found = find();
        if (found == null) {
            return false; // Not installed, or not enabled on the server: nothing to protect.
        }
        return !IntegrationConfig.isEnabled("simpleclaims") || !usable(found);
    }

    /**
     * Whether the mod is installed, enabled on the server, and DapperSight can
     * read its API. A mod whose methods have moved returns false, so the
     * Integrations tab can grey its row out rather than show a switch for a mod
     * DapperSight cannot actually read. World thread only, like
     * {@link #gatingUnavailable()}: it reads the cached API.
     */
    public static boolean apiReadable() {
        return usable(find());
    }

    /**
     * The predicate is SimpleClaims' final fallback, reached only when no earlier
     * rule has granted the viewer access — a stranger to the claim's party, not
     * its owner, member or ally. False denies them, which is the answer this
     * feature wants: contents stay hidden from players who may not use
     * containers there. (An earlier build passed always-true, believing the
     * branch unreachable; the owner's in-game test showed strangers were being
     * granted access through it.)
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Predicate<Object> alwaysFalse() {
        return party -> false;
    }

    /** SimpleClaims' methods while an enabled mod is installed, else null. */
    @Nullable
    private static Api find() {
        try {
            PluginManager plugins = PluginManager.get();
            PluginBase plugin = plugins == null ? null : plugins.getPlugin(SIMPLE_CLAIMS);
            if (plugin == null || !plugin.isEnabled()) {
                api = null;
                return null;
            }
            ClassLoader loader = plugin.getClass().getClassLoader();
            Api known = api;
            if (known == null || known.loader() != loader) {
                api = known = load(loader);
            }
            return known;
        } catch (RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    /**
     * Checks every method SimpleClaims' look-up needs against its own class
     * loader. A method that has moved makes the whole look-up return null, so
     * a changed version degrades instead of throwing.
     */
    private static Api load(ClassLoader loader) {
        try {
            Class<?> manager = Class.forName(MANAGER_CLASS, true, loader);
            Class<?> chunk = Class.forName(CHUNK_CLASS, true, loader);
            Class<?> party = Class.forName(PARTY_CLASS, true, loader);
            Class<?> predicateOwner = Class.forName("java.util.function.Predicate", true, loader);
            Api found = new Api(loader,
                    manager.getMethod("getInstance"),
                    manager.getMethod("getChunkRawCoords", String.class, int.class, int.class),
                    manager.getMethod("isAllowedToInteract", UUID.class, String.class, int.class, int.class,
                            predicateOwner, String.class),
                    chunk.getMethod("getPartyOwner"),
                    manager.getMethod("getPartyById", UUID.class),
                    party.getMethod("getName"));
            DapperSightUtil.logInfoOnce("claims-found",
                    "DapperSight: using SimpleClaims for claim information.");
            return found;
        } catch (ReflectiveOperationException | LinkageError olderVersion) {
            DapperSightUtil.logInfoOnce("claims-older",
                    "DapperSight: this SimpleClaims version can't share its claims, so no claim line is shown.");
            return new Api(loader, null, null, null, null, null, null);
        }
    }
}