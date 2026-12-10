package io.github.scorptiger.thadam.car;

import android.util.Base64;
import android.util.Log;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Lets the car map show the same satellite imagery and terrain as the phone. The car map asks for
 * https://tiles.thadam.invalid/{sat|dem}/z/x/y; this bridge passes the request to the phone app, which
 * answers from its offline packs, downloaded areas and imagery cache (or online, when there is signal).
 * Nothing leaves the phone: the address is never sent over the network.
 */
public final class CarTiles {
    public static final String HOST = "tiles.thadam.invalid";
    public interface Emitter { void emit(int id, String layer, int z, int x, int y); }

    private static final class Slot { final CountDownLatch done = new CountDownLatch(1); volatile byte[] data; }
    private static final ConcurrentHashMap<Integer, Slot> pending = new ConcurrentHashMap<>();
    private static final AtomicInteger seq = new AtomicInteger();
    private static volatile Emitter emitter;
    private static volatile long readyAt = 0;
    private static boolean installed = false;

    private CarTiles() {}

    /** Called by the phone app once it listens for tile requests. */
    public static void setEmitter(Emitter e) { emitter = e; readyAt = e == null ? 0 : System.currentTimeMillis(); }
    public static boolean ready() { return emitter != null; }

    public static void reply(int id, String b64) {
        Slot s = pending.remove(id);
        if (s == null) return;
        try { s.data = b64 == null || b64.isEmpty() ? null : Base64.decode(b64, Base64.DEFAULT); } catch (Exception e) { s.data = null; }
        s.done.countDown();
    }

    static byte[] fetch(String layer, int z, int x, int y) {
        Emitter e = emitter;
        if (e == null) return null;
        int id = seq.incrementAndGet();
        Slot s = new Slot();
        pending.put(id, s);
        try {
            e.emit(id, layer, z, x, y);
            if (!s.done.await(6, TimeUnit.SECONDS)) { pending.remove(id); return null; }
            return s.data;
        } catch (Exception ex) { pending.remove(id); return null; }
    }

    /** Route the car map's tile requests for HOST through the bridge; everything else goes out as usual. */
    @SuppressWarnings("deprecation")
    public static synchronized void install() {
        if (installed) return;
        installed = true;
        try {
            okhttp3.Dispatcher dispatcher = new okhttp3.Dispatcher();
            dispatcher.setMaxRequestsPerHost(20); // as MapLibre's own client
            OkHttpClient client = new OkHttpClient.Builder().dispatcher(dispatcher).addInterceptor(chain -> {
                Request req = chain.request();
                HttpUrl u = req.url();
                if (!HOST.equals(u.host())) return chain.proceed(req);
                List<String> p = u.pathSegments();
                byte[] data = null;
                String layer = p.size() >= 4 ? p.get(0) : "";
                if (p.size() >= 4) {
                    try { data = fetch(layer, Integer.parseInt(p.get(1)), Integer.parseInt(p.get(2)), Integer.parseInt(p.get(3))); } catch (NumberFormatException ignored) {}
                }
                Response.Builder rb = new Response.Builder().request(req).protocol(Protocol.HTTP_1_1);
                if (data == null || data.length == 0)
                    return rb.code(404).message("Not Found").header("Cache-Control", "no-store").body(ResponseBody.create(MediaType.get("text/plain"), new byte[0])).build();
                String type = data.length > 3 && (data[0] & 0xff) == 0xff && (data[1] & 0xff) == 0xd8 ? "image/jpeg" : data.length > 3 && data[0] == 'R' && data[1] == 'I' ? "image/webp" : "image/png";
                return rb.code(200).message("OK").header("Cache-Control", "no-store").body(ResponseBody.create(MediaType.get(type), data)).build();
            }).build();
            org.maplibre.android.module.http.HttpRequestUtil.setOkHttpClient(client);
        } catch (Throwable t) { Log.w("En ThadamCar", "tile bridge", t); }
    }
}
