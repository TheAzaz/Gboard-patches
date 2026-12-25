package dev.jason.gboardpatches.extension.customstickers;

import android.content.ClipDescription;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.inputmethodservice.InputMethodService;
import android.net.Uri;
import android.util.Log;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputContentInfo;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Finds stickers whose tags match the word just typed, and sends one to the app. */
public final class GboardCustomStickersSuggestions {
    private static final String TAG = "GboardPatches";
    public static final String PREF_ENABLED = "pref_custom_stickers_suggestions";
    static final int MAX_MATCHES = 8;
    static final int MIN_WORD_LENGTH = 2;
    // Gboard's own FileProvider; its "content" root is files/share_content/.
    private static final String FILE_PROVIDER =
            "com.google.android.libraries.inputmethod.fileprovider.CrashResistantFileProvider";
    private static final String SHARE_ROOT = "share_content";
    private static final String SHARE_FOLDER = "gboard_patches_stickers";

    private GboardCustomStickersSuggestions() { }

    /** One suggested sticker. */
    public static final class Match {
        public final String packId;
        public final String fileName;

        Match(String packId, String fileName) {
            this.packId = packId;
            this.fileName = fileName;
        }

        public File file(Context context) {
            return GboardCustomStickersStore.stickerFile(context, packId, fileName);
        }
    }

    public static boolean enabled(SharedPreferences preferences) {
        return preferences != null && preferences.getBoolean(PREF_ENABLED, true);
    }

    /**
     * Stickers tagged with {@code word}, from packs shown in the keyboard, whose image type the
     * field takes ({@code accepted} is {@link EditorInfo#contentMimeTypes}). Never throws.
     */
    public static List<Match> find(Context context, String word, String[] accepted) {
        try {
            if (accepted == null || accepted.length == 0
                    || tooShort(normalize(word))) {
                return Collections.emptyList();
            }
            List<GboardCustomStickersStore.Pack> shown = new ArrayList<>();
            for (GboardCustomStickersStore.Pack pack : GboardCustomStickersStore.load(context)) {
                if (!pack.tags.isEmpty() && !Boolean.FALSE.equals(
                        GboardCustomStickersRuntime.isShownInKeyboard(context, pack.id))) {
                    shown.add(pack);
                }
            }
            List<Match> matches = match(shown, word);
            matches.removeIf(found -> !accepts(accepted, mimeOf(found.fileName)));
            return matches;
        } catch (Throwable failure) {
            Log.w(TAG, "Failed to match sticker tags", failure);
            return Collections.emptyList();
        }
    }

    static List<Match> match(List<GboardCustomStickersStore.Pack> packs, String word) {
        String wanted = normalize(word);
        List<Match> matches = new ArrayList<>();
        if (tooShort(wanted)) return matches;
        for (GboardCustomStickersStore.Pack pack : packs) {
            for (String sticker : pack.stickers) {
                for (String tag : pack.tagsOf(sticker).split(",")) {
                    if (normalize(tag).equals(wanted)) {
                        matches.add(new Match(pack.id, sticker));
                        if (matches.size() == MAX_MATCHES) return matches;
                        break;
                    }
                }
            }
        }
        return matches;
    }

    /** One letter is too common to suggest on; one symbol, such as the emoji ❤, is not. */
    private static boolean tooShort(String word) {
        return word.isEmpty() || (word.length() < MIN_WORD_LENGTH
                && Character.getType(word.charAt(0)) != Character.OTHER_SYMBOL);
    }

    /** Case, accents and đ are ignored, so "cuoi" finds a sticker tagged "Cười". */
    static String normalize(String text) {
        if (text == null) return "";
        String stripped = Normalizer.normalize(text.trim(), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "");
        return stripped.replace('đ', 'd').replace('Đ', 'D').toLowerCase(Locale.ROOT);
    }

    /**
     * Copies the sticker where Gboard's FileProvider can serve it and commits it as content.
     * The typed word that found it is deleted first, when it is still before the cursor.
     * Returns false when the app does not take this image type; nothing changes then.
     */
    public static boolean send(InputMethodService ime, Match match, String typedWord)
            throws Exception {
        InputConnection input = ime.getCurrentInputConnection();
        EditorInfo editor = ime.getCurrentInputEditorInfo();
        if (input == null || editor == null) return false;
        String mime = mimeOf(match.fileName);
        if (!accepts(editor.contentMimeTypes, mime)) return false;
        Context context = ime.getApplicationContext();
        byte[] image = Files.readAllBytes(match.file(context).toPath());
        int size = GboardCustomStickersAppSize.sizeFor(context, editor.packageName);
        byte[] small = GboardCustomStickersAppSize.scaled(image, size);
        // The size is in the name, so an app never shows a cached copy of another size.
        Uri uri = small == null ? share(context, match.fileName, image)
                : share(context, size + "-" + match.fileName, small);
        InputContentInfo content = new InputContentInfo(uri,
                new ClipDescription("sticker", new String[] {mime}));
        if (typedWord != null && !typedWord.isEmpty()) {
            CharSequence before = input.getTextBeforeCursor(typedWord.length(), 0);
            if (before != null && typedWord.contentEquals(before)) {
                input.finishComposingText();
                input.deleteSurroundingText(typedWord.length(), 0);
            }
        }
        return input.commitContent(content, InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION,
                null);
    }

    /** Writes the image where Gboard's FileProvider can serve it to the app being typed in. */
    static Uri share(Context context, String fileName, byte[] image) throws Exception {
        File folder = new File(new File(context.getFilesDir(), SHARE_ROOT), SHARE_FOLDER);
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("No share folder");
        Files.write(new File(folder, fileName).toPath(), image);
        String authority = context.getPackageManager().getProviderInfo(
                new ComponentName(context, FILE_PROVIDER), 0).authority;
        return new Uri.Builder().scheme("content").authority(authority)
                .appendPath("content").appendPath(SHARE_FOLDER).appendPath(fileName)
                .build();
    }

    static String mimeOf(String fileName) {
        if (fileName.endsWith(".gif")) return "image/gif";
        if (fileName.endsWith(".webp")) return "image/webp";
        return "image/png";
    }

    static boolean accepts(String[] accepted, String mime) {
        if (accepted == null) return false;
        for (String type : accepted) {
            if (type != null && ClipDescription.compareMimeTypes(mime, type)) return true;
        }
        return false;
    }
}
