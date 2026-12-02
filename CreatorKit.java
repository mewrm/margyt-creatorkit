package cat.mewrm.creatorkit;

import android.app.Activity;
import android.content.Context;
import android.content.res.Resources;
import android.text.InputType;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;

import cat.narezany.margyt.plugin.MargyPlugin;

import java.lang.ref.WeakReference;
import java.util.Locale;

/**
 * Creator Kit 2 for MargyT: a hashtag cheat sheet.
 *
 * While a suitable text field is focused (for example the caption of a new video), a small "#"
 * button appears next to it. A tap opens a sheet with hashtag groups, a long press opens settings.
 *
 * Rules the plugin keeps so that it does not get in the way of TikTok or of other plugins:
 *  - every hook and every listener is wrapped in try/catch (an exception would disable the plugin
 *    or, inside a listener, crash TikTok);
 *  - it only ever adds ONE view and ONE focus/layout listener, and removes them on pause and stop;
 *  - it never replaces somebody else's listener, never takes focus, never consumes touches;
 *  - it does not touch TikTok's own classes, uses no network, and stores data only in its own prefs;
 *  - the button is moved with translation (no re-layout of TikTok's views) and steps away
 *    from the focused field so it never covers what you type.
 */
public class CreatorKit extends MargyPlugin {

    private static final String TAG = "CreatorKit";
    private static final String CHIP_TAG = "mewrm.creatorkit.chip";

    private Store store;
    private Activity host;
    private ViewGroup content;
    private TextView chip;
    private ViewTreeObserver observed;
    private ViewTreeObserver.OnGlobalFocusChangeListener focusListener;
    private ViewTreeObserver.OnGlobalLayoutListener layoutListener;
    private WeakReference<EditText> field = new WeakReference<EditText>(null);
    private Sheet sheet;
    private int lastX = Integer.MIN_VALUE;
    private int lastY = Integer.MIN_VALUE;

    // ---- static helpers used by the sheet ----------------------------------

    static void fail(String where, Throwable t) {
        try {
            Log.w(TAG, where + ": " + t);
        } catch (Throwable ignored) {
            // nothing sensible left to do
        }
    }

