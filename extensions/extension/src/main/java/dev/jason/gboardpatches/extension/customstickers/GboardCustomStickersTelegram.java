package dev.jason.gboardpatches.extension.customstickers;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Imports a Telegram sticker set through the Bot API, in Telegram's order and with each
 * sticker's emoji as its typing tag. Telegram only answers with a bot token, so the person
 * supplies their own. The token is part of every URL: never log a URL or an exception from here.
 */
final class GboardCustomStickersTelegram {
    enum Problem { TOKEN, NOT_FOUND, NETWORK }

    static final class TelegramException extends IOException {
        final Problem problem;

        TelegramException(Problem problem) {
            super("Telegram import failed: " + problem);
            this.problem = problem;
        }
    }

    static final class Response {
        final int status;
        final byte[] body;

        Response(int status, byte[] body) {
            this.status = status;
            this.body = body;
        }
    }

    /** Fetches a path below https://api.telegram.org; replaced in tests. */
    interface Http {
        Response get(String path) throws IOException;
    }

    static final class Result {
        final GboardCustomStickersStore.Pack pack;
        /** Stickers that could not be downloaded or read. */
        final int failed;
        /** Animated and video stickers, saved as their still preview. */
        final int stills;

        Result(GboardCustomStickersStore.Pack pack, int failed, int stills) {
            this.pack = pack;
            this.failed = failed;
            this.stills = stills;
        }
    }

    // A private file rather than a setting, so the token stays out of settings exports.
    private static final String TOKEN_FILE = "gboard_patches_telegram_token";
    private static final Pattern TOKEN = Pattern.compile("\\d{5,}:[A-Za-z0-9_-]{30,}");
    private static final Pattern LINK = Pattern.compile(
            "(?:(?:https?://)?(?:www\\.)?(?:t|telegram)\\.me/add(?:stickers|emoji)/"
                    + "|tg://add(?:stickers|emoji)\\?set=)?([A-Za-z][A-Za-z0-9_]{0,63})/?(?:[?&#].*)?",
            Pattern.CASE_INSENSITIVE);
    private static final int MAX_STICKERS = 200;
    private static final int PARALLEL_DOWNLOADS = 4;
    private static final int MAX_ATTEMPTS = 3;
    private static final int TIMEOUT_MS = 20_000;

    private GboardCustomStickersTelegram() { }

    /** The set name in a t.me/addstickers link, or a bare set name; null for anything else. */
    static String setName(String link) {
        Matcher matcher = LINK.matcher(link == null ? "" : link.trim());
        return matcher.matches() ? matcher.group(1) : null;
    }

    static boolean isToken(String token) {
        return token != null && TOKEN.matcher(token.trim()).matches();
    }

    static String token(Context context) {
        try {
            File file = tokenFile(context);
            return file.isFile() ? new String(Files.readAllBytes(file.toPath()),
                    StandardCharsets.UTF_8) : "";
        } catch (IOException unreadable) {
            return "";
        }
    }

