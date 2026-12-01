package dev.bookshelf.tv;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

final class TvUi {
    static final int BG = 0xff101519;
    static final int SURFACE = 0xff20282e;
    static final int GOLD = 0xfff2c58c;
    static final int TEXT = 0xfff8f5ef;
    static final int MUTED = 0xffb4c0c8;

    static int dp(Context c, float n) { return Math.round(n * c.getResources().getDisplayMetrics().density); }
    static GradientDrawable backdrop(int highlight) {
        return new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{highlight, BG, 0xff0a1014});
    }
    static GradientDrawable shape(int color, float radius, int stroke, Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color); d.setCornerRadius(dp(c, radius));
        if (stroke != 0) d.setStroke(dp(c, 2), stroke);
        return d;
    }
    static void focusable(View view) { focusable(view, SURFACE); }
    static void focusable(View view, int surface) {
        Context c = view.getContext();
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled}, shape(0xff191f24, 12, 0, c));
        states.addState(new int[]{android.R.attr.state_focused}, shape(0xff42382e, 12, GOLD, c));
        states.addState(new int[]{android.R.attr.state_pressed}, shape(0xff42382e, 12, GOLD, c));
        states.addState(new int[]{android.R.attr.state_selected}, shape(0xff2c343b, 12, 0, c));
        states.addState(new int[]{}, shape(surface, 12, 0, c));
        view.setDefaultFocusHighlightEnabled(false);
        view.setBackground(states);
        view.setFocusable(true); view.setClickable(true);
    }
    static TextView text(Context c, String value, int size, int color) {
        TextView t = new TextView(c); t.setText(value); t.setTextSize(size); t.setTextColor(color);
        t.setFontFeatureSettings("kern");
        t.setIncludeFontPadding(false);
        return t;
    }
    static TextView heading(Context c, String value, int size) {
        TextView t = text(c, value, size, TEXT); t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); return t;
    }
    static TextView eyebrow(Context c, String value, int size, int color) {
        TextView t = text(c, value, size, color);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setLetterSpacing(0.15f);
        return t;
    }
    static Button button(Context c, String value, Runnable action) { return button(c, value, SURFACE, action); }
    static Button button(Context c, String value, int surface, Runnable action) {
        Button b = new Button(c); b.setText(value); b.setTextColor(TEXT); b.setTextSize(14);
        b.setAllCaps(false); b.setGravity(Gravity.CENTER); b.setMinHeight(dp(c, 44)); b.setMinimumHeight(dp(c, 44));
        b.setStateListAnimator(null); b.setBackgroundTintList(null);
        b.setPadding(dp(c, 16), dp(c, 6), dp(c, 16), dp(c, 6)); focusable(b, surface);
        b.setOnClickListener(v -> action.run());
        return b;
    }
    static LinearLayout vertical(Context c) { LinearLayout l = new LinearLayout(c); l.setOrientation(LinearLayout.VERTICAL); return l; }
    static LinearLayout row(Context c) { LinearLayout l = new LinearLayout(c); l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    static LinearLayout.LayoutParams margin(Context c, int width, int height, int right, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(width < 0 ? width : dp(c,width), height < 0 ? height : dp(c,height));
        p.setMargins(0,0,dp(c,right),dp(c,bottom)); return p;
    }
    static String duration(double seconds) {
        long m = Math.max(0, (long) seconds / 60);
        return m >= 60 ? (m / 60) + "h " + (m % 60) + "m" : m + "m";
    }
    static TextView ellipsis(Context c, String value, int size, int color, int lines) {
        TextView t = text(c,value,size,color); t.setMaxLines(lines); t.setEllipsize(TextUtils.TruncateAt.END); return t;
    }
    private TvUi() {}
}