    static View.OnClickListener click(final Runnable r) {
        return new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    r.run();
                } catch (Throwable t) {
                    fail("click", t);
                }
            }
        };
    }

    static View.OnLongClickListener longClick(final Runnable r) {
        return new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                try {
                    r.run();
                } catch (Throwable t) {
                    fail("longClick", t);
                }
                return true;
            }
        };
    }

    // ---- hooks -------------------------------------------------------------

    @Override
    public void onStart(Context c) {
        try {
            if (c != null) store = new Store(c.getApplicationContext() != null ? c.getApplicationContext() : c);
        } catch (Throwable t) {
            fail("onStart", t);
        }
    }

    @Override
    public void onActivityResumed(Activity a) {
        try {
            detach();
            if (a == null || a.isFinishing()) return;
            if (store == null) store = new Store(a.getApplicationContext() != null ? a.getApplicationContext() : a);
            attach(a);
        } catch (Throwable t) {
            fail("onActivityResumed", t);
            try {
                detach();
            } catch (Throwable ignored) {
                // give up quietly
            }
        }
    }

    @Override
    public void onActivityPaused(Activity a) {
        try {
            detach();
        } catch (Throwable t) {
            fail("onActivityPaused", t);
        }
    }

    @Override
    public void onStop() {
        try {
            detach();
        } catch (Throwable t) {
            fail("onStop", t);
        }
    }

    // ---- attach / detach ---------------------------------------------------

    private void attach(Activity a) {
        View root = a.findViewById(android.R.id.content);
        if (!(root instanceof FrameLayout)) return; // we only add into a FrameLayout
        host = a;
        content = (ViewGroup) root;
        removeStrayChips(content);

        observed = a.getWindow().getDecorView().getViewTreeObserver();
        focusListener = new ViewTreeObserver.OnGlobalFocusChangeListener() {
            @Override
            public void onGlobalFocusChanged(View oldFocus, View newFocus) {
                try {
                    onFocus(newFocus);
                } catch (Throwable t) {
                    fail("focus", t);
                }
            }
        };
        layoutListener = new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                try {
                    if (chip != null) reposition();
                } catch (Throwable t) {
                    fail("layout", t);
                }
            }
        };
        observed.addOnGlobalFocusChangeListener(focusListener);
        observed.addOnGlobalLayoutListener(layoutListener);

        onFocus(a.getCurrentFocus());
    }

    private void detach() {
        hideChip();
        Sheet s = sheet;
        sheet = null;
        if (s != null) s.dismiss();
        ViewTreeObserver o = observed;
        observed = null;
        if (o != null) {
            try {
                if (o.isAlive()) {
                    if (focusListener != null) o.removeOnGlobalFocusChangeListener(focusListener);
                    if (layoutListener != null) o.removeOnGlobalLayoutListener(layoutListener);
                }
            } catch (Throwable t) {
                fail("unlisten", t);
            }
        }
        focusListener = null;
        layoutListener = null;
        host = null;
        content = null;
        field = new WeakReference<EditText>(null);
    }

    private static void removeStrayChips(ViewGroup root) {
        for (int i = root.getChildCount() - 1; i >= 0; i--) {
            View v = root.getChildAt(i);
            if (CHIP_TAG.equals(v.getTag())) root.removeViewAt(i);
        }
    }

    // ---- focus -------------------------------------------------------------

    private void onFocus(View now) {
        if (host == null) return;
        if (now instanceof EditText && eligible((EditText) now)) {
            EditText f = (EditText) now;
            EditText prev = field.get();
            field = new WeakReference<EditText>(f);
            if (chip == null) showChip();
            else if (prev != f) reposition();
        } else {
            hideChip();
        }
    }

    private boolean eligible(EditText f) {
        if (!f.isShown() || !f.isEnabled()) return false;

        int type = f.getInputType();
        int cls = type & InputType.TYPE_MASK_CLASS;
        if (cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE
                || cls == InputType.TYPE_CLASS_DATETIME) return false;
        if (cls == InputType.TYPE_CLASS_TEXT) {
            int v = type & InputType.TYPE_MASK_VARIATION;
            if (v == InputType.TYPE_TEXT_VARIATION_PASSWORD
                    || v == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    || v == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                    || v == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                    || v == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
                    || v == InputType.TYPE_TEXT_VARIATION_URI) return false;
        }
        if ((f.getImeOptions() & EditorInfo.IME_MASK_ACTION) == EditorInfo.IME_ACTION_SEARCH) return false;
        if (looksLikeSearch(f)) return false;

        if (store != null && store.scope() == Store.SCOPE_LONG) {
            boolean multi = (type & InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0 || f.getMaxLines() > 1;
            if (!multi) return false;
        }
        return true;
    }

    private static boolean looksLikeSearch(EditText f) {
        StringBuilder sb = new StringBuilder();
        CharSequence hint = f.getHint();
        if (hint != null) sb.append(hint).append(' ');
        CharSequence desc = f.getContentDescription();
        if (desc != null) sb.append(desc).append(' ');
        try {
            if (f.getId() != View.NO_ID) {
                String n = f.getResources().getResourceEntryName(f.getId());
                if (n != null) sb.append(n);
            }
        } catch (Throwable ignored) {
            // views without a readable id name are simply not judged by it
        }
        String s = sb.toString().toLowerCase(Locale.ROOT);
        return s.contains("search") || s.contains("поиск") || s.contains("найти")
                || s.contains("искать") || s.contains("query");
    }

    // ---- the "#" button ----------------------------------------------------

    private int sizeDp() {
        int s = store == null ? 1 : store.size();
        return s == 0 ? 36 : (s == 2 ? 52 : 44);
    }

    private void showChip() {
        Activity a = host;
        ViewGroup root = content;
        if (a == null || root == null || store == null) return;
        hideChip();

        Look look = new Look(a, store);
        int size = look.dp(sizeDp());

        TextView b = new TextView(a);
        b.setText("#");
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeDp() * 0.46f);
        b.setTextColor(look.onAccent);
        b.setGravity(Gravity.CENTER);
        b.setIncludeFontPadding(false);
        b.setTag(CHIP_TAG);
        b.setClickable(true);
        b.setContentDescription("Хештеги");
        b.setBackground(chipBackground(look, size));
        if (look.style == Store.STYLE_FLUENT) b.setElevation(0f);
        else b.setElevation(look.dp(look.style == Store.STYLE_GLASS ? 4 : 6));
        b.setOnClickListener(click(new Runnable() {
            @Override
            public void run() {
                openSheet(false);
            }
        }));
        b.setOnLongClickListener(longClick(new Runnable() {
            @Override
            public void run() {
                openSheet(true);
            }
        }));

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size, Gravity.TOP | Gravity.START);
        b.setVisibility(View.INVISIBLE); // shown after the first reposition, so it never flashes in a wrong place
        lastX = Integer.MIN_VALUE;
        lastY = Integer.MIN_VALUE;
        chip = b;
        root.addView(b, lp);
        reposition();
    }

    private android.graphics.drawable.GradientDrawable chipBackground(Look look, int size) {
        if (look.style == Store.STYLE_GLASS) {
            return look.box(Look.alpha(look.accent, 0xDD), size / 2f, true);
        }
        if (look.style == Store.STYLE_FLUENT) {
            return look.box(look.accent, look.rChip, true);
        }
        return look.box(look.accent, size * 0.34f, false);
    }

    private void hideChip() {
        View c = chip;
        chip = null;
        if (c != null) {
            try {
                if (c.getParent() instanceof ViewGroup) ((ViewGroup) c.getParent()).removeView(c);
            } catch (Throwable t) {
                fail("removeChip", t);
            }
        }
    }

    // ---- placement ---------------------------------------------------------

    private void reposition() {
        TextView c = chip;
        ViewGroup root = content;
        Activity a = host;
        EditText f = field.get();
        if (c == null || root == null || a == null || store == null) return;
        if (f == null || !f.isAttachedToWindow() || !f.isShown()) {
            hideChip();
            return;
        }
        int rw = root.getWidth();
        int rh = root.getHeight();
        if (rw <= 0 || rh <= 0) return;

        float density = a.getResources().getDisplayMetrics().density;
        int size = c.getLayoutParams().width;
        int m = Math.round(8 * density);
        int gap = Math.round(6 * density);

        int[] rl = new int[2];
        int[] fl = new int[2];
        root.getLocationInWindow(rl);
        f.getLocationInWindow(fl);
        int fx = fl[0] - rl[0];
        int fy = fl[1] - rl[1];
        int fw = f.getWidth();
        int fh = f.getHeight();

        int topLimit = Math.max(0, systemBar(a, "status_bar_height") - rl[1]) + m;
        int screenH = a.getResources().getDisplayMetrics().heightPixels;
        int bottomLimit = rh - m;
        if (rl[1] + rh >= screenH - 2) bottomLimit -= systemBar(a, "navigation_bar_height");

        int place = store.place();
        int x;
        int y;
        if (place == Store.PLACE_TOP) {
            x = rw - size - m;
            y = topLimit;
        } else if (place == Store.PLACE_BOTTOM) {
            x = rw - size - m;
            y = bottomLimit - size;
        } else {
            x = fx + fw - size - m;
            y = fy - size - gap;
        }

        // step away from the field so the button never covers what is being typed
        boolean overlaps = x < fx + fw && x + size > fx && y < fy + fh && y + size > fy;
        if (overlaps || place == Store.PLACE_FIELD) {
            int above = fy - size - gap;
            int below = fy + fh + gap;
            if (above >= topLimit) y = above;
            else if (below + size <= bottomLimit) y = below;
            else {
                // no room above or below: sit in the field's own corner, inside its padding
                y = Math.max(topLimit, fy + gap);
            }
        }
        x = Math.max(m, Math.min(rw - size - m, x));
        y = Math.max(0, Math.min(rh - size, y));

        if (x != lastX || y != lastY) {
            lastX = x;
            lastY = y;
            c.setTranslationX(x);
            c.setTranslationY(y);
        }
        if (c.getVisibility() != View.VISIBLE) c.setVisibility(View.VISIBLE);
    }

    private static int systemBar(Activity a, String name) {
        try {
            Resources r = a.getResources();
            int id = r.getIdentifier(name, "dimen", "android");
            return id > 0 ? r.getDimensionPixelSize(id) : 0;
        } catch (Throwable t) {
            return 0;
        }
    }

    // ---- sheet -------------------------------------------------------------

    private void openSheet(boolean settings) {
        Activity a = host;
        if (a == null || a.isFinishing() || store == null) return;
        if (sheet != null && sheet.isShowing()) return;
        Sheet s = new Sheet(a, store, field.get(), settings);
        s.onClose(new Runnable() {
            @Override
            public void run() {
                // settings may have changed: redraw the button in the new look
                if (host != null && chip != null) showChip();
            }
        });
        sheet = s;
        s.show();
    }
}
