package dev.miruas.code;

import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;
import org.json.JSONObject;

/** In-memory model list scoped to the selected OpenCode session. */
final class ModelPicker {
    private record Choice(String provider, String id, String name, String detail, boolean selected) {}
    private final Ui ui;
    private final Channel channel;
    private final ExecutorService io;
    private final Consumer<JSONObject> apply;
    private final Runnable redraw;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final OnBackInvokedCallback back = this::back;
    private final LinkedHashMap<String, String> providers = new LinkedHashMap<>();
    private final ArrayList<JSONObject> models = new ArrayList<>();
    private final java.util.Set<String> stars;
    private String sid, scope, current = "", model = "", effort = "";
    private volatile int version;
    private boolean loading, failed;
    private Panel panel;

    ModelPicker(Ui ui, Channel channel, ExecutorService io, Runnable redraw, Consumer<JSONObject> apply) {
        this.ui = ui;
        this.channel = channel;
        this.io = io;
        this.redraw = redraw;
        this.apply = apply;
        this.stars = new java.util.HashSet<>(ui.getPreferences(Ui.MODE_PRIVATE)
            .getStringSet("favoriteModels", java.util.Set.of()));
    }

    static String pretty(String value) {
        if (value.isBlank()) return "Default";
        if (value.equals("xhigh")) return "Extra high";
        return value.substring(0,1).toUpperCase(Locale.ROOT) + value.substring(1);
    }

    void bind(String id, String source, String key, String variant, boolean home) {
        current = source;
        model = key;
        effort = variant;
        sid = id;
        String space = home ? "home" : id;
        if (!space.equals(scope)) {
            scope = space;
            providers.clear();
            models.clear();
            load();
        }
    }

    private JSONObject selected() {
        for (var entry : models)
            if (current.equals(entry.optString("provider")) && model.equals(entry.optString("id"))) return entry;
        return null;
    }

    String providerTitle() {
        return providers.getOrDefault(current, "opencode".equals(current) ? "OpenCode" :
            current.isEmpty() ? "Provider" : pretty(current));
    }

    String modelTitle() {
        if (model.equals("deepseek-v4.1-flash-free")) return "DeepSeek V4.1 Flash Free";
        var entry = selected();
        return entry == null ? model.isEmpty() ? "PC default" : model : entry.optString("name");
    }

    boolean imageSupported() {
        var item = selected();
        return item != null && item.optBoolean("image");
    }

    boolean modelKnown() { return selected() != null; }

    long capacity() {
        var item = selected();
        return item == null ? 0 : item.optLong("capacity");
    }

    String effortTitle() {
        var item = selected();
        if (item != null && item.optJSONArray("efforts").length() == 0) return "Fixed";
        return pretty(effort);
    }

    // Prefetch off the UI thread. Only the explicit selection can change the session.
    private void load() {
        int ticket = ++version;
        var id = sid;
        failed = false;
        loading = true;
        if (panel != null) panel.update();
        io.execute(() -> {
            var names = new LinkedHashMap<String, String>();
            var loaded = new ArrayList<JSONObject>();
            try {
                String cursor = "";
                do {
                    if (ticket != version) return;
                    var query = new JSONObject().put("op","catalog");
                    if (!id.isEmpty()) query.put("sid",id);
                    if (!cursor.isEmpty()) query.put("offset",cursor);
                    JSONObject result = channel.request(query);
                    var map = result.getJSONObject("providers");
                    var keys = map.keys();
                    while (keys.hasNext()) {
                        String k = keys.next();
                        names.put(k, map.getString(k));
                    }
                    var rows = result.getJSONArray("models");
                    for (int i = 0; i < rows.length(); i++) loaded.add(rows.getJSONObject(i));
                    cursor = result.optString("next");
                    if (!cursor.isEmpty() && (Integer.parseInt(cursor) != loaded.size()
                            || loaded.size() > 10000 || rows.length() == 0)) throw new IllegalStateException();
                } while (!cursor.isEmpty() && !Thread.currentThread().isInterrupted());
                main.post(() -> {
                    if (ticket != version || ui.isDestroyed()) return;
                    loading = false;
                    providers.clear();
                    providers.putAll(names);
                    models.clear();
                    models.addAll(loaded);
                    redraw.run();
                    if (panel != null) panel.update();
                });
            } catch (Exception error) {
                main.post(() -> {
                    if (ticket != version || ui.isDestroyed()) return;
                    loading = false;
                    failed = true;
                    if (panel != null) panel.update();
                });
            }
        });
    }

