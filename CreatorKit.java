package cat.mewrm.creatorkit;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import cat.narezany.margyt.plugin.MargyPlugin;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Creator Kit for MargyT, part 1: a hashtag cheat sheet.
 *
 * While a text field is focused on an ordinary TikTok screen (for example the
 * caption of a new video), a small "#" button appears in the top right corner.
 * A tap opens a sheet with hashtag sets. A tap on a set pastes it into the
 * field and copies it to the clipboard.
 *
 * The plugin never touches TikTok's own classes, uses no network, and keeps its
 * data only in its own SharedPreferences on this phone.
 */
public class CreatorKit extends MargyPlugin {

    private static final String TAG = "CreatorKit";
    private static final String PREFS = "mewrm_creatorkit";
    private static final String KEY_CUSTOM = "custom_sets";

    private static final String[][] PRESETS = {
        {"Рекомендации", "#fyp #foryou #рекомендации #врек #тикток"},
        {"Юмор", "#юмор #приколы #смешноевидео #мемы #угар"},
        {"Лайфстайл", "#лайфстайл #влог #деньизжизни #повседневность"},
        {"Музыка и танцы", "#музыка #танцы #тренд #челлендж #хит"},
        {"Новичку", "#новичок #первоевидео #творчество #контент"},
    };

    private SharedPreferences prefs;
    private Activity host;
    private View chip;
    private ViewTreeObserver.OnGlobalFocusChangeListener focusListener;
    private ViewTreeObserver observed;
    private WeakReference<EditText> field;
    private Dialog sheet;

    // ---- hooks -------------------------------------------------------------

    @Override
    public void onStart(Context c) {
        try {
            if (c != null) {
                prefs = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            }
        } catch (Throwable t) {
            fail("onStart", t);
        }
    }

