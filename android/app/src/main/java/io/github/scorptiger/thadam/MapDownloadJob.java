package io.github.scorptiger.thadam;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobParameters;
import android.app.job.JobService;
import android.content.Context;
import android.content.Intent;
import org.json.JSONObject;
import java.io.File;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/** Runs the queued map downloads (DlQueue) in the background, one at a time, with a progress notification. */
public class MapDownloadJob extends JobService {
    static final String CHANNEL = "downloads";
    static final int NOTIF = 7311, DONE_NOTIF = 7312;
    private volatile boolean stop = false;
    private Thread worker;
    private volatile boolean pausedTimeout = false;
    private static volatile Thread current;
    /** Wake the worker when a notification button is pressed. */
    static void kick() { Thread t = current; if (t != null) t.interrupt(); }

    private android.app.Notification.Action action(String act, String title, int icon) {
        android.content.Intent i = new android.content.Intent(this, DlAction.class).setAction(act);
        PendingIntent pi = PendingIntent.getBroadcast(this, act.hashCode(), i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(this, icon), title, pi).build();
    }

    static void channel(Context c) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(CHANNEL) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "Map downloads", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Progress of offline map downloads");
            nm.createNotificationChannel(ch);
        }
    }

    private PendingIntent openApp() {
        Intent i = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (i == null) i = new Intent(this, MainActivity.class);
        i.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification progress(String title, String text, int pct) {
        boolean p = DlQueue.paused;
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
            .setSmallIcon(p ? android.R.drawable.ic_media_pause : android.R.drawable.stat_sys_download)
            .setContentTitle(p ? "Map download paused" : title).setContentText(text)
            .setProgress(100, Math.max(0, pct), pct < 0 && !p)
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(openApp());
        if (p) b.addAction(action(DlAction.RESUME, "Resume", android.R.drawable.ic_media_play));
        else b.addAction(action(DlAction.PAUSE, "Pause", android.R.drawable.ic_media_pause));
        b.addAction(action(DlAction.STOP, "Stop", android.R.drawable.ic_menu_close_clear_cancel));
        return b.build();
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        channel(this);
        DlQueue.running = true;
        stop = false; pausedTimeout = false;
        setNotification(params, NOTIF, progress("Downloading maps", "Starting…", -1), JOB_END_NOTIFICATION_POLICY_REMOVE);
        worker = new Thread(() -> {
            int done = 0, failed = 0;
            boolean stoppedByUser = false;
            current = Thread.currentThread();
            try {
                while (!stop) {
                    if (DlQueue.stopAll) { DlQueue.stopPending(this); stoppedByUser = true; break; }
                    if (DlQueue.paused) {
                        // Paused from the notification: wait (up to 30 minutes) for Resume or Stop.
                        List<JSONObject> left = DlQueue.pending(this);
                        if (left.isEmpty()) { DlQueue.paused = false; break; }
                        JSONObject f = left.get(0);
                        long tot = f.optLong("total", f.optLong("size")), have = new File(f.optString("path")).length();
                        setNotification(params, NOTIF, progress("Downloading maps", f.optString("label", "Map") + (tot > 0 ? " · " + (have * 100 / tot) + "%" : "") + " · tap Resume to carry on", tot > 0 ? (int) (have * 100 / tot) : 0), JOB_END_NOTIFICATION_POLICY_REMOVE);
                        long until = System.currentTimeMillis() + 30 * 60_000L;
                        while (DlQueue.paused && !DlQueue.stopAll && !stop && System.currentTimeMillis() < until) { try { Thread.sleep(1000); } catch (InterruptedException ignored) { } }
                        if (DlQueue.paused) { pausedTimeout = true; break; } // still paused: end for now; the app carries on next time it opens
                        continue;
                    }
                    List<JSONObject> todo = DlQueue.pending(this);
                    if (todo.isEmpty()) break;
                    JSONObject it = todo.get(0);
                    final String path = it.optString("path"), label = it.optString("label", "Map");
                    final int left = todo.size();
                    DlQueue.update(this, path, o -> o.put("status", "running"));
                    Map<String, String> hdr = new HashMap<>();
                    JSONObject h = it.optJSONObject("headers");
                    if (h != null) for (Iterator<String> k = h.keys(); k.hasNext(); ) { String key = k.next(); hdr.put(key, h.optString(key)); }
                    final long[] lastSave = { 0 };
                    try {
                        long n = Downloader.run(this, "q:" + path, it.optString("url"), new File(path), hdr, it.optLong("size"), (bytes, total) -> {
                            int pct = total > 0 ? (int) (bytes * 100 / total) : -1;
                            String more = left > 1 ? " · " + (left - 1) + " more after this" : "";
                            setNotification(params, NOTIF, progress("Downloading maps", label + more, pct), JOB_END_NOTIFICATION_POLICY_REMOVE);
                            long now = System.currentTimeMillis();
                            if (now - lastSave[0] > 2000) { lastSave[0] = now; DlQueue.update(this, path, o -> { o.put("bytes", bytes); o.put("total", total); }); }
                        }, true);
                        DlQueue.update(this, path, o -> { o.put("status", "done"); o.put("bytes", n); });
                        done++;
                    } catch (Exception e) {
                        android.util.Log.i("DlQueue", "download interrupted: " + e.getMessage() + " paused=" + DlQueue.paused + " stopAll=" + DlQueue.stopAll);
                        if (stop || DlQueue.paused) { DlQueue.update(this, path, o -> o.put("status", "pending")); if (stop) break; else continue; }
                        if (DlQueue.stopAll) { DlQueue.stopPending(this); stoppedByUser = true; break; }
                        final String msg = e.getMessage() == null ? "download failed" : e.getMessage();
                        DlQueue.update(this, path, o -> { o.put("status", "failed"); o.put("error", msg); });
                        failed++;
                    }
                }
            } finally {
                current = null;
                DlQueue.running = false; DlQueue.stopAll = false;
                if (pausedTimeout) {
                    Notification n = new Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_media_pause)
                        .setContentTitle("Map download paused").setContentText("Open En Thadam to carry on.").setAutoCancel(true).setContentIntent(openApp()).build();
                    try { getSystemService(NotificationManager.class).notify(DONE_NOTIF, n); } catch (Exception ignored) {}
                } else if (stoppedByUser) {
                    Notification n = new Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_menu_close_clear_cancel)
                        .setContentTitle("Map download stopped").setContentText(done > 0 ? done + " finished before you stopped. Open En Thadam to install them." : "Tap Download in Map regions to start again.")
                        .setAutoCancel(true).setContentIntent(openApp()).build();
                    try { getSystemService(NotificationManager.class).notify(DONE_NOTIF, n); } catch (Exception ignored) {}
                } else if (!stop && (done > 0 || failed > 0)) {
                    String text = failed == 0 ? "Open En Thadam to finish installing " + (done == 1 ? "the map" : "the maps") + "."
                        : failed + " download" + (failed > 1 ? "s" : "") + " failed. Open En Thadam to try again.";
                    Notification n = new Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download_done)
                        .setContentTitle(failed == 0 ? "Maps downloaded" : "Map download problem").setContentText(text)
                        .setAutoCancel(true).setContentIntent(openApp()).build();
                    try { getSystemService(NotificationManager.class).notify(DONE_NOTIF, n); } catch (Exception ignored) {}
                }
                jobFinished(params, false);
            }
        }, "map-downloads");
        worker.start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        // The system stopped us (no network, battery saver…): leave the rest pending and let Android restart the job.
        stop = true;
        for (JSONObject o : DlQueue.listAll(this)) if ("running".equals(o.optString("status"))) Downloader.cancelled.put("q:" + o.optString("path"), true);
        DlQueue.running = false;
        return true;
    }
}
