package io.github.scorptiger.thadam.car;

import android.Manifest;
import android.app.Presentation;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.AssetManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import androidx.annotation.NonNull;
import androidx.car.app.AppManager;
import androidx.car.app.CarContext;
import androidx.car.app.SurfaceCallback;
import androidx.car.app.SurfaceContainer;
import androidx.core.content.ContextCompat;
import org.json.JSONArray;
import org.json.JSONObject;
import org.maplibre.android.MapLibre;
import org.maplibre.android.camera.CameraPosition;
import org.maplibre.android.camera.CameraUpdateFactory;
import org.maplibre.android.geometry.LatLng;
import org.maplibre.android.maps.MapLibreMap;
import org.maplibre.android.maps.MapLibreMapOptions;
import org.maplibre.android.maps.MapView;
import org.maplibre.android.maps.Style;
import org.maplibre.android.style.layers.CircleLayer;
import org.maplibre.android.style.layers.LineLayer;
import org.maplibre.android.style.layers.Property;
import org.maplibre.android.style.layers.PropertyFactory;
import org.maplibre.android.style.layers.SymbolLayer;
import org.maplibre.android.style.sources.GeoJsonSource;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Draws En Thadam's offline map on the Android Auto screen: a MapLibre MapView shown on a virtual display
 * that renders into the car's surface. Map data is the street map copy in files/car/ksa-map.pmtiles,
 * the style is written by the phone app (files/car/style.json); route, trip, waypoints and convoy come
 * from CarState. The car's position comes straight from the phone's GPS, so the map works even when the
 * En Thadam screen on the phone is closed.
 */
public class CarMapRenderer implements SurfaceCallback, CarState.Listener {
    private static final String TAG = "En ThadamCar";
    private static final double[] KAABA = { 39.826206, 21.422487 };
    private final Context ctx;
    private final java.util.concurrent.Executor main;
    private VirtualDisplay display;
    private Presentation presentation;
    private MapView mapView;
    private MapLibreMap map;
    private QiblaView qiblaView;
    private InfoView infoView;
    private FrameLayout root;
    private CarContext carCtx;
    private String themeLoaded = "";
    private String tintApplied = "";
    private boolean follow = true, qibla = false;
    private double zoom = 15;
    private Location last;
    private final Rect visible = new Rect();
    private LocationManager lm;
    public volatile int idleCount = 0;
    public volatile String lastError = "";

    private final LocationListener locListener = new LocationListener() {
        @Override public void onLocationChanged(@NonNull Location l) { last = l; onPosition(); }
        @Override public void onStatusChanged(String p, int s, Bundle e) {}
        @Override public void onProviderEnabled(@NonNull String p) {}
        @Override public void onProviderDisabled(@NonNull String p) {}
    };

    public CarMapRenderer(CarContext c) {
        ctx = c; main = c.getMainExecutor(); carCtx = c;
        c.getCarService(AppManager.class).setSurfaceCallback(this);
        CarState.add(this);
        startLocation();
    }
    /** Off-car use (self-test): draw into any surface. */
    public CarMapRenderer(Context c, Location at) {
        ctx = c; main = c.getMainExecutor(); last = at;
        CarState.add(this);
    }

    static File carDir(Context c) { File d = new File(c.getFilesDir(), "car"); d.mkdirs(); return d; }