    @Override
    public void onActivityResumed(Activity a) {
        try {
            detach();
            if (a == null) return;
            if (prefs == null) {
                prefs = a.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            }
            attach(a);
        } catch (Throwable t) {
            fail("onActivityResumed", t);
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
        host = a;
        View decor = a.getWindow().getDecorView();
        observed = decor.getViewTreeObserver();
        focusListener = new ViewTreeObserver.OnGlobalFocusChangeListener() {
            @Override
            public void onGlobalFocusChanged(View oldFocus, View newFocus) {
                try {
                    if (newFocus instanceof EditText) {
                        field = new WeakReference<EditText>((EditText) newFocus);
                        showChip();
                    } else {
                        hideChip();
                    }
                } catch (Throwable t) {
                    fail("focus", t);
                }
            }
        };
        observed.addOnGlobalFocusChangeListener(focusListener);
        View now = a.getCurrentFocus();
        if (now instanceof EditText) {
            field = new WeakReference<EditText>((EditText) now);
            showChip();
        }
    }

    private void detach() {
        hideChip();
        if (sheet != null) {
            try {
                if (sheet.isShowing()) sheet.dismiss();
            } catch (Throwable t) {
                fail("dismiss", t);
            }
            sheet = null;
        }
        if (observed != null && focusListener != null) {
            try {
                if (observed.isAlive()) observed.removeOnGlobalFocusChangeListener(focusListener);
            } catch (Throwable t) {
                fail("unlisten", t);
            }
        }
        observed = null;
        focusListener = null;
        host = null;
        field = null;
    }

    // ---- the "#" button ----------------------------------------------------

    private void showChip() {
        final Activity a = host;
        if (a == null) return;
        if (chip != null && chip.getParent() != null) return;
        View root = a.findViewById(android.R.id.content);
        if (!(root instanceof ViewGroup)) return;
        Look look = new Look(a);

        TextView b = new TextView(a);
        b.setText("#");
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        b.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        b.setTextColor(look.onAccent);
        b.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(look.accent);
        b.setBackground(bg);
        b.setElevation(look.dp(6));
        b.setClickable(true);
        b.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    openSheet();
                } catch (Throwable t) {
                    fail("openSheet", t);
                }
            }
        });

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(look.dp(40), look.dp(40), Gravity.TOP | Gravity.END);
        lp.topMargin = look.dp(120);
        lp.rightMargin = look.dp(12);
        chip = b;
        ((ViewGroup) root).addView(b, lp);
    }

    private void hideChip() {
        View c = chip;
        chip = null;
        if (c != null && c.getParent() instanceof ViewGroup) {
            ((ViewGroup) c.getParent()).removeView(c);
        }
    }

    // ---- the sheet ---------------------------------------------------------

    private void openSheet() {
        final Activity a = host;
        if (a == null) return;
        final Look look = new Look(a);
        final Dialog d = new Dialog(a);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        sheet = d;

        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(look.dp(20), look.dp(18), look.dp(20), look.dp(20));
        GradientDrawable rootBg = new GradientDrawable();
        float r = look.dp(28);
        rootBg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        rootBg.setColor(look.surface);
        root.setBackground(rootBg);

        TextView title = new TextView(a);
        title.setText("Хештеги");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setTextColor(look.text);
        root.addView(title);

        TextView hint = new TextView(a);
        hint.setText("Нажми на набор: он вставится в поле и скопируется.");
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        hint.setTextColor(look.sub);
        LinearLayout.LayoutParams hintLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hintLp.topMargin = look.dp(4);
        hintLp.bottomMargin = look.dp(12);
        root.addView(hint, hintLp);

        List<TagSet> sets = loadSets();
        LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < sets.size(); i++) {
            list.addView(card(a, look, d, sets.get(i)), cardLp(look));
        }
        ScrollView scroll = new ScrollView(a);
        scroll.addView(list);
        int h = sets.size() > 4 ? look.dp(320) : ViewGroup.LayoutParams.WRAP_CONTENT;
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, h));

        TextView add = new TextView(a);
        add.setText("+ Свой набор");
        add.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        add.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        add.setTextColor(look.onAccent);
        add.setGravity(Gravity.CENTER);
        GradientDrawable addBg = new GradientDrawable();
        addBg.setCornerRadius(look.dp(24));
        addBg.setColor(look.accent);
        add.setBackground(addBg);
        add.setClickable(true);
        add.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    d.dismiss();
                    askNewSet();
                } catch (Throwable t) {
                    fail("add", t);
                }
            }
        });
        LinearLayout.LayoutParams addLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, look.dp(48));
        addLp.topMargin = look.dp(8);
        root.addView(add, addLp);

        d.setContentView(root);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
            w.setDimAmount(0.45f);
        }
        d.show();
    }

    private LinearLayout.LayoutParams cardLp(Look look) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = look.dp(10);
        return lp;
    }

    private View card(final Activity a, final Look look, final Dialog d, final TagSet set) {
        LinearLayout c = new LinearLayout(a);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(look.dp(16), look.dp(12), look.dp(16), look.dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(look.dp(18));
        bg.setColor(look.card);
        c.setBackground(bg);

        TextView name = new TextView(a);
        name.setText(set.custom ? set.name + "  ·  свой" : set.name);
        name.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        name.setTextColor(look.accentText);
        c.addView(name);

        TextView tags = new TextView(a);
        tags.setText(set.tags);
        tags.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tags.setTextColor(look.text);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.topMargin = look.dp(4);
        c.addView(tags, tLp);

        c.setClickable(true);
        c.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    d.dismiss();
                    use(set.tags);
                } catch (Throwable t) {
                    fail("use", t);
                }
            }
        });
        if (set.custom) {
            c.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    try {
                        d.dismiss();
                        askDelete(set);
                    } catch (Throwable t) {
                        fail("delete", t);
                    }
                    return true;
                }
            });
        }
        return c;
    }

    // ---- actions -----------------------------------------------------------

    private void use(String tags) {
        Activity a = host;
        if (a == null) return;
        boolean inserted = false;
        EditText f = field == null ? null : field.get();
        if (f != null) {
            try {
                Editable e = f.getText();
                int pos = f.getSelectionStart();
                if (pos < 0 || pos > e.length()) pos = e.length();
                String pre = (pos > 0 && !Character.isWhitespace(e.charAt(pos - 1))) ? " " : "";
                e.insert(pos, pre + tags + " ");
                inserted = true;
            } catch (Throwable t) {
                fail("insert", t);
            }
        }
        try {
            ClipboardManager cm = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("hashtags", tags));
        } catch (Throwable t) {
            fail("clipboard", t);
        }
        Toast.makeText(a, inserted ? "Вставлено" : "Скопировано", Toast.LENGTH_SHORT).show();
    }

    private void askNewSet() {
        final Activity a = host;
        if (a == null) return;
        Look look = new Look(a);
        LinearLayout form = new LinearLayout(a);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(look.dp(20), look.dp(8), look.dp(20), 0);
        final EditText name = new EditText(a);
        name.setHint("Название набора");
        name.setSingleLine(true);
        final EditText tags = new EditText(a);
        tags.setHint("Хештеги через пробел");
        form.addView(name);
        form.addView(tags);

        new AlertDialog.Builder(a)
                .setTitle("Свой набор")
                .setView(form)
                .setPositiveButton("Сохранить", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        try {
                            String n = name.getText().toString().trim();
                            String t = normalize(tags.getText().toString());
                            if (n.length() == 0) n = "Мой набор";
                            if (t.length() == 0) {
                                Toast.makeText(a, "Нет хештегов", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            saveCustom(n, t);
                            Toast.makeText(a, "Сохранено", Toast.LENGTH_SHORT).show();
                        } catch (Throwable e) {
                            fail("save", e);
                        }
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    private void askDelete(final TagSet set) {
        final Activity a = host;
        if (a == null) return;
        new AlertDialog.Builder(a)
                .setTitle("Удалить набор?")
                .setMessage(set.name)
                .setPositiveButton("Удалить", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        try {
                            deleteCustom(set.index);
                            Toast.makeText(a, "Удалено", Toast.LENGTH_SHORT).show();
                        } catch (Throwable e) {
                            fail("deleteCustom", e);
                        }
                    }
                })
                .setNegativeButton("Отмена", null)
                .show();
    }

    // ---- storage -----------------------------------------------------------

    private static final class TagSet {
        final String name;
        final String tags;
        final boolean custom;
        final int index;

        TagSet(String name, String tags, boolean custom, int index) {
            this.name = name;
            this.tags = tags;
            this.custom = custom;
            this.index = index;
        }
    }

    private List<TagSet> loadSets() {
        List<TagSet> out = new ArrayList<TagSet>();
        JSONArray custom = readCustom();
        for (int i = 0; i < custom.length(); i++) {
            JSONObject o = custom.optJSONObject(i);
            if (o == null) continue;
            out.add(new TagSet(o.optString("n", "Мой набор"), o.optString("t", ""), true, i));
        }
        for (int i = 0; i < PRESETS.length; i++) {
            out.add(new TagSet(PRESETS[i][0], PRESETS[i][1], false, -1));
        }
        return out;
    }

    private JSONArray readCustom() {
        try {
            if (prefs != null) {
                String raw = prefs.getString(KEY_CUSTOM, null);
                if (raw != null && raw.length() > 0) return new JSONArray(raw);
            }
        } catch (Throwable t) {
            fail("readCustom", t);
        }
        return new JSONArray();
    }

    private void writeCustom(JSONArray arr) {
        if (prefs != null) prefs.edit().putString(KEY_CUSTOM, arr.toString()).apply();
    }

    private void saveCustom(String name, String tags) throws Exception {
        JSONArray arr = readCustom();
        JSONObject o = new JSONObject();
        o.put("n", name);
        o.put("t", tags);
        JSONArray next = new JSONArray();
        next.put(o);
        for (int i = 0; i < arr.length(); i++) next.put(arr.get(i));
        writeCustom(next);
    }

    private void deleteCustom(int index) throws Exception {
        JSONArray arr = readCustom();
        JSONArray next = new JSONArray();
        for (int i = 0; i < arr.length(); i++) {
            if (i != index) next.put(arr.get(i));
        }
        writeCustom(next);
    }

    static String normalize(String raw) {
        StringBuilder sb = new StringBuilder();
        String[] parts = raw.split("[\\s,;]+");
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i];
            while (p.startsWith("##")) p = p.substring(1);
            if (p.length() == 0) continue;
            if (p.charAt(0) != '#') p = "#" + p;
            if (p.length() < 2) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(p);
        }
        return sb.toString();
    }

    private static void fail(String where, Throwable t) {
        try {
            Log.w(TAG, where, t);
        } catch (Throwable ignored) {
            // nothing else to do: a plugin must never throw out of a hook
        }
    }

    // ---- colours: the mint of margy t, light and dark ----------------------

    private static final class Look {
        final float density;
        final int surface, card, text, sub, accent, accentText, onAccent;

        Look(Activity a) {
            density = a.getResources().getDisplayMetrics().density;
            int night = a.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            boolean dark = night == Configuration.UI_MODE_NIGHT_YES;
            if (dark) {
                surface = 0xF2121A16;
                card = 0xFF1B2A23;
                text = 0xFFE6F2EB;
                sub = 0xFFA9C0B3;
                accent = 0xFF8FD1B1;
                accentText = 0xFF8FD1B1;
                onAccent = 0xFF0D1813;
            } else {
                surface = 0xF2F6FBF8;
                card = 0xFFE3F0E8;
                text = 0xFF10201A;
                sub = 0xFF4A6558;
                accent = 0xFF2E7D5B;
                accentText = 0xFF1F6A49;
                onAccent = 0xFFFFFFFF;
            }
        }

        int dp(float v) {
            return Math.round(v * density);
        }
    }
}
