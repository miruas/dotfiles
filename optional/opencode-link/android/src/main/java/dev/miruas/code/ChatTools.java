package dev.miruas.code;

import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;
import org.json.JSONObject;

/** One native sheet over the current chat. Library metadata stays in memory for this workspace. */
final class ChatTools {
    record Option(String kind, String id, String title, String detail, int icon) {}
    private final Ui ui;
    private final Channel channel;
    private final ExecutorService io;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final OnBackInvokedCallback back = this::back;
    private final Consumer<Option> selected;
    private final ContextMeter meter;
    private final ComposerFiles files;
    private final ArrayList<Option> library = new ArrayList<>();
    private volatile int loadVersion;
    private long refreshed;
    private boolean failed, loading;
    private String scope, sid = "", agent = "build";
    private Panel panel;

    ChatTools(Ui ui, Channel channel, ExecutorService io, ContextMeter meter, ComposerFiles files,
              Consumer<Option> selected) {
        this.ui = ui;
        this.channel = channel;
        this.io = io;
        this.meter = meter;
        this.files = files;
        this.selected = selected;
    }

    void bind(String id, boolean home, String currentAgent) {
        sid = id;
        agent = currentAgent;
        String directory = home ? "home" : id;
        if (directory.equals(scope)) return;
        scope = directory;
        library.clear();
        refresh();
    }

    private void refresh() {
        int version = ++loadVersion;
        String target = sid;
        loading = true;
        failed = false;
        if (panel != null) panel.update();
        io.execute(() -> {
            var items = new ArrayList<Option>();
            try {
                String offset = "";
                do {
                    if (loadVersion != version || Thread.interrupted()) return;
                    var request = ChatActivity.json("op","library");
                    if (!target.isEmpty()) request.put("sid",target);
                    if (!offset.isEmpty()) request.put("offset",offset);
                    var answer = channel.request(request);
                    var entries = answer.getJSONArray("items");
                    for (int i = 0; i < entries.length(); i++) items.add(project(entries.getJSONObject(i)));
                    offset = answer.optString("next");
                    if (!offset.isEmpty() && (Integer.parseInt(offset) != items.size() ||
                            items.size() > 10000 || entries.length() == 0)) throw new IllegalStateException();
                } while (!offset.isEmpty());
                items.sort(java.util.Comparator.comparing(o -> o.id().equals("computer-use") ? "" :
                    o.title().toLowerCase(Locale.ROOT)));
                main.post(() -> {
                    if (version != loadVersion || ui.isDestroyed()) return;
                    library.clear();
                    library.addAll(items);
                    refreshed = SystemClock.elapsedRealtime();
                    loading = false;
                    if (panel != null) panel.update();
                });
            } catch (Exception failure) {
                main.post(() -> {
                    if (version != loadVersion || ui.isDestroyed()) return;
                    failed = true;
                    loading = false;
                    if (panel != null) panel.update();
                });
            }
        });
    }

    private static Option project(JSONObject entry) {
        String id = entry.optString("id"), kind = entry.optString("kind");
        String name = entry.optString("name",id), description = entry.optString("description");
        return switch (kind) {
            case "agent" -> new Option("agent", id, ModelPicker.pretty(id), id.equals("build")
                ? "Work on files and run tools" : "Explore and plan changes", R.drawable.ic_agent);
            case "skill" -> new Option("skill",id, id.equals("computer-use") ? "Computer Use" : name,
                id.equals("computer-use") ? "See and control apps on your Linux desktop with approval" :
                description, R.drawable.ic_skill);
            default -> new Option(entry.optBoolean("available") ? "command" : "desktop",
                id, "/" + id, description, R.drawable.ic_slash);
        };
    }

    boolean open() { return panel != null; }

