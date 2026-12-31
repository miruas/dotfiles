package dev.miruas.code;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

final class Transcript extends BaseAdapter {
    private final Ui ui;
    final ListView view;
    private final List<JSONObject> rows = new ArrayList<>();
    private final TextView earlier;
    private boolean hasEarlier, loaded;
    private final java.util.Set<String> entering = new java.util.HashSet<>();
    private JSONObject submitted;
    private final ActivitySteps steps;
    private final LinkedHashMap<String,List<android.graphics.Bitmap>> thumbnails = new LinkedHashMap<>();

    Transcript(Ui ui, Runnable load, ActivitySteps steps) {
        this.ui = ui;
        this.steps = steps;
        view = ui.list();
        view.setItemsCanFocus(true);
        ui.pad(view, 0, 12, 0, 14);
        earlier = ui.action("Earlier messages", load);
        view.setAdapter(this);
    }

    void reset() {
        hasEarlier = loaded = false;
        entering.clear();
        submitted = null;
        steps.reset();
        thumbnails.clear();
        rows.clear();
        notifyDataSetChanged();
    }

    void sent(String id, String text, List<Photo> photos, String skill) {
        if (id.isBlank()) return;
        submitted = ChatActivity.json("id",id, "role","user", "text",text);
        try {
            if (!skill.isEmpty()) submitted.put("skills",new JSONArray().put(skill));
            if (!photos.isEmpty()) {
                submitted.put("photos",photos.size());
                var previews = new ArrayList<android.graphics.Bitmap>();
                for (var photo : photos) previews.add(photo.thumb);
                thumbnails.put(id,previews);
                if (thumbnails.size() > 6) thumbnails.remove(thumbnails.keySet().iterator().next());
            }
        } catch (org.json.JSONException ignored) { /* Optional presentation metadata. */ }
        loaded = true;
        apply(new JSONArray(), hasEarlier, false, true);
        bottom();
    }

    void apply(JSONArray values, boolean more, boolean prepend, boolean keepHistory) {
        int old = getCount();
        int first = view.getFirstVisiblePosition();
        int offset = view.getChildCount() == 0 ? 0 : view.getChildAt(0).getTop() - view.getPaddingTop();
        boolean follow = !prepend && (old == 0 || !view.canScrollVertically(1));
        var items = new LinkedHashMap<String, JSONObject>();
        var previous = new java.util.HashMap<String, JSONObject>();
        for (var row : rows) previous.put(row.optString("id"), row);
        if (!prepend && keepHistory) for (var row : rows)
            if (!row.optBoolean("streaming")) items.put(row.optString("id"), row);
        for (int i = 0; i < values.length(); i++) {
            var row = values.optJSONObject(i);
            if (row == null) continue;
            String id = row.optString("id");
            if (submitted != null && id.equals(submitted.optString("id"))) submitted = null;
            var before = previous.get(id);
            items.put(id, before != null && before.toString().equals(row.toString()) ? before : row);
        }
        if (prepend) for (var row : rows) items.put(row.optString("id"), row);
        if (submitted != null) items.put(submitted.optString("id"), submitted);
        if (loaded && follow && !prepend) {
            entering.clear();
            for (String key : items.keySet()) if (!previous.containsKey(key)) entering.add(key);
        } else entering.clear();
        boolean initial = !loaded;
        loaded = true;
        rows.clear();
        rows.addAll(items.values());
        hasEarlier = more;
        notifyDataSetChanged();
        if (initial && !rows.isEmpty()) Motion.enter(view, ui.dp(11), 1, 235);
        if (follow) bottom();
        else view.setSelectionFromTop(Math.max(0, first + (prepend ? getCount() - old : 0)), offset);
    }

