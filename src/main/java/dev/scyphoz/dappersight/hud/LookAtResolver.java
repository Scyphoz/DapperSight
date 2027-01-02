package dev.scyphoz.dappersight.hud;

import com.hypixel.hytale.assetstore.AssetPack;
import com.hypixel.hytale.builtin.crafting.component.BenchBlock;
import com.hypixel.hytale.component.Component;
import com.hypixel.hytale.component.ComponentAccessor;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.iterator.BlockIterator;
import com.hypixel.hytale.math.shape.Box;
import com.hypixel.hytale.math.vector.Transform;
import com.hypixel.hytale.protocol.Opacity;
import com.hypixel.hytale.server.core.asset.AssetModule;
import com.hypixel.hytale.server.core.asset.type.blockhitbox.BlockBoundingBoxes;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.asset.type.item.config.Item;
import com.hypixel.hytale.server.core.asset.type.item.config.ItemTranslationProperties;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.modules.block.BlockModule;
import com.hypixel.hytale.server.core.modules.block.components.ItemContainerBlock;
import com.hypixel.hytale.server.core.modules.collision.CollisionMath;
import com.hypixel.hytale.server.core.modules.entity.component.BoundingBox;
import com.hypixel.hytale.server.core.modules.entity.component.DisplayNameComponent;
import com.hypixel.hytale.server.core.modules.entity.component.ModelComponent;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.modules.entity.item.ItemComponent;
import com.hypixel.hytale.server.core.modules.entity.tracker.EntityTrackerSystems.EntityViewer;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatMap;
import com.hypixel.hytale.server.core.modules.entitystats.EntityStatValue;
import com.hypixel.hytale.server.core.modules.entitystats.asset.EntityStatType;
import com.hypixel.hytale.server.core.universe.world.chunk.section.BlockSection;
import com.hypixel.hytale.server.core.universe.world.storage.ChunkStore;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.util.FillerBlockUtil;
import com.hypixel.hytale.server.core.util.TargetUtil;
import dev.scyphoz.dappersight.config.HudSetting;
import dev.scyphoz.dappersight.config.HudSettings;
import dev.scyphoz.dappersight.hud.LookAtInfo.Line;
import dev.scyphoz.dappersight.hud.LookAtInfo.Stack;
import dev.scyphoz.dappersight.icons.EntityIcons;
import dev.scyphoz.dappersight.integration.ClaimsIntegration;
import dev.scyphoz.dappersight.util.DapperSightUtil;
import org.joml.Vector2d;
import org.joml.Vector3d;
import org.joml.Vector3i;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Resolves the entity or block under the player's crosshair and turns it into
 * a {@link LookAtInfo} for the HUD and the settings page's preview.
 *
 * Entity targets take priority: if the interaction ray hits a modelled entity
 * (not the player itself, and not behind a block), entity info is used; otherwise the resolver
 * falls back to a ray-cast against the world blocks. Dropped items count as
 * entity targets too, behind the Dropped Items switch (F8): they carry an
 * ItemComponent instead of a ModelComponent.
 */
public final class LookAtResolver {

    /** How far along the look ray blocks are searched, in blocks. */
    private static final int BLOCK_SEARCH_RANGE = 5;

    /** Most different items listed for a container: two full rows of the HUD's grid. */
    private static final int MAX_CONTENTS = DapperSightHud.CONTENTS_PER_ROW * 2;

    private LookAtResolver() {
    }

    /** Something a player can look at: an entity, or the block at a position. */
    public record Target(Store<EntityStore> world, @Nullable Ref<EntityStore> entity, @Nullable Vector3i block) {
    }

    /** What is under a player's crosshair, or null for nothing in reach. */
    @Nullable
    public static Target find(Ref<EntityStore> viewerRef, Store<EntityStore> store,
                              ComponentAccessor<EntityStore> accessor, HudSettings settings) {
        if (viewerRef == null || !viewerRef.isValid()) {
            return null;
        }

        // 1) Entity under the crosshair. Only one the player's game is showing: getTargetEntity would
        // also find players who are spectating or hidden from this one.
        Ref<EntityStore> entity = TargetUtil.getTargetVisibleEntity(viewerRef, accessor);
        if (entity != null && entity.isValid() && !entity.equals(viewerRef)) {
            ModelComponent model = store.getComponent(entity, ModelComponent.getComponentType());
            // F8: dropped items have no ModelComponent — the client draws the item
            // itself — but they carry ItemComponent with the stack they hold, so
            // they are recognisable too, behind the Dropped Items switch.
            boolean dropped = settings.isOn(HudSetting.SHOW_DROPPED)
                    && store.getComponent(entity, ItemComponent.getComponentType()) != null;
            if ((model != null || dropped) && !isBehindBlock(viewerRef, entity, store, accessor)) {
                return new Target(store, entity, null);
            }
        }

        // 2) Block under the crosshair.
        Vector3i block = TargetUtil.getTargetBlock(viewerRef, BLOCK_SEARCH_RANGE, accessor);
        return block == null ? null : new Target(store, null, block);
    }

