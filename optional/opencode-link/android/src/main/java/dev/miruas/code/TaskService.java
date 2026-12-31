package dev.miruas.code;

import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import java.util.LinkedHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;

/**
 * A user-initiated foreground service for the duration of an active task only.
 * Job state and ephemeral keys never go into an intent, saved state or a file.
 * All bookkeeping runs on the application main thread. Only phase() runs on IO.
 */
public final class TaskService extends Service {
    private static final LinkedHashMap<String, Job> jobs = new LinkedHashMap<>();
    private static TaskService active;
    private static int sequence = (int)(System.currentTimeMillis() & 0x3fffffff) + 1024;
    private static boolean starting;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Runnable tick = this::poll;
    private TaskNotifications notifications;
    private boolean polling;

    private static final class Job {
        final String sid;
        final int id = ++sequence;
        final long started = System.currentTimeMillis(), birth = SystemClock.elapsedRealtime();
        TaskPhase phase = TaskPhase.SENDING;
        long next = birth + 24_000;
        int failures;
        Channel.Ticket key;
        Job(String sid) { this.sid = sid; }
    }

    private static boolean allowed(Context app) {
        var manager = app.getSystemService(NotificationManager.class);
        if (!manager.areNotificationsEnabled()) return false;
        var channel = manager.getNotificationChannel(TaskNotifications.LIVE);
        return channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    private static void start(Context app) {
        if (active != null) { active.update(); return; }
        if (starting) return;
        try {
            starting = true;
            app.startForegroundService(new Intent(app, TaskService.class));
        } catch (RuntimeException restricted) {
            starting = false;
            jobs.clear();
        }
    }

    static void begin(Context app, String sid) {
        if (sid.isEmpty() || !allowed(app)) return;
        jobs.remove(sid);
        jobs.put(sid, new Job(sid));
        start(app);
    }

    static void track(Context app, String sid, JSONObject grant) {
        if (grant == null || sid.isEmpty() || !allowed(app)) return;
        var job = jobs.get(sid);
        if (job != null && job.key != null && job.key.prefix.equals(grant.optString("prefix"))) return;
        try {
            var key = new Channel.Ticket(grant);
            if (job == null) { job = new Job(sid); jobs.put(sid, job); }
            job.key = key;
            job.failures = 0;
            job.next = SystemClock.elapsedRealtime() + 180;
            job.phase = TaskPhase.WAITING;
            start(app);
        } catch (Exception invalid) { cancelPending(sid); }
    }

    static void cancelPending(String sid) {
        var job = jobs.get(sid);
        if (job != null && job.key == null) {
            jobs.remove(sid);
            if (active != null) active.update();
        }
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        starting = false;
        active = this;
        notifications = new TaskNotifications(this);
        Job job = latest();
        try {
            startForeground(TaskNotifications.LIVE_ID, notifications.build(job == null ? 0 : job.id,
                job == null ? "" : job.sid, job == null ? TaskPhase.SENDING : job.phase,
                job == null ? System.currentTimeMillis() : job.started, jobs.size()));
        } catch (RuntimeException restricted) {
            jobs.clear();
        }
        schedule();
        return START_NOT_STICKY;
    }

    private Job latest() {
        Job top = null;
        for (var job : jobs.values()) {
            if (top == null || job.phase == TaskPhase.REVIEW || top.phase != TaskPhase.REVIEW) top = job;
        }
        return top;
    }

    private void update() {
        Job job = latest();
        if (job != null) notifications.post(TaskNotifications.LIVE_ID,
            notifications.build(job.id, job.sid, job.phase, job.started, jobs.size()));
        schedule();
    }

    private void schedule() {
        main.removeCallbacks(tick);
        if (jobs.isEmpty()) {
            active = null;
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return;
        }
        if (polling) return;
        long next = Long.MAX_VALUE;
        for (var job : jobs.values()) next = Math.min(next, job.next);
        main.postDelayed(tick, Math.max(120, next - SystemClock.elapsedRealtime()));
    }

    private void poll() {
        if (active != this || polling) return;
        if (!allowed(this)) { jobs.clear(); schedule(); return; }
        long now = SystemClock.elapsedRealtime();
        for (Job job : jobs.values()) {
            if (now < job.next) continue;
            if (job.key == null || now - job.birth >= 21_570_000) {
                finish(job, TaskPhase.UNKNOWN);
                return;
            }
            polling = true;
            var key = job.key;
            io.execute(() -> {
                TaskPhase result;
                try { result = TaskPhase.decode(key.phase(this)); }
                catch (Exception ex) { result = TaskPhase.RETRY; }
                TaskPhase status = result;
                main.post(() -> {
                    if (active != this) return;
                    polling = false;
                    if (jobs.get(job.sid) != job || key != job.key) { schedule(); return; }
                    if (status.terminal) { finish(job, status); return; }
                    job.failures = status == TaskPhase.RETRY ? job.failures + 1 : 0;
                    if (job.failures >= 12) { finish(job, TaskPhase.UNKNOWN); return; }
                    long delay = switch (status) {
                        case RETRY -> Math.min(15_000L, 1000L << job.failures);
                        case WAITING -> 700;
                        case REVIEW -> 2800;
                        default -> 1250;
                    };
                    job.next = SystemClock.elapsedRealtime() + delay;
                    if (job.phase != status && job.failures != 1) {
                        job.phase = status;
                        update();
                    } else schedule();
                });
            });
            return;
        }
        schedule();
    }

    private void finish(Job job, TaskPhase result) {
        jobs.remove(job.sid);
        notifications.post(job.id, notifications.build(job.id, job.sid, result, job.started, 0));
        update();
    }

    @Override public void onTimeout(int startId, int fgsType) {
        for (Job job : jobs.values())
            notifications.post(job.id, notifications.build(job.id, job.sid, TaskPhase.UNKNOWN, job.started, 0));
        jobs.clear();
        schedule();
    }

    @Override public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        if (active == this) { active = null; jobs.clear(); }
        io.shutdownNow();
        super.onDestroy();
    }
}