    void show(String section) {
        if (open()) return;
        ui.hideKeyboard();
        ui.root.getChildAt(0).setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        ui.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, back);
        panel = new Panel(section);
        ui.root.addView(panel.sheet, ui.size(Ui.MATCH, Ui.MATCH));
        if (!loading && !section.equals("context") && (failed || SystemClock.elapsedRealtime() - refreshed > 60000))
            refresh();
    }

    void dismiss() {
        if (!open()) return;
        ui.hideKeyboard();
        ui.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(back);
        ui.root.getChildAt(0).setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        panel.sheet.dismiss();
        panel = null;
    }

    private void back() {
        if (panel != null && panel.nested) panel.navigate("add", false);
        else finish(null);
    }

    private void finish(Option item) {
        if (!open()) return;
        dismiss();
        selected.accept(item);
    }

    static Option command(String key) {
        String note = switch (key) {
            case "skills" -> "Attach a skill from this workspace";
            case "context" -> "Inspect token usage and remaining space";
            case "models" -> "Choose a provider and model";
            case "agent" -> "Switch between Build and Plan";
            case "reasoning" -> "Choose the model’s reasoning effort";
            case "photo" -> "Choose photos from your phone";
            case "new" -> "Start a fresh conversation";
            case "sessions" -> "Find a conversation on your PC";
            case "terminal" -> "Open this chat on your PC";
            case "compact" -> "Summarize this conversation to free up context";
            case "review" -> "Review changes in the current project";
            case "init" -> "Create or update project instructions";
            default -> "";
        };
        return new Option("command", key, "/" + key, note, switch (key) {
            case "skills" -> R.drawable.ic_skill;
            case "context" -> R.drawable.ic_context;
            case "models" -> R.drawable.ic_model;
            case "agent" -> R.drawable.ic_agent;
            case "reasoning" -> R.drawable.ic_thinking;
            case "photo" -> R.drawable.ic_photo;
            case "new" -> R.drawable.ic_compose;
            case "sessions" -> R.drawable.ic_sidebar;
            case "terminal" -> R.drawable.ic_desktop;
            default -> R.drawable.ic_slash;
        });
    }

    private final class Panel extends BaseAdapter {
        final ArrayList<Option> options = new ArrayList<>();
        final ChoiceSheet sheet;
        final TextView title;
        final View previous, reload;
        final LinearLayout search;
        final EditText filter;
        boolean nested;
        String page;

        Panel(String section) {
            sheet = new ChoiceSheet(ui, true, () -> finish(null));
            var header = ui.row();
            ui.pad(header, 8, 4, 7, 5);
            previous = ui.tool(R.drawable.ic_next, "Back to tools", ChatTools.this::back);
            previous.setRotation(180);
            header.addView(previous,ui.size(48,48));
            title = ui.single("",21,ui.ink,630);
            title.setAccessibilityHeading(true);
            header.addView(title,ui.grow());
            reload = ui.tool(R.drawable.ic_retry, "Refresh from PC", () -> { if (!loading) refresh(); });
            header.addView(reload,ui.size(48,48));
            header.addView(ui.tool(R.drawable.ic_close,"Close", () -> finish(null)),ui.size(48,48));
            sheet.page.addView(header,ui.size(Ui.MATCH,Ui.WRAP));
            search = ui.row();
            ui.pad(search,14,0,9,0);
            search.setBackground(ui.shape(ui.surface,18));
            search.addView(ui.icon(R.drawable.ic_search,ui.muted),ui.size(20,20));
            filter = ui.editor("",false, s -> { update(); sheet.list.setSelection(0); });
            ui.pad(filter,9,8,5,8);
            filter.setOnEditorActionListener((v,action,key) -> { ui.hideKeyboard(); return true; });
            search.addView(filter,ui.grow());
            var params = ui.size(Ui.MATCH,Ui.WRAP);
            params.setMargins(ui.dp(16),0,ui.dp(16),ui.dp(8));
            sheet.page.addView(search,params);
            ui.pad(sheet.list,0,0,0,16);
            sheet.list.setAdapter(this);
            sheet.page.addView(sheet.list,ui.size(Ui.MATCH,Ui.WRAP));
            navigate(section, false);
        }

        void navigate(String section, boolean fromMenu) {
            page = section;
            nested = fromMenu;
            ui.hideKeyboard();
            String label = switch (page) {
                case "skills" -> "Skills";
                case "commands" -> "Commands";
                case "context" -> "Context window";
                case "agent" -> "Agent";
                default -> "Chat tools";
            };
            sheet.setAccessibilityPaneTitle(label);
            title.setText(label);
            ui.pad(title,nested ? 1 : 14,0,0,0);
            previous.setVisibility(nested ? View.VISIBLE : View.GONE);
            boolean searchable = page.equals("skills") || page.equals("commands");
            reload.setVisibility(searchable || page.equals("agent") ? View.VISIBLE : View.GONE);
            search.setVisibility(searchable ? View.VISIBLE : View.GONE);
            filter.setHint("Search " + label.toLowerCase(Locale.ROOT));
            filter.setContentDescription(filter.getHint());
            filter.setText("");
            // Keep the search field anchored as results shrink and the keyboard resizes the window.
            var size = sheet.page.getLayoutParams();
            size.height = searchable ? Ui.MATCH : Ui.WRAP;
            sheet.page.setLayoutParams(size);
            sheet.list.setLayoutParams(searchable ? ui.fill() : ui.size(Ui.MATCH,Ui.WRAP));
            update();
            sheet.list.setSelection(0);
            if (sheet.isAttachedToWindow()) Motion.enter(sheet.list,ui.dp(9),1,190);
        }

        private void add(String key, String label, String detail, int icon) {
            options.add(new Option("menu",key,label,detail,icon));
        }

        void update() {
            if (page == null) return;
            options.clear();
            String term = filter.getText().toString().strip().toLowerCase(Locale.ROOT);
            reload.setEnabled(!loading);
            if (page.equals("add")) {
                long count = library.stream().filter(i -> "skill".equals(i.kind())).count();
                add("photo","Add photos", files.room() == 0 ? "Remove a photo to add another" :
                    files.room() == 1 ? "Choose one more image" : "Choose up to " + files.room() + " images", R.drawable.ic_photo);
                add("skills","Skills", !files.skill().isEmpty() ? files.skillTitle() :
                    count == 0 ? "From your PC" : count + " available on this PC", R.drawable.ic_skill);
                add("commands","Commands","Browse shortcuts or type / in chat",R.drawable.ic_slash);
                add("agent","Agent", ModelPicker.pretty(agent),R.drawable.ic_agent);
                add("context","Context",meter.summary(),R.drawable.ic_context);
            } else if (page.equals("context")) {
                add("usage","","",0);
            } else {
                if (page.equals("commands")) {
                    for (String key : ChatFormat.SHORTCUTS) {
                        if ((key.equals("review") || key.equals("init")) &&
                                library.stream().noneMatch(i -> i.kind().equals("command") && i.id().equals(key))) continue;
                        options.add(command(key));
                    }
                    for (var item : library)
                        if (item.kind().equals("desktop") && !ChatFormat.SHORTCUTS.contains(item.id())) options.add(item);
                } else {
                    for (var item : library) if (item.kind().equals(page.equals("skills") ? "skill" : "agent"))
                        options.add(item);
                }
                options.removeIf(it -> !(it.id()+" "+it.title()+" "+it.detail()).toLowerCase(Locale.ROOT).contains(term));
                if (failed) add("reload","Couldn’t refresh the list","Tap to try again",R.drawable.ic_retry);
                if (options.isEmpty()) options.add(new Option("note","",loading ? "Loading from PC…" :
                    term.isEmpty() ? "No items in this workspace" : "No matches", "",R.drawable.ic_search));
            }
            notifyDataSetChanged();
        }

        @Override public int getCount() { return options.size(); }
        @Override public Option getItem(int position) { return options.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int pos) { return false; }

        @Override public View getView(int pos, View recycled, ViewGroup parent) {
            Option option = getItem(pos);
            if (option.id().equals("usage") && page.equals("context")) return meter.details();
            boolean checked = option.kind().equals("skill") && files.skill().equals(option.id()) ||
                option.kind().equals("agent") && agent.equals(option.id());
            boolean inactive = option.kind().equals("desktop") || option.kind().equals("note");
            var row = ui.row();
            row.setMinimumHeight(ui.dp(62));
            ui.pad(row,22,11,19,11);
            row.addView(ui.icon(option.icon(),checked ? ui.link : inactive ? ui.muted : ui.ink),ui.size(23,23));
            var words = ui.column();
            ui.pad(words,16,0,9,0);
            var name = ui.label(option.title(),16,checked ? ui.link : inactive ? ui.muted : ui.ink,560);
            words.addView(name);
            if (!option.detail().isBlank()) {
                var note = ui.label(option.detail(),14,ui.muted,430);
                note.setMaxLines(2);
                note.setEllipsize(TextUtils.TruncateAt.END);
                ui.pad(note,0,3,0,0);
                words.addView(note);
            }
            row.addView(words,ui.grow());
            if (checked) {
                row.addView(ui.icon(R.drawable.ic_tick,ui.link),ui.size(22,22));
                row.setStateDescription("Selected");
            } else if (option.kind().equals("desktop")) row.addView(ui.single("On PC",13,ui.muted,500));
            else if (option.kind().equals("menu") && !option.id().equals("photo"))
                row.addView(ui.icon(R.drawable.ic_next,ui.muted),ui.size(18,18));
            if (!inactive) {
                row.setBackground(ui.ripple(Color.TRANSPARENT,16));
                row.setOnClickListener(v -> {
                    if (panel != this) return;
                    if (option.kind().equals("menu") && !option.id().equals("photo")) {
                        if (option.id().equals("reload")) refresh();
                        else navigate(option.id(),true);
                    } else finish(option);
                });
            }
            return row;
        }
    }
}
