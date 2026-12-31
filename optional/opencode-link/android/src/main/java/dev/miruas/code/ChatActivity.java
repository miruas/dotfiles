package dev.miruas.code;

import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONObject;

/** One conversation surface. The private Infra handoff opens the managed desktop window. */
public final class ChatActivity extends Ui {
    private static final String DEFAULT_MODEL = "deepseek-v4.1-flash-free";
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Map<String, String> drafts = new HashMap<>();
    private final Runnable poll = this::poll;
    private final OnBackInvokedCallback showChat = () -> leaveList(null);
    private Channel channel;
    private Transcript transcript;
    private ActivitySteps steps;
    private ComposerFiles files;
    private PhotoPicker photos;
    private ChatTools tools;
    private ContextMeter meter;
    private SlashSuggestions shortcuts;
    private ImageButton add;
    private String uploadProgress = "";
    private TextView heading, connection, provider, model, effort, stage, issue, retry, welcome, intro;
    private LinearLayout modelButton, effortButton;
    private ModelPicker picker;
    private String operation = "";
    private View sessionsButton;
    private LinearLayout notice, center, chat, editorBar, permissionBar;
    private View dot;
    private EditText input;
    private ImageButton send, monitor, create;
    private String sid = "", revision = "", older = "", lastError = "";
    private JSONObject session, permission;
    private boolean listing, busy, online, working, ready, booted, fetchedOlder, visible;
    private int generation, misses, queued;
    private long sentUntil;
    private SessionDrawer sessionList;
    private AlertDialog decision;
    private boolean attached, buttonReady, previousWorking, revealBlank;
    private ChatSurface surfaceView;
    private String requestedSession = "";
    private android.animation.ValueAnimator activityPulse;
    private View pulse;
    private LinearLayout activityLine;
    private long firstJoin = Long.MIN_VALUE;

    static JSONObject json(String... pairs) {
        JSONObject data = new JSONObject();
        try { for (int i = 0; i < pairs.length; i+=2) data.put(pairs[i], pairs[i+1]); }
        catch (Exception ex) { throw new IllegalArgumentException(ex); }
        return data;
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        channel = new Channel(this);
        picker = new ModelPicker(this, channel, io, this::renderModel, this::chooseModel);
        sid = getPreferences(MODE_PRIVATE).getString("last", "");
        meter = new ContextMeter(this, () -> showTools("context"));
        Continuity retained = (Continuity)getLastNonConfigurationInstance();
        files = new ComposerFiles(this, this::controls, retained == null ? null : retained.files(), sid);
        photos = new PhotoPicker(this, files, io, () -> sid, this::controls);
        if (retained != null) {
            drafts.putAll(retained.drafts());
            photos.resume(retained.pending());
        }
        tools = new ChatTools(this, channel, io, meter, files, this::useTool);
        steps = new ActivitySteps(this, channel, io, () -> sid);
        buildChat();
        if (state == null) {
            firstJoin = joinPage(getIntent());
            requestedSession = TaskNotifications.session(this, getIntent());
        }
        else if (state.getString("session", "").equals(sid)) input.setText(state.getString("draft", ""));
        controls();
    }

