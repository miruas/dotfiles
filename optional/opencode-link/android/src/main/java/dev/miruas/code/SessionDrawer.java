package dev.miruas.code;

import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.text.DateFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;
import org.json.JSONObject;

/** Cached conversations stay behind the current chat. A late list read cannot change the editor. */
final class SessionDrawer extends BaseAdapter {
    private static final int SECTION = 0, CHAT = 1, MORE = 2;
    private record Entry(int kind, String title, String detail, JSONObject item) {}
    private final Ui ui;
    private final Channel channel;
    private final ExecutorService io;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LinkedHashMap<String, JSONObject> cache = new LinkedHashMap<>();
    private final ArrayList<Entry> shown = new ArrayList<>();
    private final TextView status;
    private final EditText search;
    private final ListView list;
    private String current = "", next = "";
    private long loaded;
    private boolean loading, failed, resetSearch;
    final LinearLayout page;

    SessionDrawer(Ui ui, Channel channel, ExecutorService io, Runnable create, Consumer<JSONObject> choose) {
        this.ui = ui;
        this.channel = channel;
        this.io = io;
        page = ui.column();
        list = ui.list();
        var header = ui.row();
        ui.pad(header,18,6,6,5);
        var title = ui.single("Sessions", 21, ui.ink, 635);
        title.setAccessibilityHeading(true);
        header.addView(title, ui.grow());
        header.addView(ui.tool(R.drawable.ic_compose, "New chat", create), ui.size(48,48));
        header.addView(ui.tool(R.drawable.ic_close, "Back to chat", () -> choose.accept(null)), ui.size(48,48));
        page.addView(header);
        var line = ui.row();
        line.setBackground(ui.shape(ui.paper, 24));
        ui.pad(line,15,0,4,0);
        line.addView(ui.icon(R.drawable.ic_search, ui.muted), ui.size(20,20));
        var clear = ui.tool(R.drawable.ic_close, "Clear search", this::clearSearch);
        ui.pad(clear,15,15,15,15);
        clear.setColorFilter(ui.muted);
        clear.setVisibility(View.GONE);
        search = ui.editor("Search sessions", false, text -> {
            clear.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
            update();
            list.setSelection(0);
        });
        ui.pad(search,10,4,0,4);
        line.addView(search, ui.grow());
        line.addView(clear, ui.size(48,48));
        var margins = ui.size(Ui.MATCH, Ui.WRAP);
        margins.setMargins(ui.dp(13),ui.dp(4),ui.dp(13),ui.dp(8));
        page.addView(line, margins);
        status = ui.action("Loading sessions…", this::reload);
        page.addView(status, ui.size(Ui.MATCH, Ui.WRAP));
        list.setAdapter(this);
        ui.pad(list, 7, 2, 7, 15);
        list.setOnItemClickListener((parent, view, pos, id) -> {
            if (pos < 0 || pos >= shown.size()) return;
            var entry = getItem(pos);
            if (entry.kind() == MORE) refresh(true);
            else if (entry.kind() == CHAT) choose.accept(entry.item());
        });
        page.addView(list, ui.fill());
    }

    private void clearSearch() { if (search.length() > 0) search.setText(""); }

    void invalidateList() { loaded = 0; }
    void prefetch() { if (cache.isEmpty()) reload(); }
    void reload() { refresh(false); }

    void prepare(String sid) {
        current = sid;
        if (resetSearch) { clearSearch(); list.setSelection(0); }
        resetSearch = false;
        update();
        if (loaded == 0 || SystemClock.elapsedRealtime() - loaded > 8000) reload();
    }

    void leave(boolean selected) {
        search.clearFocus();
        resetSearch = selected;
    }

    private void refresh(boolean more) {
        if (loading || !channel.unlocked() || more && next.isEmpty()) return;
        loading = true;
        failed = false;
        update();
        var query = more ? ChatActivity.json("op","list","cursor",next) : ChatActivity.json("op","list");
        io.execute(() -> {
            try {
                var result = channel.request(query);
                main.post(() -> {
                    if (ui.isDestroyed()) return;
                    if (!more) cache.clear();
                    var items = result.optJSONArray("sessions");
                    if (items != null) for (int i = 0; i < items.length(); i++) {
                        var item = items.optJSONObject(i);
                        if (item != null && !item.optString("id").isEmpty()) cache.put(item.optString("id"), item);
                    }
                    next = result.optString("next");
                    loaded = SystemClock.elapsedRealtime();
                    loading = false;
                    update();
                });
            } catch (Exception offline) {
                main.post(() -> {
                    if (ui.isDestroyed()) return;
                    loading = false;
                    failed = true;
                    update();
                });
            }
        });
    }

