package dev.scyphoz.dappersight.util;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.hypixel.hytale.logger.HytaleLogger;
import com.hypixel.hytale.protocol.Color;
import com.hypixel.hytale.server.core.asset.common.CommonAsset;
import com.hypixel.hytale.server.core.asset.common.CommonAssetRegistry;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.modules.i18n.I18nModule;
import com.hypixel.hytale.server.core.universe.PlayerRef;

import javax.annotation.Nullable;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.awt.image.ColorModel;
import java.awt.image.DataBufferInt;
import java.awt.image.DirectColorModel;
import java.awt.image.Raster;
import java.awt.image.WritableRaster;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.text.Normalizer;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Shared helpers for DapperSight: text resolution, because the HUD renders
 * inline CustomUI markup that needs literal strings rather than {@link Message}
 * objects (which carry translation keys), text measurement ({@link TextWidth}),
 * used to size the HUD box, colour conversion, safe file writing, and reading
 * the game's own asset files and images.
 *
 * Translation lookup mirrors DapperMap's proven approach (DapperMapUtil.Lang):
 * read Hytale's message table for the player's language via I18nModule, and
 * never let a lookup failure break the HUD.
 */
public final class DapperSightUtil {

    private static final HytaleLogger LOGGER = HytaleLogger.get("DapperSight");
    private static final Set<String> LOGGED_ONCE = ConcurrentHashMap.newKeySet();

    private DapperSightUtil() {
    }

    /**
     * Resolves a {@link Message} to plain display text in the player's language.
     *
     * A Message built with {@code Message.translation(key)} carries its key in
     * {@code messageId}; we look that up in Hytale's message table. A raw message
     * (built with {@code Message.raw}) already holds literal text in
     * {@code rawText}. When the key cannot be resolved (no language file, or a
     * missing entry) we fall back to the raw text and finally to an empty string,
     * so the HUD always shows something sensible instead of crashing.
     */
    @Nullable
    public static String resolveMessageText(Message message, @Nullable PlayerRef player) {
        if (message == null) {
            return "";
        }

        // A translation-keyed message: look the key up in the player's language table.
        String messageId = message.getMessageId();
        if (messageId != null && !messageId.isBlank()) {
            String resolved = lookup(player, messageId);
            if (resolved != null) {
                return resolved;
            }
        }

        // Raw text (or an unresolved key): use whatever literal text the message holds.
        String rawText = message.getRawText();
        return rawText == null ? "" : rawText;
    }

    /**
     * Looks up a full translation key in Hytale's message table for the player's
     * current language (en-US when unknown), returning null if unavailable.
     */
    @Nullable
    private static String lookup(@Nullable PlayerRef player, String fullKey) {
        try {
            I18nModule i18n = I18nModule.get();
            if (i18n == null) {
                return null;
            }
            String language = player == null ? null : player.getLanguage();
            Map<String, String> messages = i18n.getMessages(
                    language == null || language.isBlank() ? "en-US" : language);
            if (messages == null) {
                return null;
            }
            return messages.get(fullKey);
        } catch (RuntimeException | LinkageError unavailable) {
            // Never let a text lookup break the HUD.
            return null;
        }
    }

    /** Text with control characters, such as line breaks, replaced by spaces. */
    public static String singleLine(@Nullable String value) {
        return value == null ? "" : value.replaceAll("\\p{Cntrl}", " ");
    }

    /**
     * Escapes a string for safe embedding in CustomUI markup Text values.
     * Mirrors DapperMap's escapeUiText: backslash and double-quote are escaped,
     * so the parser never sees a raw quote that would end the string early.
     */
    public static String escapeUiText(@Nullable String value) {
        return singleLine(value).replace("\\", "\\\\").replace("\"", "\\\"");
    }

    /**
     * A size scaled by a percent (the Interface Scale), rounded to the nearest
     * pixel. DapperMap scales its sizes the same way; see DapperMapUtil.
     */
    public static int scaled(int value, int percent) {
        return Math.round(value * percent / 100.0F);
    }

