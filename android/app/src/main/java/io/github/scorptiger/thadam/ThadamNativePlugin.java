package io.github.scorptiger.thadam;

import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import java.io.File;
import java.security.MessageDigest;
import java.util.Locale;

/** Small native helpers for En Thadam: in-app updates, opening files (the manual) and voice guidance. */
@CapacitorPlugin(name = "ThadamNative")
public class ThadamNativePlugin extends Plugin {
    private TextToSpeech tts;
    private boolean ttsReady = false;

    private File toFile(String path) {
        if (path.startsWith("file://")) path = Uri.parse(path).getPath();
        return new File(path);
    }

    /** Android 13+: ask once to show notifications, so the "En Thadam is using your location" notice is visible. */
    @PluginMethod
    public void askNotifications(PluginCall call) {
        boolean granted = true;
        if (Build.VERSION.SDK_INT >= 33) {
            String perm = "android.permission.POST_NOTIFICATIONS";
            granted = ContextCompat.checkSelfPermission(getContext(), perm) == PackageManager.PERMISSION_GRANTED;
            if (!granted && getActivity() != null) ActivityCompat.requestPermissions(getActivity(), new String[] { perm }, 4711);
        }
        JSObject r = new JSObject(); r.put("granted", granted); call.resolve(r);
    }

    @PluginMethod
    public void appInfo(PluginCall call) {
        JSObject r = new JSObject();
        try {
            PackageManager pm = getContext().getPackageManager();
            PackageInfo pi = Build.VERSION.SDK_INT >= 28
                ? pm.getPackageInfo(getContext().getPackageName(), PackageManager.GET_SIGNING_CERTIFICATES)
                : pm.getPackageInfo(getContext().getPackageName(), PackageManager.GET_SIGNATURES);
            r.put("versionName", pi.versionName);
            r.put("versionCode", Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : pi.versionCode);
            Signature[] sigs = Build.VERSION.SDK_INT >= 28 ? pi.signingInfo.getApkContentsSigners() : pi.signatures;
            if (sigs != null && sigs.length > 0) {
                byte[] d = MessageDigest.getInstance("SHA-256").digest(sigs[0].toByteArray());
                StringBuilder sb = new StringBuilder();
                for (byte b : d) sb.append(String.format("%02x", b));
                r.put("certSha256", sb.toString());
            }
        } catch (Exception e) {
            r.put("error", e.getMessage());
        }
        call.resolve(r);
    }

    @PluginMethod
    public void openFile(PluginCall call) {
        String path = call.getString("path");
        if (path == null) { call.reject("path required"); return; }
        openWith(call, toFile(path), call.getString("mime", "application/pdf"));
    }

