package dev.scyphoz.dappersight.integration;

import com.hypixel.hytale.common.plugin.PluginIdentifier;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.plugin.PluginBase;
import com.hypixel.hytale.server.core.plugin.PluginManager;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import dev.scyphoz.dappersight.config.IntegrationConfig;
import dev.scyphoz.dappersight.util.DapperSightUtil;
import org.joml.Vector3i;

import javax.annotation.Nullable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Predicate;

/**
 * Optional link to the BetterClaim mod (durkz): whether a block sits inside a
 * claim, who owns it, and whether the viewer may use containers there.
 *
 * <p>Like {@link DapperMapIntegration} and {@link SimpleClaimsIntegration},
 * DapperSight never needs the mod. Its classes are found by name while the
 * server runs, every method here returns false or null when it is missing or
 * its API has moved, and a mismatch is logged once. Signatures were verified
 * against BetterClaim 1.6.6 with javap; see the version matrix in
 * docs/DECISIONS.md.
 *
 * <p>World thread only: the look-up asks BetterClaim's in-memory territory
 * registry, which does no I/O, but its result is only valid on the thread that
 * resolved the look-at.
 */
public final class BetterClaimIntegration {

    private static final PluginIdentifier BETTER_CLAIM = new PluginIdentifier("durkz", "BetterClaim");
    private static final String REGISTRY_CLASS = "com.durkz.territory.TerritoryRegistry";
    private static final String TERRITORY_AT_CLASS = "com.durkz.territory.TerritoryAt";
    private static final String PARTY_MANAGER_CLASS = "com.durkz.party.PartyManager";
    private static final String PARTY_CLASS = "com.durkz.party.Party";
    private static final String PARTY_PERMISSION_CLASS = "com.durkz.party.PartyPermission";
    private static final String DISPLAY_NAME_CACHE_CLASS = "com.durkz.player.DisplayNameCache";

    /**
     * BetterClaim's methods and one enum constant, for the class loader they
     * came from (a reloaded mod has a new one). The last two are the optional
     * personal-claim name source: null when DisplayNameCache is absent, in which
     * case a personal claim reads "Unknown party" instead of the owner's name.
     */
    private record Api(ClassLoader loader,
                       @Nullable Method getInstance,
                       @Nullable Method territoryAt,
                       @Nullable Method checkProtection,
                       @Nullable Method isWilderness,
                       @Nullable Method territoryOwner,
                       @Nullable Method partyManagerInstance,
                       @Nullable Method partyByPlayer,
                       @Nullable Method partyName,
                       @Nullable Object chestPermission,
                       @Nullable Method nameInstance,
                       @Nullable Method nameOf) {
    }

    /**
     * Whether every method the claim look-up needs was found. The two name
     * methods are the optional personal-claim source and do not count here:
     * without them a personal claim reads "Unknown party", but the look-up still
     * works, so the contents privacy lock is not engaged by their absence.
     */
    private static boolean usable(Api api) {
        return api != null && api.getInstance() != null && api.territoryAt() != null
                && api.checkProtection() != null && api.isWilderness() != null
                && api.territoryOwner() != null && api.partyManagerInstance() != null
                && api.partyByPlayer() != null && api.partyName() != null
                && api.chestPermission() != null;
    }

    @Nullable
    private static volatile Api api;

    private BetterClaimIntegration() {
    }

    private record Key(UUID viewer, String world, int chunkX, int chunkZ) {
    }

    /** A cached answer, and when it was worked out. */
    private record Answer(ClaimsIntegration.ClaimInfo info, long at) {
    }

    /**
     * Last answer per chunk, viewer and world. The look-up reads BetterClaim's
     * in-memory territory registry, but caching keeps it cheap on the world
     * tick. A cached answer is only as fresh as its age: claims can change
     * while the server runs, so each one is re-read after {@link #CACHE_TTL_MS}.
     */
    private static final ConcurrentMap<Key, Answer> CACHE = new ConcurrentHashMap<>();
    /** Kept small: one entry per chunk a player has looked at, and players come and go. */
    private static final int CACHE_LIMIT = 2048;
    /** How long an answer is trusted before the registry is asked again. */
    private static final long CACHE_TTL_MS = 30_000L;