    boolean open() { return panel != null; }

    void show(boolean variants) {
        if (panel != null || sid == null) return;
        ui.hideKeyboard();
        ui.root.getChildAt(0).setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        ui.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
            OnBackInvokedDispatcher.PRIORITY_DEFAULT, back);
        panel = new Panel(variants);
        ui.root.addView(panel.sheet, ui.size(Ui.MATCH, Ui.MATCH));
        panel.update();
        if (failed && !loading) load();
    }

    void dismiss() {
        if (panel == null) return;
        ui.hideKeyboard();
        ui.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(back);
        ui.root.getChildAt(0).setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        panel.sheet.dismiss();
        panel = null;
    }

    private void back() {
        if (panel == null) return;
        dismiss();
        apply.accept(null);
    }

    private void pick(Choice choice) {
        if (loading || failed || panel == null) return;
        if (choice.selected()) { back(); return; }
        boolean variant = panel.variants;
        JSONObject target = ChatActivity.json("op","choose","provider",choice.provider(),
            "model",variant ? model : choice.id(),"effort",variant ? choice.id() : "");
        dismiss();
        apply.accept(target);
    }

    private static String explain(String option) {
        return switch (option) {
            case "none", "off", "disabled" -> "No additional reasoning";
            case "minimal", "low" -> "Quick answers for simpler changes";
            case "medium", "normal" -> "Balance speed and depth";
            case "high" -> "Spend more time on complex tasks";
            case "max", "xhigh", "maximum" -> "Most thorough, with a longer wait";
            case "auto" -> "Let the model decide";
            case "enabled", "thinking" -> "Use extended reasoning";
            default -> "";
        };
    }

    private final class Panel extends BaseAdapter {
        final boolean variants;
        final ChoiceSheet sheet;
        final TextView status = ui.label("", 14, ui.muted, 445);
        final EditText search;
        final LinearLayout filters = ui.row();
        final ArrayList<Choice> shown = new ArrayList<>();
        final View refresh;
        final ListView list;
        String filter = "";
        int builtVersion = -1;

        Panel(boolean variants) {
            this.variants = variants;
            sheet = new ChoiceSheet(ui, variants, ModelPicker.this::back);
            list = sheet.list;
            var page = sheet.page;
            String heading = variants ? "Reasoning" : "Models";
            page.setAccessibilityPaneTitle(heading);
            var header = ui.row();
            ui.pad(header, 21, 0, 6, 1);
            var title = ui.single(heading, 21, ui.ink, 635);
            title.setAccessibilityHeading(true);
            header.addView(title, ui.grow());
            refresh = ui.tool(R.drawable.ic_retry, "Refresh models", ModelPicker.this::load);
            header.addView(refresh, ui.size(48,48));
            header.addView(ui.tool(R.drawable.ic_close, "Close", ModelPicker.this::back), ui.size(48,48));
            page.addView(header);
            search = ui.editor("Search models and providers", false, ignored -> {
                update();
                list.setSelection(0);
            });
            if (!variants) {
                var bar = ui.row();
                bar.setBackground(ui.shape(ui.surface, 24));
                ui.pad(bar,15,0,15,0);
                bar.addView(ui.icon(R.drawable.ic_search, ui.muted), ui.size(20,20));
                ui.pad(search,10,4,0,4);
                bar.addView(search, ui.grow());
                var margins = ui.size(Ui.MATCH, Ui.WRAP);
                margins.setMargins(ui.dp(16),ui.dp(6),ui.dp(16),ui.dp(5));
                page.addView(bar, margins);
                var scroll = new android.widget.HorizontalScrollView(ui);
                scroll.setHorizontalScrollBarEnabled(false);
                scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
                ui.pad(filters, 8, 0, 10, 0);
                scroll.addView(filters);
                page.addView(scroll, ui.size(Ui.MATCH, Ui.WRAP));
            }
            ui.pad(status, 22, 2, 22, 15);
            status.setLineSpacing(ui.dp(3),1);
            status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            page.addView(status, ui.size(Ui.MATCH,Ui.WRAP));
            list.setItemsCanFocus(true);
            list.setAdapter(this);
            ui.pad(list, 8, 3, 8, 15);
            page.addView(list, variants ? ui.size(Ui.MATCH, Ui.WRAP) : ui.fill());
        }

        void filterButton(String id, String label) {
            var button = ui.action(label, () -> {
                if (filter.equals(id)) return;
                filter = id;
                update();
                list.setSelection(0);
                Motion.enter(list, ui.dp(6), 1, 170);
            });
            button.setTag(id);
            button.setMinWidth(ui.dp(50));
            button.setTextSize(14);
            var rule = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[] {
                ui.ripple(Color.TRANSPARENT, 14), ui.shape(ui.link, 2)
            });
            rule.setLayerGravity(1, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            rule.setLayerSize(1, ui.dp(24), ui.dp(3));
            rule.setLayerInsetBottom(1, ui.dp(2));
            var states = new android.graphics.drawable.StateListDrawable();
            states.addState(new int[] {android.R.attr.state_selected}, rule);
            states.addState(new int[0], ui.ripple(Color.TRANSPARENT, 14));
            button.setBackground(states);
            filters.addView(button);
        }

        private void drawFilters() {
            if (builtVersion != version) {
                builtVersion = version;
                filters.removeAllViews();
                filterButton("", "All");
                filterButton("*", "Starred");
                filterButton("/images", "Images");
                if (providers.containsKey(current)) filterButton(current, providerTitle());
                for (var entry : providers.entrySet())
                    if (!current.equals(entry.getKey())) filterButton(entry.getKey(), entry.getValue());
                if (!filter.equals("*") && !filter.equals("/images") && !providers.containsKey(filter)) filter = "";
            }
            for (int i=0; i<filters.getChildCount(); i++) {
                var v = (TextView)filters.getChildAt(i);
                boolean selected = filter.equals(v.getTag());
                v.setSelected(selected);
                v.setTextColor(selected ? ui.link : ui.muted);
            }
        }

        void update() {
            shown.clear();
            refresh.setEnabled(!loading);
            refresh.setAlpha(loading ? .4f : 1f);
            String note = "";
            if (loading) note = "Loading models from your PC…";
            else if (failed) note = "Couldn’t load models. Tap refresh to try again.";
            else if (!variants) {
                drawFilters();
                String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
                for (var item : models) {
                    String source = item.optString("provider"), key = item.optString("id");
                    String name = item.optString("name");
                    String detail = providers.getOrDefault(source, source);
                    if ("*".equals(filter) ? !stars.contains(source + "/" + key) :
                            "/images".equals(filter) ? !item.optBoolean("image") :
                            !filter.isEmpty() && !filter.equals(source)) continue;
                    if (item.optBoolean("image")) detail += "  ·  Images";
                    if (!(name + " " + key + " " + detail + " " + source).toLowerCase(Locale.ROOT)
                            .contains(query)) continue;
                    shown.add(new Choice(source, key, name, detail, source.equals(current) && key.equals(model)));
                }
                shown.sort(java.util.Comparator.comparingInt(this::rank));
                if (shown.isEmpty() && !query.isBlank()) note = "No matching models.";
                else if (shown.isEmpty() && "/images".equals(filter)) note = "No enabled models accept images.";
                else if (shown.isEmpty() && "*".equals(filter)) note = "Tap the star beside a model to keep it here.";
            } else {
                var item = selected();
                var options = item == null ? null : item.optJSONArray("efforts");
                if (options == null) note = "Choose an available model first.";
                else if (options.length() == 0) note = modelTitle() + " doesn’t offer adjustable reasoning.";
                else {
                    note = providerTitle() + "  ·  " + modelTitle();
                    String auto = item.optString("default");
                    shown.add(new Choice(current, "", "Default", auto.isEmpty() ? "Use the model default" :
                        "Model default · " + pretty(auto), effort.isEmpty()));
                    for (int i = 0; i < options.length(); i++) {
                        String option = options.optString(i);
                        shown.add(new Choice(current, option, pretty(option), explain(option), option.equals(effort)));
                    }
                }
            }
            if (note.isEmpty() && shown.isEmpty()) note = "No models available. Check your provider on the PC.";
            status.setVisibility(note.isEmpty() ? View.GONE : View.VISIBLE);
            status.setText(note);
            notifyDataSetChanged();
        }

        int rank(Choice item) {
            if (item.selected()) return 0;
            if (stars.contains(item.provider() + "/" + item.id())) return 1;
            return item.provider().equals(current) ? 2 : 3;
        }

        @Override public int getCount() { return shown.size(); }
        @Override public long getItemId(int p) { return p; }
        @Override public Choice getItem(int p) { return shown.get(p); }

        @Override public View getView(int pos, View recycled, ViewGroup parent) {
            var holder = recycled == null ? new Row() : (Row)recycled.getTag();
            holder.bind(getItem(pos));
            return holder.line;
        }

        private final class Row {
            final LinearLayout line = ui.row();
            final TextView title = ui.label("", 16, ui.ink, 505);
            final TextView description = ui.label("", 13, ui.muted, 430);
            final View tick = ui.icon(R.drawable.ic_tick, ui.link);
            final android.graphics.drawable.Drawable chosen = ui.ripple(ui.user, 16);
            final android.graphics.drawable.Drawable normal = ui.ripple(Color.TRANSPARENT, 16);
            final android.widget.ImageButton favorite = ui.tool(R.drawable.ic_star, "Star", this::toggle);
            Choice choice;

            Row() {
                line.setTag(this);
                ui.pad(line, 15, 0, variants ? 16 : 3, 0);
                line.setMinimumHeight(ui.dp(55));
                var meta = ui.column();
                ui.pad(meta,0,12,6,12);
                meta.addView(title);
                ui.pad(description,0,4,0,0);
                meta.addView(description);
                line.addView(meta, ui.grow());
                line.setOnClickListener(v -> pick(choice));
                line.addView(tick, ui.size(22,22));
                if (!variants) {
                    ui.pad(favorite,14,14,14,14);
                    line.addView(favorite, ui.size(48,48));
                }
            }

            void bind(Choice item) {
                choice = item;
                line.setSelected(item.selected());
                line.setBackground(item.selected() ? chosen : normal);
                title.setText(item.name());
                description.setVisibility(item.detail().isBlank() ? View.GONE : View.VISIBLE);
                description.setText(item.detail());
                tick.setVisibility(item.selected() ? View.VISIBLE : View.GONE);
                line.setContentDescription(item.name() + ", " + item.detail() + (item.selected() ? ", selected" : ""));
                if (!variants) {
                    boolean star = stars.contains(item.provider() + "/" + item.id());
                    favorite.setImageResource(star ? R.drawable.ic_favorite : R.drawable.ic_star);
                    favorite.setContentDescription((star ? "Unstar " : "Star ") + item.name() + ", " + item.detail());
                    favorite.setColorFilter(star ? ui.link : ui.muted);
                }
            }

            void toggle() {
                String key = choice.provider() + "/" + choice.id();
                if (!stars.remove(key)) stars.add(key);
                ui.getPreferences(Ui.MODE_PRIVATE).edit()
                    .putStringSet("favoriteModels", new java.util.HashSet<>(stars)).apply();
                update();
            }
        }
    }
}
