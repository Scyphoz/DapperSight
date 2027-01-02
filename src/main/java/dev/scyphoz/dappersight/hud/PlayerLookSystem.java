package dev.scyphoz.dappersight.hud;

import com.hypixel.hytale.component.ArchetypeChunk;
import com.hypixel.hytale.component.CommandBuffer;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.component.query.Query;
import com.hypixel.hytale.component.system.tick.EntityTickingSystem;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.pages.CustomUIPage;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import dev.scyphoz.dappersight.DapperSight;
import dev.scyphoz.dappersight.config.HudSetting;
import dev.scyphoz.dappersight.config.HudSettings;
import dev.scyphoz.dappersight.pages.DapperSightSettingsPage;

import javax.annotation.Nonnull;

/**
 * Ticking system that resolves what every player is looking at, about 10 times
 * a second, and keeps their DapperSight HUD up to date. Players who have switched
 * the HUD off are skipped.
 */
public class PlayerLookSystem extends EntityTickingSystem<EntityStore> {

    private final Query<EntityStore> query = Query.and(Player.getComponentType());

    @Override
    public void tick(float dt, int index, @Nonnull ArchetypeChunk<EntityStore> archetypeChunk,
                     @Nonnull Store<EntityStore> store, @Nonnull CommandBuffer<EntityStore> commandBuffer) {
        Player player = archetypeChunk.getComponent(index, Player.getComponentType());
        PlayerRef playerRef = archetypeChunk.getComponent(index, PlayerRef.getComponentType());
        if (player == null || playerRef == null || LookAtHudService.hasLeft(playerRef)) {
            return;
        }

        update(player, playerRef, archetypeChunk.getReferenceTo(index), store, commandBuffer);

        // Left while this ran (the event comes from another thread): drop what was just stored.
        if (LookAtHudService.hasLeft(playerRef)) {
            DapperSight.forget(playerRef);
        }
    }

    private static void update(Player player, PlayerRef playerRef, Ref<EntityStore> viewer,
                               Store<EntityStore> store, CommandBuffer<EntityStore> commandBuffer) {
        // Leave the HUD alone while a page is open: rebuilding it then can corrupt the page on
        // the client. It catches up on the first tick after the page closes. Our own settings
        // page shows the target in its preview meanwhile.
        CustomUIPage page = player.getPageManager().getCustomPage();
        if (page != null) {
            if (page instanceof DapperSightSettingsPage settingsPage && settingsPage.wantsTarget()) {
                // The preview shows every detail whatever the player's settings, so it
                // looks for dropped items too (F8).
                settingsPage.showTarget(LookAtResolver.describe(
                        LookAtResolver.find(viewer, store, commandBuffer, HudSettings.SHOW_ALL),
                        store, playerRef, HudSettings.SHOW_ALL));
            }
            return;
        }

        // A few times a second looks instant and saves most of the work.
        if (!LookAtHudService.lookDue(playerRef)) {
            return;
        }

        // HUD switched off by this player: hide it if it is still showing, and do no look-up.
        HudSettings settings = DapperSight.settings().allowed(playerRef);
        LookAtInfo info = null;
        if (settings.isOn(HudSetting.ENABLED)) {
            LookAtResolver.Target target = LookAtResolver.find(viewer, store, commandBuffer, settings);
            info = LookAtResolver.describe(target, store, playerRef, settings);
            if (info != null) {
                LookAtHudService.rememberTarget(playerRef, target);
            }
        }
        LookAtHudService.refresh(player, playerRef, info, settings);
    }

    @Nonnull
    @Override
    public Query<EntityStore> getQuery() {
        return this.query;
    }
}