    /**
     * What the HUD shows about the claim covering a block, or null when the
     * block is not claimed, the mod is missing or switched off, or its API has
     * moved. The result is cached per chunk and viewer; a change to the
     * integration setting clears the cache so the next look-up obeys it.
     */
    @Nullable
    public static ClaimsIntegration.ClaimInfo claimAt(PlayerRef viewer, String worldName, Vector3i block) {
        if (!IntegrationConfig.isEnabled("betterclaim")) {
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
            Object registry = found.getInstance().invoke(null);
            // BetterClaim converts raw block coordinates to a chunk itself, so the
            // block position goes in as-is; passing chunk coordinates would convert twice.
            // The world string is the world's name, as BetterClaim's own event system passes.
            Object territory = found.territoryAt().invoke(registry, worldName, block.x, block.z);
            if (territory == null || !territory.getClass().getName().equals(TERRITORY_AT_CLASS)) {
                return null; // BetterClaim's territory type has moved: degrade instead of guessing.
            }
            if (Boolean.TRUE.equals(found.isWilderness().invoke(territory))) {
                // Not claimed: null keeps the resolver's claim gate shut, so no Claim line
                // shows and contents behave as without the integration. Cached like any answer.
                return cache(key, null);
            }
            // BetterClaim's own verdict on whether this player may use a chest here — the
            // same question its InteractEventSystem asks before cancelling a chest use.
            // checkProtection wraps the admin override and the creative bypass around the
            // permission check, so both count without DapperSight knowing their details
            // (SPEC F9 phase 2). The Player entity is read from the viewer's reference on
            // the world thread; checkProtection tolerates a null Player and skips only the
            // creative bypass.
            Player player = viewer.getComponent(Player.getComponentType());
            // checkProtection is an instance method on the registry, so the registry from
            // getInstance() is the receiver. Passing null there makes the reflective call
            // throw a NullPointerException (Object.getClass() on the null receiver), which
            // degraded the whole look-up to no claim line; BetterClaim's own event systems
            // call it the same way, on the registry instance.
            Object allowed = found.checkProtection().invoke(registry, player, viewer, worldName,
                    block.x, block.z, alwaysFalse(), found.chestPermission());
            boolean access = Boolean.TRUE.equals(allowed);
            UUID owner = (UUID) found.territoryOwner().invoke(territory);
            Object partyManager = found.partyManagerInstance().invoke(null);
            Object party = owner == null || partyManager == null
                    ? null : found.partyByPlayer().invoke(partyManager, owner);
            if (party != null && !party.getClass().getName().equals(PARTY_CLASS)) {
                return null; // BetterClaim's party type has moved: degrade instead of guessing.
            }
            // A party claim shows its party's name. A personal claim (the owner is in no
            // party) shows the owner's own name, the same fallback BetterClaim's zone title
            // uses, so it reads like a party claim instead of "Unknown party". The name cache
            // is optional: without it, or for a null owner, the name stays null.
            Object rawName;
            if (party != null) {
                rawName = found.partyName().invoke(party);
            } else if (owner != null && found.nameInstance() != null && found.nameOf() != null) {
                Object nameCache = found.nameInstance().invoke(null);
                rawName = nameCache == null ? null : found.nameOf().invoke(nameCache, owner);
            } else {
                rawName = null;
            }
            return cache(key, new ClaimsIntegration.ClaimInfo(
                    rawName instanceof String name && !name.isBlank() ? name : null, access));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failed) {
            Throwable cause = failed.getCause() != null ? failed.getCause() : failed;
            DapperSightUtil.logInfoOnce("betterclaim-failed",
                    "DapperSight: BetterClaim could not answer a claim look-up (%s); no claim line shown.", cause);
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

    /** Forgets every cached answer, so the next look-up asks BetterClaim afresh. */
    public static void clearCache() {
        CACHE.clear();
    }

    /**
     * Whether BetterClaim is installed and enabled on the server. A PluginManager
     * lookup only, with no reflection, so it is safe from the command thread as
     * well as the world thread. Used to tell an administrator whether switching
     * the integration off will engage the contents privacy lock.
     */
    public static boolean installed() {
        try {
            PluginManager plugins = PluginManager.get();
            PluginBase plugin = plugins == null ? null : plugins.getPlugin(BETTER_CLAIM);
            return plugin != null && plugin.isEnabled();
        } catch (RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    /**
     * Whether BetterClaim is installed and enabled but DapperSight cannot honour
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
        return !IntegrationConfig.isEnabled("betterclaim") || !usable(found);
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
     * The predicate is BetterClaim's final fallback, reached only when no earlier
     * rule has granted the viewer access — a stranger to the claim's party, not
     * its owner, member or ally (members and player allies go through
     * hasPermission, allied parties through hasPartyPermission). False denies
     * strangers, as decided for SimpleClaims (docs/DECISIONS.md 022 and 030):
     * BetterClaim's own code passes the owner party's "non-members may use
     * chests" setting here, but reflecting it would reopen the stranger access
     * the owner has already tested and rejected, so contents stay hidden from
     * players who may not use containers there.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Predicate<Object> alwaysFalse() {
        return party -> false;
    }

    /** BetterClaim's methods while an enabled mod is installed, else null. */
    @Nullable
    private static Api find() {
        try {
            PluginManager plugins = PluginManager.get();
            PluginBase plugin = plugins == null ? null : plugins.getPlugin(BETTER_CLAIM);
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
     * Checks every method BetterClaim's look-up needs against its own class
     * loader. A method that has moved makes the whole look-up return null, so
     * a changed version degrades instead of throwing.
     */
    private static Api load(ClassLoader loader) {
        // The personal-claim name source is looked up on its own: BetterClaim shows the
        // owner's name for a claim with no party, and if this cache is missing only that
        // name is lost (the claim reads "Unknown party"), never the whole integration.
        Method nameInstance = null;
        Method nameOf = null;
        try {
            Class<?> nameCache = Class.forName(DISPLAY_NAME_CACHE_CLASS, true, loader);
            nameInstance = nameCache.getMethod("getInstance");
            nameOf = nameCache.getMethod("getDisplayName", UUID.class);
        } catch (ReflectiveOperationException | LinkageError noNameCache) {
            // Left null on purpose; the claim look-up falls back to "Unknown party".
        }
        try {
            Class<?> registry = Class.forName(REGISTRY_CLASS, true, loader);
            Class<?> territoryAt = Class.forName(TERRITORY_AT_CLASS, true, loader);
            Class<?> partyManager = Class.forName(PARTY_MANAGER_CLASS, true, loader);
            Class<?> party = Class.forName(PARTY_CLASS, true, loader);
            Class<?> partyPermission = Class.forName(PARTY_PERMISSION_CLASS, true, loader);
            Class<?> predicateOwner = Class.forName("java.util.function.Predicate", true, loader);
            // The chest permission enum constant, not its name: the method takes the constant.
            Field chestPermission = partyPermission.getField("INTERACT_CHEST");
            Api found = new Api(loader,
                    registry.getMethod("getInstance"),
                    registry.getMethod("getTerritoryAt", String.class, int.class, int.class),
                    registry.getMethod("checkProtection", Player.class, PlayerRef.class, String.class,
                            int.class, int.class, predicateOwner, partyPermission),
                    territoryAt.getMethod("isWilderness"),
                    territoryAt.getMethod("getOwner"),
                    partyManager.getMethod("getInstance"),
                    partyManager.getMethod("getPartyByPlayer", UUID.class),
                    party.getMethod("getName"),
                    chestPermission.get(null),
                    nameInstance,
                    nameOf);
            DapperSightUtil.logInfoOnce("betterclaim-found",
                    "DapperSight: using BetterClaim for claim information.");
            return found;
        } catch (ReflectiveOperationException | LinkageError olderVersion) {
            DapperSightUtil.logInfoOnce("betterclaim-older",
                    "DapperSight: this BetterClaim version can't share its claims, so no claim line is shown.");
            return new Api(loader, null, null, null, null, null, null, null, null, null, null, null);
        }
    }
}