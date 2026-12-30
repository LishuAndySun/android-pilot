package dev.androidpilot;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.widget.Button;
import android.widget.TextView;

final class PilotUi {
    static final int BACKGROUND = 0xffedf3ef;
    static final int SURFACE = 0xffffffff;
    static final int INK = 0xff132c24;
    static final int MUTED = 0xff465d54;
    static final int GREEN = 0xff176349;
    static final int PALE = 0xffe4f1e8;
    static final int BORDER = 0xffc9d9cf;
    static final int ERROR = 0xff9e3129;

    static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static GradientDrawable shape(Context context, int fill, int radius, int stroke) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(context, radius));
        if (stroke != 0) shape.setStroke(dp(context, 1), stroke);
        return shape;
    }

    static TextView text(Context context, CharSequence value, int size, int color, boolean bold) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    static Button button(Context context, String label, boolean primary, Runnable action) {
        Button button = new Button(context);
        int background = primary ? GREEN : PALE;
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(15);
        button.setTextColor(new ColorStateList(
                new int[][] {{-android.R.attr.state_enabled}, {}},
                new int[] {MUTED, primary ? SURFACE : INK}));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x220d3928),
                shape(context, background, 14, 0), null));
        button.setMinHeight(dp(context, 48));
        button.setPadding(dp(context, 14), dp(context, 6), dp(context, 14), dp(context, 6));
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private PilotUi() {}
}
