package com.hassan.screenrecorder;

import android.content.Context;
import android.graphics.Color;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** TalkBack-first Arabic UI helpers: big controls, spoken labels, on-screen selectors. */
public final class Ui {
    public static Button button(Context ctx, String label) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setTextSize(20);
        b.setContentDescription(label);
        b.setAllCaps(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 12, 0, 12);
        b.setLayoutParams(lp);
        b.setMinHeight((int) (64 * ctx.getResources().getDisplayMetrics().density));
        return b;
    }

    public static TextView label(Context ctx, String text, float sizeSp) {
        TextView t = new TextView(ctx);
        t.setText(text);
        t.setTextSize(sizeSp);
        t.setTextColor(Color.BLACK);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 16, 0, 8);
        t.setLayoutParams(lp);
        return t;
    }

    public static void announce(View v, String msg) {
        v.announceForAccessibility(msg);
    }

    /** Marks a single-select option button; the spoken text carries the state. */
    public static void markSelected(Button b, String base, boolean selected) {
        String s = selected ? base + "، محدد" : base;
        b.setText(s);
        b.setContentDescription(s);
    }

    /** A real check box: TalkBack announces the label, "check box" and checked or not checked by itself.
     *  The label carries no state words, so the state is never spoken twice. */
    public static android.widget.CheckBox checkbox(Context ctx, String label, boolean checked,
                                                   android.widget.CompoundButton.OnCheckedChangeListener l) {
        android.widget.CheckBox c = new android.widget.CheckBox(ctx);
        c.setText(label);
        c.setTextSize(20);
        c.setChecked(checked);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 12, 0, 12);
        c.setLayoutParams(lp);
        c.setMinHeight((int) (64 * ctx.getResources().getDisplayMetrics().density));
        c.setOnCheckedChangeListener(l);
        return c;
    }

    /** One option of a single-choice group: a real radio button. TalkBack says the label, "radio button" and
     *  the checked state itself, so the label has no state words and no custom state announcement is made. */
    public static android.widget.RadioButton radio(Context ctx, String label) {
        android.widget.RadioButton r = new android.widget.RadioButton(ctx);
        r.setId(View.generateViewId());
        r.setText(label);
        r.setTextSize(20);
        r.setAllCaps(false);
        android.widget.RadioGroup.LayoutParams lp = new android.widget.RadioGroup.LayoutParams(
                android.widget.RadioGroup.LayoutParams.MATCH_PARENT, android.widget.RadioGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 12, 0, 12);
        r.setLayoutParams(lp);
        r.setMinHeight((int) (64 * ctx.getResources().getDisplayMetrics().density));
        return r;
    }

    public static android.widget.RadioGroup radioGroup(Context ctx) {
        android.widget.RadioGroup g = new android.widget.RadioGroup(ctx);
        g.setOrientation(LinearLayout.VERTICAL);
        return g;
    }
}