    /** Whether a player's game is showing a target found earlier. Always true for blocks. */
    public static boolean isShownTo(Ref<EntityStore> viewerRef, @Nullable Target target,
                                    ComponentAccessor<EntityStore> accessor) {
        if (target == null || target.entity() == null) {
            return true;
        }
        EntityViewer viewer = accessor.getComponent(viewerRef, EntityViewer.getComponentType());
        return viewer != null && viewer.visible.contains(target.entity());
    }

    /**
     * Everything {@code settings} shows about a target as it is now, or null
     * when it is gone or belongs to another world.
     */
    @Nullable
    public static LookAtInfo describe(@Nullable Target target, Store<EntityStore> store, PlayerRef playerRef,
                                      HudSettings settings) {
        if (target == null || target.world() != store) {
            return null;
        }
        if (target.entity() != null) {
            if (!target.entity().isValid()) {
                return null;
            }
            // F8: an entity holding an ItemComponent is a dropped item, not a creature.
            return store.getComponent(target.entity(), ItemComponent.getComponentType()) != null
                    ? buildDroppedItemInfo(store, target.entity(), playerRef, settings)
                    : buildEntityInfo(store, target.entity(), playerRef, settings);
        }
        return buildBlockInfo(store, target.block(), playerRef, settings);
    }

    /**
     * Whether a block covers the crosshair in front of an entity. Hytale's
     * entity look-up ignores blocks, so without this mobs show through walls.
     *
     * Uses the same rule as Hytale's NPC sight: transparent blocks never hide
     * anything, and other blocks only where the ray meets their real hitbox, so
     * the gap above a slab or beside a fence post stays open.
     */
    private static boolean isBehindBlock(Ref<EntityStore> viewerRef, Ref<EntityStore> entity,
                                         Store<EntityStore> store, ComponentAccessor<EntityStore> accessor) {
        BoundingBox bounds = store.getComponent(entity, BoundingBox.getComponentType());
        TransformComponent transform = store.getComponent(entity, TransformComponent.getComponentType());
        if (bounds == null || transform == null) {
            return false;
        }

        Transform look = TargetUtil.getLook(viewerRef, accessor);
        Vector3d eye = look.getPosition();
        Vector3d direction = look.getDirection();
        Vector3d feet = transform.getPosition();
        Vector2d hit = new Vector2d(); // x = distance to where the ray enters a box.
        if (!CollisionMath.intersectRayAABB(eye, direction, feet.x, feet.y, feet.z, bounds.getBoundingBox(), hit)
                || hit.x <= 0) {
            return false;
        }

        double entityDistance = hit.x;
        ChunkStore chunkStore = store.getExternalData().getWorld().getChunkStore();
        // iterate() returns false when the visitor stops it early, i.e. a block was hit.
        return !BlockIterator.iterate(eye, direction, entityDistance,
                (x, y, z, px, py, pz, qx, qy, qz) ->
                        !blockCoversRay(chunkStore, x, y, z, eye, direction, entityDistance, hit));
    }

    /** Whether the ray meets the hitbox of the block at x, y, z before {@code maxDistance}. */
    private static boolean blockCoversRay(ChunkStore chunkStore, int x, int y, int z,
                                          Vector3d eye, Vector3d direction, double maxDistance, Vector2d hit) {
        BlockSection section = sectionAt(chunkStore, x, y, z);
        if (section == null) {
            return false;
        }
        BlockType block = BlockType.getAssetMap().getAsset(section.get(x, y, z));
        if (block == null || block.getId().equals("Empty") || block.getOpacity() == Opacity.Transparent) {
            return false;
        }
        BlockBoundingBoxes hitbox = BlockBoundingBoxes.getAssetMap().getAsset(block.getHitboxTypeIndex());
        if (hitbox == null) {
            return false;
        }
        // Hitboxes of multi-block objects are relative to their base block.
        Vector3i base = basePosition(section, x, y, z);
        for (Box box : hitbox.get(section.getRotationIndex(x, y, z)).getDetailBoxes()) {
            if (CollisionMath.intersectRayAABB(eye, direction, base.x, base.y, base.z, box, hit)
                    && hit.x < maxDistance) {
                return true;
            }
        }
        return false;
    }

