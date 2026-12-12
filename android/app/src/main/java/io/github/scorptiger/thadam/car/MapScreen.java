package io.github.scorptiger.thadam.car;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import androidx.annotation.NonNull;
import androidx.car.app.CarContext;
import androidx.car.app.CarToast;
import androidx.car.app.Screen;
import androidx.car.app.model.Action;
import androidx.car.app.model.ActionStrip;
import androidx.car.app.model.CarIcon;
import androidx.car.app.model.Distance;
import androidx.car.app.model.Template;
import androidx.car.app.navigation.model.Maneuver;
import androidx.car.app.navigation.model.MessageInfo;
import androidx.car.app.navigation.model.NavigationTemplate;
import androidx.car.app.navigation.model.RoutingInfo;
import androidx.car.app.navigation.model.Step;
import androidx.car.app.navigation.model.TravelEstimate;
import androidx.car.app.model.DateTimeWithZone;
import androidx.core.graphics.drawable.IconCompat;
import org.json.JSONObject;

/** The Android Auto screen: offline map (drawn by CarMapRenderer) plus turn card and buttons. */
public class MapScreen extends Screen implements CarState.Listener {
    private final CarMapRenderer renderer;
    private String lastKey = "";

    public MapScreen(@NonNull CarContext ctx, CarMapRenderer r) {
        super(ctx);
        renderer = r;
        CarState.add(this);
        getLifecycle().addObserver(new androidx.lifecycle.DefaultLifecycleObserver() {
            @Override public void onDestroy(@NonNull androidx.lifecycle.LifecycleOwner o) { CarState.remove(MapScreen.this); }
        });
    }

    @Override public void onCarState(JSONObject s) {
        JSONObject n = s.optJSONObject("nav");
        double d = n == null ? 0 : n.optDouble("dist", 0);
        String key = n == null ? "" : n.optString("cue") + "|" + Math.round(d / (d >= 10000 ? 500 : d >= 1000 ? 100 : 20)) + "|" + n.optString("type") + "|" + Math.round(n.optDouble("angle", 0) / 10) + "|" + Math.round(n.optDouble("eta", 0) / 60);
        if (!key.equals(lastKey)) { lastKey = key; getCarContext().getMainExecutor().execute(this::invalidate); }
    }