    /** An RGB colour as "#RRGGBB". */
    public static String toHex(int rgb) {
        return String.format("#%06X", rgb & 0xFFFFFF);
    }

    /** Parses "#RRGGBB" or "RRGGBB"; returns -1 when the text is neither. */
    public static int parseHex(@Nullable String text) {
        return text != null && text.matches("#?[0-9A-Fa-f]{6}")
                ? Integer.parseInt(text.replace("#", ""), 16) : -1;
    }

    /** A colour sent by the client, as 0xRRGGBB. */
    public static int rgb(Color colour) {
        return (colour.red & 0xFF) << 16 | (colour.green & 0xFF) << 8 | colour.blue & 0xFF;
    }

    /** Writes a file through a temporary copy, so a crash never leaves half a file. */
    public static void writeAtomically(Path file, byte[] bytes) throws IOException {
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.write(temp, bytes);
        try {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException notAtomic) {
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** Thread-safe map that drops its least recently used entry beyond {@code limit}. */
    public static <K, V> Map<K, V> lruMap(int limit) {
        return Collections.synchronizedMap(new LinkedHashMap<>(16, 0.75F, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
                return size() > limit;
            }
        });
    }

    /** Logs an information line once per {@code key} per server run (at most 512 keys). */
    public static void logInfoOnce(String key, String format, Object... args) {
        if (LOGGED_ONCE.size() < 512 && LOGGED_ONCE.add(key)) {
            LOGGER.atInfo().logVarargs(format, args);
        }
    }

    // ─── Game files and images ───────────────────────────────────────────

    /** PNG bytes for an image, or null on failure. Encodes in memory, without a temporary file. */
    @Nullable
    public static byte[] encodePng(BufferedImage image, int initialCapacity) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(initialCapacity);
        try (var stream = new MemoryCacheImageOutputStream(out)) {
            if (!ImageIO.write(image, "png", stream)) return null;
        } catch (IOException failed) {
            return null;
        }
        return out.toByteArray();
    }

    /** Folds {@code text} into a 64-bit FNV-1a hash (start from {@link #FNV64_OFFSET}). */
    public static long fnv64(long hash, CharSequence text) {
        for (int i = 0; i < text.length(); i++) hash = (hash ^ text.charAt(i)) * 0x100000001b3L;
        return hash;
    }

    /** FNV-1a 64-bit offset basis, the start value for {@link #fnv64}. */
    public static final long FNV64_OFFSET = 0xcbf29ce484222325L;

    /**
     * An asset path with forward slashes and no leading slash, or null when it is blank or
     * contains "..". Only ever used to look assets up, never to build file paths.
     */
    public static String cleanAssetPath(String path) {
        if (path == null || path.isBlank() || path.contains("..")) return null;
        String clean = path.replace('\\', '/');
        while (clean.startsWith("/")) clean = clean.substring(1);
        return clean;
    }

