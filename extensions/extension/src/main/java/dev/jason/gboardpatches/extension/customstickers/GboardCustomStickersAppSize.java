package dev.jason.gboardpatches.extension.customstickers;

import android.content.ClipDescription;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.inputmethodservice.InputMethodService;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputContentInfo;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

import dev.jason.gboardpatches.extension.settings.GboardPatchesSettings;

/**
 * Sends custom stickers at a size chosen per app. Apps that show a sticker as an ordinary image,
 * such as Discord, draw it at its pixel size, so a 512 px sticker fills the chat.
 */
public final class GboardCustomStickersAppSize {
    private static final String TAG = "GboardPatches";
    private static final String PREF_SIZES = "pref_custom_stickers_app_sizes";
    private static final String PREF_EMOJI = "pref_custom_stickers_emoji_size";
    /** About the size of an emoji sent on its own. */
    static final int EMOJI_SIZE = 48;
    static final String DISCORD = "com.discord";
    /** Discord draws its own stickers at 160 dp and image attachments at their pixel size. */
    static final int DISCORD_SIZE = 160;
    static final int MIN_SIZE = 96;
    /** Also means "as it is": no sticker is larger. */
    static final int FULL_SIZE = GboardCustomStickersStore.MAX_STICKER_EDGE_PX;
    static final int STEP = 16;

    private static volatile WeakReference<InputMethodService> keyboard = new WeakReference<>(null);

    private GboardCustomStickersAppSize() { }

    public static void noteKeyboard(InputMethodService ime) {
        if (keyboard.get() != ime) keyboard = new WeakReference<>(ime);
    }

    /** Discord, then every app a custom sticker was sent to, with its size. */
    static Map<String, Integer> sizes(SharedPreferences preferences) {
        Map<String, Integer> sizes = new LinkedHashMap<>();
        sizes.put(DISCORD, DISCORD_SIZE);
        try {
            JSONObject saved = new JSONObject(preferences.getString(PREF_SIZES, "{}"));
            for (Iterator<String> apps = saved.keys(); apps.hasNext(); ) {
                String app = apps.next();
                sizes.put(app, Math.max(MIN_SIZE, Math.min(FULL_SIZE,
                        saved.optInt(app, FULL_SIZE))));
            }
        } catch (JSONException | ClassCastException malformed) {
            // Keeps the defaults.
        }
        return sizes;
    }

    static boolean save(SharedPreferences preferences, String app, int size) {
        Map<String, Integer> sizes = sizes(preferences);
        sizes.put(app, size);
        return preferences.edit().putString(PREF_SIZES, new JSONObject(sizes).toString()).commit();
    }

    static boolean emojiSize(SharedPreferences preferences) {
        return preferences.getBoolean(PREF_EMOJI, false);
    }

    static boolean saveEmojiSize(SharedPreferences preferences, boolean enabled) {
        return preferences.edit().putBoolean(PREF_EMOJI, enabled).commit();
    }

    /** The size for this app, or emoji size everywhere while that is on; an app seen for the first time is listed at full size. */
    static int sizeFor(Context context, String app) {
        SharedPreferences preferences = GboardPatchesSettings.preferencesOrNull(context);
        if (preferences == null || app == null) return FULL_SIZE;
        Integer size = sizes(preferences).get(app);
        if (size == null) save(preferences, app, size = FULL_SIZE);
        return emojiSize(preferences) ? EMOJI_SIZE : size;
    }