    /** The loaded block section containing a world position, or null. */
    @Nullable
    private static BlockSection sectionAt(ChunkStore chunkStore, int x, int y, int z) {
        Ref<ChunkStore> ref = chunkStore.getChunkSectionReferenceAtBlock(x, y, z);
        return ref == null || !ref.isValid()
                ? null
                : chunkStore.getStore().getComponent(ref, BlockSection.getComponentType());
    }

    /**
     * Position of the real block behind x, y, z. The extra cells of a multi-block
     * object are "filler" that stores the offset to its base block.
     */
    private static Vector3i basePosition(BlockSection section, int x, int y, int z) {
        int filler = section.getFiller(x, y, z);
        return filler == 0
                ? new Vector3i(x, y, z)
                : new Vector3i(x - FillerBlockUtil.unpackX(filler), y - FillerBlockUtil.unpackY(filler),
                z - FillerBlockUtil.unpackZ(filler));
    }

    private static LookAtInfo buildEntityInfo(Store<EntityStore> store, Ref<EntityStore> entity,
                                              PlayerRef playerRef, HudSettings settings) {
        // The entity's display name is a localised Message. Resolve it to plain text
        // in the player's language for inline CustomUI markup (which needs a String),
        // falling back to "Entity" when no display name exists.
        String title = "Entity";
        DisplayNameComponent displayName = store.getComponent(entity, DisplayNameComponent.getComponentType());
        if (displayName != null) {
            String resolved = DapperSightUtil.resolveMessageText(displayName.getDisplayName(), playerRef);
            if (resolved != null && !resolved.isBlank()) {
                title = resolved;
            }
        }

        List<Line> lines = new ArrayList<>();
        if (settings.isOn(HudSetting.SHOW_HEALTH)) {
            EntityStatMap stats = store.getComponent(entity, EntityStatMap.getComponentType());
            EntityStatValue health = stats == null ? null : stats.get(EntityStatType.getAssetMap().getIndex("Health"));
            if (health != null) {
                lines.add(new Line(HudSetting.HEALTH_COLOUR, "Health: ",
                        "%d / %d".formatted(Math.round(health.get()), Math.round(health.getMax()))));
            }
        }
        EntityIcons.Icon face = settings.isOn(HudSetting.SHOW_ICON)
                ? EntityIcons.find(playerRef.getUuid(), entity, store) : null;
        return new LookAtInfo(title, null, face, lines, List.of());
    }

    /**
     * Information about a dropped item (F8): the item's name and picture, how
     * many are in the stack, and where the drop lies. The picture is the item's
     * own, drawn by the HUD from its id, as for a block item — there is no
     * creature face to draw. The Dropped Items switch already decided the target
     * is shown (see {@link #find}), so the count line needs no further check.
     * The Source and Claim lines follow the block rules exactly (owner,
     * 2027-01-02): Source behind the Block Source switch, Claim behind Show
     * Contents, in the block line order.
     */
    @Nullable
    private static LookAtInfo buildDroppedItemInfo(Store<EntityStore> store, Ref<EntityStore> entity,
                                                   PlayerRef playerRef, HudSettings settings) {
        ItemComponent itemComponent = store.getComponent(entity, ItemComponent.getComponentType());
        ItemStack stack = itemComponent == null ? null : itemComponent.getItemStack();
        if (ItemStack.isEmpty(stack)) {
            return null; // Picked up or merged away between the look-up and this tick.
        }
        Item item = Item.getAssetMap().getAsset(stack.getItemId());
        if (item == null) {
            return null; // An item the server's assets do not know about.
        }

        // The drop's whole-block cell: the Position line and the claim look-up
        // both want it. Floored, so the drop reads as the block it lies in, and
        // %d takes the int fields directly, as the block Position line does.
        TransformComponent transform = store.getComponent(entity, TransformComponent.getComponentType());
        Vector3i cell = null;
        if (transform != null) {
            Vector3d position = transform.getPosition();
            cell = new Vector3i((int) Math.floor(position.x()), (int) Math.floor(position.y()),
                    (int) Math.floor(position.z()));
        }

        List<Line> lines = new ArrayList<>();
        if (cell != null && settings.isOn(HudSetting.SHOW_POSITION)) {
            lines.add(new Line(HudSetting.POSITION_COLOUR, "Position: ",
                    "%d, %d, %d".formatted(cell.x, cell.y, cell.z)));
        }
        // Source, as for a block: the block the item places when it places one,
        // else the item's own asset pack. Null when unknown, and then no line.
        if (settings.isOn(HudSetting.SHOW_SOURCE)) {
            String blockId = item.getBlockId();
            BlockType block = blockId == null ? null : BlockType.getAssetMap().getAsset(blockId);
            String source = sourceOf(block, item);
            if (source != null) {
                lines.add(new Line(HudSetting.SOURCE_COLOUR, "Source: ", source));
            }
        }
        // The claim at the drop, as for a block: the Claim line shares the Show
        // Contents setting, so both appear or vanish together. The contents
        // privacy lock only ever gates contents, never this line.
        ClaimsIntegration.ClaimInfo claim = cell != null && settings.isOn(HudSetting.SHOW_CONTENTS)
                ? ClaimsIntegration.claimAt(playerRef, store.getExternalData().getWorld().getName(), cell)
                : null;
        if (claim != null) {
            lines.add(new Line(HudSetting.CONTENTS_COLOUR, "Claim: ", claim.display()));
        }
        lines.add(new Line(HudSetting.COUNT_COLOUR, "Count: ", Integer.toString(stack.getQuantity())));

        String icon = settings.isOn(HudSetting.SHOW_ICON) ? item.getId() : null;
        return new LookAtInfo(itemName(item, playerRef), icon, null, lines, List.of());
    }

