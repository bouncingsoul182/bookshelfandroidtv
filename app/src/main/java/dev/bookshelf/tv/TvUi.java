package dev.bookshelf.tv;

import android.content.Context;
import android.graphics.Color;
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
    static final int BG = Color.rgb(16, 24, 32);
    static final int SURFACE = Color.rgb(28, 39, 49);
    static final int GOLD = Color.rgb(233, 186, 115);
    static final int TEXT = Color.rgb(242, 242, 235);
    static final int MUTED = Color.rgb(163, 177, 187);

    static int dp(Context c, float n) { return Math.round(n * c.getResources().getDisplayMetrics().density); }
    static GradientDrawable shape(int color, float radius, int stroke, Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color); d.setCornerRadius(dp(c, radius));
        if (stroke != 0) d.setStroke(dp(c, 2), stroke);
        return d;
    }
    static void focusable(View view) {
        Context c = view.getContext();
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, shape(Color.rgb(63, 63, 54), 9, GOLD, c));
        states.addState(new int[]{android.R.attr.state_pressed}, shape(Color.rgb(63, 63, 54), 9, GOLD, c));
        states.addState(new int[]{}, shape(SURFACE, 9, 0, c));
        view.setBackground(states);
        view.setFocusable(true); view.setClickable(true);
        view.setElevation(dp(c, 2));
    }
    static TextView text(Context c, String value, int size, int color) {
        TextView t = new TextView(c); t.setText(value); t.setTextSize(size); t.setTextColor(color);
        t.setFontFeatureSettings("kern");
        return t;
    }
    static TextView heading(Context c, String value, int size) {
        TextView t = text(c, value, size, TEXT); t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); return t;
    }
    static Button button(Context c, String value, Runnable action) {
        Button b = new Button(c); b.setText(value); b.setTextColor(TEXT); b.setTextSize(14);
        b.setAllCaps(false); b.setGravity(Gravity.CENTER); b.setMinHeight(dp(c, 44)); b.setMinimumHeight(dp(c,44));
        b.setPadding(dp(c, 16), dp(c, 6), dp(c, 16), dp(c, 6)); focusable(b);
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