    private void openWith(PluginCall call, File f, String mime) {
        try {
            Uri uri = FileProvider.getUriForFile(getContext(), getContext().getPackageName() + ".fileprovider", f);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, mime);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
            call.resolve();
        } catch (ActivityNotFoundException e) {
            call.reject("No app on this device can open " + mime);
        } catch (Exception e) {
            call.reject(e.getMessage());
        }
    }

    @PluginMethod
    public void speak(PluginCall call) {
        String text = call.getString("text", "");
        String lang = call.getString("lang", "en");
        float rate = call.getFloat("rate", 1.0f);
        Runnable go = () -> {
            int ok = tts.setLanguage(lang.startsWith("ar") ? new Locale("ar") : Locale.US);
            tts.setSpeechRate(rate);
            tts.speak(text, TextToSpeech.QUEUE_ADD, null, "thadam-" + System.currentTimeMillis());
            JSObject r = new JSObject(); r.put("languageOk", ok >= 0); call.resolve(r);
        };
        if (tts != null && ttsReady) { go.run(); return; }
        tts = new TextToSpeech(getContext(), status -> {
            ttsReady = status == TextToSpeech.SUCCESS;
            if (ttsReady) go.run(); else call.reject("No text-to-speech engine on this device");
        });
    }

    /**
     * Speak with a recorded voice: items are played in order, each either a WAV file of joined recorded phrases
     * ({file}) or text for the phone's own voice ({text}, e.g. a place name). Played as navigation guidance,
     * so music is lowered and the car plays it through its speakers.
     */
    private final java.util.concurrent.ExecutorService voiceQueue = java.util.concurrent.Executors.newSingleThreadExecutor();
    @PluginMethod
    public void playVoice(PluginCall call) {
        final com.getcapacitor.JSArray items = call.getArray("items");
        final String lang = call.getString("lang", "en");
        final float rate = call.getFloat("rate", 1.0f);
        call.resolve();
        voiceQueue.execute(() -> {
            android.media.AudioManager am = (android.media.AudioManager) getContext().getSystemService(android.content.Context.AUDIO_SERVICE);
            android.media.AudioAttributes attrs = new android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build();
            android.media.AudioFocusRequest focus = null;
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                focus = new android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attrs).build();
                am.requestAudioFocus(focus);
            }
            try {
                for (int i = 0; i < items.length(); i++) {
                    org.json.JSONObject it = items.getJSONObject(i);
                    if (it.has("file")) playFileBlocking(it.getString("file"), attrs);
                    else if (it.has("text")) speakBlocking(it.getString("text"), lang, rate, attrs);
                }
            } catch (Exception e) { android.util.Log.w("En Thadam", "voice", e); }
            finally { if (focus != null) am.abandonAudioFocusRequest(focus); }
        });
    }
    private void playFileBlocking(String path, android.media.AudioAttributes attrs) {
        if (path.startsWith("file://")) path = android.net.Uri.parse(path).getPath();
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        android.media.MediaPlayer mp = new android.media.MediaPlayer();
        try {
            mp.setAudioAttributes(attrs);
            mp.setDataSource(path);
            mp.setOnCompletionListener(m -> done.countDown());
            mp.setOnErrorListener((m, w, x) -> { done.countDown(); return true; });
            mp.prepare(); mp.start();
            done.await(30, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception e) { android.util.Log.w("En Thadam", "voice clip", e); }
        finally { try { mp.release(); } catch (Exception ignored) {} }
    }
    private void speakBlocking(String text, String lang, float rate, android.media.AudioAttributes attrs) {
        final java.util.concurrent.CountDownLatch ready = new java.util.concurrent.CountDownLatch(1);
        if (tts == null || !ttsReady) {
            getActivity().runOnUiThread(() -> { tts = new TextToSpeech(getContext(), st -> { ttsReady = st == TextToSpeech.SUCCESS; ready.countDown(); }); });
            try { ready.await(5, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
            if (!ttsReady) return;
        }
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        final String id = "voice-" + System.nanoTime();
        tts.setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener() {
            @Override public void onStart(String u) {}
            @Override public void onDone(String u) { if (id.equals(u)) done.countDown(); }
            @Override public void onError(String u) { if (id.equals(u)) done.countDown(); }
        });
        // Names are usually English or Arabic; the phone voice reads them in English.
        tts.setLanguage(lang.startsWith("ar") ? new Locale("ar") : Locale.US);
        tts.setSpeechRate(rate);
        tts.setAudioAttributes(attrs);
        tts.speak(text, TextToSpeech.QUEUE_ADD, null, id);
        try { done.await(Math.max(5, text.length() / 4), java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
    }

    @PluginMethod
    public void stopSpeaking(PluginCall call) {
        if (tts != null) tts.stop();
        call.resolve();
    }

    @Override
    protected void handleOnDestroy() {
        if (tts != null) tts.shutdown();
    }

    /* ---------- USB GPS receiver (CDC-ACM, e.g. u-blox "VK-162" G-Mouse) ----------
       Reads NMEA sentences and passes each line to JavaScript as a "usbGpsLine" event. */
    private static final String USB_PERMISSION = "io.github.scorptiger.thadam.USB_PERMISSION";
    private volatile boolean usbRun = false;
    private Thread usbThread;
    private UsbDeviceConnection usbConn;

    private UsbDevice findGps(UsbManager um) {
        for (UsbDevice d : um.getDeviceList().values()) {
            for (int i = 0; i < d.getInterfaceCount(); i++) {
                int c = d.getInterface(i).getInterfaceClass();
                if (c == UsbConstants.USB_CLASS_CDC_DATA || c == UsbConstants.USB_CLASS_COMM) return d;
            }
        }
        return null;
    }

    @PluginMethod
    public void usbGpsStatus(PluginCall call) {
        UsbManager um = (UsbManager) getContext().getSystemService(Context.USB_SERVICE);
        UsbDevice d = um == null ? null : findGps(um);
        JSObject r = new JSObject();
        r.put("found", d != null);
        r.put("running", usbRun);
        if (d != null) { r.put("name", d.getProductName() == null ? d.getDeviceName() : d.getProductName()); r.put("permission", um.hasPermission(d)); }
        call.resolve(r);
    }

    @PluginMethod
    public void usbGpsStart(PluginCall call) {
        final int baud = call.getInt("baud", 9600);
        UsbManager um = (UsbManager) getContext().getSystemService(Context.USB_SERVICE);
        UsbDevice d = um == null ? null : findGps(um);
        if (d == null) { call.reject("No USB GPS receiver found. Plug it in and try again."); return; }
        if (!um.hasPermission(d)) {
            int flags = Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0;
            Intent pi = new Intent(USB_PERMISSION); pi.setPackage(getContext().getPackageName());
            BroadcastReceiver rx = new BroadcastReceiver() {
                @Override public void onReceive(Context ctx, Intent it) {
                    try { getContext().unregisterReceiver(this); } catch (Exception ignored) {}
                    if (it.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) openUsb(um, d, baud, call);
                    else call.reject("USB permission was not given");
                }
            };
            IntentFilter f = new IntentFilter(USB_PERMISSION);
            if (Build.VERSION.SDK_INT >= 33) getContext().registerReceiver(rx, f, Context.RECEIVER_NOT_EXPORTED); else getContext().registerReceiver(rx, f);
            um.requestPermission(d, PendingIntent.getBroadcast(getContext(), 0, pi, flags));
            return;
        }
        openUsb(um, d, baud, call);
    }

    private void openUsb(UsbManager um, UsbDevice d, int baud, PluginCall call) {
        stopUsb();
        UsbInterface comm = null, data = null;
        for (int i = 0; i < d.getInterfaceCount(); i++) {
            UsbInterface it = d.getInterface(i);
            if (it.getInterfaceClass() == UsbConstants.USB_CLASS_COMM && comm == null) comm = it;
            if (it.getInterfaceClass() == UsbConstants.USB_CLASS_CDC_DATA && data == null) data = it;
        }
        if (data == null) data = comm;
        UsbEndpoint in = null;
        for (int e = 0; data != null && e < data.getEndpointCount(); e++) {
            UsbEndpoint ep = data.getEndpoint(e);
            if (ep.getDirection() == UsbConstants.USB_DIR_IN && ep.getType() == UsbConstants.USB_ENDPOINT_XFER_BULK) in = ep;
        }
        if (in == null) { call.reject("This USB device is not a supported GPS receiver"); return; }
        UsbDeviceConnection c = um.openDevice(d);
        if (c == null) { call.reject("Could not open the USB GPS receiver"); return; }
        if (comm != null) c.claimInterface(comm, true);
        c.claimInterface(data, true);
        if (comm != null) {
            byte[] lc = { (byte) (baud & 0xff), (byte) ((baud >> 8) & 0xff), (byte) ((baud >> 16) & 0xff), (byte) ((baud >> 24) & 0xff), 0, 0, 8 };
            c.controlTransfer(0x21, 0x20, 0, comm.getId(), lc, lc.length, 1000); // SET_LINE_CODING
            c.controlTransfer(0x21, 0x22, 0x03, comm.getId(), null, 0, 1000);   // SET_CONTROL_LINE_STATE (DTR+RTS)
        }
        usbConn = c; usbRun = true;
        final UsbEndpoint ep = in;
        usbThread = new Thread(() -> {
            byte[] buf = new byte[1024]; StringBuilder line = new StringBuilder();
            while (usbRun) {
                int n = usbConn.bulkTransfer(ep, buf, buf.length, 1500);
                if (n < 0) continue;
                for (int k = 0; k < n; k++) {
                    char ch = (char) (buf[k] & 0xff);
                    if (ch == '\n') { String l = line.toString().trim(); line.setLength(0); if (l.startsWith("$")) { JSObject ev = new JSObject(); ev.put("line", l); notifyListeners("usbGpsLine", ev); } }
                    else if (line.length() < 200) line.append(ch);
                }
            }
        }, "En ThadamUsbGps");
        usbThread.start();
        JSObject r = new JSObject(); r.put("name", d.getProductName() == null ? d.getDeviceName() : d.getProductName()); call.resolve(r);
    }

    private void stopUsb() {
        usbRun = false;
        if (usbThread != null) { try { usbThread.join(2000); } catch (InterruptedException ignored) {} usbThread = null; }
        if (usbConn != null) { usbConn.close(); usbConn = null; }
    }

    @PluginMethod
    public void usbGpsStop(PluginCall call) { stopUsb(); call.resolve(); }

    /* ---------- Android Auto bridge ---------- */
    @PluginMethod
    public void carStatus(PluginCall call) {
        java.io.File d = new java.io.File(getContext().getFilesDir(), "car");
        java.io.File m = new java.io.File(d, "ksa-map.pmtiles");
        JSObject r = new JSObject();
        r.put("connected", io.github.scorptiger.thadam.car.CarState.carConnected);
        r.put("mapBytes", m.exists() ? m.length() : 0);
        r.put("dir", d.getAbsolutePath());
        call.resolve(r);
    }

    @PluginMethod
    public void carUpdate(PluginCall call) {
        try { io.github.scorptiger.thadam.car.CarState.set(new org.json.JSONObject(call.getString("json", "{}"))); call.resolve(); }
        catch (Exception e) { call.reject(e.getMessage()); }
    }

    /** Download a big file to app storage, carrying on after a dropped connection (see Downloader).
     *  If the same file is in the background queue (dlQueue), wait for that instead of downloading it twice. */
    @PluginMethod
    public void dlStart(PluginCall call) {
        final String id = call.getString("id", "dl"), url = call.getString("url");
        String path = call.getString("path", "");
        if (url == null || path.isEmpty()) { call.reject("url and path needed"); return; }
        if (path.startsWith("file://")) path = android.net.Uri.parse(path).getPath();
        final java.io.File out = new java.io.File(path);
        final String fpath = out.getAbsolutePath();
        final java.util.Map<String, String> hdr = new java.util.HashMap<>();
        JSObject h = call.getObject("headers");
        if (h != null) { java.util.Iterator<String> it = h.keys(); while (it.hasNext()) { String k = it.next(); hdr.put(k, h.optString(k)); } }
        final long expected = call.getLong("size", 0L) == null ? 0 : call.getLong("size", 0L);
        final android.content.Context ctx = getContext();
        new Thread(() -> {
            try {
                org.json.JSONObject q = DlQueue.find(ctx, fpath);
                if (q != null && !"failed".equals(q.optString("status"))) {
                    // Follow the background download until it is finished.
                    if (!DlQueue.running && !"done".equals(q.optString("status"))) DlQueue.schedule(ctx);
                    long waitedIdle = 0;
                    while (true) {
                        q = DlQueue.find(ctx, fpath);
                        if (q == null) throw new java.io.IOException("cancelled");
                        String st = q.optString("status");
                        if ("done".equals(st) && out.exists() && (expected <= 0 || out.length() == expected)) {
                            DlQueue.remove(ctx, fpath);
                            JSObject ev = new JSObject(); ev.put("id", id); ev.put("bytes", out.length()); ev.put("total", out.length()); notifyListeners("dlProgress", ev);
                            JSObject r = new JSObject(); r.put("bytes", out.length()); r.put("path", fpath); r.put("background", true); call.resolve(r); return;
                        }
                        if ("stopped".equals(st)) throw new java.io.IOException("stopped from the notification");
                        if (DlQueue.paused) { Thread.sleep(1000); continue; } // paused from the notification: wait
                        if ("failed".equals(st) || "done".equals(st)) break; // fall back to a download here
                        JSObject ev = new JSObject(); ev.put("id", id); ev.put("bytes", Math.max(q.optLong("bytes"), out.exists() ? out.length() : 0)); ev.put("total", q.optLong("total", expected)); notifyListeners("dlProgress", ev);
                        if (!DlQueue.running) { waitedIdle += 1000; if (waitedIdle > 20000) break; } else waitedIdle = 0; // job couldn't start: do it here
                        Thread.sleep(1000);
                    }
                    DlQueue.remove(ctx, fpath);
                }
                long n = Downloader.run(ctx, id, url, out, hdr, expected, (bytes, total) -> {
                    JSObject ev = new JSObject(); ev.put("id", id); ev.put("bytes", bytes); ev.put("total", total);
                    notifyListeners("dlProgress", ev);
                }, true);
                JSObject r = new JSObject(); r.put("bytes", n); r.put("path", fpath); call.resolve(r);
            } catch (Exception e) { call.reject(e.getMessage() == null ? "download failed" : e.getMessage()); }
        }, "download-" + id).start();
    }

    /** Queue downloads to carry on in the background when the app is closed (Android 14+). Resolves {background}. */
    @PluginMethod
    public void dlQueue(PluginCall call) {
        JSObject r = new JSObject();
        if (!DlQueue.supported()) { r.put("background", false); call.resolve(r); return; }
        try {
            org.json.JSONArray items = call.getArray("items");
            org.json.JSONArray norm = new org.json.JSONArray();
            for (int i = 0; i < items.length(); i++) {
                org.json.JSONObject o = items.getJSONObject(i);
                String p = o.optString("path");
                if (p.startsWith("file://")) o.put("path", android.net.Uri.parse(p).getPath());
                norm.put(o);
            }
            if (android.os.Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(getContext(), android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED && getActivity() != null)
                androidx.core.app.ActivityCompat.requestPermissions(getActivity(), new String[] { android.Manifest.permission.POST_NOTIFICATIONS }, 7313);
            DlQueue.enqueue(getContext(), norm);
            r.put("background", true);
            call.resolve(r);
        } catch (Exception e) { call.reject(e.getMessage()); }
    }

    /** What the background queue holds (for the app to pick up finished downloads). */
    @PluginMethod
    public void dlState(PluginCall call) {
        JSObject r = new JSObject();
        try { r.put("items", new org.json.JSONArray(DlQueue.load(getContext()).toString())); } catch (Exception e) { r.put("items", new org.json.JSONArray()); }
        r.put("running", DlQueue.running);
        call.resolve(r);
    }

    /** Cancel and forget queued downloads whose file name contains `part`. */
    @PluginMethod
    public void dlDrop(PluginCall call) { DlQueue.drop(getContext(), call.getString("part", "\u0000")); call.resolve(); }

    @PluginMethod
    public void dlCancel(PluginCall call) { Downloader.cancelled.put(call.getString("id", ""), true); call.resolve(); }

    /** MBTiles import: the file's description (metadata table) and how many tiles it has. */
    @PluginMethod
    public void mbtilesInfo(PluginCall call) {
        String path = call.getString("path", "");
        if (path.startsWith("file://")) path = android.net.Uri.parse(path).getPath();
        try (android.database.sqlite.SQLiteDatabase db = android.database.sqlite.SQLiteDatabase.openDatabase(path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY)) {
            JSObject meta = new JSObject();
            try (android.database.Cursor c = db.rawQuery("SELECT name, value FROM metadata", null)) { while (c.moveToNext()) meta.put(c.getString(0), c.getString(1)); } catch (Exception ignored) {}
            long n = 0;
            try (android.database.Cursor c = db.rawQuery("SELECT COUNT(*) FROM tiles", null)) { if (c.moveToFirst()) n = c.getLong(0); }
            JSObject r = new JSObject(); r.put("meta", meta); r.put("count", n); call.resolve(r);
        } catch (Exception e) { call.reject("This is not a readable MBTiles file (" + e.getMessage() + ")"); }
    }

    /** MBTiles import: a batch of tiles {z, x, y (TMS), d: base64}. */
    @PluginMethod
    public void mbtilesRead(PluginCall call) {
        String path = call.getString("path", "");
        if (path.startsWith("file://")) path = android.net.Uri.parse(path).getPath();
        int off = call.getInt("offset", 0), lim = Math.min(500, call.getInt("limit", 300));
        try (android.database.sqlite.SQLiteDatabase db = android.database.sqlite.SQLiteDatabase.openDatabase(path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY);
             android.database.Cursor c = db.rawQuery("SELECT zoom_level, tile_column, tile_row, tile_data FROM tiles LIMIT " + lim + " OFFSET " + off, null)) {
            com.getcapacitor.JSArray arr = new com.getcapacitor.JSArray();
            while (c.moveToNext()) {
                byte[] d = c.getBlob(3);
                if (d == null) continue;
                JSObject t = new JSObject(); t.put("z", c.getInt(0)); t.put("x", c.getInt(1)); t.put("y", c.getInt(2));
                t.put("d", android.util.Base64.encodeToString(d, android.util.Base64.NO_WRAP)); arr.put(t);
            }
            JSObject r = new JSObject(); r.put("tiles", arr); call.resolve(r);
        } catch (Exception e) { call.reject("Could not read the MBTiles tiles (" + e.getMessage() + ")"); }
    }

    /** The phone app answers the car map's imagery and terrain requests (see CarTiles). */
    @PluginMethod
    public void carTilesReady(PluginCall call) {
        io.github.scorptiger.thadam.car.CarTiles.setEmitter((id, layer, z, x, y) -> {
            JSObject ev = new JSObject(); ev.put("id", id); ev.put("layer", layer); ev.put("z", z); ev.put("x", x); ev.put("y", y);
            notifyListeners("carTile", ev);
        });
        call.resolve();
    }

    @PluginMethod
    public void carTileReply(PluginCall call) {
        io.github.scorptiger.thadam.car.CarTiles.reply(call.getInt("id", -1), call.getString("data", ""));
        call.resolve();
    }

    /** Store the map style for the car screen (written by the phone app, read by CarMapRenderer). */
    @PluginMethod
    public void carSetStyle(PluginCall call) {
        try {
            java.io.File d = new java.io.File(getContext().getFilesDir(), "car"); d.mkdirs();
            String name = call.getString("name", "style.json");
            if (!name.matches("style(-dark|-light)?\\.json")) name = "style.json";
            try (java.io.FileOutputStream o = new java.io.FileOutputStream(new java.io.File(d, name))) { o.write(call.getString("json", "{}").getBytes("UTF-8")); }
            new Thread(() -> io.github.scorptiger.thadam.car.CarMapRenderer.prepareAssetsPublic(getContext())).start();
            org.json.JSONObject s = new org.json.JSONObject(io.github.scorptiger.thadam.car.CarState.get().toString()); s.put("styleChanged", true);
            io.github.scorptiger.thadam.car.CarState.set(s);
            call.resolve();
        } catch (Exception e) { call.reject(e.getMessage()); }
    }

    /** Move a downloaded street-map file into the car folder (no second download). */
    @PluginMethod
    public void carAdoptMap(PluginCall call) {
        try {
            String path = call.getString("path", "");
            java.io.File src = new java.io.File(android.net.Uri.parse(path).getPath());
            java.io.File d = new java.io.File(getContext().getFilesDir(), "car"); d.mkdirs();
            java.io.File dst = new java.io.File(d, "ksa-map.pmtiles");
            if (dst.exists()) dst.delete();
            if (!src.renameTo(dst)) {
                try (java.io.InputStream in = new java.io.FileInputStream(src); java.io.OutputStream out = new java.io.FileOutputStream(dst)) { byte[] b = new byte[1 << 20]; int n; while ((n = in.read(b)) > 0) out.write(b, 0, n); }
                src.delete();
            }
            JSObject r = new JSObject(); r.put("bytes", dst.length()); call.resolve(r);
        } catch (Exception e) { call.reject(e.getMessage()); }
    }

    @PluginMethod
    public void carRemoveMap(PluginCall call) {
        java.io.File m = new java.io.File(new java.io.File(getContext().getFilesDir(), "car"), "ksa-map.pmtiles");
        boolean ok = !m.exists() || m.delete();
        JSObject r = new JSObject(); r.put("removed", ok); call.resolve(r);
    }

    /** Self-test for the Android Auto map: draw it into an off-screen image and save a PNG. */
    @PluginMethod
    public void carRenderTest(PluginCall call) {
        final int w = call.getInt("w", 800), h = call.getInt("h", 480);
        final double lon = call.getDouble("lon", 46.68), lat = call.getDouble("lat", 24.71);
        final boolean q = call.getBoolean("qibla", false);
        getActivity().runOnUiThread(() -> {
            try {
                android.media.ImageReader ir = android.media.ImageReader.newInstance(w, h, android.graphics.PixelFormat.RGBA_8888, 2);
                android.location.Location at = new android.location.Location("test"); at.setLongitude(lon); at.setLatitude(lat); at.setBearing(30); at.setSpeed(10);
                io.github.scorptiger.thadam.car.CarMapRenderer r = new io.github.scorptiger.thadam.car.CarMapRenderer(getContext(), at);
                r.attach(ir.getSurface(), w, h, 160);
                if (q) r.setQibla(true);
                new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> {
                    JSObject out = new JSObject();
                    try {
                        r.recenter();
                        final android.os.Handler hd = new android.os.Handler(android.os.Looper.getMainLooper());
                        final long t0 = System.currentTimeMillis();
                        final int idle0 = r.idleCount;
                        hd.postDelayed(new Runnable() { @Override public void run() {
                            // Wait until the map has finished drawing (idle again after recentring), at most 40 s.
                            if (r.idleCount <= idle0 && System.currentTimeMillis() - t0 < 40000) { hd.postDelayed(this, 500); return; }
                            try {
                                out.put("waitMs", System.currentTimeMillis() - t0);
                                android.media.Image img = ir.acquireLatestImage();
                                out.put("info", r.styleInfo());
                                if (img != null) {
                                    android.media.Image.Plane pl = img.getPlanes()[0];
                                    int stride = pl.getRowStride() / 4;
                                    android.graphics.Bitmap bm = android.graphics.Bitmap.createBitmap(stride, h, android.graphics.Bitmap.Config.ARGB_8888);
                                    bm.copyPixelsFromBuffer(pl.getBuffer());
                                    img.close();
                                    java.io.File f = new java.io.File(getContext().getCacheDir(), "car-test.png");
                                    try (java.io.FileOutputStream o = new java.io.FileOutputStream(f)) { android.graphics.Bitmap.createBitmap(bm, 0, 0, w, h).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, o); }
                                    out.put("path", f.getAbsolutePath());
                                }
                            } catch (Exception e) { out.put("error", e.toString()); }
                            r.release(); ir.close();
                            call.resolve(out);
                        } }, 1500);
                    } catch (Exception e) { call.reject(e.toString()); }
                }, 6000);
            } catch (Exception e) { call.reject(e.toString()); }
        });
    }
}