    @Nullable
    private static LookAtInfo buildBlockInfo(Store<EntityStore> store, Vector3i target, PlayerRef playerRef,
                                             HudSettings settings) {
        ChunkStore chunkStore = store.getExternalData().getWorld().getChunkStore();
        BlockSection section = sectionAt(chunkStore, target.x, target.y, target.z);
        if (section == null) {
            return null;
        }

        // Unwrap multi-block objects to their base block. The base can lie in a
        // neighbouring section, and a section only knows its own blocks.
        Vector3i base = basePosition(section, target.x, target.y, target.z);
        BlockSection baseSection = sectionAt(chunkStore, base.x, base.y, base.z);
        if (baseSection == null) {
            return null;
        }
        BlockType block = BlockType.getAssetMap().getAsset(baseSection.get(base.x, base.y, base.z));
        if (block == null || block.getId().equals("Empty")) {
            return null;
        }
        Item item = block.getItem();

        List<Line> lines = new ArrayList<>();
        List<Stack> contents = new ArrayList<>();
        if (settings.isOn(HudSetting.SHOW_POSITION)) {
            lines.add(new Line(HudSetting.POSITION_COLOUR, "Position: ",
                    "%d, %d, %d".formatted(target.x, target.y, target.z)));
        }
        if (settings.isOn(HudSetting.SHOW_TIER)) {
            addBenchTier(lines, chunkStore, base, block);
        }
        if (settings.isOn(HudSetting.SHOW_SOURCE)) {
            String source = sourceOf(block, item);
            if (source != null) {
                lines.add(new Line(HudSetting.SOURCE_COLOUR, "Source: ", source));
            }
        }
        // Claim information, when a claims integration is on. The claim line and the
        // contents share the Show Contents setting, so both appear or vanish together.
        ClaimsIntegration.ClaimInfo claim = settings.isOn(HudSetting.SHOW_CONTENTS)
                ? ClaimsIntegration.claimAt(playerRef, store.getExternalData().getWorld().getName(), base)
                : null;
        if (claim != null) {
            lines.add(new Line(HudSetting.CONTENTS_COLOUR, "Claim: ", claim.display()));
        }
        if (settings.isOn(HudSetting.SHOW_CONTENTS)) {
            ItemContainerBlock container = blockComponent(chunkStore, base, ItemContainerBlock.getComponentType());
            if (container != null
                    // The contents privacy lock: when an installed claims mod's gating
                    // cannot be honoured (its integration is off, or its API could not
                    // be read), contents stay hidden for everyone. This sits outside
                    // the Show Contents setting and the server restrictions, so
                    // neither can override it.
                    && !ClaimsIntegration.contentsLockedOff()
                    // In a claim the viewer has no container access in, the contents stay
                    // hidden: showing them would reveal what the claim protects. Outside
                    // claims, nothing changes. The claim line above still shows either way.
                    && (claim == null || claim.containerAccess())) {
                addContents(lines, contents, container.getItemContainer(), container.getDroplist() != null);
            }
        }

        String icon = item != null && settings.isOn(HudSetting.SHOW_ICON) ? item.getId() : null;
        return new LookAtInfo(blockName(block, item, playerRef), icon, null, lines, contents);
    }

