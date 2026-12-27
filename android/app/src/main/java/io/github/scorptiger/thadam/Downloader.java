package io.github.scorptiger.thadam;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.PowerManager;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Large map downloads that survive a weak mobile signal: when the connection drops, it carries on from
 * where it stopped (HTTP Range) instead of starting again, up to many times. Each download has its own id,
 * so two downloads at once never mix their progress. GitHub's signed download links expire, so every
 * retry asks the original address again for a fresh link.
 */
final class Downloader {
    interface Progress { void on(long bytes, long total); }
    static final Map<String, Boolean> cancelled = new ConcurrentHashMap<>();

    static long run(Context ctx, String id, String url, File out, Map<String, String> headers, long expected, Progress p) throws IOException {
        return run(ctx, id, url, out, headers, expected, p, false);
    }

    /** resume: keep a part-downloaded file from an earlier run and carry on from its end. */
    static long run(Context ctx, String id, String url, File out, Map<String, String> headers, long expected, Progress p, boolean resume) throws IOException {
        PowerManager.WakeLock wl = null; WifiManager.WifiLock wifi = null;
        try {
            try { wl = ((PowerManager) ctx.getSystemService(Context.POWER_SERVICE)).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "enthadam:download"); wl.acquire(6 * 3600_000L); } catch (Exception ignored) {}
            try { wifi = ((WifiManager) ctx.getApplicationContext().getSystemService(Context.WIFI_SERVICE)).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "enthadam:download"); wifi.acquire(); } catch (Exception ignored) {}
            out.getParentFile().mkdirs();
            long have = 0, total = expected > 0 ? expected : -1;
            if (resume && out.exists() && (expected <= 0 || out.length() <= expected)) have = out.length();
            else if (out.exists()) out.delete();
            int failures = 0;
            IOException lastErr = null;
            while (true) {
                if (Boolean.TRUE.equals(cancelled.remove(id))) throw new IOException("cancelled");
                long before = have;
                try {
                    HttpURLConnection c = open(url, headers, have);
                    int code = c.getResponseCode();
                    if (code == 416 && total > 0 && have >= total) { c.disconnect(); break; }
                    if (code != 200 && code != 206) { c.disconnect(); throw new IOException("HTTP " + code); }
                    if (code == 200 && have > 0) { have = 0; } // server ignored the range: start the file again
                    long len = c.getContentLengthLong();
                    if (len >= 0) total = have + len;
                    try (InputStream in = c.getInputStream(); RandomAccessFile f = new RandomAccessFile(out, "rw")) {
                        f.setLength(have); f.seek(have);
                        byte[] buf = new byte[256 * 1024];
                        long lastTick = 0; int n;
                        while ((n = in.read(buf)) > 0) {
                            f.write(buf, 0, n); have += n;
                            long now = System.currentTimeMillis();
                            if (now - lastTick > 400) { lastTick = now; p.on(have, total); if (cancelled.containsKey(id)) break; }
                        }
                    } finally { c.disconnect(); }
                    if (Boolean.TRUE.equals(cancelled.remove(id))) throw new IOException("cancelled");
                    if (total < 0 || have >= total) break;
                    throw new IOException("connection closed early");
                } catch (IOException e) {
                    if ("cancelled".equals(e.getMessage())) throw e;
                    lastErr = e;
                    if (e.getMessage() != null && e.getMessage().matches("HTTP 4(0[0-9]|1[0-5]|[2-9][0-9])") && !e.getMessage().equals("HTTP 408") && !e.getMessage().equals("HTTP 429")) {
                        if (++failures > 2) throw e; // address not found / not allowed: retrying won't help
                    } else if (have > before) failures = 0; else failures++;
                    if (failures > 30) throw new IOException("download keeps failing (" + e.getMessage() + ")");
                    p.on(have, total);
                    try { Thread.sleep(Math.min(30000, 1500L * Math.max(1, failures))); } catch (InterruptedException ie) { throw new IOException("interrupted"); }
                }
            }
            if (expected > 0 && have != expected) throw new IOException("size mismatch (" + have + " of " + expected + " bytes)");
            p.on(have, have);
            return have;
        } finally {
            cancelled.remove(id);
            try { if (wl != null && wl.isHeld()) wl.release(); } catch (Exception ignored) {}
            try { if (wifi != null && wifi.isHeld()) wifi.release(); } catch (Exception ignored) {}
        }
    }

    /** Follow redirects by hand, so the GitHub token never goes to the storage server the file is on. */
    private static HttpURLConnection open(String url, Map<String, String> headers, long from) throws IOException {
        String u = url;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(30000); c.setReadTimeout(45000);
            c.setRequestProperty("User-Agent", "EnThadam");
            String host = c.getURL().getHost();
            if (headers != null) for (Map.Entry<String, String> h : headers.entrySet()) {
                if ("Authorization".equalsIgnoreCase(h.getKey()) && !(host.equals("api.github.com") || host.equals("github.com"))) continue;
                c.setRequestProperty(h.getKey(), h.getValue());
            }
            if (from > 0) c.setRequestProperty("Range", "bytes=" + from + "-");
            int code = c.getResponseCode();
            if (code >= 300 && code < 400 && c.getHeaderField("Location") != null) {
                u = new URL(c.getURL(), c.getHeaderField("Location")).toString();
                c.disconnect();
                continue;
            }
            return c;
        }
        throw new IOException("too many redirects");
    }
}