    private void attachments(LinearLayout group, JSONObject item) {
        var labels = new ArrayList<String>();
        var skills = item.optJSONArray("skills");
        if (skills != null) for (int i = 0; i < skills.length(); i++)
            labels.add(ChatFormat.name(skills.optString(i)));
        int photos = item.optInt("photos");
        if (photos > 0) {
            var previews = thumbnails.get(item.optString("id"));
            if (previews != null) {
                var images = ui.row();
                ui.pad(images,0,0,0,6);
                for (var bitmap : previews) {
                    var image = new android.widget.ImageView(ui);
                    image.setContentDescription("Attached photo");
                    image.setImageBitmap(bitmap);
                    image.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
                    image.setBackground(ui.shape(ui.surface,13));
                    image.setClipToOutline(true);
                    var size = ui.size(photos == 1 ? 116 : 69,69);
                    size.leftMargin = ui.dp(6);
                    images.addView(image,size);
                }
                group.addView(images);
            } else labels.add(photos + (photos == 1 ? " photo" : " photos"));
        }
        if (!labels.isEmpty()) {
            var line = ui.row();
            ui.pad(line,0,0,6,8);
            line.addView(ui.icon(skills != null ? R.drawable.ic_skill : R.drawable.ic_photo,ui.muted),ui.size(16,16));
            var caption = ui.label(String.join("  ·  ",labels),13,ui.muted,520);
            ui.pad(caption,6,0,0,0);
            line.addView(caption);
            group.addView(line);
        }
    }

    void bottom() { if (getCount() > 0) view.setSelection(getCount() - 1); }
    @Override public int getCount() { return rows.size() + (hasEarlier ? 1 : 0); }
    @Override public int getItemViewType(int p) { return p == 0 && hasEarlier ? 1 : 0; }
    @Override public int getViewTypeCount() { return 2; }
    @Override public boolean areAllItemsEnabled() { return false; }
    @Override public boolean isEnabled(int pos) { return false; }
    @Override public JSONObject getItem(int pos) {
        return hasEarlier && pos == 0 ? null : rows.get(pos - (hasEarlier ? 1 : 0));
    }
    @Override public long getItemId(int pos) { return pos; }

    @Override public View getView(int pos, View recycled, ViewGroup parent) {
        var item = getItem(pos);
        if (item == null) return earlier;
        if (recycled != null && recycled.getTag() == item) return recycled;
        boolean own = "user".equals(item.optString("role"));
        var group = ui.column();
        group.setTag(item);
        ui.pad(group, own ? 48 : 22, own ? 12 : 8, own ? 17 : 22, own ? 10 : 2);
        group.setGravity(own ? Gravity.END : Gravity.START);
        String source = item.optString("text");
        if (item.optBoolean("partial")) group.addView(ui.label("Last part of a long message", 13, ui.muted, 460));
        if (own) attachments(group, item);
        else steps.render(group, item);
        if (item.has("tools")) {
            var names = item.optJSONArray("tools");
            var text = new StringBuilder();
            for (int k = 0; names != null && k < names.length(); k++) {
                if (k > 0) text.append("  ·  ");
                text.append(names.optString(k));
            }
            var tools = ui.label(text.toString(), 13, ui.muted, 490);
            ui.pad(tools, 0, 2, 0, 8);
            group.addView(tools);
        }
        if (item.optBoolean("error")) group.addView(ui.label("OpenCode could not finish this reply.", 14, ui.danger, 520));
        if (!source.isEmpty()) {
            var message = ui.label(own ? source : RichText.format(source, ui.soft, ui.ink), 16, ui.ink, 415);
            message.setTextIsSelectable(true);
            message.setLineSpacing(ui.dp(3), 1.04f);
            if (own) {
                message.setBackground(ui.shape(ui.user, 19));
                ui.pad(message, 16, 12, 16, 12);
            }
            group.addView(message, ui.size(own ? Ui.WRAP : Ui.MATCH, Ui.WRAP));
            if (!own && !item.optBoolean("streaming")) {
                var controls = ui.row();
                var copy = ui.tool(R.drawable.ic_copy, "Copy reply", () -> {
                    ClipData clip = ClipData.newPlainText("OpenCode", source);
                    var privacy = new android.os.PersistableBundle();
                    privacy.putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true);
                    clip.getDescription().setExtras(privacy);
                    ui.getSystemService(ClipboardManager.class).setPrimaryClip(clip);
                });
                ui.pad(copy, 13, 14, 13, 14);
                copy.setColorFilter(ui.muted);
                controls.addView(copy, ui.size(48, 48));
                group.addView(controls);
            }
        }
        if (entering.remove(item.optString("id")))
            Motion.enter(group, ui.dp(own ? 22 : 9), own ? .97f : 1, own ? 240 : 185);
        return group;
    }
}
