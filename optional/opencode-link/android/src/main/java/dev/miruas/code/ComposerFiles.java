package dev.miruas.code;

import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/** Keep draft attachments in the foreground process, never persist a gallery URI or photo. */
final class ComposerFiles {
    private static final class Draft {
        String skill = "", label = "";
        final ArrayList<Photo> photos = new ArrayList<>();
        boolean empty() { return skill.isEmpty() && photos.isEmpty(); }
    }

    /** Contains no View or Activity. Never written into a saved-state bundle. */
    static final class State {
        final LinkedHashMap<String,Draft> drafts = new LinkedHashMap<>();
    }

    private final Ui ui;
    private final Runnable changed;
    private final LinkedHashMap<String,Draft> drafts;
    private final LinearLayout rail;
    final HorizontalScrollView view;
    private String current = "";
    private Draft draft;
    private boolean busy;

    ComposerFiles(Ui ui, Runnable changed, State restored, String id) {
        this.ui = ui;
        drafts = restored == null ? new LinkedHashMap<>() : restored.drafts;
        this.changed = changed;
        view = new HorizontalScrollView(ui);
        rail = ui.row();
        view.addView(rail);
        view.setHorizontalScrollBarEnabled(false);
        view.setVisibility(View.GONE);
        ui.pad(rail, 5, 6, 5, 0);
        current = id;
        draft = drafts.remove(id);
        if (draft == null) draft = new Draft();
        render();
    }

    State retain() {
        var state = new State();
        state.drafts.putAll(drafts);
        if (!draft.empty()) state.drafts.put(current,draft);
        return state;
    }

    String skill() { return draft.skill; }
    String skillTitle() { return draft.label; }
    List<Photo> photos() { return List.copyOf(draft.photos); }
    boolean hasPhoto() { return !draft.photos.isEmpty(); }
    int room() { return Photo.LIMIT - draft.photos.size(); }

    void bind(String id, boolean adopt) {
        if (id.equals(current)) return;
        if (adopt && current.isEmpty() && !draft.empty()) {
            drafts.remove("");
            drafts.remove(id);
        } else {
            if (!draft.empty()) drafts.put(current, draft);
            else drafts.remove(current);
            draft = drafts.remove(id);
            if (draft == null) draft = new Draft();
        }
        current = id;
        while (drafts.size() > 8) drafts.remove(drafts.keySet().iterator().next());
        render();
    }

    void select(String skill, String title) {
        draft.skill = skill;
        draft.label = title;
        render();
        changed.run();
    }

    void add(List<Photo> photos) {
        draft.photos.addAll(photos.subList(0, Math.min(room(), photos.size())));
        render();
        changed.run();
    }

    void clear(String id) {
        drafts.remove(id);
        if (id.equals(current)) {
            draft = new Draft();
            render();
        }
    }

    void lock(boolean locked) {
        busy = locked;
        view.setAlpha(busy ? .65f : 1);
    }

    private void render() {
        rail.removeAllViews();
        view.setVisibility(draft.empty() ? View.GONE : View.VISIBLE);
        if (draft.empty()) return;
        if (!draft.skill.isEmpty()) {
            var item = ui.row();
            item.setBackground(ui.ripple(ui.user, 18));
            ui.pad(item, 12, 0, 12, 0);
            item.setMinimumHeight(ui.dp(48));
            item.addView(ui.icon(R.drawable.ic_skill, ui.link), ui.size(19,19));
            var name = ui.single(draft.label, 14, ui.ink, 565);
            name.setMaxWidth(ui.dp(155));
            ui.pad(name,8,0,9,0);
            item.addView(name);
            item.addView(ui.icon(R.drawable.ic_close, ui.ink), ui.size(16,16));
            item.setContentDescription("Remove skill, " + draft.label);
            item.setOnClickListener(v -> { if (!busy) select("", ""); });
            rail.addView(item, ui.size(Ui.WRAP, Ui.WRAP));
        }
        int index = 0;
        for (var photo : draft.photos) {
            var tile = new FrameLayout(ui);
            tile.setContentDescription("Remove photo " + (++index));
            var preview = new ImageView(ui);
            preview.setImageBitmap(photo.thumb);
            preview.setScaleType(ImageView.ScaleType.CENTER_CROP);
            preview.setBackground(ui.shape(ui.soft,12));
            preview.setClipToOutline(true);
            preview.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            tile.addView(preview, new FrameLayout.LayoutParams(ui.dp(56), ui.dp(56), Gravity.BOTTOM|Gravity.START));
            var x = ui.icon(R.drawable.ic_close, ui.ink);
            x.setBackground(ui.shape(ui.paper,15));
            ui.pad(x,4,4,4,4);
            tile.addView(x, new FrameLayout.LayoutParams(ui.dp(25), ui.dp(25), Gravity.TOP|Gravity.END));
            tile.setOnClickListener(v -> {
                if (busy) return;
                draft.photos.remove(photo);
                render();
                changed.run();
            });
            var params = ui.size(62,62);
            params.leftMargin = ui.dp(6);
            rail.addView(tile,params);
        }
        view.post(() -> view.fullScroll(View.FOCUS_RIGHT));
        Motion.enter(rail, ui.dp(5), .98f, 180);
    }
}
