package dev.scyphoz.dappersight.icons;

import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.Asset;
import com.hypixel.hytale.protocol.ItemArmorSlot;
import com.hypixel.hytale.protocol.PlayerSkin;
import com.hypixel.hytale.protocol.packets.setup.AssetFinalize;
import com.hypixel.hytale.protocol.packets.setup.AssetInitialize;
import com.hypixel.hytale.protocol.packets.setup.AssetPart;
import com.hypixel.hytale.server.core.asset.common.CommonAsset;
import com.hypixel.hytale.server.core.asset.type.model.config.Model;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.io.PacketHandler;
import com.hypixel.hytale.server.core.modules.entity.component.ModelComponent;
import com.hypixel.hytale.server.core.modules.entity.player.PlayerSettings;
import com.hypixel.hytale.server.core.modules.entity.player.PlayerSkinComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.npc.components.NPCComponent;
import dev.scyphoz.dappersight.icons.FaceGenerator.Drawing;
import dev.scyphoz.dappersight.icons.FaceGenerator.Source;
import dev.scyphoz.dappersight.integration.DapperMapIntegration;
import dev.scyphoz.dappersight.util.DapperSightUtil;

import javax.annotation.Nullable;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;

/**
 * Pictures of creatures' faces and players' heads for the HUD.
 *
 * <p>{@link #find} is called on the world thread and never waits: it returns a
 * finished picture, or null while one is prepared in the background. Each look
 * is prepared once and shared by every player. DapperMap supplies the picture
 * when it is installed; otherwise {@link FaceGenerator} draws it here and it is
 * saved, so it needn't be drawn again after a restart.
 */
public final class EntityIcons {

    /** A finished picture and the name it is sent to clients under. The bytes are never changed. */
    public record Icon(String path, String hash, byte[] png) {
    }

    /** How often a player's worn helmet is looked up while someone looks at them. */
    private static final long HELMET_RECHECK_MS = 750L;

    /** What a viewer is looking at, so its appearance is only worked out again when it changes. */
    private record Seen(Ref<EntityStore> entity, @Nullable Object look, @Nullable String helmet, long helmetReadAt,
                        String key) {
    }

    /** The pictures one connection has been sent. A reconnecting player has a new handler. */
    private record Sent(PacketHandler connection, Set<String> paths) {
    }

    private static final Map<UUID, Seen> SEEN = new ConcurrentHashMap<>();
    private static final Map<UUID, Sent> SENT = new ConcurrentHashMap<>();
    /** Finished pictures by look. 5-15 KB each. */
    private static final Map<String, Icon> ICONS = DapperSightUtil.lruMap(256);
    /** Looks being prepared now, or that failed and aren't worth trying again. */
    private static final Set<String> REQUESTED = ConcurrentHashMap.newKeySet();

