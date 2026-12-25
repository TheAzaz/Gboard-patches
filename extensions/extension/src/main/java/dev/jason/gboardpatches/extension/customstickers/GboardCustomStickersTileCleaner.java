package dev.jason.gboardpatches.extension.customstickers;

import android.app.Dialog;
import android.content.Context;
import android.inputmethodservice.InputMethodService;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.ImageView;

import java.lang.ref.WeakReference;
import java.util.HashSet;
import java.util.Set;

/**
 * Removes the light card Gboard draws behind stickers in its Stickers tab, for custom stickers.
 * Gboard's view names change with every release, so tiles are recognized by the description each
 * custom sticker is given, its pack's name. When nothing matches, nothing changes.
 */
public final class GboardCustomStickersTileCleaner {
    private static final String TAG = "GboardPatches";
    private static final int MAX_DEPTH = 40;
    private static WeakReference<View> watched = new WeakReference<>(null);

    private GboardCustomStickersTileCleaner() { }

    /** On the UI thread, whenever the keyboard opens. */
    public static void watch(InputMethodService ime) {
        Dialog dialog = ime.getWindow();
        Window window = dialog == null ? null : dialog.getWindow();
        View root = window == null ? null : window.getDecorView();
        if (root == null || watched.get() == root) return;
        watched = new WeakReference<>(root);
        Context context = ime.getApplicationContext();
        root.getViewTreeObserver().addOnGlobalLayoutListener(() -> cleanSafely(context, root));
        // Scrolling binds new tiles without a layout pass of the whole window.
        root.getViewTreeObserver().addOnScrollChangedListener(() -> cleanSafely(context, root));
    }

    private static void cleanSafely(Context context, View root) {
        try {
            Set<String> names = new HashSet<>();
            for (GboardCustomStickersStore.Pack pack : GboardCustomStickersStore.load(context)) {
                names.add(pack.name);
            }
            if (!names.isEmpty()) clean(root, null, names, 0);
        } catch (Throwable failure) {
            Log.w(TAG, "Failed to clear sticker tiles", failure);
        }
    }

    /** {@code tile} is the ancestor of {@code view} that sits directly in a scrolling list. */
    static void clean(View view, View tile, Set<String> names, int depth) {
        if (view.getVisibility() != View.VISIBLE || depth > MAX_DEPTH) return;
        if (tile != null && view instanceof ImageView && describes(view, tile, names)) {
            for (View part = view; ; part = (View) part.getParent()) {
                if (part.getBackground() != null) part.setBackground(null);
                if (part == tile) break;
            }
            return;
        }
        if (!(view instanceof ViewGroup group)) return;
        boolean list = group.isScrollContainer() || group.canScrollVertically(1)
                || group.canScrollVertically(-1);
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            clean(child, list ? child : tile, names, depth + 1);
        }
    }

    private static boolean describes(View image, View tile, Set<String> names) {
        for (View part = image; ; part = (View) part.getParent()) {
            CharSequence description = part.getContentDescription();
            if (description != null && names.contains(description.toString())) return true;
            if (part == tile) return false;
        }
    }
}