    /** Copy the map fonts and symbols out of the app once, so the native map can read them as files. */
    public static void prepareAssetsPublic(Context c) { prepareAssets(c); }
    static synchronized void prepareAssets(Context c) {
        // Symbols load from asset:// directly. Fonts are copied to plain folder names without spaces
        // ("Noto Sans Regular" -> "NotoSansRegular"), because the native map engine cannot open a
        // font folder whose name has spaces.
        File done = new File(carDir(c), "fonts3.ok");
        if (done.exists()) return;
        try {
            String[] stacks = c.getAssets().list("public/assets/fonts");
            for (String st : stacks == null ? new String[0] : stacks)
                copyAssetDir(c.getAssets(), "public/assets/fonts/" + st, new File(new File(carDir(c), "fonts"), st.replace(" ", "")));
            done.createNewFile();
        } catch (Exception e) { Log.w(TAG, "asset copy failed", e); }
    }
    private static void copyAssetDir(AssetManager am, String from, File to) throws Exception {
        String[] list = am.list(from);
        if (list == null || list.length == 0) {
            to.getParentFile().mkdirs();
            try (InputStream in = am.open(from); OutputStream out = new FileOutputStream(to)) {
                byte[] buf = new byte[65536]; int n; while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            return;
        }
        to.mkdirs();
        for (String n : list) copyAssetDir(am, from + "/" + n, new File(to, n));
    }

    /** Dark map when the phone is in night or night-vision mode, or the car screen itself is in night mode. */
    private String wantedTheme() {
        JSONObject s = CarState.get();
        boolean dark = s.optBoolean("night") || s.optBoolean("redMode");
        try { if (carCtx != null && carCtx.isDarkMode()) dark = true; } catch (Exception ignored) {}
        return dark ? "dark" : "light";
    }
    private String styleJson(String theme) {
        File f = new File(carDir(ctx), "style-" + theme + ".json");
        if (!f.exists()) f = new File(carDir(ctx), "style.json");
        if (f.exists()) {
            try { return new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8"); } catch (Exception e) { Log.w(TAG, "style read", e); }
        }
        // No street map on this phone yet: a plain background so the route, trip and position still show.
        return "{\"version\":8,\"sources\":{},\"layers\":[{\"id\":\"bg\",\"type\":\"background\",\"paint\":{\"background-color\":\"#2b261f\"}}]}";
    }

    @Override
    public void onSurfaceAvailable(@NonNull SurfaceContainer sc) {
        if (sc.getSurface() == null) return;
        attach(sc.getSurface(), sc.getWidth(), sc.getHeight(), sc.getDpi());
    }
    public void attach(android.view.Surface surface, int w, int h, int dpi) {
        prepareAssets(ctx);
        release();
        DisplayManager dm = ctx.getSystemService(DisplayManager.class);
        display = dm.createVirtualDisplay("En ThadamCarMap", w, h, dpi, surface, DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY);
        presentation = new Presentation(ctx, display.getDisplay());
        MapLibre.getInstance(presentation.getContext());
        // Only after MapLibre is set up: its network code reads the app's details when first used.
        CarTiles.install();
        // Texture mode: the map is part of the view tree, so the night-vision colour filter can cover it too.
        mapView = new MapView(presentation.getContext(), new MapLibreMapOptions().textureMode(true).attributionEnabled(false).logoEnabled(false).compassEnabled(false));
        qiblaView = new QiblaView(presentation.getContext());
        qiblaView.setVisibility(qibla ? View.VISIBLE : View.GONE);
        infoView = new InfoView(presentation.getContext());
        root = new FrameLayout(presentation.getContext());
        root.addView(mapView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(qiblaView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(infoView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (!visible.isEmpty()) { qiblaView.setArea(visible); infoView.setArea(visible); }
        tintApplied = "";
        applyTint();
        presentation.setContentView(root);
        presentation.show();
        mapView.onCreate(null); mapView.onStart(); mapView.onResume();
        mapView.addOnDidBecomeIdleListener(() -> idleCount++);
        mapView.addOnDidFailLoadingMapListener((msg) -> { lastError = msg; Log.w(TAG, "map failed: " + msg); });
        mapView.getMapAsync(m -> {
            map = m;
            m.getUiSettings().setAllGesturesEnabled(false);
            loadStyle();
        });
    }

    private void loadStyle() {
        if (map == null) return;
        themeLoaded = wantedTheme();
        map.setStyle(new Style.Builder().fromJson(styleJson(themeLoaded)), style -> {
            style.addSource(new GeoJsonSource("rm-route"));
            style.addSource(new GeoJsonSource("rm-track"));
            style.addSource(new GeoJsonSource("rm-join"));
            style.addSource(new GeoJsonSource("rm-qibla"));
            style.addSource(new GeoJsonSource("rm-pts"));
            style.addSource(new GeoJsonSource("rm-me"));
            style.addLayer(new LineLayer("rm-route", "rm-route").withProperties(PropertyFactory.lineColor("#ff00d4"), PropertyFactory.lineWidth(9f), PropertyFactory.lineOpacity(0.8f), PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND)));
            style.addLayer(new LineLayer("rm-join", "rm-join").withProperties(PropertyFactory.lineColor("#ff00d4"), PropertyFactory.lineWidth(6f), PropertyFactory.lineDasharray(new Float[] { 1.5f, 1f }), PropertyFactory.lineCap(Property.LINE_CAP_ROUND)));
            style.addLayer(new LineLayer("rm-track", "rm-track").withProperties(PropertyFactory.lineColor("#e5000b"), PropertyFactory.lineWidth(5f), PropertyFactory.lineCap(Property.LINE_CAP_ROUND)));
            style.addLayer(new LineLayer("rm-qibla", "rm-qibla").withProperties(PropertyFactory.lineColor("#1fbf6a"), PropertyFactory.lineWidth(5f), PropertyFactory.lineDasharray(new Float[] { 3f, 2f })));
            style.addLayer(new CircleLayer("rm-pts", "rm-pts").withProperties(PropertyFactory.circleRadius(9f), PropertyFactory.circleColor(org.maplibre.android.style.expressions.Expression.get("color")), PropertyFactory.circleStrokeColor("#ffffff"), PropertyFactory.circleStrokeWidth(3f)));
            style.addLayer(new SymbolLayer("rm-pts-label", "rm-pts").withProperties(PropertyFactory.textField(org.maplibre.android.style.expressions.Expression.get("name")), PropertyFactory.textFont(new String[] { "NotoSansMedium" }), PropertyFactory.textSize(16f), PropertyFactory.textOffset(new Float[] { 0f, 1.4f }), PropertyFactory.textAnchor(Property.TEXT_ANCHOR_TOP), PropertyFactory.textColor("#ffffff"), PropertyFactory.textHaloColor("#000000"), PropertyFactory.textHaloWidth(2f), PropertyFactory.textAllowOverlap(true)));
            style.addLayer(new CircleLayer("rm-me-halo", "rm-me").withProperties(PropertyFactory.circleRadius(20f), PropertyFactory.circleColor("#1e88ff"), PropertyFactory.circleOpacity(0.25f)));
            style.addLayer(new CircleLayer("rm-me", "rm-me").withProperties(PropertyFactory.circleRadius(10f), PropertyFactory.circleColor("#1e88ff"), PropertyFactory.circleStrokeColor("#ffffff"), PropertyFactory.circleStrokeWidth(4f)));
            onCarState(CarState.get());
            onPosition();
            if (qibla) updateQibla();
        });
    }

    @Override public void onVisibleAreaChanged(@NonNull Rect r) {
        visible.set(r);
        if (map != null && mapView != null) map.setPadding(r.left, r.top, mapView.getWidth() - r.right, mapView.getHeight() - r.bottom);
        if (qiblaView != null) qiblaView.setArea(r);
        if (infoView != null) infoView.setArea(r);
    }
    /** The car switched between day and night screen. */
    public void onCarConfigurationChanged() {
        main.execute(() -> { if (map != null && !wantedTheme().equals(themeLoaded)) loadStyle(); });
    }
    /** Night-vision screen on the phone: the same colour filter on the car screen. */
    private void applyTint() {
        if (root == null) return;
        JSONObject s = CarState.get();
        String key = s.optBoolean("redMode") ? s.optString("tint", "#ff0000") + "|" + s.optDouble("tintDim", 0.35) : "";
        if (key.equals(tintApplied)) return;
        tintApplied = key;
        if (key.isEmpty()) { root.setLayerType(View.LAYER_TYPE_NONE, null); return; }
        int c; try { c = Color.parseColor(s.optString("tint", "#ff0000")); } catch (Exception e) { c = Color.RED; }
        float k = (float) (1 - Math.max(0, Math.min(0.9, s.optDouble("tintDim", 0.35))));
        android.graphics.ColorMatrix cm = new android.graphics.ColorMatrix();
        // Multiply by the tint colour (as the phone's screen filter does), then dim.
        cm.setScale(Color.red(c) / 255f * k, Color.green(c) / 255f * k, Color.blue(c) / 255f * k, 1f);
        Paint p = new Paint(); p.setColorFilter(new android.graphics.ColorMatrixColorFilter(cm));
        root.setLayerType(View.LAYER_TYPE_HARDWARE, p);
    }
    @Override public void onStableAreaChanged(@NonNull Rect r) {}
    @Override public void onSurfaceDestroyed(@NonNull SurfaceContainer sc) { release(); }
    @Override public void onScroll(float dx, float dy) {
        if (map == null) return;
        follow = false;
        map.scrollBy(-dx, -dy);
    }
    @Override public void onScale(float fx, float fy, float factor) {
        if (map == null) return;
        zoom = Math.max(4, Math.min(19, map.getCameraPosition().zoom + Math.log(factor) / Math.log(2)));
        map.moveCamera(CameraUpdateFactory.zoomTo(zoom));
    }

    public void zoomBy(int d) {
        zoom = Math.max(4, Math.min(19, (map != null ? map.getCameraPosition().zoom : zoom) + d));
        if (map != null) map.animateCamera(CameraUpdateFactory.zoomTo(zoom), 300);
    }
    public void recenter() { follow = true; onPosition(); }

    public void setQibla(boolean on) { if (on != qibla) toggleQibla(); }
    public String styleInfo() { return (map == null ? "no map" : map.getStyle() == null ? "style loading" : "style ok, layers=" + map.getStyle().getLayers().size() + ", labels=" + labelCount() + ", font=" + new File(carDir(ctx), "fonts/NotoSansRegular/0-255.pbf").length() + ", zoom=" + map.getCameraPosition().zoom + ", loaded=" + map.getStyle().isFullyLoaded()) + ", idle=" + idleCount + (lastError.isEmpty() ? "" : ", error=" + lastError); }
    private int labelCount() {
        try {
            java.util.List<String> ids = new java.util.ArrayList<>();
            for (org.maplibre.android.style.layers.Layer l : map.getStyle().getLayers()) if (l instanceof SymbolLayer) ids.add(l.getId());
            return map.queryRenderedFeatures(new android.graphics.RectF(0, 0, mapView.getWidth(), mapView.getHeight()), ids.toArray(new String[0])).size();
        } catch (Exception e) { return -1; }
    }
    public boolean toggleQibla() {
        qibla = !qibla;
        if (qiblaView != null) main.execute(() -> { qiblaView.setVisibility(qibla ? View.VISIBLE : View.GONE); updateQibla(); });
        onCarState(CarState.get());
        return qibla;
    }
    private double qiblaBearing() {
        if (last == null) return Double.NaN;
        double p1 = Math.toRadians(last.getLatitude()), p2 = Math.toRadians(KAABA[1]), dl = Math.toRadians(KAABA[0] - last.getLongitude());
        double y = Math.sin(dl) * Math.cos(p2), x = Math.cos(p1) * Math.sin(p2) - Math.sin(p1) * Math.cos(p2) * Math.cos(dl);
        return (Math.toDegrees(Math.atan2(y, x)) + 360) % 360;
    }
    public String qiblaText() {
        double q = qiblaBearing();
        if (Double.isNaN(q)) return "Qibla: waiting for GPS";
        if (last != null && last.hasBearing() && last.getSpeed() > 2) {
            double rel = ((q - last.getBearing()) % 360 + 360) % 360; double off = rel > 180 ? rel - 360 : rel;
            return "Qibla " + Math.round(Math.abs(off)) + "° " + (off >= 0 ? "to your right" : "to your left");
        }
        return "Qibla " + Math.round(q) + "° from north";
    }
    private void updateQibla() {
        if (qiblaView == null) return;
        double q = qiblaBearing();
        float head = last != null && last.hasBearing() && last.getSpeed() > 2 ? last.getBearing() : (map != null ? (float) map.getCameraPosition().bearing : 0f);
        qiblaView.set(Double.isNaN(q) ? Float.NaN : (float) (((q - head) % 360 + 360) % 360));
        if (map != null && map.getStyle() != null && last != null) {
            GeoJsonSource s = map.getStyle().getSourceAs("rm-qibla");
            if (s != null) s.setGeoJson(qibla ? "{\"type\":\"LineString\",\"coordinates\":[[" + last.getLongitude() + "," + last.getLatitude() + "],[" + KAABA[0] + "," + KAABA[1] + "]]}" : "{\"type\":\"FeatureCollection\",\"features\":[]}");
        }
    }

    private void startLocation() {
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return;
        lm = ctx.getSystemService(LocationManager.class);
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, locListener, Looper.getMainLooper());
            Location l = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER);
            if (l != null) last = l;
        } catch (Exception e) { Log.w(TAG, "location", e); }
    }

    private void onPosition() {
        if (infoView != null && last != null) infoView.setFix(last);
        if (map == null || last == null || map.getStyle() == null) return;
        GeoJsonSource me = map.getStyle().getSourceAs("rm-me");
        if (me != null) me.setGeoJson("{\"type\":\"Point\",\"coordinates\":[" + last.getLongitude() + "," + last.getLatitude() + "]}");
        if (follow) {
            CameraPosition.Builder cp = new CameraPosition.Builder().target(new LatLng(last.getLatitude(), last.getLongitude())).zoom(map.getCameraPosition().zoom > 0 ? map.getCameraPosition().zoom : zoom).tilt(45);
            if (last.hasBearing() && last.getSpeed() > 2) cp.bearing(last.getBearing());
            map.easeCamera(CameraUpdateFactory.newCameraPosition(cp.build()), 900);
        }
        if (qibla) updateQibla();
    }

    @Override public void onCarState(JSONObject s) {
        if (map == null) return;
        main.execute(() -> {
            applyTint();
            if (infoView != null) infoView.setState(s);
            if (map == null || map.getStyle() == null) return;
            try {
                if (s.optBoolean("styleChanged") || !wantedTheme().equals(themeLoaded)) { loadStyle(); return; }
                setLine("rm-route", s.optJSONArray("route"));
                setLine("rm-track", s.optJSONArray("track"));
                setLine("rm-join", s.optJSONArray("join"));
                JSONArray feats = new JSONArray();
                JSONArray w = s.optJSONArray("points");
                for (int i = 0; w != null && i < w.length(); i++) {
                    JSONObject p = w.getJSONObject(i);
                    feats.put(new JSONObject().put("type", "Feature")
                        .put("properties", new JSONObject().put("name", p.optString("name")).put("color", p.optString("color", "#e8a33d")))
                        .put("geometry", new JSONObject().put("type", "Point").put("coordinates", new JSONArray().put(p.getDouble("lon")).put(p.getDouble("lat")))));
                }
                GeoJsonSource pts = map.getStyle().getSourceAs("rm-pts");
                if (pts != null) pts.setGeoJson(new JSONObject().put("type", "FeatureCollection").put("features", feats).toString());
                if (qibla) updateQibla();
            } catch (Exception e) { Log.w(TAG, "car state", e); }
        });
    }
    private void setLine(String id, JSONArray coords) throws Exception {
        GeoJsonSource src = map.getStyle().getSourceAs(id);
        if (src == null) return;
        if (coords == null || coords.length() < 2) { src.setGeoJson("{\"type\":\"FeatureCollection\",\"features\":[]}"); return; }
        src.setGeoJson(new JSONObject().put("type", "LineString").put("coordinates", coords).toString());
    }

    public void release() {
        if (mapView != null) { try { mapView.onPause(); mapView.onStop(); mapView.onDestroy(); } catch (Exception ignored) {} }
        mapView = null; map = null; root = null; infoView = null; qiblaView = null;
        if (presentation != null) { try { presentation.dismiss(); } catch (Exception ignored) {} presentation = null; }
        if (display != null) { display.release(); display = null; }
    }

    /** A 3D-looking arrow at the car pointing to the qibla, drawn over the map. */
    static class QiblaView extends View {
        private float rel = Float.NaN;
        private final Rect area = new Rect();
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), dark = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG), ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        QiblaView(Context c) {
            super(c);
            fill.setColor(Color.parseColor("#1fbf6a")); dark.setColor(Color.parseColor("#0d6b3a"));
            ring.setColor(Color.argb(150, 255, 255, 255)); ring.setStyle(Paint.Style.STROKE); ring.setStrokeWidth(5);
            text.setColor(Color.WHITE); text.setTextSize(42); text.setFakeBoldText(true); text.setShadowLayer(6, 0, 0, Color.BLACK); text.setTextAlign(Paint.Align.CENTER);
        }
        void set(float r) { rel = r; invalidate(); }
        void setArea(Rect r) { area.set(r); invalidate(); }
        @Override protected void onDraw(@NonNull Canvas c) {
            Rect a = area.isEmpty() ? new Rect(0, 0, getWidth(), getHeight()) : area;
            float cx = a.centerX(), cy = a.centerY(), R = Math.min(a.width(), a.height()) * 0.32f;
            // Ground ellipse (the tilted disc around the car).
            c.drawOval(cx - R, cy - R * 0.45f, cx + R, cy + R * 0.45f, ring);
            if (Float.isNaN(rel)) { c.drawText("Qibla: waiting for GPS", cx, cy - R * 0.6f, text); return; }
            double t = Math.toRadians(rel);
            float tipX = cx + (float) Math.sin(t) * R, tipY = cy - (float) Math.cos(t) * R * 0.45f;
            float px = (float) Math.cos(t) * 18, py = (float) Math.sin(t) * 8;
            // Extruded shaft: darker side face, then the lit top face.
            Path side = new Path(); side.moveTo(cx - px, cy - py + 14); side.lineTo(tipX - px, tipY - py + 14); side.lineTo(tipX + px, tipY + py + 14); side.lineTo(cx + px, cy + py + 14); side.close();
            c.drawPath(side, dark);
            Path top = new Path(); top.moveTo(cx - px, cy - py); top.lineTo(tipX - px, tipY - py); top.lineTo(tipX + px, tipY + py); top.lineTo(cx + px, cy + py); top.close();
            c.drawPath(top, fill);
            float hx = (float) Math.sin(t) * 46, hy = -(float) Math.cos(t) * 46 * 0.45f;
            Path head = new Path(); head.moveTo(tipX + hx, tipY + hy); head.lineTo(tipX - px * 2.6f, tipY - py * 2.6f); head.lineTo(tipX + px * 2.6f, tipY + py * 2.6f); head.close();
            c.drawPath(head, fill);
            float off = rel > 180 ? rel - 360 : rel;
            c.drawText("QIBLA " + Math.round(Math.abs(off)) + "° " + (Math.abs(off) <= 3 ? "AHEAD" : off > 0 ? "RIGHT" : "LEFT"), cx, a.top + 60, text);
        }
    }

    /** Speed, heading, altitude and the trip numbers, drawn in the lower-left corner of the car map. */
    static class InfoView extends View {
        private final Rect area = new Rect();
        private Location fix;
        private JSONObject st = new JSONObject();
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG), big = new Paint(Paint.ANTI_ALIAS_FLAG), small = new Paint(Paint.ANTI_ALIAS_FLAG), lab = new Paint(Paint.ANTI_ALIAS_FLAG);
        InfoView(Context c) {
            super(c);
            bg.setColor(Color.argb(215, 24, 22, 20));
            big.setColor(Color.WHITE); big.setTextSize(54); big.setFakeBoldText(true);
            small.setColor(Color.WHITE); small.setTextSize(28); small.setFakeBoldText(true);
            lab.setColor(Color.argb(200, 220, 210, 195)); lab.setTextSize(20);
        }
        void setArea(Rect r) { area.set(r); postInvalidate(); }
        void setFix(Location l) { fix = l; postInvalidate(); }
        void setState(JSONObject s) { st = s; postInvalidate(); }
        private static final String[] CARD = { "N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW" };
        private String dist(double m, boolean imp) {
            if (imp) { double mi = m / 1609.344; return mi < 0.2 ? Math.round(m * 3.28084) + " ft" : (mi < 10 ? String.format(java.util.Locale.US, "%.1f", mi) : String.valueOf(Math.round(mi))) + " mi"; }
            return m < 1000 ? Math.round(m) + " m" : (m < 10000 ? String.format(java.util.Locale.US, "%.1f", m / 1000) : String.valueOf(Math.round(m / 1000))) + " km";
        }
        private static String dur(double s) { long m = Math.round(s / 60); return m < 60 ? m + " min" : (m / 60) + " h " + (m % 60) + " min"; }
        @Override protected void onDraw(@NonNull Canvas c) {
            Rect a = area.isEmpty() ? new Rect(0, 0, getWidth(), getHeight()) : area;
            boolean imp = "imperial".equals(st.optString("units"));
            JSONObject pf = st.optJSONObject("fix");
            boolean fresh = pf != null && System.currentTimeMillis() - CarState.lastUpdate < 6000;
            double spd = fresh ? pf.optDouble("speed", -1) : (fix != null && fix.hasSpeed() ? fix.getSpeed() : -1);
            double head = fresh && !pf.isNull("heading") ? pf.optDouble("heading", -1) : (fix != null && fix.hasBearing() && fix.getSpeed() > 1 ? fix.getBearing() : -1);
            double alt = fresh && !pf.isNull("alt") ? pf.optDouble("alt", Double.NaN) : (fix != null && fix.hasAltitude() ? fix.getAltitude() : Double.NaN);
            if (spd < 0 && head < 0 && Double.isNaN(alt)) return;
            java.util.List<String[]> rows = new java.util.ArrayList<>(); // {label, value, colour}
            String sp = spd < 0 ? "—" : String.valueOf(Math.round(imp ? spd * 2.23694 : spd * 3.6));
            rows.add(new String[] { "HEADING", head < 0 ? "—" : Math.round(head) + "° " + CARD[(int) Math.round(head / 22.5) % 16], "" });
            rows.add(new String[] { "ALTITUDE", Double.isNaN(alt) ? "—" : imp ? Math.round(alt * 3.28084) + " ft" : Math.round(alt) + " m", "" });
            JSONObject n = st.optJSONObject("nav");
            if (n != null && n.optBoolean("active")) {
                rows.add(new String[] { "TO GO", dist(n.optDouble("dist", 0), imp), "" });
                if (n.has("eta") && !n.isNull("eta")) rows.add(new String[] { "ETA", dur(n.optDouble("eta")), "" });
                if (n.has("joinLeft") && !n.optBoolean("onTrack")) {
                    rows.add(new String[] { "BACK TO TRACK", dist(n.optDouble("joinLeft"), imp) + " via tracks", "#ff8ae6" });
                } else if (n.has("off") && !n.isNull("off")) {
                    double off = n.optDouble("off");
                    boolean on = n.optBoolean("onTrack");
                    rows.add(new String[] { on ? "TRACK" : "STEER " + n.optString("side", "").toUpperCase(java.util.Locale.US), on ? "on track" : ("left".equals(n.optString("side")) ? "◀ " : "") + dist(off, imp) + ("right".equals(n.optString("side")) ? " ▶" : ""), n.optBoolean("offAlert") ? "#ff5a5f" : "" });
                }
            }
            float pad = 18, rowH = 58, w = 300, h = 86 + rows.size() * rowH + pad;
            float x0 = a.left + 16, y0 = a.bottom - 16 - h;
            if (y0 < a.top + 8) { y0 = a.top + 8; }
            c.drawRoundRect(x0, y0, x0 + w, y0 + h, 22, 22, bg);
            float y = y0 + pad + 50;
            c.drawText(sp, x0 + pad, y, big);
            c.drawText(imp ? "mph" : "km/h", x0 + pad + big.measureText(sp) + 10, y, lab);
            y += 20;
            for (String[] r : rows) {
                c.drawText(r[0], x0 + pad, y + 22, lab);
                small.setColor(r[2].isEmpty() ? Color.WHITE : Color.parseColor(r[2]));
                c.drawText(r[1], x0 + pad, y + 52, small);
                y += rowH;
            }
            small.setColor(Color.WHITE);
        }
    }
}