    private CarIcon arrowIcon(float angle, int color) {
        int sz = 96;
        Bitmap b = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); p.setColor(color); p.setStyle(Paint.Style.FILL);
        c.rotate(angle, sz / 2f, sz / 2f);
        Path a = new Path();
        a.moveTo(sz / 2f, 6); a.lineTo(sz - 14, sz / 2f); a.lineTo(sz / 2f + 12, sz / 2f); a.lineTo(sz / 2f + 12, sz - 8);
        a.lineTo(sz / 2f - 12, sz - 8); a.lineTo(sz / 2f - 12, sz / 2f); a.lineTo(14, sz / 2f); a.close();
        c.drawPath(a, p);
        return new CarIcon.Builder(IconCompat.createWithBitmap(b)).build();
    }

    /** Zoom buttons: a plain plus and minus. */
    private CarIcon signIcon(boolean plus) {
        int sz = 96;
        Bitmap b = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG); p.setColor(Color.WHITE); p.setStrokeWidth(12); p.setStrokeCap(Paint.Cap.ROUND);
        c.drawLine(20, sz / 2f, sz - 20, sz / 2f, p);
        if (plus) c.drawLine(sz / 2f, 20, sz / 2f, sz - 20, p);
        return new CarIcon.Builder(IconCompat.createWithBitmap(b)).build();
    }

    private static int maneuverType(String t, double angle) {
        switch (t) {
            case "left": return Maneuver.TYPE_TURN_NORMAL_LEFT;
            case "right": return Maneuver.TYPE_TURN_NORMAL_RIGHT;
            case "sharp left": return Maneuver.TYPE_TURN_SHARP_LEFT;
            case "sharp right": return Maneuver.TYPE_TURN_SHARP_RIGHT;
            case "keep left": return Maneuver.TYPE_KEEP_LEFT;
            case "keep right": return Maneuver.TYPE_KEEP_RIGHT;
            case "uturn": return Maneuver.TYPE_U_TURN_LEFT;
            case "exit": return angle < 0 ? Maneuver.TYPE_OFF_RAMP_NORMAL_LEFT : Maneuver.TYPE_OFF_RAMP_NORMAL_RIGHT;
            case "merge": return Maneuver.TYPE_MERGE_SIDE_UNSPECIFIED;
            case "arrive": return Maneuver.TYPE_DESTINATION;
            default: return Maneuver.TYPE_STRAIGHT;
        }
    }

    private static boolean imperial() { return "imperial".equals(CarState.get().optString("units")); }
    /** Distance.create takes the number in the unit given (12.3 km, not 12300 "km"). */
    static Distance distanceOf(double m, boolean imp) {
        if (imp) {
            double mi = m / 1609.344;
            if (mi < 0.2) return Distance.create(Math.round(m * 3.28084 / 10) * 10, Distance.UNIT_FEET);
            return Distance.create(mi < 10 ? Math.round(mi * 10) / 10.0 : Math.round(mi), mi < 10 ? Distance.UNIT_MILES_P1 : Distance.UNIT_MILES);
        }
        if (m < 1000) return Distance.create(m < 100 ? Math.round(m / 5) * 5 : Math.round(m / 10) * 10, Distance.UNIT_METERS);
        double km = m / 1000;
        return Distance.create(km < 10 ? Math.round(km * 10) / 10.0 : Math.round(km), km < 10 ? Distance.UNIT_KILOMETERS_P1 : Distance.UNIT_KILOMETERS);
    }

    @NonNull @Override
    public Template onGetTemplate() {
        CarContext cx = getCarContext();
        ActionStrip strip = new ActionStrip.Builder()
            .addAction(new Action.Builder().setTitle("Qibla").setOnClickListener(() -> {
                boolean on = renderer.toggleQibla();
                JSONObject s = CarState.get();
                String msg = on ? renderer.qiblaText() : "Qibla off";
                CarToast.makeText(cx, msg, CarToast.LENGTH_LONG).show();
            }).build())
            .addAction(new Action.Builder().setTitle("Centre").setOnClickListener(renderer::recenter).build())
            .build();
        ActionStrip mapStrip = new ActionStrip.Builder()
            .addAction(Action.PAN)
            .addAction(new Action.Builder().setIcon(signIcon(true)).setOnClickListener(() -> renderer.zoomBy(1)).build())
            .addAction(new Action.Builder().setIcon(signIcon(false)).setOnClickListener(() -> renderer.zoomBy(-1)).build())
            .build();
        NavigationTemplate.Builder b = new NavigationTemplate.Builder().setActionStrip(strip).setMapActionStrip(mapStrip);
        JSONObject n = CarState.get().optJSONObject("nav");
        if (n != null && n.optBoolean("active")) {
            String cue = n.optString("cue", n.optString("name", "Go to"));
            double dist = n.optDouble("dist", 0);
            double ang = n.optDouble("angle", 0);
            String type = n.optString("type", "straight");
            Maneuver.Builder mb = new Maneuver.Builder(maneuverType(type, ang)).setIcon(arrowIcon((float) ang, Color.WHITE));
            if (type.equals("roundabout")) mb = new Maneuver.Builder(Maneuver.TYPE_ROUNDABOUT_ENTER_AND_EXIT_CW).setRoundaboutExitNumber(Math.max(1, n.optInt("exit", 1))).setIcon(arrowIcon((float) ang, Color.WHITE));
            Step step = new Step.Builder(cue).setManeuver(mb.build()).build();
            double stepDist = n.optDouble("stepDist", dist);
            b.setNavigationInfo(new RoutingInfo.Builder().setCurrentStep(step, distanceOf(stepDist, imperial())).build());
            // Remaining distance and arrival time in the car's own trip card.
            double eta = n.optDouble("eta", Double.NaN);
            if (!Double.isNaN(eta) && eta > 0) {
                long arrive = System.currentTimeMillis() + (long) (eta * 1000);
                java.util.TimeZone tz = java.util.TimeZone.getDefault();
                b.setDestinationTravelEstimate(new TravelEstimate.Builder(distanceOf(dist, imperial()), DateTimeWithZone.create(arrive, tz)).setRemainingTimeSeconds((long) eta).build());
            }
        }
        // Free drive: no card over the map at all.
        return b.build();
    }
}