    private long joinPage(Intent intent) {
        var trusted = new ComponentName(getPackageName(), getPackageName() + ".FromInfra");
        if (trusted.equals(intent.getComponent()) && "dev.miruas.code.JOIN".equals(intent.getAction())
                && (intent.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0)
            return intent.getLongExtra("page", Long.MIN_VALUE);
        return Long.MIN_VALUE;
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        long page = joinPage(intent);
        String requested = TaskNotifications.session(this, intent);
        if (page != Long.MIN_VALUE || !requested.isEmpty()) {
            requestedSession = requested;
            firstJoin = page;
            if (visible) enter();
        }
    }

    private record Continuity(ComposerFiles.State files, Map<String,String> drafts, String pending) {}

    @Override public Object onRetainNonConfigurationInstance() {
        return new Continuity(files.retain(), new HashMap<>(drafts), photos.pending());
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("session", sid);
        if (input.length() <= 12288) state.putString("draft", input.getText().toString());
        super.onSaveInstanceState(state);
    }

    @Override protected void onResume() {
        super.onResume();
        visible = true;
        if (firstJoin != Long.MIN_VALUE || !requestedSession.isEmpty() || !booted || !ready && !busy) enter();
        else if (!listing && !busy) schedule(0);
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED &&
                !getPreferences(MODE_PRIVATE).getBoolean("notificationPrompt", false)) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("notificationPrompt", true).apply();
            requestPermissions(new String[] {android.Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        controls();
    }

    @Override protected void onActivityResult(int request, int resultCode, Intent data) {
        super.onActivityResult(request, resultCode, data);
        photos.result(request, resultCode, data);
    }

    @Override protected void onPause() {
        visible = false;
        steps.reset();
        stopPulse();
        main.removeCallbacks(poll);
        if (decision != null) decision.dismiss();
        super.onPause();
    }

    @Override protected void onDestroy() {
        generation++;
        main.removeCallbacksAndMessages(null);
        io.shutdownNow();
        super.onDestroy();
    }

    private void enter() {
        picker.dismiss();
        tools.dismiss();
        steps.reset();
        long page = firstJoin;
        firstJoin = Long.MIN_VALUE;
        booted = true;
        if (listing) leaveList(null);
        if (!requestedSession.isEmpty()) {
            String target = requestedSession;
            requestedSession = "";
            select(target);
        } else if (page != Long.MIN_VALUE) {
            select("");
            revealBlank = true;
        }
        final boolean fromInfra = page != Long.MIN_VALUE;
        var request = fromInfra ? json("op", "open")
            : sid.isEmpty() ? json("op", "draft") : json("op", "read", "sid", sid);
        execute(request, page, false, result -> {
            if (fromInfra) acceptSession(result);
            else if (sid.isEmpty()) {
                if (result.has("session")) acceptSession(result);
                else displaySession(null);
            } else showSnapshot(result);
            if (visible) sessionList.prefetch();
        });
    }

    private void buildChat() {
        chat = column();
        sessionList = new SessionDrawer(this, channel, io, this::newChat, this::leaveList);
        surfaceView = new ChatSurface(this, sessionList.page, chat, this::prepareDrawer, () -> leaveList(null));
        root.addView(surfaceView, size(MATCH, MATCH));
        var top = row();
        pad(top, 5, 4, 6, 4);
        sessionsButton = tool(R.drawable.ic_sidebar, "Sessions", this::showSessions);
        top.addView(sessionsButton, size(48,48));
        var title = column();
        pad(title, 6, 4, 3, 4);
        heading = single("OpenCode", 18, ink, 630);
        title.addView(heading, size(MATCH, WRAP));
        var status = row();
        pad(status, 0, 3, 0, 0);
        dot = new View(this);
        dot.setBackground(shape(muted, 5));
        status.addView(dot, size(7,7));
        connection = single("Connecting…", 12, muted, 490);
        pad(connection, 6, 0, 0, 0);
        status.addView(connection, grow());
        title.addView(status, size(MATCH, WRAP));
        top.addView(title, grow());
        monitor = tool(R.drawable.ic_desktop, "Open this session on PC", this::openDesktop);
        create = tool(R.drawable.ic_compose, "New chat", this::newChat);
        top.addView(meter, size(48,48));
        top.addView(monitor, size(48,48));
        top.addView(create, size(48,48));
        chat.addView(top, size(MATCH, WRAP));
        notice = row();
        pad(notice, 20, 4, 8, 4);
        notice.setBackgroundColor(surface);
        issue = label("", 14, danger, 480);
        issue.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        notice.addView(issue, grow());
        retry = action("Reconnect", this::reconnect);
        notice.addView(retry);
        notice.setVisibility(View.GONE);
        chat.addView(notice, size(MATCH,WRAP));

        var content = new FrameLayout(this);
        transcript = new Transcript(this, this::olderMessages, steps);
        content.addView(transcript.view, new FrameLayout.LayoutParams(MATCH, MATCH));
        center = column();
        center.setGravity(Gravity.CENTER);
        pad(center, 30, 0, 30, 22);
        var mark = icon(R.drawable.link_mark, ink);
        mark.clearColorFilter();
        mark.setBackground(shape(getColor(R.color.launcher), 21));
        pad(mark, 0, 0, 0, 0);
        center.addView(mark, size(66,66));
        welcome = label("OpenCode", 25, ink, 610);
        welcome.setGravity(Gravity.CENTER);
        pad(welcome, 0, 17, 0, 7);
        center.addView(welcome);
        intro = label("Connecting to your PC…", 15, muted, 430);
        intro.setGravity(Gravity.CENTER);
        intro.setLineSpacing(dp(3), 1f);
        intro.setMaxWidth(dp(330));
        center.addView(intro);
        content.addView(center, new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER));
        var jump = tool(R.drawable.ic_down, "Jump to latest message", transcript::bottom);
        jump.setVisibility(View.GONE);
        jump.setBackground(ripple(surface, 24));
        jump.setElevation(dp(2));
        var jumpSize = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        jumpSize.bottomMargin = dp(9);
        content.addView(jump, jumpSize);
        transcript.view.setOnScrollListener(new android.widget.AbsListView.OnScrollListener() {
            public void onScrollStateChanged(android.widget.AbsListView view, int state) {}
            public void onScroll(android.widget.AbsListView view, int first, int count, int total) {
                boolean show = total > 0 && view.canScrollVertically(1);
                if (show == (jump.getVisibility() == View.VISIBLE)) return;
                jump.setVisibility(show ? View.VISIBLE : View.GONE);
                if (show) Motion.enter(jump, dp(6), .9f, 160);
            }
        });
        chat.addView(content, fill());

        permissionBar = column();
        permissionBar.setVisibility(View.GONE);
        pad(permissionBar, 18, 4, 18, 4);
        chat.addView(permissionBar, size(MATCH, WRAP));
        stage = label("", 14, link, 520);
        stage.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        activityLine = row();
        activityLine.setVisibility(View.GONE);
        pad(activityLine, 22, 6, 20, 8);
        pulse = new View(this);
        pulse.setBackground(shape(link, 5));
        activityLine.addView(pulse, size(8,8));
        pad(stage, 8, 0, 0, 0);
        activityLine.addView(stage, grow());
        chat.addView(activityLine, size(MATCH, WRAP));
        editorBar = column();
        pad(editorBar, 14, 5, 14, 8);
        shortcuts = new SlashSuggestions(this, this::useShortcut);
        editorBar.addView(shortcuts,size(MATCH,WRAP));
        var composer = column();
        composer.setBackground(shape(surface, 25));
        pad(composer, 7, 2, 7, 6);
        composer.addView(files.view,size(MATCH,WRAP));
        var messageRow = row();
        add = tool(R.drawable.ic_plus, "Add photos, skills and commands", () -> showTools("add"));
        messageRow.addView(add,size(48,48));
        input = editor("Ask OpenCode…", true, unused -> controls());
        input.setContentDescription("Message OpenCode");
        input.setHorizontallyScrolling(false);
        input.setLineSpacing(dp(2), 1);
        pad(input, 3, 11, 11, 11);
        messageRow.addView(input,grow());
        composer.addView(messageRow, size(MATCH, WRAP));
        input.setOnKeyListener((v, key, event) -> {
            if (key == android.view.KeyEvent.KEYCODE_ENTER && event.isCtrlPressed()) {
                if (event.getAction() == android.view.KeyEvent.ACTION_UP && !working) send();
                return true;
            }
            return false;
        });
        var bottom = row();
        provider = single("OpenCode", 12, muted, 490);
        model = single("DeepSeek V4.1 Flash Free", 14, ink, 565);
        modelButton = selector(provider, model, false);
        bottom.addView(modelButton, grow());
        effort = single("Default", 14, ink, 565);
        effortButton = selector(single("Reasoning", 12, muted, 490), effort, true);
        var effortSize = size(110, WRAP);
        effortSize.rightMargin = dp(5);
        bottom.addView(effortButton, effortSize);
        send = tool(R.drawable.ic_send, "Send message", () -> {
            if (working) stopReply(); else send();
        });
        bottom.addView(send, size(48,48));
        composer.addView(bottom, size(MATCH, WRAP));
        editorBar.addView(composer, size(MATCH, WRAP));
        chat.addView(editorBar, size(MATCH, WRAP));
    }

    private LinearLayout selector(TextView caption, TextView value, boolean variant) {
        var selector = row();
        selector.setMinimumHeight(dp(48));
        selector.setBackground(ripple(Color.TRANSPARENT, 16));
        pad(selector, 11, 3, 5, 3);
        var words = column();
        words.addView(caption, size(MATCH, WRAP));
        pad(value,0,2,0,0);
        words.addView(value, size(MATCH, WRAP));
        selector.addView(words,grow());
        selector.addView(icon(R.drawable.ic_chevron, muted),size(16,16));
        selector.setOnClickListener(v -> {
            if (!visible || busy || working || !ready || !online) return;
            generation++;
            main.removeCallbacks(poll);
            picker.show(variant);
        });
        return selector;
    }

    private void renderModel() {
        provider.setText(picker.providerTitle());
        meter.fallback(picker.modelTitle(),picker.capacity());
        model.setText(picker.modelTitle());
        effort.setText(picker.effortTitle());
        modelButton.setContentDescription("Choose provider and model, " + provider.getText() + ", " + model.getText());
        effortButton.setContentDescription("Reasoning effort, " + effort.getText());
        controls();
    }

    private void chooseModel(JSONObject choice) {
        if (choice == null || busy || !visible || working || !ready || !online) { schedule(0); return; }
        if (!sid.isEmpty()) {
            if (session == null) { schedule(0); return; }
            try { choice.put("sid", sid).put("selection", session.optString("selection")); }
            catch (Exception invalid) { schedule(0); return; }
        }
        execute(choice, Long.MIN_VALUE, false, result -> {
            revision = "";
            meter.update(null);
            displaySession(result.optJSONObject("session"));
        });
    }

    private void stopPulse() {
        if (activityPulse != null) activityPulse.cancel();
        activityPulse = null;
        pulse.setAlpha(1);
    }

    private void progress(String value, boolean warn) {
        boolean show = !value.isEmpty();
        if (!stage.getText().toString().equals(value)) {
            stage.setText(value);
            if (show) Motion.enter(activityLine, dp(4), 1, 180);
        }
        stage.setTextColor(warn ? danger : link);
        activityLine.setVisibility(show ? View.VISIBLE : View.GONE);
        pulse.setVisibility(warn ? View.GONE : View.VISIBLE);
        if (!visible || !show || warn || listing || !Motion.enabled()) stopPulse();
        else if (activityPulse == null) {
            activityPulse = android.animation.ValueAnimator.ofFloat(.34f,1f);
            activityPulse.setRepeatCount(android.animation.ValueAnimator.INFINITE);
            activityPulse.setRepeatMode(android.animation.ValueAnimator.REVERSE);
            activityPulse.setDuration(640);
            activityPulse.addUpdateListener(a -> pulse.setAlpha((float)a.getAnimatedValue()));
            activityPulse.start();
        }
    }

    private void controls() {
        if (send == null) return;
        int length = input.getText().toString().getBytes(StandardCharsets.UTF_8).length;
        boolean tooLong = length > 12288;
        String draft = input.getText().toString();
        boolean mismatch = files.hasPhoto() && picker.modelKnown() && !picker.imageSupported();
        boolean enabled = ready && online && !busy && (working || queued == 0
            && System.currentTimeMillis() >= sentUntil && !tooLong && !photos.busy()
            && !mismatch && (!draft.isBlank() || files.hasPhoto()));
        if (!buttonReady || previousWorking != working || send.isEnabled() != enabled) {
            if (buttonReady && (previousWorking != working || enabled)) Motion.swap(send);
            buttonReady = true;
            previousWorking = working;
            send.setEnabled(enabled);
            send.setContentDescription(working ? "Stop response" : "Send message");
            send.setImageResource(working ? R.drawable.ic_stop : R.drawable.ic_send);
            send.setColorFilter(enabled ? Color.WHITE : muted);
            send.setBackground(ripple(enabled ? getColor(R.color.accent) : soft, 24));
        }
        boolean choice = ready && online && !busy && !working && queued == 0
            && System.currentTimeMillis() >= sentUntil && (sid.isEmpty() || session != null);
        files.lock(busy || photos.busy());
        add.setEnabled(choice && !photos.busy());
        add.setAlpha(add.isEnabled() ? 1 : .50f);
        meter.setEnabled(ready && !busy && online);
        shortcuts.update(draft,add.isEnabled());
        for (var selector : new View[]{modelButton, effortButton}) {
            selector.setEnabled(choice);
            selector.setAlpha(choice ? 1f : .65f);
        }
        sessionsButton.setEnabled(ready && !busy);
        sessionsButton.setAlpha(sessionsButton.isEnabled() ? 1f : .4f);
        monitor.setEnabled(ready && !busy);
        monitor.setAlpha(monitor.isEnabled() ? 1f : .4f);
        monitor.setColorFilter(attached ? link : ink);
        monitor.setContentDescription(attached ? "Focus this session on PC" : "Open this session on PC");
        create.setEnabled(ready && !busy);
        create.setAlpha(create.isEnabled() ? 1f : .4f);
        String progress = tooLong ? "Message exceeds 12 KB" : photos.busy() ? "Preparing photos…" :
            busy && ready ? switch (operation) {
            case "open" -> "Opening on PC…";
            case "choose" -> "Updating model…";
            case "create", "prompt" -> uploadProgress.isEmpty() ? "Sending…" : uploadProgress;
            case "agent" -> "Updating agent…";
            case "command" -> "Starting command…";
            case "stop" -> "Stopping…";
            case "history" -> "Loading messages…";
            default -> "";
        } :
            queued > 0 ? "Message queued" : working ? "OpenCode is working…" :
            System.currentTimeMillis() < sentUntil ? "Waiting for OpenCode…" :
            mismatch ? "Choose an image-capable model to send photos." : "";
        progress(progress, tooLong || mismatch && !working && !busy);
        center.setVisibility(transcript.getCount() == 0 ? View.VISIBLE : View.GONE);
        editorBar.setVisibility("pair".equals(lastError) ? View.GONE : View.VISIBLE);
        if (!ready && "pair".equals(lastError)) {
            welcome.setText("Pair this phone");
            intro.setText("Check this fingerprint on your PC\n\n" + channel.fingerprint());
        } else if (!online && !lastError.isEmpty()) {
            welcome.setText("OpenCode Link");
            intro.setText("Your sessions stay on your PC.");
        } else if (busy && operation.equals("open") && sid.isEmpty()) {
            welcome.setText("OpenCode");
            intro.setText("Opening a session on your PC…");
        } else if (!sid.isEmpty() && revision.isEmpty() && session != null && !attached
                && !session.optString("title").startsWith("New session")) {
            welcome.setText("OpenCode");
            intro.setText("Loading messages…");
        } else if (ready) {
            welcome.setText("What are we building?");
            intro.setText(attached ? "Open in your PC terminal" : "Start a chat or swipe right for sessions.");
            if (revealBlank && center.isShown()) {
                revealBlank = false;
                Motion.enter(center.getChildAt(0), dp(9), .81f, 330);
                Motion.enter(welcome, dp(15), .98f, 320);
                Motion.enter(intro, dp(18), 1, 390);
            }
        }
    }

    private void select(String id) {
        generation++;
        main.removeCallbacks(poll);
        if (input.length() > 0) drafts.put(sid, input.getText().toString());
        else drafts.remove(sid);
        sid = id;
        files.bind(id,false);
        meter.update(null);
        uploadProgress = "";
        session = null;
        older = revision = "";
        permission = null;
        attached = working = fetchedOlder = busy = false;
        queued = 0;
        sentUntil = 0;
        transcript.reset();
        input.setText(drafts.getOrDefault(id, ""));
        input.setSelection(input.length());
        permissionBar.setVisibility(View.GONE);
        heading.setText("OpenCode");
        lastError = "";
        notice.setVisibility(View.GONE);
        controls();
    }

    private void displaySession(JSONObject info) {
        session = info;
        String modelName = DEFAULT_MODEL;
        String source = "opencode", variant = "";
        String title = "OpenCode";
        String folder = "Home";
        if (info != null) {
            sid = info.optString("id");
            modelName = info.optString("model");
            source = info.optString("provider");
            variant = info.optString("effort");
            folder = info.optString("folder", "Home");
            title = info.optString("title", "New session");
            if (title.startsWith("New session") || title.isBlank()) title = "OpenCode";
        }
        if (!sid.equals(getPreferences(MODE_PRIVATE).getString("last", "")))
            getPreferences(MODE_PRIVATE).edit().putString("last", sid).apply();
        files.bind(sid,true);
        boolean home = info == null || info.optBoolean("home");
        String agent = info == null ? "build" : info.optString("agent","build");
        tools.bind(sid,home,agent);
        input.setHint("plan".equals(agent) ? "Plan with OpenCode…" : "Ask OpenCode…");
        picker.bind(sid, source, modelName, variant, home);
        renderModel();
        heading.setText(title);
        heading.setContentDescription(title);
        connection.setText("PC connected" + (folder.isEmpty() ? "" : "  ·  " + folder));
        dot.setBackground(shape(active, 5));
        controls();
    }

    private void acceptSession(JSONObject answer) {
        String draft = input.getText().toString();
        String id = answer.optJSONObject("session").optString("id");
        files.bind(id,true);
        select(id);
        drafts.remove("");
        if (!draft.isBlank()) { input.setText(draft); input.setSelection(input.length()); }
        attached = answer.has("terminal");
        displaySession(answer.optJSONObject("session"));
        schedule(0);
    }

    private void focusEditor() {
        input.requestFocus();
        input.post(() -> {
            if (visible && !listing && !picker.open() && !tools.open()) getSystemService(android.view.inputmethod.InputMethodManager.class)
                .showSoftInput(input, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
        });
    }

    private void newChat() {
        if (!ready || busy) return;
        if (listing) leaveList(null);
        if (sid.isEmpty() && session == null) {
            Motion.swap(center.getChildAt(0));
            focusEditor();
            return;
        }
        select("");
        revealBlank = true;
        displaySession(null);
        focusEditor();
        execute(json("op", "draft"), Long.MIN_VALUE, false, result -> {
            if (result.has("session")) acceptSession(result);
        });
    }

    private void openDesktop() {
        if (busy || !visible) return;
        if (sid.isEmpty()) revealBlank = true;
        execute(sid.isEmpty() ? json("op","open") : json("op","open","sid",sid),
            Long.MIN_VALUE, false, result -> {
                if (sid.isEmpty()) acceptSession(result);
                else { attached = true; displaySession(result.optJSONObject("session")); }
                Motion.swap(monitor);
                Toast.makeText(this, "Open on PC", Toast.LENGTH_SHORT).show();
            });
    }

    private void showTools(String page) {
        if (busy || !visible || !ready || !online || listing || picker.open() || tools.open()) return;
        generation++;
        main.removeCallbacks(poll);
        tools.show(page);
    }

    private void useTool(ChatTools.Option option) {
        if (option == null || !visible || busy || !ready || !online) { schedule(0); return; }
        if (option.kind().equals("skill")) {
            boolean remove = files.skill().equals(option.id());
            files.select(remove ? "" : option.id(),remove ? "" : option.title());
            if (!remove) focusEditor();
        } else if (option.kind().equals("agent")) {
            if (session == null || !option.id().equals(session.optString("agent")))
                chooseModel(json("op","agent","agent",option.id()));
        } else dispatch(option.id(),"",null);
        schedule(0);
    }

    private void useShortcut(String key) {
        if (!add.isEnabled()) return;
        String draft = input.getText().toString();
        if (!ChatFormat.suggest(draft)) return;
        dispatch(key,"",draft);
    }

    private void dispatch(String key, String args, String draft) {
        if (key.equals("init") || key.equals("review") || key.equals("compact")) {
            confirmCommand(key,args,draft);
            return;
        }
        if (draft != null && draft.equals(input.getText().toString())) {
            input.setText(args);
            input.setSelection(input.length());
        }
        switch (key) {
            case "photo" -> { hideKeyboard(); photos.launch(); }
            case "skills", "commands", "context", "agent" -> showTools(key);
            case "models" -> modelButton.performClick();
            case "reasoning" -> effortButton.performClick();
            case "new" -> newChat();
            case "sessions" -> showSessions();
            case "terminal" -> openDesktop();
        }
    }

    private void confirmCommand(String name, String args, String draft) {
        if (busy || working || !visible || !online) return;
        if (session == null || (name.equals("compact") && transcript.getCount() == 0)) {
            Toast.makeText(this,"Open an existing chat first",Toast.LENGTH_SHORT).show();
            return;
        }
        if (args.getBytes(StandardCharsets.UTF_8).length > 2048 || name.equals("compact") && !args.isBlank()) {
            Toast.makeText(this,"Check the command arguments",Toast.LENGTH_SHORT).show();
            return;
        }
        String target = sid, selection = session.optString("selection");
        String detail = ChatTools.command(name).detail() + ".\n\n" +
            "This can use your " + picker.providerTitle() + " quota. Photos and skills stay in the draft." +
            (args.isEmpty() ? "" : "\n\n" + args);
        new AlertDialog.Builder(this).setTitle("Run /" + name + "?").setMessage(detail)
            .setNegativeButton("Cancel",null).setPositiveButton("Run", (dialog,which) -> {
                if (!visible || busy || working || queued > 0 || !online || !channel.unlocked() ||
                        !target.equals(sid) || session == null || !selection.equals(session.optString("selection"))) return;
                TaskService.begin(this, sid);
                execute(json("op","command","sid",sid,"name",name,"text",args,"selection",selection),
                    Long.MIN_VALUE,false,result -> {
                        if (draft != null && draft.equals(input.getText().toString())) input.setText("");
                        sessionList.invalidateList();
                        sentUntil = System.currentTimeMillis() + 10_000;
                        revision = "";
                        transcript.bottom();
                    });
            }).show();
    }

    private void send() {
        if (busy || !ready || !visible || !online || working || !send.isEnabled()) return;
        String text = input.getText().toString();
        if ((text.isBlank() && !files.hasPhoto()) || text.getBytes(StandardCharsets.UTF_8).length > 12288) return;
        if (text.equals("/")) { dispatch("commands","",text); return; }
        String shortcut = ChatFormat.shortcut(text);
        if (!shortcut.isEmpty()) {
            dispatch(shortcut,ChatFormat.args(text),text);
            return;
        }
        if (sid.isEmpty()) {
            execute(json("op", "create"), Long.MIN_VALUE, false, result -> {
                var created = result.optJSONObject("session");
                displaySession(created);
                drafts.remove("");
                if (!DEFAULT_MODEL.equals(created.optString("model")) || !"opencode".equals(created.optString("provider"))
                        || !created.optString("effort").isEmpty()) {
                    Toast.makeText(this, "Check the model before sending", Toast.LENGTH_LONG).show();
                    return;
                }
                if (text.equals(input.getText().toString())) submitText(text);
            });
        } else submitText(text);
    }

    private void submitText(String text) {
        if (session == null || !visible) return;
        var images = files.photos();
        String skill = files.skill();
        var prompt = json("op","prompt","sid",sid,"text",text,"selection",session.optString("selection"));
        try {
            if (!skill.isEmpty()) prompt.put("skill",skill);
            if (!session.optString("agent").isEmpty()) prompt.put("agent",session.optString("agent"));
        } catch (org.json.JSONException impossible) { throw new IllegalStateException(impossible); }
        TaskService.begin(this, sid);
        execute(prompt,Long.MIN_VALUE, false, result -> {
            if (text.equals(input.getText().toString())) input.setText("");
            drafts.remove(sid);
            files.clear(sid);
            transcript.sent(result.optString("submitted"),text,images,skill);
            sessionList.invalidateList();
            sentUntil = System.currentTimeMillis() + 10_000;
            revision = "";
            transcript.bottom();
        });
    }

    private void stopReply() {
        if (!visible || busy || !working || sid.isEmpty()) return;
        execute(json("op", "stop", "sid", sid), Long.MIN_VALUE, false, result -> sentUntil = 0);
    }

    private void schedule(long delay) {
        main.removeCallbacks(poll);
        if (!visible || busy || listing || picker.open() || tools.open() || sid.isEmpty() || !ready || isFinishing()) return;
        main.postDelayed(poll, delay);
    }

    private void poll() {
        if (!visible || busy || listing || picker.open() || tools.open() || sid.isEmpty() || !ready || !channel.unlocked()) return;
        JSONObject request = revision.isEmpty() ? json("op","read","sid",sid) :
            json("op","read","sid",sid,"revision",revision);
        execute(request, Long.MIN_VALUE, true, this::showSnapshot);
    }

    private void showSnapshot(JSONObject data) {
        if (data.optBoolean("unchanged")) return;
        if (visible && data.has("watch")) TaskService.track(this, sid, data.optJSONObject("watch"));
        attached = data.optBoolean("attached", attached);
        working = data.optBoolean("running");
        queued = data.optInt("queued");
        if (working || queued > 0) sentUntil = 0;
        if (session != null && data.optJSONObject("session") != null &&
                !session.optString("title").equals(data.optJSONObject("session").optString("title"))) sessionList.invalidateList();
        var messages = data.optJSONArray("messages");
        if (messages != null && messages.length() > 0 &&
                "assistant".equals(messages.optJSONObject(messages.length()-1).optString("role"))) sentUntil = 0;
        revision = data.optString("revision");
        meter.update(data.optJSONObject("context"));
        boolean windowed = data.optBoolean("windowed");
        if (!fetchedOlder && !windowed) older = data.optString("older");
        transcript.apply(messages == null ? new JSONArray() : messages, !older.isEmpty(), false,
                         fetchedOlder || windowed);
        displaySession(data.optJSONObject("session"));
        updatePermission(data.optJSONObject("permission"), data.optString("form"));
        controls();
    }

    private void olderMessages() {
        if (older.isEmpty() || busy) return;
        execute(json("op","history","sid",sid,"cursor",older), Long.MIN_VALUE, false, result -> {
            fetchedOlder = true;
            older = result.optString("older");
            transcript.apply(result.optJSONArray("messages"), !older.isEmpty(), true, true);
        });
    }

    private void updatePermission(JSONObject request, String form) {
        if (decision != null && (request == null || permission == null
                || !request.optString("id").equals(permission.optString("id")))) decision.dismiss();
        permission = request;
        permissionBar.removeAllViews();
        permissionBar.setVisibility(request == null && form.isEmpty() ? View.GONE : View.VISIBLE);
        if (request != null && !request.optBoolean("desktop")) {
            var row = row();
            row.addView(single("Permission needed", 15, ink, 560), grow());
            row.addView(action("Review", () -> review(request)));
            permissionBar.addView(row);
        } else if (request != null || !form.isEmpty()) {
            permissionBar.addView(label("OpenCode needs your input on the PC.", 14, muted, 510));
        }
    }

    private void review(JSONObject item) {
        if (busy || permission != item || !channel.unlocked()) return;
        var text = new StringBuilder(item.optString("action"));
        var resources = item.optJSONArray("resources");
        for (int i = 0; resources != null && i < resources.length(); i++) text.append("\n").append(resources.optString(i));
        if (!item.optString("message").isBlank()) text.append("\n\n").append(item.optString("message"));
        decision = new AlertDialog.Builder(this).setTitle("Allow this action on your PC?")
            .setMessage(text.toString()).setNeutralButton("Cancel", null)
            .setNegativeButton("Reject", (dialog, which) -> respond(item, "reject"))
            .setPositiveButton("Allow once", (dialog, which) -> respond(item, "once")).show();
    }

    private void respond(JSONObject item, String value) {
        if (busy || permission != item || !visible || !channel.unlocked()) return;
        execute(json("op","decision","sid",sid,"permission",item.optString("id"),"decision",value),
            Long.MIN_VALUE, false, result -> updatePermission(null, ""));
    }

    private void reconnect() {
        if (busy) return;
        if ("missing".equals(lastError)) { select(""); getPreferences(MODE_PRIVATE).edit().remove("last").apply(); }
        if (listing) sessionList.reload();
        else if (!ready || sid.isEmpty()) enter();
        else { revision = ""; poll(); }
    }

    private void upload(JSONObject request, java.util.List<Photo> images, int ticket) throws Exception {
        int total = images.stream().mapToInt(photo -> photo.image.length).sum();
        int[] sent = {0};
        var ids = new java.util.ArrayList<String>();
        for (var image : images) {
            ids.add(image.upload(channel,request.optString("sid"), bytes -> {
                sent[0] += bytes;
                String label = sent[0] == total ? "Sending…" : "Uploading photos  ·  " +
                    ChatFormat.percent(sent[0],total);
                main.post(() -> {
                    if (ticket != generation || isDestroyed()) return;
                    uploadProgress = label;
                    controls();
                });
            }));
        }
        request.put("photos",String.join(",",ids));
    }

    /** User actions never retry. Automatic reads only run for the visible chat. */
    private void execute(JSONObject request, long page, boolean background, Consumer<JSONObject> success) {
        main.removeCallbacks(poll);
        int ticket = ++generation;
        String op = request.optString("op");
        boolean startsTask = op.equals("prompt") || op.equals("command");
        var images = op.equals("prompt") ? files.photos() : java.util.List.<Photo>of();
        if (!background) {
            uploadProgress = images.isEmpty() ? "" : "Uploading photos…";
            operation = op;
            busy = true;
            controls();
        }
        io.execute(() -> {
            try {
                if (page != Long.MIN_VALUE) channel.join(page);
                if (!images.isEmpty()) upload(request, images, ticket);
                JSONObject result = channel.request(request);
                main.post(() -> {
                    if (startsTask) {
                        if (result.has("watch")) TaskService.track(getApplicationContext(),
                            request.optString("sid"), result.optJSONObject("watch"));
                        else TaskService.cancelPending(request.optString("sid"));
                    }
                    if (ticket != generation || isDestroyed()) return;
                    boolean recovered = !online;
                    busy = false;
                    ready = online = true;
                    misses = 0;
                    lastError = "";
                    notice.setVisibility(View.GONE);
                    if (result.optBoolean("unchanged")) {
                        if (recovered && session != null) displaySession(session);
                    } else success.accept(result);
                    controls();
                    if (!busy) schedule(!background ? 80 : working || queued > 0
                        || System.currentTimeMillis() < sentUntil ? 360 : 2200);
                });
            } catch (Exception ex) {
                String failure = ex instanceof Channel.Failure ? ((Channel.Failure)ex).code : "unconfirmed";
                main.post(() -> {
                    if (startsTask) TaskService.cancelPending(request.optString("sid"));
                    if (ticket != generation || isDestroyed()) return;
                    busy = false;
                    if (background && ++misses == 1) { schedule(950); return; }
                    error(failure, op);
                    if (background && !failure.equals("missing") && !failure.equals("pair"))
                        schedule(Math.min(15000L, 2000L * Math.max(1, misses)));
                });
            }
        });
    }

    private void error(String reason, String op) {
        lastError = reason;
        online = false;
        if (reason.equals("pair") || reason.equals("infra")) ready = false;
        String message = switch (reason) {
            case "pair" -> "USB enrollment required";
            case "expired" -> "Open the Applications menu again.";
            case "infra" -> "Install and pair Infra Control.";
            case "no_session" -> "Sign in on your PC first.";
            case "locked" -> "Unlock your PC in Infra Control.";
            case "service" -> "Check the OpenCode service on your PC.";
            case "directory" -> "This project is outside your home folder.";
            case "clock" -> "Check the phone and PC clocks.";
            case "old_terminal" -> "Close the older OpenCode Link window on your PC first.";
            case "plugin" -> "Install the OpenCode Link plugin on your PC.";
            case "terminal" -> "Couldn’t open Konsole on the PC.";
            case "missing" -> "This session is unavailable.";
            case "offline" -> "The Linux PC is offline.";
            case "changed" -> "The session changed. Refresh to continue.";
            case "running" -> "Wait for the current response to finish.";
            case "model" -> "This option changed on your PC. Refresh the model list.";
            case "busy" -> "The connection is busy.";
            case "large" -> "This message is too large.";
            case "vision" -> "Choose an image-capable model.";
            case "photo" -> "Couldn’t transfer the photos. Check the connection.";
            case "skill" -> "Refresh Skills and choose a skill on this PC.";
            case "agent" -> "Refresh the agent list on this PC.";
            case "command" -> "This command is unavailable on this PC.";
            case "duplicate" -> "This request was already sent.";
            default -> op.equals("prompt") || op.equals("command") ? "Delivery unknown. Refresh before sending again." :
                "Couldn’t confirm the connection.";
        };
        issue.setText(message);
        retry.setText(reason.equals("missing") ? "New chat" : reason.equals("pair") ? "Check" : "Reconnect");
        notice.setVisibility(View.VISIBLE);
        connection.setText("Disconnected");
        dot.setBackground(shape(danger, 4));
        controls();
    }

    private boolean prepareDrawer() {
        if (busy || !ready || listing || picker.open() || tools.open() || !visible) return false;
        steps.reset();
        generation++;
        main.removeCallbacks(poll);
        hideKeyboard();
        stopPulse();
        listing = true;
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, showChat);
        sessionList.prepare(sid);
        return true;
    }

    private void showSessions() {
        if (prepareDrawer()) surfaceView.reveal(true);
    }

    private void leaveList(JSONObject chosen) {
        if (!listing) return;
        hideKeyboard();
        listing = false;
        getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(showChat);
        surfaceView.reveal(false);
        sessionList.leave(chosen != null);
        if (chosen != null && !chosen.optString("id").equals(sid)) {
            select(chosen.optString("id"));
            displaySession(chosen);
            Motion.enter(heading, dp(5), 1, 230);
        }
        controls();
        schedule(0);
    }
}
