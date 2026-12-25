package dev.jason.gboardpatches.extension.customstickers;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.ByteArrayOutputStream;
import java.util.List;

import dev.jason.gboardpatches.extension.settings.GboardPatchesSettings;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {26, 35})
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class GboardCustomStickersAppSizeTest {
    private final Context context = RuntimeEnvironment.getApplication();

    @Test public void remembersOneSizePerApp() {
        SharedPreferences preferences = context.getSharedPreferences("sizes", 0);
        assertEquals(Integer.valueOf(160),
                GboardCustomStickersAppSize.sizes(preferences).get("com.discord"));
        assertTrue(GboardCustomStickersAppSize.save(preferences, "com.discord", 208));
        assertTrue(GboardCustomStickersAppSize.save(preferences, "org.example", 9999));
        assertEquals(Integer.valueOf(208),
                GboardCustomStickersAppSize.sizes(preferences).get("com.discord"));
        assertEquals(Integer.valueOf(512),
                GboardCustomStickersAppSize.sizes(preferences).get("org.example"));
        preferences.edit().putString("pref_custom_stickers_app_sizes", "broken").commit();
        assertEquals(1, GboardCustomStickersAppSize.sizes(preferences).size());
    }

    @Test public void emojiSizeWinsOverAppSizes() {
        SharedPreferences preferences = GboardPatchesSettings.preferencesOrNull(context);
        assertEquals(160, GboardCustomStickersAppSize.sizeFor(context, "com.discord"));
        assertEquals(512, GboardCustomStickersAppSize.sizeFor(context, "org.example"));
        assertTrue(GboardCustomStickersAppSize.sizes(preferences).containsKey("org.example"));
        assertTrue(GboardCustomStickersAppSize.saveEmojiSize(preferences, true));
        assertEquals(48, GboardCustomStickersAppSize.sizeFor(context, "com.discord"));
        assertTrue(GboardCustomStickersAppSize.saveEmojiSize(preferences, false));
        assertEquals(160, GboardCustomStickersAppSize.sizeFor(context, "com.discord"));
    }

    @Test public void scalesInTheSameFormatAndLeavesTheRestAlone() {
        for (Bitmap.CompressFormat format : new Bitmap.CompressFormat[] {
                Bitmap.CompressFormat.PNG, Bitmap.CompressFormat.WEBP}) {
            byte[] image = image(512, 256, format);
            BitmapFactory.Options before = bounds(image);
            BitmapFactory.Options after = bounds(GboardCustomStickersAppSize.scaled(image, 160));
            assertEquals(160, after.outWidth);
            assertEquals(80, after.outHeight);
            assertEquals(before.outMimeType, after.outMimeType);
            assertNull(GboardCustomStickersAppSize.scaled(image, 512));
        }
        assertNull(GboardCustomStickersAppSize.scaled(
                image(100, 100, Bitmap.CompressFormat.PNG), 160));
        assertNull(GboardCustomStickersAppSize.scaled(new byte[] {1, 2, 3, 4, 5, 6}, 160));
    }

    @Test public void recognizesOnlyCustomStickers() throws Exception {
        byte[] sticker = image(64, 64, Bitmap.CompressFormat.PNG);
        GboardCustomStickersStore.Pack pack = GboardCustomStickersStore.importImages(context, "One",
                List.of(new GboardCustomStickersStore.TaggedImage(sticker, "")));
        assertEquals(pack.stickers.get(0),
                GboardCustomStickersAppSize.customSticker(context, sticker));
        assertNull(GboardCustomStickersAppSize.customSticker(
                context, image(65, 64, Bitmap.CompressFormat.PNG)));
    }

    @Test public void editTileWaitsForTheHook() throws Exception {
        assertNull(GboardCustomStickersEditTile.uri(context));
        GboardCustomStickersEditTile.noteHookWorks(context);
        byte[] tile = java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get(GboardCustomStickersEditTile.uri(context).getPath()));
        assertTrue(GboardCustomStickersEditTile.isTile(context, tile));
        assertFalse(GboardCustomStickersEditTile.isTile(
                context, image(64, 64, Bitmap.CompressFormat.PNG)));
    }

    @Test public void clearsOnlyCustomStickerTiles() {
        android.widget.ScrollView list = new android.widget.ScrollView(context) {
            @Override public boolean canScrollVertically(int direction) { return true; }
        };
        list.setBackgroundColor(1);
        android.widget.FrameLayout tile = new android.widget.FrameLayout(context);
        tile.setBackgroundColor(-1);
        android.widget.ImageView image = new android.widget.ImageView(context);
        image.setBackgroundColor(-1);
        tile.addView(image);
        list.addView(tile);
        tile.setContentDescription("Other");
        GboardCustomStickersTileCleaner.clean(list, null, java.util.Set.of("Mine"), 0);
        assertNotNull(tile.getBackground());
        tile.setContentDescription("Mine");
        GboardCustomStickersTileCleaner.clean(list, null, java.util.Set.of("Mine"), 0);
        assertNull(tile.getBackground());
        assertNull(image.getBackground());
        assertNotNull(list.getBackground());
    }

    private static BitmapFactory.Options bounds(byte[] image) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(image, 0, image.length, bounds);
        return bounds;
    }

    private static byte[] image(int width, int height, Bitmap.CompressFormat format) {
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        bitmap.eraseColor(0xFF336699);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        bitmap.compress(format, 90, output);
        return output.toByteArray();
    }
}