    /** The image fitted into {@code size}, in its own format; null when it can stay as it is. */
    static byte[] scaled(byte[] image, int size) {
        if (size >= FULL_SIZE || GboardCustomStickersStore.isAnimated(image)) return null;
        BitmapFactory.Options options = new BitmapFactory.Options();
        Bitmap source = BitmapFactory.decodeByteArray(image, 0, image.length, options);
        if (source == null) return null;
        int edge = Math.max(source.getWidth(), source.getHeight());
        // A still GIF cannot be written back as a GIF.
        if (edge <= size || "image/gif".equals(options.outMimeType)) return null;
        float scale = (float) size / edge;
        Bitmap small = Bitmap.createScaledBitmap(source,
                Math.max(1, Math.round(source.getWidth() * scale)),
                Math.max(1, Math.round(source.getHeight() * scale)), true);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        boolean written = "image/webp".equals(options.outMimeType)
                ? small.compress(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                        ? Bitmap.CompressFormat.WEBP_LOSSLESS : Bitmap.CompressFormat.WEBP,
                        100, output)
                : small.compress(Bitmap.CompressFormat.PNG, 100, output);
        return written ? output.toByteArray() : null;
    }

    /**
     * Patched over every {@link InputConnection#commitContent} call in Gboard. Anything that is
     * not a custom sticker, and any failure, goes through exactly as Gboard sent it.
     */
    public static boolean commitContent(InputConnection input, InputContentInfo content, int flags,
            Bundle options) {
        InputContentInfo resized = null;
        try {
            InputMethodService ime = keyboard.get();
            byte[] image = customImage(ime, content);
            if (image != null && GboardCustomStickersEditTile.isTile(ime, image)) {
                GboardCustomStickersEditTile.openSettings(ime);
                return true;
            }
            if (image != null) resized = resized(ime, content, image);
        } catch (Throwable failure) {
            Log.w(TAG, "Failed to resize a sticker for this app", failure);
        }
        return resized == null ? input.commitContent(content, flags, options)
                : input.commitContent(resized,
                        flags | InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, options);
    }

    /** The image being sent, or null when it cannot be a custom sticker. */
    private static byte[] customImage(InputMethodService ime, InputContentInfo content)
            throws IOException {
        if (ime == null || content == null || GboardCustomStickersStore.load(ime).isEmpty()) {
            return null;
        }
        try (InputStream stream = ime.getContentResolver()
                .openInputStream(content.getContentUri())) {
            return read(stream);
        }
    }

    private static InputContentInfo resized(InputMethodService ime, InputContentInfo content,
            byte[] image) throws Exception {
        Context context = ime.getApplicationContext();
        EditorInfo editor = ime.getCurrentInputEditorInfo();
        String name = customSticker(context, image);
        if (editor == null || name == null) return null;
        GboardCustomStickersEditTile.noteHookWorks(context);
        int size = sizeFor(context, editor.packageName);
        byte[] small = scaled(image, size);
        if (small == null) return null;
        Uri uri = GboardCustomStickersSuggestions.share(context, size + "-" + name, small);
        ClipDescription description = content.getDescription();
        return new InputContentInfo(uri, new ClipDescription(description.getLabel(),
                new String[] {GboardCustomStickersSuggestions.mimeOf(name)}), content.getLinkUri());
    }

    /** Null when larger than any sticker. */
    private static byte[] read(InputStream stream) throws IOException {
        if (stream == null) return null;
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[16 * 1024];
        for (int read; (read = stream.read(buffer)) != -1; ) {
            if (output.size() + read > GboardCustomStickersStore.MAX_STICKER_BYTES) return null;
            output.write(buffer, 0, read);
        }
        return output.toByteArray();
    }

    /**
     * The file name of the custom sticker with exactly these bytes, or null. Gboard shares a copy
     * under a name of its own, so the content is what tells custom stickers from other images.
     */
    static String customSticker(Context context, byte[] image) throws IOException {
        for (GboardCustomStickersStore.Pack pack : GboardCustomStickersStore.load(context)) {
            for (String sticker : pack.stickers) {
                File file = GboardCustomStickersStore.stickerFile(context, pack.id, sticker);
                if (file.length() == image.length
                        && Arrays.equals(Files.readAllBytes(file.toPath()), image)) {
                    return sticker;
                }
            }
        }
        return null;
    }
}
