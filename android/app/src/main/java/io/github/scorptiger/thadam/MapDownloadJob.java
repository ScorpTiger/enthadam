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
        return new Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title).setContentText(text)
            .setProgress(100, Math.max(0, pct), pct < 0)
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(openApp()).build();
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        channel(this);
        DlQueue.running = true;
        stop = false;
        setNotification(params, NOTIF, progress("Downloading maps", "Starting…", -1), JOB_END_NOTIFICATION_POLICY_REMOVE);
        worker = new Thread(() -> {
            int done = 0, failed = 0;
            try {
                while (!stop) {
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
                        if (stop) { DlQueue.update(this, path, o -> o.put("status", "pending")); break; }
                        final String msg = e.getMessage() == null ? "download failed" : e.getMessage();
                        DlQueue.update(this, path, o -> { o.put("status", "failed"); o.put("error", msg); });
                        failed++;
                    }
                }
            } finally {
                DlQueue.running = false;
                if (!stop && (done > 0 || failed > 0)) {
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