    /** A decoded PNG (or other ImageIO image), or null when it is missing or unreadable. */
    public static BufferedImage decodeImage(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return null;
        try {
            return ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (Exception ignored) {
            return null;
        }
    }

    /**
     * An ARGB image that uses {@code pixels} (row order, exactly width x height) as its own storage, so
     * nothing is copied. Don't change the array while the image is in use.
     */
    public static BufferedImage wrapArgb(int[] pixels, int width, int height) {
        if (pixels.length != width * height) throw new IllegalArgumentException("Pixel count doesn't match the size");
        DirectColorModel model = (DirectColorModel) ColorModel.getRGBdefault();
        WritableRaster raster = Raster.createPackedRaster(
                new DataBufferInt(pixels, pixels.length), width, height, width, model.getMasks(), null);
        return new BufferedImage(model, raster, false, null);
    }

    /**
     * Bounds {minX, minY, maxX + 1, maxY + 1} of the pixels whose alpha is above
     * {@code minAlpha}, or null when there are none. Reads the pixels once (not getRGB per pixel).
     */
    public static int[] opaqueBounds(BufferedImage image, int minAlpha) {
        int width = image.getWidth(), height = image.getHeight();
        int[] pixels = image.getRGB(0, 0, width, height, null, 0, width);
        int minX = width, minY = height, maxX = -1, maxY = -1;
        for (int y = 0; y < height; y++) {
            int rowStart = y * width;
            for (int x = 0; x < width; x++) {
                if ((pixels[rowStart + x] >>> 24) <= minAlpha) continue;
                if (x < minX) minX = x;
                if (x > maxX) maxX = x;
                if (y < minY) minY = y;
                maxY = y;
            }
        }
        return maxX < 0 ? null : new int[]{minX, minY, maxX + 1, maxY + 1};
    }

    /** Crops to the pixels whose alpha is above {@code minAlpha} and centres them on a transparent square; null when there are none. */
    @Nullable
    public static BufferedImage cropToSquare(@Nullable BufferedImage image, int minAlpha) {
        int[] box = image == null ? null : opaqueBounds(image, minAlpha);
        if (box == null) return null;
        int width = box[2] - box[0], height = box[3] - box[1], side = Math.max(width, height);
        BufferedImage square = new BufferedImage(side, side, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = square.createGraphics();
        try {
            graphics.drawImage(image.getSubimage(box[0], box[1], width, height),
                    (side - width) / 2, (side - height) / 2, null);
        } finally {
            graphics.dispose();
        }
        return square;
    }

    /** Common asset name for a model or texture path, or null for none or an unsafe path. */
    @Nullable
    public static String commonAssetName(@Nullable String path) {
        String name = cleanAssetPath(path);
        // Common asset names are relative to the Common folder; tolerate a leading "Common/".
        return name != null && name.startsWith("Common/") ? name.substring("Common/".length()) : name;
    }

    /** Content hash of a common asset (kept by the registry; nothing is read), or null. */
    public static String commonAssetHash(String path) {
        String name = commonAssetName(path);
        if (name == null) return null;
        try {
            CommonAsset asset = CommonAssetRegistry.getByName(name);
            return asset == null ? null : asset.getHash();
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /**
     * Bytes of a Hytale common asset (including mod-pack assets), or null when absent or empty.
     * Asset blobs are only weakly cached and may reload asynchronously, so this waits up to
     * {@code timeoutMs}: never on a world thread.
     *
     * @throws TimeoutException when the asset exists but didn't load in time; it may later
     */
    @Nullable
    public static byte[] commonAssetBytes(String path, long timeoutMs) throws TimeoutException {
        String name = commonAssetName(path);
        if (name == null) return null;
        try {
            CommonAsset asset = CommonAssetRegistry.getByName(name);
            if (asset == null) return null;
            byte[] bytes = asset.getBlob().get(timeoutMs, TimeUnit.MILLISECONDS);
            return bytes == null || bytes.length == 0 ? null : bytes;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        } catch (TimeoutException slow) {
            throw slow;
        } catch (Exception ignored) {
            return null;
        }
    }

    /** The value as an object, or null. */
    public static JsonObject jsonObject(JsonElement value) {
        return value != null && value.isJsonObject() ? value.getAsJsonObject() : null;
    }

    /** The value as a string, or null when it is not a JSON string. */
    public static String jsonString(JsonElement value) {
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? value.getAsString() : null;
    }

    /** The value as a boolean, or null when it is not a JSON boolean. */
    public static Boolean jsonBool(JsonElement value) {
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean()
                ? value.getAsBoolean() : null;
    }

    /** The value as a number, or {@code fallback} when it is not a JSON number. */
    public static double jsonNumber(JsonElement value, double fallback) {
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()
                ? value.getAsDouble() : fallback;
    }

    /**
     * Measures text as the client's HUD font draws it, so the HUD box can be sized
     * to fit. The server cannot ask the client for a text size, so this holds the
     * letter widths of that font (Nunito Sans), in thousandths of the font size.
     */
    public static final class TextWidth {

        /** Spare pixels per line, for rounding when the client scales its interface. */
        private static final int SLACK = 2;

        /** Letters outside the tables: wide enough for nearly all alphabets. */
        private static final int OTHER = 700;

        /** Chinese, Japanese and Korean characters fill a full square. */
        private static final int SQUARE = 1000;

        /** Space to ~ (U+0020 to U+007E). */
        private static final int[] ASCII = {
                260, 233, 404, 600, 600, 933, 701, 226, 326, 326, 450, 600, 233, 427, 233, 290,
                600, 600, 600, 600, 600, 600, 600, 600, 600, 600, 233, 233, 600, 600, 600, 447,
                947, 733, 679, 674, 747, 586, 551, 729, 764, 262, 331, 634, 548, 858, 741, 771,
                637, 771, 673, 618, 607, 731, 694, 1104, 655, 601, 593, 324, 290, 324, 600, 500,
                500, 533, 587, 465, 587, 534, 340, 590, 572, 237, 241, 508, 301, 861, 572, 560,
                587, 587, 365, 483, 358, 565, 518, 844, 530, 517, 466, 361, 271, 361, 600
        };

        /** Russian alphabet, А to я (U+0410 to U+044F). */
        private static final int[] CYRILLIC = {
                733, 663, 679, 546, 783, 586, 979, 639, 741, 741, 649, 743, 858, 764, 771, 758,
                637, 674, 607, 647, 854, 655, 796, 681, 1057, 1094, 794, 865, 663, 674, 1021, 675,
                544, 571, 552, 440, 598, 545, 794, 502, 588, 588, 534, 579, 665, 592, 571, 589,
                598, 476, 450, 528, 804, 540, 603, 557, 807, 833, 619, 740, 541, 495, 780, 544
        };

        /** Letters that are neither in the ranges above nor an accented form of one that is. */
        private static final String EXTRA = "ЄІҐєіґßæøÆØœŒıłŁđĐ";
        private static final int[] EXTRA_WIDTHS = {
                674, 262, 546, 496, 248, 440, 624, 862, 560, 983, 771, 911, 1049, 237, 301, 548,
                587, 747
        };

        private TextWidth() {
        }

        /** Width in pixels of one line of text at the given font size. */
        public static int of(String text, int fontSize) {
            if (text == null || text.isEmpty()) {
                return 0;
            }
            long total = 0;
            for (int c : text.codePoints().toArray()) {
                total += isSquare(c) ? SQUARE : letterWidth(c);
            }
            return (int) Math.ceil(total * fontSize / 1000.0) + SLACK;
        }

        private static int letterWidth(int c) {
            if (c > 126) {
                // An accented letter is as wide as its base letter.
                c = Normalizer.normalize(Character.toString(c), Normalizer.Form.NFD).codePointAt(0);
            }
            if (c < 32 || Character.getType(c) == Character.NON_SPACING_MARK) {
                return c < 32 ? ASCII[0] : 0; // Control characters are drawn as spaces.
            }
            if (c <= 126) {
                return ASCII[c - 32];
            }
            if (c >= 0x410 && c <= 0x44F) {
                return CYRILLIC[c - 0x410];
            }
            int extra = EXTRA.indexOf(c);
            return extra >= 0 ? EXTRA_WIDTHS[extra] : OTHER;
        }

        private static boolean isSquare(int c) {
            return c >= 0x1100 && c <= 0x11FF       // Korean letters
                    || c >= 0x2E80 && c <= 0xA4CF   // Chinese, Japanese
                    || c >= 0xAC00 && c <= 0xD7A3   // Korean syllables
                    || c >= 0xF900 && c <= 0xFAFF   // Chinese (compatibility)
                    || c >= 0xFF00 && c <= 0xFF60   // Full-width forms
                    || c >= 0x1F000;                // Emoji and rare Chinese
        }
    }
}
