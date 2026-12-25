package dev.jason.gboardpatches.extension.customstickers;

import static dev.jason.gboardpatches.extension.customstickers.GboardCustomStickersUi.runSafely;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import dev.jason.gboardpatches.extension.R;
import dev.jason.gboardpatches.extension.settings.GboardPatchesFeatureAvailability;
import dev.jason.gboardpatches.extension.settings.GboardPatchesSettings;
import dev.jason.gboardpatches.extension.settings.GboardPatchesSettingsContract;

/** Custom Stickers root screen: pack list, import, keyboard options and usage. */
public final class GboardCustomStickersSettingsFeature
        implements GboardPatchesSettingsContract.Feature {
    private static final String TAG = "GboardPatches";
    private static final String[] ARCHIVE_TYPES = {
            "application/zip", "application/x-zip-compressed", "application/octet-stream"
    };

    private final GboardCustomStickersUi ui;
    private final String entrySummary;
    // Progress text while a Telegram set downloads; null when idle.
    private volatile String busy;

    public GboardCustomStickersSettingsFeature(Context context) {
        ui = new GboardCustomStickersUi(context);
        entrySummary = ui.text(R.string.gboard_patches_custom_stickers_summary, "");
    }

    @Override
    public String getEntryTitle() {
        return ui.entryTitle;
    }

    @Override
    public String getEntrySummary() {
        return entrySummary;
    }

    @Override
    public boolean isAvailable(Context context) {
        return GboardPatchesFeatureAvailability.hasFeature(
                context, GboardPatchesFeatureAvailability.FEATURE_CUSTOM_STICKERS);
    }

    @Override
    public GboardPatchesSettingsContract.Screen buildScreen(
            GboardPatchesSettingsContract.FeatureHost host) {
        try {
            Context hostContext = host == null ? null : host.getContext();
            if (hostContext == null) return ui.errorScreen();
            List<GboardCustomStickersStore.Pack> packs = GboardCustomStickersStore.load(hostContext);
            List<GboardPatchesSettingsContract.Row> packRows = new ArrayList<>();
            if (packs.isEmpty()) {
                packRows.add(new GboardPatchesSettingsContract.InfoRow(
                        ui.text(R.string.gboard_patches_custom_stickers_empty, "No sticker packs yet"),
                        "", true));
            } else {
                List<String> summaries = new ArrayList<>();
                for (GboardCustomStickersStore.Pack pack : packs) {
                    summaries.add(packSummary(hostContext, pack));
                }
                packRows.add(new GboardPatchesSettingsContract.CustomViewRow(viewHost ->
                        GboardCustomStickersViews.createPackList(viewHost.getContext(), packs,
                                summaries,
                                packId -> runSafely("open sticker pack",
                                        () -> GboardPatchesSettingsContract.openFeature(
                                                host, new GboardCustomStickersPackFeature(ui, packId))),
                                (packId, target) -> runSafely("move sticker pack", () -> {
                                    try {
                                        GboardCustomStickersStore.movePack(
                                                hostContext, packId, target);
                                    } catch (Throwable failure) {
                                        Log.w(TAG, "Failed to move sticker pack", failure);
                                        ui.showSaveFailed(host);
                                    }
                                    GboardPatchesSettingsContract.refresh(host);
                                }))));
            }
            packRows.add(new GboardPatchesSettingsContract.ActionRow(
                    ui.text(R.string.gboard_patches_custom_stickers_import_pack, "Import pack"),
                    ui.text(R.string.gboard_patches_custom_stickers_import_pack_summary, ""), true,
                    () -> runSafely("import sticker pack", () -> importPack(host, hostContext))));
            boolean hasToken = !GboardCustomStickersTelegram.token(hostContext).isEmpty();
            packRows.add(new GboardPatchesSettingsContract.ActionRow(
                    ui.text(R.string.gboard_patches_custom_stickers_telegram_import,
                            "Import from Telegram"),
                    ui.text(R.string.gboard_patches_custom_stickers_telegram_import_summary, ""),
                    busy == null, () -> runSafely("import Telegram stickers", () -> {
                        if (hasToken) askTelegramLink(host, hostContext);
                        else askTelegramToken(host, hostContext, true);
                    })));
            if (hasToken) {
                packRows.add(new GboardPatchesSettingsContract.ActionRow(
                        ui.text(R.string.gboard_patches_custom_stickers_telegram_token,
                                "Telegram bot token"),
                        ui.text(R.string.gboard_patches_custom_stickers_telegram_token_summary, ""),
                        busy == null, () -> runSafely("change Telegram token",
                                () -> askTelegramToken(host, hostContext, false))));
            }
            if (!packs.isEmpty()) {
                packRows.add(new GboardPatchesSettingsContract.ActionRow(
                        ui.text(R.string.gboard_patches_custom_stickers_export_all,
                                "Export all packs"),
                        ui.text(R.string.gboard_patches_custom_stickers_export_all_summary, ""),
                        true,
                        () -> runSafely("export all sticker packs",
                                () -> exportAll(host, hostContext))));
            }
            List<GboardPatchesSettingsContract.Section> sections = new ArrayList<>();
            sections.add(new GboardPatchesSettingsContract.Section(
                    ui.text(R.string.gboard_patches_custom_stickers_section_packs, "Sticker packs"),
                    packs.isEmpty() ? null
                            : ui.text(R.string.gboard_patches_custom_stickers_pack_list_hint, ""),
                    GboardPatchesSettingsContract.SectionStyle.DEFAULT, packRows));
            SharedPreferences preferences = GboardPatchesSettings.preferencesOrNull(hostContext);
            sections.add(new GboardPatchesSettingsContract.Section(
                    ui.text(R.string.gboard_patches_custom_stickers_section_typing, "While typing"),
                    Collections.singletonList(new GboardPatchesSettingsContract.ToggleRow(
                            ui.text(R.string.gboard_patches_custom_stickers_suggestions_title,
                                    "Suggest stickers while typing"),
                            ui.text(R.string.gboard_patches_custom_stickers_suggestions_summary,
                                    ""),
                            preferences != null,
                            GboardCustomStickersSuggestions.enabled(preferences),
                            value -> {
                                if (!preferences.edit().putBoolean(
                                        GboardCustomStickersSuggestions.PREF_ENABLED, value)
                                        .commit()) {
                                    throw new IllegalStateException("Unable to save stickers");
                                }
                            },
                            new GboardPatchesSettingsContract.PreviewSpec(
                                    ui.text(R.string.gboard_patches_custom_stickers_suggestions_title,
                                            "Suggest stickers while typing"), "",
                                    new GboardPatchesSettingsContract.PreviewImage(
                                            "settings-previews/customstickers/typing_suggestion.png", ""))))));
            if (preferences != null) {
                packRows.add(new GboardPatchesSettingsContract.ToggleRow(
                        ui.text(R.string.gboard_patches_custom_stickers_hide_stock,
                                "Hide Google's sticker packs"),
                        ui.text(R.string.gboard_patches_custom_stickers_hide_stock_summary, ""),
                        !packs.isEmpty(),
                        GboardCustomStickersRuntime.hidesStockPacks(preferences), value -> {
                            if (!GboardCustomStickersRuntime.saveHidesStockPacks(
                                    preferences, value)) {
                                throw new IllegalStateException("Unable to save stickers");
                            }
                        }));
                sections.add(sizeSection(hostContext, preferences));
            }
            return new GboardPatchesSettingsContract.Screen(
                    ui.entryTitle, ui.headerBadge, ui.entryTitle, entrySummary,
                    ui.progressBlocks(busy), sections,
                    GboardPatchesSettingsContract.RefreshPolicy.none(),
                    GboardPatchesSettingsContract.PanelStyle.FLAT,
                    new GboardPatchesSettingsContract.CommandRow(
                            ui.text(R.string.gboard_patches_custom_stickers_create,
                                    "Create sticker pack"),
                            "", true,
                            () -> runSafely("create sticker pack",
                                    () -> createPack(host, hostContext))));
        } catch (Throwable throwable) {
            Log.w(TAG, "Failed to render custom stickers settings", throwable);
            return ui.errorScreen();
        }
    }

    /** One slider per app; apps appear after the first custom sticker sent to them. */
    private GboardPatchesSettingsContract.Section sizeSection(Context hostContext,
            SharedPreferences preferences) {
        List<GboardPatchesSettingsContract.Row> rows = new ArrayList<>();
        boolean emoji = GboardCustomStickersAppSize.emojiSize(preferences);
        rows.add(new GboardPatchesSettingsContract.ToggleRow(
                ui.text(R.string.gboard_patches_custom_stickers_emoji_size, "Emoji size"),
                ui.text(R.string.gboard_patches_custom_stickers_emoji_size_summary, ""),
                true, emoji, value -> {
                    if (!GboardCustomStickersAppSize.saveEmojiSize(preferences, value)) {
                        throw new IllegalStateException("Unable to save sticker size");
                    }
                }));
        for (Map.Entry<String, Integer> app
                : GboardCustomStickersAppSize.sizes(preferences).entrySet()) {
            String packageName = app.getKey();
            rows.add(new GboardPatchesSettingsContract.SliderRow(
                    appLabel(hostContext, packageName), "",
                    GboardCustomStickersAppSize.MIN_SIZE, GboardCustomStickersAppSize.FULL_SIZE,
                    GboardCustomStickersAppSize.STEP, app.getValue(), !emoji,
                    value -> value >= GboardCustomStickersAppSize.FULL_SIZE
                            ? ui.text(R.string.gboard_patches_custom_stickers_size_full, "Full size")
                            : value + " px",
                    value -> {
                        if (!GboardCustomStickersAppSize.save(preferences, packageName, value)) {
                            throw new IllegalStateException("Unable to save sticker size");
                        }
                    }));
        }
        return new GboardPatchesSettingsContract.Section(
                ui.text(R.string.gboard_patches_custom_stickers_section_size,
                        "Sticker size in each app"),
                ui.text(R.string.gboard_patches_custom_stickers_size_hint, ""),
                GboardPatchesSettingsContract.SectionStyle.DEFAULT, rows);
    }

    private static String appLabel(Context context, String packageName) {
        if (GboardCustomStickersAppSize.DISCORD.equals(packageName)) return "Discord";
        try {
            PackageManager packages = context.getPackageManager();
            return String.valueOf(packages.getApplicationLabel(
                    packages.getApplicationInfo(packageName, 0)));
        } catch (PackageManager.NameNotFoundException unknown) {
            return packageName;
        }
    }

    private String packSummary(Context hostContext, GboardCustomStickersStore.Pack pack) {
        if (pack.stickers.isEmpty()) {
            return ui.text(R.string.gboard_patches_custom_stickers_pack_empty_summary,
                    "Empty, add stickers to show it in the keyboard");
        }
        String count = ui.stickerCount(pack.stickers.size());
        if (Boolean.FALSE.equals(GboardCustomStickersRuntime.isShownInKeyboard(hostContext, pack.id))) {
            return count + " · " + ui.text(R.string.gboard_patches_custom_stickers_hidden,
                    "Not shown in keyboard");
        }
        return count;
    }

    private void createPack(GboardPatchesSettingsContract.FeatureHost host, Context hostContext) {
        GboardPatchesSettingsContract.showTextInputDialog(host,
                ui.text(R.string.gboard_patches_custom_stickers_create, "Create sticker pack"),
                ui.text(R.string.gboard_patches_custom_stickers_name_hint, "Pack name"), "",
                name -> runSafely("save new sticker pack", () -> {
                    try {
                        GboardCustomStickersStore.Pack pack =
                                GboardCustomStickersStore.createPack(hostContext, name);
                        // Gboard's header lists only "added" packs; new packs start added.
                        GboardCustomStickersRuntime.setShownInKeyboard(hostContext, pack.id, true);
                        GboardPatchesSettingsContract.refresh(host);
                        GboardCustomStickersPackFeature packFeature =
                                new GboardCustomStickersPackFeature(ui, pack.id);
                        GboardPatchesSettingsContract.openFeature(host, packFeature);
                        packFeature.addStickers(host, hostContext);
                    } catch (Throwable failure) {
                        Log.w(TAG, "Failed to create sticker pack", failure);
                        ui.showSaveFailed(host);
                    }
                }));
    }

    private void importPack(GboardPatchesSettingsContract.FeatureHost host, Context hostContext) {
        // The bounded picker reads the file on a worker thread.
        GboardPatchesSettingsContract.openBinaryDocument(host, ARCHIVE_TYPES,
                GboardCustomStickersStore.MAX_ARCHIVE_BYTES, document -> {
                    String message;
                    try {
                        List<GboardCustomStickersStore.Pack> added =
                                GboardCustomStickersStore.importArchive(hostContext,
                                        document.getData(), ui.text(
                                                R.string.gboard_patches_custom_stickers_imported_name,
                                                "Imported stickers"));
                        for (GboardCustomStickersStore.Pack pack : added) {
                            GboardCustomStickersRuntime.setShownInKeyboard(
                                    hostContext, pack.id, true);
                        }
                        message = added.size() == 1
                                ? String.format(Locale.ROOT, ui.text(
                                        R.string.gboard_patches_custom_stickers_imported,
                                        "Imported pack %1$s."), added.get(0).name)
                                : String.format(Locale.ROOT, ui.text(
                                        R.string.gboard_patches_custom_stickers_imported_many,
                                        "Imported %1$d packs."), added.size());
                    } catch (Throwable failure) {
                        Log.w(TAG, "Failed to import sticker pack", failure);
                        message = ui.text(R.string.gboard_patches_custom_stickers_import_failed,
                                "This file is not a sticker pack.");
                    }
                    GboardPatchesSettingsContract.showMessage(host, message);
                    GboardPatchesSettingsContract.refresh(host);
                });
    }

    /** An empty value forgets the token. The saved token is never shown again. */
    private void askTelegramToken(GboardPatchesSettingsContract.FeatureHost host,
            Context hostContext, boolean thenLink) {
        GboardPatchesSettingsContract.showTextInputDialog(host,
                ui.text(R.string.gboard_patches_custom_stickers_telegram_token,
                        "Telegram bot token"),
                ui.text(R.string.gboard_patches_custom_stickers_telegram_token_hint,
                        "Token from @BotFather"), "",
                token -> {
                    if (!token.trim().isEmpty() && !GboardCustomStickersTelegram.isToken(token)) {
                        throw new IllegalArgumentException(ui.text(
                                R.string.gboard_patches_custom_stickers_telegram_bad_token,
                                "Telegram did not accept this bot token."));
                    }
                    if (!GboardCustomStickersTelegram.saveToken(hostContext, token)) {
                        throw new IllegalStateException("Unable to save the token");
                    }
                    if (thenLink && !token.trim().isEmpty()) askTelegramLink(host, hostContext);
                });
    }

    private void askTelegramLink(GboardPatchesSettingsContract.FeatureHost host,
            Context hostContext) {
        GboardPatchesSettingsContract.showTextInputDialog(host,
                ui.text(R.string.gboard_patches_custom_stickers_telegram_import,
                        "Import from Telegram"),
                "https://t.me/addstickers/…", "",
                link -> {
                    String setName = GboardCustomStickersTelegram.setName(link);
                    if (setName == null) {
                        throw new IllegalArgumentException(ui.text(
                                R.string.gboard_patches_custom_stickers_telegram_bad_link,
                                "Paste a t.me/addstickers link."));
                    }
                    importTelegram(host, hostContext, setName);
                });
    }

    private void importTelegram(GboardPatchesSettingsContract.FeatureHost host,
            Context hostContext, String setName) {
        if (busy != null) return;
        showTelegramProgress(host, 0);
        new Thread(() -> {
            String message;
            try {
                GboardCustomStickersTelegram.Result result = GboardCustomStickersTelegram.importSet(
                        hostContext, GboardCustomStickersTelegram.token(hostContext), setName,
                        GboardCustomStickersTelegram::request,
                        done -> showTelegramProgress(host, done));
                // Gboard's favorites store is touched on the UI thread.
                new Handler(Looper.getMainLooper()).post(() ->
                        GboardCustomStickersRuntime.setShownInKeyboard(
                                hostContext, result.pack.id, true));
                message = String.format(Locale.ROOT, ui.text(
                        R.string.gboard_patches_custom_stickers_imported,
                        "Imported pack %1$s."), result.pack.name);
                if (result.failed > 0) {
                    message += " " + String.format(Locale.ROOT, ui.text(
                            R.string.gboard_patches_custom_stickers_telegram_failed,
                            "%1$d could not be added."), result.failed);
                }
                if (result.stills > 0) {
                    message += " " + String.format(Locale.ROOT, ui.text(
                            R.string.gboard_patches_custom_stickers_telegram_stills,
                            "%1$d animated stickers were saved as still images."), result.stills);
                }
            } catch (GboardCustomStickersTelegram.TelegramException failure) {
                message = telegramProblem(failure.problem);
            } catch (Throwable failure) {
                // Only the type: request errors can hold the bot token.
                Log.w(TAG, "Failed to import Telegram stickers: " + failure.getClass().getName());
                message = ui.text(R.string.gboard_patches_custom_stickers_save_failed,
                        "Could not save the change.");
            }
            busy = null;
            GboardPatchesSettingsContract.showMessage(host, message);
            GboardPatchesSettingsContract.refresh(host);
        }, "GboardTelegramStickers").start();
    }

    private void showTelegramProgress(GboardPatchesSettingsContract.FeatureHost host, int done) {
        busy = String.format(Locale.ROOT, ui.text(
                R.string.gboard_patches_custom_stickers_adding_progress,
                "Adding stickers: %1$d done"), done);
        GboardPatchesSettingsContract.refresh(host);
    }

    private String telegramProblem(GboardCustomStickersTelegram.Problem problem) {
        return switch (problem) {
            case TOKEN -> ui.text(R.string.gboard_patches_custom_stickers_telegram_bad_token,
                    "Telegram did not accept this bot token.");
            case NOT_FOUND -> ui.text(R.string.gboard_patches_custom_stickers_telegram_not_found,
                    "Telegram has no sticker pack with this link.");
            case NETWORK -> ui.text(R.string.gboard_patches_custom_stickers_telegram_network,
                    "Could not reach Telegram. Try again.");
        };
    }

    /** The zip is streamed straight into the picked file on a worker thread. */
    private void exportAll(GboardPatchesSettingsContract.FeatureHost host, Context hostContext) {
        GboardPatchesSettingsContract.createStreamDocument(host, "stickers-backup.zip",
                "application/zip",
                output -> GboardCustomStickersStore.exportAll(hostContext, output),
                () -> GboardPatchesSettingsContract.showMessage(host, ui.text(
                        R.string.gboard_patches_custom_stickers_exported_all,
                        "All packs exported.")));
    }
}