    private void update() {
        String query = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        var groups = new LinkedHashMap<String, ArrayList<Entry>>();
        for (var name : new String[]{"In progress", "Today", "Yesterday", "Previous 7 days", "Older"})
            groups.put(name, new ArrayList<>());
        var today = LocalDate.now();
        var zone = ZoneId.systemDefault();
        var time = DateFormat.getTimeInstance(DateFormat.SHORT);
        var date = DateFormat.getDateInstance(DateFormat.MEDIUM);
        shown.clear();
        for (var item : cache.values()) {
            String title = item.optString("title"), folder = item.optString("folder");
            if (!(title + " " + folder).toLowerCase(Locale.ROOT).contains(query)) continue;
            long stamp = item.optLong("updated");
            long age = ChronoUnit.DAYS.between(Instant.ofEpochMilli(stamp).atZone(zone).toLocalDate(), today);
            String group = item.optBoolean("running") ? "In progress" : age <= 0 ? "Today" :
                age == 1 ? "Yesterday" : age <= 7 ? "Previous 7 days" : "Older";
            var when = (age > 1 ? date : time).format(new Date(stamp));
            groups.get(group).add(new Entry(CHAT, title, folder + "  ·  " + when, item));
        }
        for (var group : groups.entrySet()) {
            if (group.getValue().isEmpty()) continue;
            shown.add(new Entry(SECTION, group.getKey(), "", null));
            shown.addAll(group.getValue());
        }
        status.setVisibility(failed || shown.isEmpty() ? View.VISIBLE : View.GONE);
        status.setText(failed ? "Couldn’t refresh. Tap to retry." : loading ? "Loading sessions…" :
            query.isEmpty() ? "No sessions yet" : "No matching sessions");
        if (!next.isEmpty()) shown.add(new Entry(MORE, loading ? "Loading…" : "Load more sessions", "", null));
        notifyDataSetChanged();
    }

    @Override public int getCount() { return shown.size(); }
    @Override public long getItemId(int p) { return p; }
    @Override public Entry getItem(int p) { return shown.get(p); }
    @Override public int getItemViewType(int p) { return getItem(p).kind(); }
    @Override public int getViewTypeCount() { return 3; }
    @Override public boolean areAllItemsEnabled() { return false; }
    @Override public boolean isEnabled(int p) { return getItemViewType(p) != SECTION; }

    @Override public View getView(int pos, View recycled, ViewGroup parent) {
        var item = getItem(pos);
        if (item.kind() != CHAT) {
            boolean header = item.kind() == SECTION;
            var text = recycled == null ? ui.label("", header ? 13 : 15, header ? ui.muted : ui.link, 565)
                : (TextView)recycled;
            text.setText(item.title());
            text.setAccessibilityHeading(header);
            if (header) ui.pad(text,12,15,6,7);
            else { text.setGravity(Gravity.CENTER); text.setMinHeight(ui.dp(54)); }
            return text;
        }
        var holder = recycled == null ? new Row() : (Row)recycled.getTag();
        holder.bind(item);
        return holder.line;
    }

    private final class Row {
        final LinearLayout line = ui.row();
        final TextView title = ui.single("",16,ui.ink,505);
        final TextView detail = ui.single("",13,ui.muted,430);
        final View running = new View(ui);
        final View check = ui.icon(R.drawable.ic_tick, ui.link);
        final android.graphics.drawable.Drawable selected = ui.ripple(ui.user, 15);
        final android.graphics.drawable.Drawable normal = ui.ripple(Color.TRANSPARENT, 15);
        Row() {
            line.setTag(this);
            ui.pad(line, 12, 12, 12, 12);
            var meta = ui.column();
            meta.addView(title, ui.size(Ui.MATCH, Ui.WRAP));
            ui.pad(detail,0,4,0,0);
            meta.addView(detail, ui.size(Ui.MATCH, Ui.WRAP));
            line.addView(meta, ui.grow());
            running.setBackground(ui.shape(ui.active,5));
            running.setContentDescription("In progress");
            line.addView(running, ui.size(9,9));
            line.addView(check, ui.size(19,19));
        }
        void bind(Entry entry) {
            boolean here = current.equals(entry.item().optString("id"));
            boolean busy = entry.item().optBoolean("running");
            line.setBackground(here ? selected : normal);
            line.setSelected(here);
            title.setText(entry.title());
            detail.setText(entry.detail());
            running.setVisibility(busy ? View.VISIBLE : View.GONE);
            check.setVisibility(here && !busy ? View.VISIBLE : View.GONE);
        }
    }
}
