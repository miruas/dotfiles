package dev.miruas.code;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.function.Consumer;

/** Native components shared by the conversation and session list. */
abstract class Ui extends Activity {
    static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT;
    static final int WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    FrameLayout root;
    int paper, ink, muted, hint, surface, user, active, danger, link, soft;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setRecentsScreenshotEnabled(false);
        getWindow().setHideOverlayWindows(true);
        getWindow().setDecorFitsSystemWindows(false);
        paper = getColor(R.color.paper);
        ink = getColor(R.color.ink);
        muted = getColor(R.color.muted);
        hint = getColor(R.color.hint);
        surface = getColor(R.color.surface);
        user = getColor(R.color.user);
        active = getColor(R.color.active);
        danger = getColor(R.color.danger);
        link = getColor(R.color.link);
        soft = getColor(R.color.button);
        var safe = new FrameLayout(this);
        safe.setBackgroundColor(paper);
        root = new FrameLayout(this);
        safe.addView(root, new FrameLayout.LayoutParams(MATCH, MATCH, Gravity.CENTER_HORIZONTAL));
        safe.setOnApplyWindowInsetsListener((v, insets) -> {
            var edges = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()
                | WindowInsets.Type.ime());
            v.setPadding(edges.left, edges.top, edges.right, edges.bottom);
            return WindowInsets.CONSUMED;
        });
        safe.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            int w = Math.min(dp(760), r - l - v.getPaddingLeft() - v.getPaddingRight());
            if (w > 0 && root.getLayoutParams().width != w) {
                ViewGroup.LayoutParams params = root.getLayoutParams();
                params.width = w;
                root.setLayoutParams(params);
            }
        });
        setContentView(safe);
    }

    int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    LinearLayout column() {
        var v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        return v;
    }

    LinearLayout row() {
        var v = new LinearLayout(this);
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }

    LinearLayout.LayoutParams size(int width, int height) {
        return new LinearLayout.LayoutParams(width < 1 ? width : dp(width), height < 1 ? height : dp(height));
    }

    LinearLayout.LayoutParams grow() { return new LinearLayout.LayoutParams(0, WRAP, 1); }
    LinearLayout.LayoutParams fill() { return new LinearLayout.LayoutParams(MATCH, 0, 1); }

    void pad(View v, int l, int t, int r, int b) { v.setPadding(dp(l), dp(t), dp(r), dp(b)); }

    GradientDrawable shape(int color, int radius) {
        var bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        return bg;
    }

    Drawable ripple(int base, int radius) {
        return new RippleDrawable(ColorStateList.valueOf((ink & 0x00ffffff) | 0x26000000),
            shape(base, radius), shape(Color.WHITE, radius));
    }

    TextView label(CharSequence value, int sp, int tint, int weight) {
        var text = new TextView(this);
        text.setText(value);
        text.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        text.setTypeface(Typeface.create(Typeface.create("sans-serif", Typeface.NORMAL), weight, false));
        text.setTextColor(tint);
        text.setIncludeFontPadding(false);
        text.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_SIMPLE);
        return text;
    }

    TextView single(String value, int sp, int tint, int weight) {
        var view = label(value, sp, tint, weight);
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        return view;
    }

    ImageView icon(int resource, int tint) {
        var v = new ImageView(this);
        v.setImageResource(resource);
        v.setColorFilter(tint);
        v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return v;
    }

    ImageButton tool(int resource, String title, Runnable onTap) {
        var v = new ImageButton(this);
        v.setBackground(ripple(Color.TRANSPARENT, 24));
        v.setImageResource(resource);
        v.setScaleType(ImageView.ScaleType.FIT_CENTER);
        v.setContentDescription(title);
        v.setColorFilter(ink);
        v.setMinimumWidth(dp(48));
        v.setMinimumHeight(dp(48));
        pad(v, 12, 12, 12, 12);
        v.setOnClickListener(b -> onTap.run());
        return v;
    }

    TextView action(String title, Runnable run) {
        var b = label(title, 15, link, 590);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(48));
        b.setBackground(ripple(Color.TRANSPARENT, 16));
        pad(b, 12, 6, 12, 6);
        b.setOnClickListener(v -> run.run());
        b.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host,
                    android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.setClassName("android.widget.Button");
            }
        });
        return b;
    }

    EditText editor(String placeholder, boolean multiline, Consumer<String> change) {
        var v = new EditText(this);
        v.setTextSize(16);
        v.setHint(placeholder);
        v.setHintTextColor(hint);
        v.setTextColor(ink);
        v.setBackground(null);
        v.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        v.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        v.setSaveEnabled(false);
        v.setSingleLine(!multiline);
        v.setMaxLines(multiline ? 6 : 1);
        v.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        v.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING |
            android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI |
            (multiline ? android.view.inputmethod.EditorInfo.IME_ACTION_NONE :
                android.view.inputmethod.EditorInfo.IME_ACTION_DONE));
        v.setMinHeight(dp(48));
        v.addTextChangedListener(new TextWatcher() {
            public void onTextChanged(CharSequence chars, int s, int b, int c) {}
            public void beforeTextChanged(CharSequence chars, int s, int b, int c) {}
            public void afterTextChanged(Editable editable) { change.accept(editable.toString()); }
        });
        return v;
    }

    void hideKeyboard() {
        getSystemService(InputMethodManager.class).hideSoftInputFromWindow(root.getWindowToken(), 0);
    }

    ListView list() {
        var v = new ListView(this);
        v.setDivider(null);
        v.setDividerHeight(0);
        v.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        v.setClipToPadding(false);
        v.setScrollBarStyle(View.SCROLLBARS_INSIDE_OVERLAY);
        return v;
    }
}
