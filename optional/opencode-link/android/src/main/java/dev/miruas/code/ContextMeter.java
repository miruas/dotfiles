package dev.miruas.code;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import org.json.JSONObject;

/** Current request budget. Missing telemetry is different from a measured zero. */
final class ContextMeter extends FrameLayout {
    private final Ui ui;
    private final TextView value;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private JSONObject usage;
    private long capacity;
    private String model = "";

    ContextMeter(Ui ui, Runnable open) {
        super(ui);
        this.ui = ui;
        setBackground(ui.ripple(Color.TRANSPARENT, 24));
        setOnClickListener(v -> open.run());
        setTooltipText("Context window");
        value = ui.single("–", 12, ui.ink, 620);
        value.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        value.setGravity(Gravity.CENTER);
        value.setAutoSizeTextTypeUniformWithConfiguration(9,12,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        addView(value, new LayoutParams(ui.dp(34), ui.dp(27), Gravity.CENTER));
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(ui.dp(2));
        setWillNotDraw(false);
        update(null);
    }

    void fallback(String modelName, long window) {
        model = modelName;
        capacity = window;
    }

    void update(JSONObject metrics) {
        usage = metrics == null || metrics.optLong("limit") <= 0 ? null : metrics;
        value.setText(usage == null ? "–" : ChatFormat.percent(metrics.optLong("used"), metrics.optLong("limit")));
        setContentDescription(usage == null ? "Context window" : "Context window, " +
            (usage.optBoolean("estimated") ? "estimated " : "") + ChatFormat.tokens(usage.optLong("used")) +
            " used, " + ChatFormat.tokens(usage.optLong("available")) + " available");
        invalidate();
    }

    private float fraction() {
        return usage == null ? 0 : Math.min(1f, (float)usage.optLong("used") / usage.optLong("limit"));
    }

    private int tint() { return fraction() >= .9f ? ui.danger : ui.link; }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        float x = getWidth() / 2f, y = getHeight() / 2f;
        float r = Math.min(x, y) - ui.dp(5);
        paint.setColor(ui.soft);
        c.drawCircle(x,y,r,paint);
        if (fraction() > 0) {
            paint.setColor(tint());
            c.drawArc(x-r,y-r,x+r,y+r,-90,Math.max(3, fraction()*360),false,paint);
        }
    }

    String summary() {
        return usage == null ? "Token usage and limits" :
            ChatFormat.tokens(usage.optLong("available")) + " available";
    }

    private void line(LinearLayout box, String key, String amount) {
        var row = ui.row();
        ui.pad(row, 0, 6, 0, 6);
        row.addView(ui.label(key, 15, ui.muted, 450), ui.grow());
        row.addView(ui.label(amount, 15, ui.ink, 535));
        box.addView(row, ui.size(Ui.MATCH,Ui.WRAP));
    }

    private LinearLayout metric(long n, String caption) {
        var col = ui.column();
        var amount = ui.single(ChatFormat.number(n), 26, ui.ink, 630);
        amount.setAutoSizeTextTypeUniformWithConfiguration(16,26,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        col.addView(amount, ui.size(Ui.MATCH,Ui.WRAP));
        var label = ui.label(caption, 14,ui.muted,460);
        ui.pad(label,0,4,0,0);
        col.addView(label);
        return col;
    }

    View details() {
        var box = ui.column();
        ui.pad(box, 22, 6, 22, 24);
        var title = ui.label(model, 15, ui.muted, 490);
        ui.pad(title,0,0,0,16);
        box.addView(title);
        long limit = usage == null ? capacity : usage.optLong("limit");
        if (usage == null) {
            if (limit > 0) line(box, "Context limit", ChatFormat.number(limit) + " tokens");
            box.addView(ui.label("Token usage appears when OpenCode reports it for this session.", 15,ui.muted,440));
            return box;
        }
        var metrics = ui.row();
        metrics.addView(metric(usage.optLong("used"), "Tokens used"), ui.grow());
        metrics.addView(metric(usage.optLong("available"), "Available"), ui.grow());
        box.addView(metrics,ui.size(Ui.MATCH, Ui.WRAP));
        var bar = new FrameLayout(ui);
        bar.setBackground(ui.shape(ui.soft,5));
        var filled = new View(ui);
        filled.setBackground(ui.shape(tint(),5));
        bar.addView(filled, new FrameLayout.LayoutParams(Ui.MATCH,Ui.MATCH));
        filled.setPivotX(0);
        filled.setScaleX(fraction());
        var params = ui.size(Ui.MATCH,7);
        params.setMargins(0,ui.dp(16),0,ui.dp(9));
        box.addView(bar, params);
        var note = ui.label((usage.optBoolean("estimated") ? "Estimated" : "Measured") + " usage at " +
            value.getText() + " of " + ChatFormat.number(limit) + " tokens", 14, ui.muted, 450);
        ui.pad(note,0,0,0,13);
        box.addView(note);
        var buckets = usage.optJSONObject("buckets");
        var names = new ArrayList<String>();
        if (buckets != null) buckets.keys().forEachRemaining(names::add);
        names.sort((a,b) -> Long.compare(buckets.optLong(b), buckets.optLong(a)));
        for (var id : names) line(box, ChatFormat.bucket(id), ChatFormat.number(buckets.optLong(id)));
        if (!names.isEmpty()) {
            var rule = new View(ui);
            rule.setBackgroundColor(ui.soft);
            var p = ui.size(Ui.MATCH,1);
            p.setMargins(0,ui.dp(10),0,ui.dp(10));
            box.addView(rule,p);
        }
        if (usage.optLong("measured") > 0 && usage.optBoolean("estimated"))
            line(box, "Last measured usage", ChatFormat.number(usage.optLong("measured")));
        if (usage.optLong("compactAt") > 0)
            line(box, "Auto-compact at", ChatFormat.number(usage.optLong("compactAt")));
        if (usage.optLong("reserved") > 0)
            line(box, "Reserved for output", ChatFormat.number(usage.optLong("reserved")));
        if (usage.optLong("compactions") > 0)
            line(box, "Compactions", ChatFormat.number(usage.optLong("compactions")));
        return box;
    }
}
