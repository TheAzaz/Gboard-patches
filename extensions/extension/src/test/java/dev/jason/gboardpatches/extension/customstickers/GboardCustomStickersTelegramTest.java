package dev.jason.gboardpatches.extension.customstickers;

import static org.junit.Assert.*;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {26, 35})
@GraphicsMode(GraphicsMode.Mode.NATIVE)
public class GboardCustomStickersTelegramTest {
    private static final String TOKEN = "12345678:AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA";
    private final Context context = RuntimeEnvironment.getApplication();

    @Test public void readsSetNamesFromLinks() {
        for (String link : new String[] {"https://t.me/addstickers/Pack_1", " t.me/addstickers/Pack_1 ",
                "https://telegram.me/addstickers/Pack_1?x=1", "tg://addstickers?set=Pack_1", "Pack_1"}) {
            assertEquals(link, "Pack_1", GboardCustomStickersTelegram.setName(link));
        }
        for (String link : new String[] {null, "", "https://t.me/somebody", "https://evil.example/Pack_1",
                "a b", "Pack/../x"}) {
            assertNull(link, GboardCustomStickersTelegram.setName(link));
        }
        assertTrue(GboardCustomStickersTelegram.isToken(TOKEN));
        assertFalse(GboardCustomStickersTelegram.isToken("hello"));
        assertEquals("", GboardCustomStickersTelegram.token(context));
        assertTrue(GboardCustomStickersTelegram.saveToken(context, " " + TOKEN + "\n"));
        assertEquals(TOKEN, GboardCustomStickersTelegram.token(context));
        assertTrue(GboardCustomStickersTelegram.saveToken(context, ""));
        assertEquals("", GboardCustomStickersTelegram.token(context));
    }

    @Test public void keepsOrderAndTagsEmojiAndSkipsBrokenDownloads() throws Exception {
        String set = "{\"ok\":true,\"result\":{\"title\":\"Raccoon\",\"stickers\":["
                + "{\"file_id\":\"w10\",\"emoji\":\"😂\"},{\"file_id\":\"w20\",\"emoji\":\"❤️\"},"
                + "{\"file_id\":\"broken\",\"emoji\":\"😡\"},"
                + "{\"file_id\":\"tgs\",\"emoji\":\"😎\",\"is_animated\":true,"
                + "\"thumbnail\":{\"file_id\":\"w40\"}}]}}";
        GboardCustomStickersTelegram.Result result = GboardCustomStickersTelegram.importSet(
                context, TOKEN, "Raccoon", path -> {
                    if (path.contains("getStickerSet?name=Raccoon")) return ok(set);
                    if (path.contains("getFile?file_id=")) {
                        String id = path.substring(path.indexOf("file_id=") + 8);
                        return ok("{\"ok\":true,\"result\":{\"file_path\":\"stickers/" + id + "\"}}");
                    }
                    // The first sticker finishes last.
                    if (path.endsWith("/w10")) pause();
                    if (path.endsWith("/broken")) {
                        return new GboardCustomStickersTelegram.Response(500, new byte[0]);
                    }
                    int width = Integer.parseInt(path.substring(path.lastIndexOf("/w") + 2));
                    return new GboardCustomStickersTelegram.Response(200, webp(width));
                }, done -> { });

        assertEquals(1, result.failed);
        assertEquals(1, result.stills);
        GboardCustomStickersStore.Pack pack =
                GboardCustomStickersStore.findPack(context, result.pack.id);
        assertEquals("Raccoon", pack.name);
        assertEquals(3, pack.stickers.size());
        int[] widths = {10, 20, 40};
        String[] emoji = {"😂", "❤️", "😎"};
        for (int i = 0; i < 3; i++) {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(GboardCustomStickersStore.stickerFile(
                    context, pack.id, pack.stickers.get(i)).getPath(), bounds);
            assertEquals(widths[i], bounds.outWidth);
            assertEquals(emoji[i], pack.tagsOf(pack.stickers.get(i)));
            // Typing the emoji finds its sticker, with or without the variation selector.
            assertEquals(pack.stickers.get(i), GboardCustomStickersSuggestions.match(
                    List.of(pack), emoji[i].replace("\uFE0F", "")).get(0).fileName);
        }
        assertTrue(GboardCustomStickersSuggestions.match(List.of(pack), "a").isEmpty());
    }

    @Test public void reportsProblemsWithoutLeakingTheToken() {
        assertProblem(GboardCustomStickersTelegram.Problem.TOKEN,
                path -> new GboardCustomStickersTelegram.Response(401, new byte[0]));
        assertProblem(GboardCustomStickersTelegram.Problem.NOT_FOUND,
                path -> new GboardCustomStickersTelegram.Response(400, new byte[0]));
        assertProblem(GboardCustomStickersTelegram.Problem.NETWORK,
                path -> { throw new IOException("https://api.telegram.org" + path); });
        assertTrue(GboardCustomStickersStore.load(context).isEmpty());
    }

    private void assertProblem(GboardCustomStickersTelegram.Problem problem,
            GboardCustomStickersTelegram.Http http) {
        GboardCustomStickersTelegram.TelegramException failure = assertThrows(
                GboardCustomStickersTelegram.TelegramException.class,
                () -> GboardCustomStickersTelegram.importSet(
                        context, TOKEN, "x", http, done -> { }));
        assertEquals(problem, failure.problem);
        assertFalse(android.util.Log.getStackTraceString(failure).contains(TOKEN));
    }

    private static GboardCustomStickersTelegram.Response ok(String json) {
        return new GboardCustomStickersTelegram.Response(
                200, json.getBytes(StandardCharsets.UTF_8));
    }

    private static void pause() {
        try {
            Thread.sleep(200);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static byte[] webp(int width) {
        Bitmap bitmap = Bitmap.createBitmap(width, 8, Bitmap.Config.ARGB_8888);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.WEBP, 90, output);
        return output.toByteArray();
    }
}