    /** The block's name in the player's language, or its id when it has none. */
    private static String blockName(BlockType block, @Nullable Item item, PlayerRef playerRef) {
        return item == null ? block.getId() : itemName(item, playerRef);
    }

    /** The item's name in the player's language, or its id when it has none. */
    private static String itemName(Item item, PlayerRef playerRef) {
        ItemTranslationProperties translations = item.getTranslationProperties();
        String key = translations == null ? null : translations.getName();
        String name = key == null ? null : DapperSightUtil.resolveMessageText(Message.translation(key), playerRef);
        return name == null || name.isBlank() ? item.getId() : name;
    }

    /** Adds a bench's upgrade tier. Benches that can't be upgraded have none to show. */
    private static void addBenchTier(List<Line> lines, ChunkStore chunkStore, Vector3i base, BlockType block) {
        ComponentType<ChunkStore, BenchBlock> type;
        try {
            type = BenchBlock.getComponentType();
        } catch (RuntimeException craftingDisabled) {
            return; // The server runs without Hytale's crafting plugin.
        }
        BenchBlock bench = blockComponent(chunkStore, base, type);
        if (bench == null) {
            return;
        }
        boolean upgradable = block.getBench() == null || block.getBench().getTierLevel(1) != null;
        if (upgradable || bench.getTierLevel() > 1) {
            lines.add(new Line(HudSetting.TIER_COLOUR, "Tier: ", Integer.toString(bench.getTierLevel())));
        }
    }

    /**
     * "Hytale", or the name of the mod whose asset pack adds the block. Null
     * when unknown. The block may be null — a dropped item that places no block
     * answers from its own asset pack alone (owner, 2027-01-02).
     */
    @Nullable
    private static String sourceOf(@Nullable BlockType block, @Nullable Item item) {
        String packName = block == null ? null : BlockType.getAssetMap().getAssetPack(block.getId());
        if (packName == null && item != null) {
            packName = Item.getAssetMap().getAssetPack(item.getId());
        }
        AssetPack pack = packName == null ? null : AssetModule.get().getAssetPack(packName);
        if (pack == null) {
            return packName;
        }
        return pack.isCoreMod() ? "Hytale" : pack.getManifest().getName();
    }

    /**
     * Adds a container's summary line and its items, with equal items counted
     * together.
     *
     * @param unopened the container still has a loot list, so its items don't
     *                 exist until someone opens it
     */
    static void addContents(List<Line> lines, List<Stack> contents, @Nullable ItemContainer container,
                            boolean unopened) {
        Map<String, Long> totals = new LinkedHashMap<>();
        int used = 0;
        int slots = container == null ? 0 : container.getCapacity();
        for (short slot = 0; slot < slots; slot++) {
            ItemStack stack = container.getItemStack(slot);
            if (ItemStack.isEmpty(stack)) continue;
            used++;
            totals.merge(stack.getItemId(), (long) stack.getQuantity(), Long::sum);
        }

        String summary = used > 0 ? "%d / %d slots".formatted(used, slots)
                : unopened ? "Not opened yet" : "Empty";
        if (totals.size() > MAX_CONTENTS) {
            summary += " (+%d more)".formatted(totals.size() - MAX_CONTENTS);
        }
        lines.add(new Line(HudSetting.CONTENTS_COLOUR, "Contents: ", summary));
        totals.entrySet().stream().limit(MAX_CONTENTS)
                .forEach(entry -> contents.add(new Stack(entry.getKey(), entry.getValue())));
    }

    /** A component stored with the block at a position (its container, bench...), or null. */
    @Nullable
    private static <T extends Component<ChunkStore>> T blockComponent(ChunkStore chunkStore, Vector3i at,
                                                                      ComponentType<ChunkStore, T> type) {
        Ref<ChunkStore> section = chunkStore.getChunkSectionReferenceAtBlock(at.x, at.y, at.z);
        if (type == null || section == null || !section.isValid()) {
            return null;
        }
        Ref<ChunkStore> block = BlockModule.getBlockEntity(chunkStore.getStore(), section, at.x, at.y, at.z);
        return block == null || !block.isValid() ? null : chunkStore.getStore().getComponent(block, type);
    }
}