    /** Time between tries, and how many, for a picture whose files loaded too slowly. */
    private static final long RETRY_MS = 10_000L;
    private static final int RETRIES = 5;
    private record Retry(int used, long at) {
    }
    /** Pictures to draw again because a game file wasn't loaded in time. */
    private static final Map<String, Retry> INCOMPLETE = new ConcurrentHashMap<>();

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "DapperSight-Icons");
        thread.setDaemon(true);
        return thread;
    });

    private EntityIcons() {
    }

    // ─── World thread ────────────────────────────────────────────────────

    /**
     * The picture of an entity a player is looking at, or null when it isn't
     * ready yet (it will be on a later tick) or can't be made.
     */
    @Nullable
    public static Icon find(UUID viewer, Ref<EntityStore> entity, Store<EntityStore> store) {
        PlayerRef target = store.getComponent(entity, PlayerRef.getComponentType());
        String key = target != null ? playerKey(viewer, entity, store, target) : creatureKey(viewer, entity, store);
        if (key == null) return null;
        Icon icon = ICONS.get(key);
        if ((icon == null || retryDue(key)) && !REQUESTED.contains(key)) {
            SEEN.remove(viewer); // Dropped out of memory, or worth another try: the next look asks for it again.
        }
        return icon;
    }

    @Nullable
    private static String creatureKey(UUID viewer, Ref<EntityStore> entity, Store<EntityStore> store) {
        ModelComponent component = store.getComponent(entity, ModelComponent.getComponentType());
        Model model = component == null ? null : component.getModel();
        if (model == null) return null;
        Seen seen = SEEN.get(viewer);
        if (seen == null || !seen.entity().equals(entity) || seen.look() != model) {
            String role = roleOf(entity, store);
            Source source = FaceGenerator.creatureSource(role, model);
            seen = new Seen(entity, model, null, 0L, FaceGenerator.keyOf(source));
            SEEN.put(viewer, seen);
            request(seen.key(), source, () -> DapperMapIntegration.creatureFace(role, model));
        }
        return seen.key();
    }

    private static String playerKey(UUID viewer, Ref<EntityStore> entity, Store<EntityStore> store, PlayerRef target) {
        PlayerSkinComponent component = store.getComponent(entity, PlayerSkinComponent.getComponentType());
        PlayerSkin skin = component == null ? null : component.getPlayerSkin();
        Seen seen = SEEN.get(viewer);
        long now = System.currentTimeMillis();
        boolean same = seen != null && seen.entity().equals(entity) && seen.look() == skin;
        if (same && now - seen.helmetReadAt() < HELMET_RECHECK_MS) return seen.key();

        String helmet = wornHelmet(entity, store);
        if (same && Objects.equals(seen.helmet(), helmet)) {
            SEEN.put(viewer, new Seen(entity, skin, helmet, now, seen.key()));
            return seen.key();
        }
        String username = target.getUsername();
        Source source = FaceGenerator.playerSource(username, skin, helmet);
        String key = FaceGenerator.keyOf(source);
        SEEN.put(viewer, new Seen(entity, skin, helmet, now, key));
        request(key, source, () -> DapperMapIntegration.playerFace(username, skin, helmet));
        return key;
    }

    /** The creature's NPC role name, or null for an entity that isn't an NPC. */
    @Nullable
    private static String roleOf(Ref<EntityStore> entity, Store<EntityStore> store) {
        try {
            NPCComponent npc = store.getComponent(entity, NPCComponent.getComponentType());
            return npc == null ? null : npc.getRoleName();
        } catch (RuntimeException npcsDisabled) {
            return null; // The server runs without Hytale's NPC plugin.
        }
    }

    /**
     * Item id of the helmet a player shows, or null: none worn, or hidden by the wearer's own
     * "hide helmet" setting where the world allows hiding (as the server decides for clients).
     */
    @Nullable
    private static String wornHelmet(Ref<EntityStore> ref, Store<EntityStore> accessor) {
        try {
            var armour = accessor.getComponent(ref,
                    InventoryComponent.Armor.getComponentType());
            var container = armour == null ? null : armour.getInventory();
            if (container == null) return null;
            String helmet = null;
            for (short slot = 0; slot < container.getCapacity() && helmet == null; slot++) {
                var stack = container.getItemStack(slot);
                if (stack == null || stack.isEmpty()) continue;
                var item = stack.getItem();
                var armor = item == null ? null : item.getArmor();
                if (armor != null && armor.getArmorSlot() == ItemArmorSlot.Head) helmet = stack.getItemId();
            }
            if (helmet == null) return null;
            var settings = accessor.getComponent(ref,
                    PlayerSettings.getComponentType());
            if (settings != null && settings.hideHelmet()) {
                var world = accessor.getExternalData().getWorld();
                if (world == null || world.getGameplayConfig().getPlayerConfig().getArmorVisibilityOption().canHideHelmet()) return null;
            }
            return helmet;
        } catch (RuntimeException | LinkageError ignored) {
            return null;
        }
    }

    /**
     * Sends a picture to a player unless their game already has it. Must come
     * before the HUD update that shows it.
     */
    public static void send(PlayerRef player, Icon icon) {
        PacketHandler connection = player.getPacketHandler();
        Sent sent = SENT.compute(player.getUuid(), (id, old) -> old != null && old.connection() == connection
                ? old : new Sent(connection, ConcurrentHashMap.newKeySet()));
        if (!sent.paths().add(icon.path())) return;
        connection.writeNoCache(new AssetInitialize(new Asset(icon.hash(), icon.path()), icon.png().length));
        connection.writeNoCache(new AssetPart(icon.png())); // Far below the size that needs several parts.
        connection.writeNoCache(new AssetFinalize());
    }

    /** Sends pictures again from now on: the player's game was reset and may have dropped them. */
    public static void forgetSent(UUID player) {
        SENT.remove(player);
    }

    /** Forgets everything about a player who left. */
    public static void forget(UUID player) {
        SEEN.remove(player);
        SENT.remove(player);
    }

    // ─── Background ──────────────────────────────────────────────────────

    /** Prepares a look's picture in the background, once. */
    private static void request(String key, Source source, Supplier<byte[]> fromDapperMap) {
        if (ICONS.get(key) != null && !retryDue(key) || !REQUESTED.add(key)) return;
        try {
            WORKER.execute(() -> prepare(key, source, fromDapperMap));
        } catch (RejectedExecutionException stopping) {
            REQUESTED.remove(key);
        }
    }

    private static boolean retryDue(String key) {
        Retry retry = INCOMPLETE.get(key);
        return retry != null && retry.used() < RETRIES && System.currentTimeMillis() >= retry.at();
    }

    private static void prepare(String key, Source source, Supplier<byte[]> fromDapperMap) {
        try {
            byte[] png = fromDapperMap.get();
            boolean complete = true;
            if (png == null) {
                Drawing drawing = drawHere(key, source);
                png = drawing == null ? null : drawing.png();
                complete = drawing == null || drawing.complete();
            }
            png = png == null ? null : trim(png);
            if (png == null) return; // Stays in REQUESTED: trying again would fail the same way.
            // The content is part of the name, because a picture must not change under a name in use.
            String hash = CommonAsset.hash(png);
            ICONS.put(key, new Icon("UI/DapperSight/face-" + key + "-" + hash.substring(0, 12) + ".png", hash, png));
            if (complete) {
                INCOMPLETE.remove(key);
            } else {
                INCOMPLETE.compute(key, (same, last) ->
                        new Retry(last == null ? 0 : last.used() + 1, System.currentTimeMillis() + RETRY_MS));
            }
            REQUESTED.remove(key); // Can be prepared again if it drops out of memory.
        } catch (RuntimeException | LinkageError failed) {
            DapperSightUtil.logInfoOnce("icon:" + key, "DapperSight: could not make an icon for '%s': %s",
                    source.role() != null ? source.role() : source.modelId(), failed);
        }
    }

    /** Removes the empty edges around a picture (DapperMap leaves room there for its coloured outline). */
    @Nullable
    private static byte[] trim(byte[] png) {
        BufferedImage square = DapperSightUtil.cropToSquare(DapperSightUtil.decodeImage(png), 0);
        return square == null ? null : DapperSightUtil.encodePng(square, png.length);
    }

    // ─── Pictures drawn without DapperMap ────────────────────────────────

    /** Raise when FaceGenerator's drawing changes, so saved pictures are drawn again. */
    private static final String SAVED_VERSION = "v2-";
    private static final long SAVED_LIMIT_BYTES = 32L * 1024 * 1024;

    @Nullable
    private static volatile Path savedFolder;

    /** Sets where drawn pictures are kept between restarts, and tidies that folder in the background. */
    public static void start(Path folder) {
        savedFolder = folder;
        WORKER.execute(() -> tidy(folder));
    }

    /** Stops the background thread when the plugin is unloaded. */
    public static void stop() {
        WORKER.shutdownNow();
    }

    /** A picture drawn by this mod: the saved one while the game files behind it are unchanged, else a new one. */
    @Nullable
    private static Drawing drawHere(String key, Source source) {
        Path folder = savedFolder;
        Path file = folder == null ? null
                : folder.resolve(SAVED_VERSION + key + "-" + FaceGenerator.contentHash(source) + ".png");
        try {
            if (file != null && Files.exists(file)) {
                byte[] saved = Files.readAllBytes(file);
                if (DapperSightUtil.decodeImage(saved) != null) return new Drawing(saved, true, true);
            }
        } catch (IOException unreadable) {
            // Drawn again below.
        }
        Drawing drawing = FaceGenerator.draw(source);
        if (drawing == null) return null;
        // Only finished faces are saved, not initials or a drawing that lacks a slowly loaded part.
        if (file != null && drawing.face() && drawing.complete()) {
            try {
                DapperSightUtil.writeAtomically(file, drawing.png());
            } catch (IOException notSaved) {
                // Only means it is drawn again after a restart.
            }
        }
        return drawing;
    }

    /** Deletes pictures saved by older versions, then the oldest ones while the folder is too large. */
    private static void tidy(Path folder) {
        if (!Files.isDirectory(folder)) return;
        record Saved(Path file, long size, long modified) {
        }
        List<Saved> files = new ArrayList<>();
        long total = 0;
        try (var listing = Files.newDirectoryStream(folder, "*.{png,tmp}")) {
            for (Path file : listing) {
                if (!file.getFileName().toString().startsWith(SAVED_VERSION) || file.toString().endsWith(".tmp")) {
                    Files.deleteIfExists(file);
                    continue;
                }
                files.add(new Saved(file, Files.size(file), Files.getLastModifiedTime(file).toMillis()));
                total += files.getLast().size();
            }
            files.sort(Comparator.comparingLong(Saved::modified));
            for (Saved saved : files) {
                if (total <= SAVED_LIMIT_BYTES) break;
                Files.deleteIfExists(saved.file());
                total -= saved.size();
            }
        } catch (IOException | RuntimeException ignored) {
            // Tidying can wait until the next start.
        }
    }
}
