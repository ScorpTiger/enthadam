package io.github.scorptiger.thadam;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.net.NetworkRequest;
import android.os.Build;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Map downloads the user asked for, kept in a small file so they carry on when En Thadam is closed
 * (Android 14+: run by MapDownloadJob as a "user-initiated data transfer", with a progress notification).
 * Each entry: path, url, size, label, headers, status (pending | running | done | failed), bytes, error.
 * The app picks the finished files up and installs them the next time it runs its update.
 */
final class DlQueue {
    static final int JOB_ID = 7311;
    private static final Object LOCK = new Object();
    static volatile boolean running = false;
    /** Set from the notification buttons. */
    static volatile boolean paused = false, stopAll = false;

    static boolean supported() { return Build.VERSION.SDK_INT >= 34; }

    private static File file(Context c) { return new File(c.getFilesDir(), "dlqueue.json"); }

    static JSONArray load(Context c) {
        synchronized (LOCK) {
            try (FileInputStream in = new FileInputStream(file(c))) {
                byte[] b = new byte[(int) file(c).length()];
                int n = 0; while (n < b.length) { int r = in.read(b, n, b.length - n); if (r < 0) break; n += r; }
                return new JSONArray(new String(b, 0, n, StandardCharsets.UTF_8));
            } catch (Exception e) { return new JSONArray(); }
        }
    }

    static void save(Context c, JSONArray a) {
        synchronized (LOCK) {
            File tmp = new File(c.getFilesDir(), "dlqueue.json.tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) { out.write(a.toString().getBytes(StandardCharsets.UTF_8)); }
            catch (Exception ignored) { return; }
            tmp.renameTo(file(c));
        }
    }

    static JSONObject find(Context c, String path) {
        JSONArray a = load(c);
        for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); if (o != null && path.equals(o.optString("path"))) return o; }
        return null;
    }

    /** Change one entry (read-modify-write under the lock). */
    interface Edit { void apply(JSONObject o) throws Exception; }
    static void update(Context c, String path, Edit e) {
        synchronized (LOCK) {
            JSONArray a = load(c);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && path.equals(o.optString("path"))) { try { e.apply(o); } catch (Exception ignored) {} }
            }
            save(c, a);
        }
    }

    /** Add downloads (skipping ones already queued) and start the job if it isn't running. */
    static void enqueue(Context c, JSONArray items) {
        synchronized (LOCK) {
            JSONArray a = load(c), keep = new JSONArray();
            long week = System.currentTimeMillis() - 7L * 24 * 3600_000;
            for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); if (o != null && o.optLong("added") > week) keep.put(o); }
            a = keep;
            for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.optJSONObject(i); if (it == null) continue;
                String path = it.optString("path");
                boolean have = false;
                for (int j = 0; j < a.length(); j++) {
                    JSONObject o = a.optJSONObject(j);
                    if (o != null && path.equals(o.optString("path"))) {
                        have = true;
                        if ("failed".equals(o.optString("status")) || "stopped".equals(o.optString("status"))) { try { o.put("status", "pending"); o.put("error", ""); o.put("url", it.optString("url")); } catch (Exception ignored) {} }
                    }
                }
                if (!have) { try { it.put("status", "pending"); it.put("bytes", 0); it.put("added", System.currentTimeMillis()); } catch (Exception ignored) {} a.put(it); }
            }
            save(c, a);
        }
        schedule(c);
    }

    static void schedule(Context c) {
        stopAll = false; paused = false;
        if (!supported() || running) return;
        try {
            long bytes = 0;
            for (JSONObject o : pending(c)) bytes += Math.max(0, o.optLong("size") - o.optLong("bytes"));
            JobScheduler js = c.getSystemService(JobScheduler.class);
            JobInfo.Builder b = new JobInfo.Builder(JOB_ID, new ComponentName(c, MapDownloadJob.class))
                .setUserInitiated(true)
                .setRequiredNetwork(new NetworkRequest.Builder().addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET).build())
                .setEstimatedNetworkBytes(bytes, 0);
            js.schedule(b.build());
        } catch (Exception ignored) { /* not allowed right now (e.g. app not visible): the app downloads in the foreground instead */ }
    }

    static List<JSONObject> pending(Context c) {
        List<JSONObject> out = new ArrayList<>();
        JSONArray a = load(c);
        for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); if (o != null) { String s = o.optString("status"); if ("pending".equals(s) || "running".equals(s)) out.add(o); } }
        return out;
    }

    /** Stop button: everything not finished is marked stopped (the app won't fetch it again until you tap Download). */
    static void stopPending(Context c) {
        synchronized (LOCK) {
            JSONArray a = load(c);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i); if (o == null) continue;
                String st = o.optString("status");
                if ("pending".equals(st) || "running".equals(st)) { try { o.put("status", "stopped"); o.put("bytes", 0); } catch (Exception ignored) {} new File(o.optString("path")).delete(); }
            }
            save(c, a);
        }
    }

    static void remove(Context c, String path) {
        synchronized (LOCK) {
            JSONArray a = load(c), keep = new JSONArray();
            for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); if (o != null && !path.equals(o.optString("path"))) keep.put(o); }
            save(c, keep);
        }
    }

    /** Cancel and forget downloads whose file name contains `part` (a removed region). */
    static void drop(Context c, String part) {
        for (JSONObject o : new ArrayList<>(listAll(c))) {
            String p = o.optString("path");
            if (p.contains(part)) { Downloader.cancelled.put("q:" + p, true); remove(c, p); new File(p).delete(); }
        }
    }

    static List<JSONObject> listAll(Context c) {
        List<JSONObject> out = new ArrayList<>(); JSONArray a = load(c);
        for (int i = 0; i < a.length(); i++) { JSONObject o = a.optJSONObject(i); if (o != null) out.add(o); }
        return out;
    }
}
