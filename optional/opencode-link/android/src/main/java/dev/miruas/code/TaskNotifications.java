package dev.miruas.code;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import org.json.JSONObject;

final class TaskNotifications {
    static final int LIVE_ID = 275;
    static final String LIVE = "task-progress", FINISHED = "task-results";
    private static final String OPEN = "dev.miruas.code.READ_TASK";
    private static final String PIC = "miui.focus.pic_code";
    private final Context context;
    private final NotificationManager manager;
    private final boolean island;

    TaskNotifications(Context context) {
        this.context = context;
        manager = context.getSystemService(NotificationManager.class);
        var live = new NotificationChannel(LIVE, "Live tasks", NotificationManager.IMPORTANCE_DEFAULT);
        live.setSound(null, null);
        live.enableVibration(false);
        live.setShowBadge(false);
        manager.createNotificationChannel(live);
        manager.createNotificationChannel(new NotificationChannel(FINISHED, "Task results",
            NotificationManager.IMPORTANCE_DEFAULT));
        island = canUseIsland(context);
    }

    static String session(Context context, Intent intent) {
        if (intent == null || !OPEN.equals(intent.getAction()) ||
                !new ComponentName(context, ChatActivity.class).equals(intent.getComponent()) ||
                (intent.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return "";
        String id = intent.getStringExtra("sid");
        return id != null && id.matches("ses_[A-Za-z0-9_-]{8,80}") ? id : "";
    }

    Notification build(int id, String sid, TaskPhase phase, long started, int count) {
        boolean live = !phase.terminal;
        String title = live && count > 1 ? count + " active tasks" : phase.title;
        String detail = live && count > 1 ? phase.title + "  ·  Tap to open chat" : phase.detail;
        var builder = new Notification.Builder(context, live ? LIVE : FINISHED)
            .setSmallIcon(phase == TaskPhase.DONE ? R.drawable.ic_tick : R.drawable.ic_symbol)
            .setContentTitle(title).setContentText(detail).setLocalOnly(true)
            .setCategory(live ? Notification.CATEGORY_PROGRESS : Notification.CATEGORY_STATUS)
            .setColor(context.getColor(R.color.accent)).setOngoing(live).setAutoCancel(!live)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setOnlyAlertOnce(live)
            .setWhen(live ? started : System.currentTimeMillis()).setUsesChronometer(live)
            .setShowWhen(true);
        if (!sid.isEmpty()) {
            var action = new Intent(context, ChatActivity.class).setAction(OPEN).putExtra("sid", sid)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP |
                    Intent.FLAG_ACTIVITY_CLEAR_TOP);
            builder.setContentIntent(PendingIntent.getActivity(context, id, action,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        }
        if (live) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
            if (Build.VERSION.SDK_INT >= 36 && manager.canPostPromotedNotifications())
                builder.setRequestPromotedOngoing(true).setShortCriticalText("Code");
        }
        var note = builder.build();
        if (live && island) attachFocus(note, title, detail);
        return note;
    }

    void post(int id, Notification note) {
        try { manager.notify(id, note); }
        catch (SecurityException ignored) { /* Permission can be revoked during a task. */ }
    }

    private static boolean canUseIsland(Context ctx) {
        try {
            var resolver = ctx.getContentResolver();
            if (Settings.System.getInt(resolver, "notification_focus_protocol", 0) < 3 ||
                    Settings.Global.getInt(resolver, "support_dynamic_island", 1) == 0) return false;
            var args = new Bundle();
            args.putString("package", ctx.getPackageName());
            var result = resolver.call(android.net.Uri.parse("content://miui.statusbar.notification.public"),
                "canShowFocus", null, args);
            return result != null && result.getBoolean("canShowFocus", false);
        } catch (RuntimeException unavailable) { return false; }
    }

    // HyperOS draws this standard template. The regular ongoing notification is always present.
    private void attachFocus(Notification note, String title, String detail) {
        try {
            var pictures = new Bundle();
            pictures.putParcelable(PIC, Icon.createWithResource(context, R.drawable.ic_symbol));
            var picture = new JSONObject().put("type", 1).put("pic", PIC);
            var label = new JSONObject().put("type", 1).put("picInfo", picture)
                .put("textInfo", new JSONObject().put("title", "OpenCode"));
            var area = new JSONObject().put("islandProperty", 1).put("islandTimeout", 21600)
                .put("bigIslandArea", new JSONObject().put("imageTextInfoLeft", label)
                    .put("textInfo", new JSONObject().put("title", title)))
                .put("smallIslandArea", new JSONObject().put("picInfo", picture));
            var info = new JSONObject().put("type", 2).put("title", title).put("content", detail).put("picFunction", PIC);
            var spec = new JSONObject().put("protocol", 3).put("business", "opencode_link")
                .put("ticker", title).put("tickerPic", PIC).put("updatable", true)
                .put("enableFloat", false).put("islandFirstFloat", false).put("isShowNotification", true)
                .put("filterWhenNoPermission", false).put("param_island", area).put("baseInfo", info);
            note.extras.putBundle("miui.focus.pics", pictures);
            note.extras.putString("miui.focus.param", new JSONObject().put("param_v2", spec)
                .put("isShowNotification", true).toString());
        } catch (org.json.JSONException ignored) { /* Keep the Android notification. */ }
    }
}
