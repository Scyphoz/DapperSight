package dev.scyphoz.dappersight.integration;

import com.hypixel.hytale.common.plugin.PluginIdentifier;
import com.hypixel.hytale.protocol.PlayerSkin;
import com.hypixel.hytale.server.core.asset.type.model.config.Model;
import com.hypixel.hytale.server.core.plugin.PluginBase;
import com.hypixel.hytale.server.core.plugin.PluginManager;
import dev.scyphoz.dappersight.util.DapperSightUtil;

import javax.annotation.Nullable;
import java.lang.reflect.Method;

/**
 * Optional link to DapperMap: creature and player faces come from its generator
 * and caches when it is installed, so a server with both mods draws each once.
 *
 * <p>DapperSight never needs DapperMap to be there. Its {@code DapperMapIcons}
 * class is found by name while the server runs, and every method here returns
 * null when DapperMap is missing, switched off, or older than that class.
 * Never call these on a world thread: DapperMap may have to draw the face.
 */
public final class DapperMapIntegration {

    private static final PluginIdentifier DAPPERMAP = new PluginIdentifier("Scyphoz", "DapperMap");
    private static final String ICONS_CLASS = "dev.scyphoz.dappermap.api.DapperMapIcons";

    /** DapperMap's methods, for the class loader they came from (a reloaded DapperMap has a new one). */
    private record Api(ClassLoader loader, @Nullable Method creatureFace, @Nullable Method playerFace) {
    }

    @Nullable
    private static volatile Api api;

    private DapperMapIntegration() {
    }

    /** A creature's face as a PNG, or null when DapperMap can't supply it. */
    @Nullable
    public static byte[] creatureFace(@Nullable String role, Model model) {
        Api found = find();
        return found == null ? null : call(found.creatureFace(), role, model);
    }

    /** A player's head as a PNG, or null when DapperMap can't supply it. */
    @Nullable
    public static byte[] playerFace(String username, PlayerSkin skin, @Nullable String helmetItemId) {
        Api found = find();
        return found == null ? null : call(found.playerFace(), username, skin, helmetItemId);
    }

    @Nullable
    private static byte[] call(@Nullable Method method, Object... arguments) {
        if (method == null) return null;
        try {
            return (byte[]) method.invoke(null, arguments);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failed) {
            Throwable cause = failed.getCause() != null ? failed.getCause() : failed;
            DapperSightUtil.logInfoOnce("dappermap-failed",
                    "DapperSight: DapperMap could not supply an icon (%s); drawing it here instead.", cause);
            return null;
        }
    }

    /** DapperMap's methods while an enabled DapperMap is installed, else null. */
    @Nullable
    private static Api find() {
        try {
            PluginManager plugins = PluginManager.get();
            PluginBase plugin = plugins == null ? null : plugins.getPlugin(DAPPERMAP);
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

    private static Api load(ClassLoader loader) {
        try {
            Class<?> icons = Class.forName(ICONS_CLASS, true, loader);
            Api found = new Api(loader,
                    icons.getMethod("creatureFace", String.class, Model.class),
                    icons.getMethod("playerFace", String.class, PlayerSkin.class, String.class));
            DapperSightUtil.logInfoOnce("dappermap-shared", "DapperSight: using DapperMap's creature and player icons.");
            return found;
        } catch (ReflectiveOperationException | LinkageError olderVersion) {
            DapperSightUtil.logInfoOnce("dappermap-older",
                    "DapperSight: this DapperMap version can't share its icons, so DapperSight draws its own.");
            return new Api(loader, null, null);
        }
    }
}
