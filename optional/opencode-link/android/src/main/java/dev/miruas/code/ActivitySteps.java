package dev.miruas.code;

import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.HashMap;
import java.util.concurrent.ExecutorService;
import java.util.function.Supplier;
import org.json.JSONObject;

/** Activity summaries arrive with messages. The expanded text has a separate, short-lived scope. */
final class ActivitySteps {
    private final Ui ui;
    private final Channel channel;
    private final ExecutorService io;
    private final Supplier<String> current;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final HashMap<String, Detail> open = new HashMap<>();

    ActivitySteps(Ui ui, Channel channel, ExecutorService io, Supplier<String> current) {
        this.ui = ui;
        this.channel = channel;
        this.io = io;
        this.current = current;
    }

    void reset() {
        for (var state : open.values()) {
            main.removeCallbacks(state);
            if (state.panel != null) state.panel.collapsed();
        }
        open.clear();
    }

    void render(LinearLayout container, JSONObject item) {
        var activity = item.optJSONObject("activity");
        if (activity == null) return;
        for (var kind : new String[]{"thinking","shell"}) {
            JSONObject stats = activity.optJSONObject(kind);
            if (stats == null) continue;
            new Section(container, item.optString("id"), kind, stats);
        }
    }

    private final class Section implements View.OnAttachStateChangeListener {
        final String mid, kind, key;
        final boolean running;
        final LinearLayout row;
        final ImageView caret;
        final TextView body;
        final JSONObject stats;

        Section(LinearLayout container, String mid, String kind, JSONObject stats) {
            this.mid = mid;
            this.kind = kind;
            this.stats = stats;
            key = mid + "/" + kind;
            running = "running".equals(stats.optString("status"));
            boolean shell = "shell".equals(kind);
            boolean failed = "failed".equals(stats.optString("status"));
            int tint = failed ? ui.danger : running ? ui.link : ui.muted;
            row = ui.row();
            row.setMinimumHeight(ui.dp(48));
            row.setBackground(ui.ripple(Color.TRANSPARENT,14));
            ui.pad(row,0,5,3,5);
            row.addView(ui.icon(shell ? R.drawable.ic_symbol : R.drawable.ic_thinking,tint),ui.size(18,18));
            String label = shell ? "Shell" : "Thinking";
            String extra = running ? "In progress" : failed ? "Failed" : "";
            if (extra.isEmpty() && shell && stats.optInt("count") > 1)
                extra = stats.optInt("count") + " commands";
            if (extra.isEmpty() && !shell && stats.optLong("tokens") > 0)
                extra = ChatFormat.tokens(stats.optLong("tokens"));
            if (!running && stats.optLong("ms") > 0)
                extra += (extra.isEmpty() ? "" : "  ·  ") + ChatFormat.time(stats.optLong("ms"));
            var title = ui.single(label, 14, tint, 570);
            ui.pad(title,9,0,10,0);
            row.addView(title);
            var note = ui.single(extra,13,tint,440);
            ui.pad(note,0,0,8,0);
            row.addView(note,ui.grow());
            caret = ui.icon(R.drawable.ic_next,tint);
            row.addView(caret,ui.size(16,16));
            row.setContentDescription(label + (extra.isBlank() ? "" : ", " + extra));
            row.setOnClickListener(v -> toggle());
            container.addView(row,ui.size(Ui.MATCH,Ui.WRAP));
            body = ui.label("",shell ? 14 : 15,ui.ink,430);
            if (shell) body.setTypeface(Typeface.MONOSPACE);
            body.setLineSpacing(ui.dp(3),1.04f);
            body.setTextIsSelectable(true);
            body.setBackground(ui.shape(ui.surface,16));
            ui.pad(body,14,12,14,12);
            var size = ui.size(Ui.MATCH,Ui.WRAP);
            size.bottomMargin = ui.dp(12);
            container.addView(body,size);
            collapsed();
            row.addOnAttachStateChangeListener(this);
            var state = open.get(key);
            if (state != null) display(state.text);
        }

        void collapsed() {
            body.setText("");
            body.setVisibility(View.GONE);
            caret.animate().cancel();
            caret.setRotation(0);
            row.setStateDescription("Collapsed");
        }

        void display(String text) {
            if (!body.getText().toString().equals(text)) body.setText(text);
            body.setVisibility(View.VISIBLE);
            caret.setRotation(90);
            row.setStateDescription("Expanded");
        }

        void toggle() {
            Detail state = open.remove(key);
            if (state != null) {
                main.removeCallbacks(state);
                collapsed();
                return;
            }
            var next = new Detail(this);
            open.put(key, next);
            display(next.text);
            Motion.enter(body,ui.dp(-4),.99f,195);
            if (Motion.enabled()) {
                caret.setRotation(0);
                caret.animate().rotation(90).setInterpolator(Motion.EASE).setDuration(180).start();
            }
            next.run();
        }

        @Override public void onViewAttachedToWindow(View v) {
            var state = open.get(key);
            if (state == null) { collapsed(); return; }
            state.panel = this;
            display(state.text);
            if (!state.done) {
                main.removeCallbacks(state);
                main.postDelayed(state,running ? 300 : 0);
            }
        }

        @Override public void onViewDetachedFromWindow(View v) {
            var state = open.get(key);
            if (state != null && state.panel == this) {
                main.removeCallbacks(state);
                state.panel = null;
            }
            collapsed();
        }
    }

    private final class Detail implements Runnable {
        Section panel;
        String text = "Loading…";
        boolean fetching, done;
        final String id = current.get();
        Detail(Section section) { panel = section; }

        @Override public void run() {
            Section item = panel;
            if (item == null || done || fetching || open.get(item.key) != this || !id.equals(current.get()) ||
                    !channel.unlocked() || ui.isDestroyed() || io.isShutdown()) return;
            fetching = true;
            var request = ChatActivity.json("op","detail","sid",id,"mid",item.mid,"kind",item.kind);
            io.execute(() -> {
                try {
                    var result = channel.request(request);
                    String message = result.optString("text");
                    if (message.isBlank()) {
                        if (item.running) message = "Waiting for output…";
                        else if ("shell".equals(item.kind)) message = "No shell output was recorded.";
                        else if (item.stats.optLong("tokens") > 0)
                            message = "The model reported reasoning tokens without a text summary.";
                        else message = "No thinking summary was shared.";
                    }
                    String display = message;
                    main.post(() -> complete(item, display, !item.running));
                } catch (Exception failure) {
                    main.post(() -> complete(item, "Couldn’t load details. Close and reopen to retry.", true));
                }
            });
        }

        private void complete(Section origin, String detail, boolean finished) {
            if (open.get(origin.key) != this || !id.equals(current.get()) || ui.isDestroyed()) return;
            fetching = false;
            if (!channel.unlocked()) { reset(); return; }
            text = detail;
            done = finished;
            if (panel == null) return;
            panel.display(text);
            if (!done) main.postDelayed(this,panel.running ? 950 : 0);
        }
    }
}
