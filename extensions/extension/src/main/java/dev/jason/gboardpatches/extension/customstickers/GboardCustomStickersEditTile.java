package dev.jason.gboardpatches.extension.customstickers;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.net.Uri;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;

import dev.jason.gboardpatches.extension.keyboard.GboardKeyboardLayoutSettingsGroupFeature;
import dev.jason.gboardpatches.extension.settings.GboardPatchesSettings;
import dev.jason.gboardpatches.extension.settings.GboardPatchesSettingsActivity;

/**
 * The last tile of every custom pack in the keyboard. Gboard thinks it is a sticker; the patched
 * commitContent call sees it being sent and opens the sticker settings instead. It stays hidden
 * until that call has handled a real sticker, so the tile itself can never end up in a chat.
 */
final class GboardCustomStickersEditTile {
    private static final String PREF_HOOK_WORKS = "pref_custom_stickers_commit_hook_seen";
    private static final String FILE_NAME = "gboard_patches_edit_stickers.png";
    private static final int SIZE = 256;

    private GboardCustomStickersEditTile() { }

    static void noteHookWorks(Context context) {
        SharedPreferences preferences = GboardPatchesSettings.preferencesOrNull(context);
        if (preferences != null && !preferences.getBoolean(PREF_HOOK_WORKS, false)) {
            preferences.edit().putBoolean(PREF_HOOK_WORKS, true).apply();
        }
    }

    /** The tile's image, or null while it must stay hidden. */
    static Uri uri(Context context) throws IOException {
        SharedPreferences preferences = GboardPatchesSettings.preferencesOrNull(context);
        if (preferences == null || !preferences.getBoolean(PREF_HOOK_WORKS, false)) return null;
        File file = file(context);
        if (!file.isFile()) Files.write(file.toPath(), draw());
        return Uri.fromFile(file);
    }

    static boolean isTile(Context context, byte[] image) throws IOException {
        File file = file(context);
        return file.length() == image.length
                && Arrays.equals(Files.readAllBytes(file.toPath()), image);
    }

    static void openSettings(Context context) {
        context.startActivity(new Intent(context, GboardPatchesSettingsActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putStringArrayListExtra(GboardPatchesSettingsActivity.EXTRA_NAVIGATION_PATH,
                        new ArrayList<>(Arrays.asList(
                                GboardKeyboardLayoutSettingsGroupFeature.class.getName(),
                                GboardCustomStickersSettingsFeature.class.getName()))));
    }

    private static File file(Context context) {
        return new File(context.getFilesDir(), FILE_NAME);
    }

    /** A plus in a ring, in a gray that shows on light and dark keyboards. */
    private static byte[] draw() {
        Bitmap bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(0xFF80868B);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(SIZE / 16f);
        float middle = SIZE / 2f;
        float arm = SIZE / 6f;
        canvas.drawCircle(middle, middle, SIZE * 0.36f, paint);
        canvas.drawLine(middle - arm, middle, middle + arm, middle, paint);
        canvas.drawLine(middle, middle - arm, middle, middle + arm, paint);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, output);
        return output.toByteArray();
    }
}