    /** Saves the token, or forgets it when empty. */
    static boolean saveToken(Context context, String token) {
        File file = tokenFile(context);
        if (token.trim().isEmpty()) return !file.exists() || file.delete();
        try {
            Files.write(file.toPath(), token.trim().getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (IOException failure) {
            return false;
        }
    }

    private static File tokenFile(Context context) {
        return new File(context.getFilesDir(), TOKEN_FILE);
    }

    /** Downloads the set and adds it as a new pack. Off the UI thread. */
    static Result importSet(Context context, String token, String setName, Http http,
            IntConsumer progress) throws IOException {
        String title;
        List<Future<byte[]>> downloads = new ArrayList<>();
        List<String> emoji = new ArrayList<>();
        int stills = 0;
        ExecutorService workers = Executors.newFixedThreadPool(PARALLEL_DOWNLOADS);
        try {
            JSONObject set = call(http, token, "getStickerSet?name=" + setName);
            title = set.optString("title", setName);
            JSONArray stickers = set.optJSONArray("stickers");
            int count = stickers == null ? 0 : Math.min(stickers.length(), MAX_STICKERS);
            for (int i = 0; i < count; i++) {
                JSONObject sticker = stickers.getJSONObject(i);
                boolean still = sticker.optBoolean("is_animated") || sticker.optBoolean("is_video");
                // Gboard cannot show .tgs or .webm, so those use Telegram's still preview.
                JSONObject file = still ? sticker.optJSONObject("thumbnail") : sticker;
                if (still) stills++;
                String fileId = file == null ? "" : file.optString("file_id", "");
                emoji.add(sticker.optString("emoji", ""));
                downloads.add(workers.submit(() -> download(http, token, fileId)));
            }
            List<GboardCustomStickersStore.TaggedImage> images = new ArrayList<>();
            // Read back in list order, whichever download finishes first.
            for (int i = 0; i < count; i++) {
                try {
                    images.add(new GboardCustomStickersStore.TaggedImage(
                            downloads.get(i).get(), emoji.get(i)));
                } catch (ExecutionException skipped) {
                    // Counted below as failed.
                }
                progress.accept(i + 1);
            }
            if (images.isEmpty()) {
                throw new TelegramException(count == 0 ? Problem.NOT_FOUND : Problem.NETWORK);
            }
            GboardCustomStickersStore.Pack pack =
                    GboardCustomStickersStore.importImages(context, title, images);
            return new Result(pack, count - pack.stickers.size(), stills);
        } catch (JSONException malformed) {
            throw new TelegramException(Problem.NETWORK);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new TelegramException(Problem.NETWORK);
        } finally {
            workers.shutdownNow();
        }
    }

    private static byte[] download(Http http, String token, String fileId) throws IOException {
        if (!fileId.matches("[A-Za-z0-9_-]+")) throw new TelegramException(Problem.NOT_FOUND);
        String path = call(http, token, "getFile?file_id=" + fileId).optString("file_path", "");
        Response response = get(http, "/file/bot" + token + "/" + path);
        if (response.status != 200) throw new TelegramException(Problem.NETWORK);
        return response.body;
    }

    private static JSONObject call(Http http, String token, String method) throws IOException {
        Response response = get(http, "/bot" + token + "/" + method);
        // 401 is a revoked token, 404 a malformed one, 400 an unknown sticker set.
        if (response.status == 401 || response.status == 404) {
            throw new TelegramException(Problem.TOKEN);
        }
        if (response.status == 400) throw new TelegramException(Problem.NOT_FOUND);
        try {
            JSONObject result = new JSONObject(
                    new String(response.body, StandardCharsets.UTF_8)).optJSONObject("result");
            if (response.status == 200 && result != null) return result;
        } catch (JSONException malformed) {
            // Falls through.
        }
        throw new TelegramException(Problem.NETWORK);
    }

    /** Retries when Telegram asks to slow down, and after dropped connections. */
    private static Response get(Http http, String path) throws IOException {
        for (int attempt = 1; ; attempt++) {
            Response response = null;
            try {
                response = http.get(path);
            } catch (IOException dropped) {
                // The original message may hold the URL, so it is not kept.
                if (attempt == MAX_ATTEMPTS) throw new TelegramException(Problem.NETWORK);
            }
            if (response != null && (response.status != 429 || attempt == MAX_ATTEMPTS)) {
                return response;
            }
            try {
                Thread.sleep(1000L * attempt);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new TelegramException(Problem.NETWORK);
            }
        }
    }

    static Response request(String path) throws IOException {
        HttpURLConnection connection =
                (HttpURLConnection) new URL("https://api.telegram.org" + path).openConnection();
        try {
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setInstanceFollowRedirects(false);
            int status = connection.getResponseCode();
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            try (InputStream input = status < 400
                    ? connection.getInputStream() : connection.getErrorStream()) {
                byte[] buffer = new byte[16 * 1024];
                for (int read; input != null && (read = input.read(buffer)) != -1; ) {
                    if (body.size() + read > GboardCustomStickersStore.MAX_IMPORT_BYTES) {
                        throw new IOException("Response is too large");
                    }
                    body.write(buffer, 0, read);
                }
            }
            return new Response(status, body.toByteArray());
        } finally {
            connection.disconnect();
        }
    }
}
