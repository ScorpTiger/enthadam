package io.github.scorptiger.thadam.car;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

/** The 3D vehicle for the car screen: the same model as the phone's (src/car3d.js), built from map extrusions. */
final class CarModel {
    private CarModel() {}
    // len, wid, body, cabRear, cabFront, cabTop, nose, bed(1/0), open(1/0)
    private static double[] model(String t) {
        switch (t == null ? "" : t) {
            case "suv": return new double[] { 5.2, 2.0, 1.1, -2.45, 0.95, 1.9, 0.3, 0, 0 };
            case "short": return new double[] { 4.0, 1.85, 1.05, -1.85, 0.6, 1.85, 0.2, 0, 0 };
            case "pickup": return new double[] { 5.4, 1.95, 1.05, -0.55, 1.05, 1.85, 0.25, 1, 0 };
            case "van": return new double[] { 5.6, 2.05, 1.0, -2.7, 1.9, 2.5, 0.35, 0, 0 };
            case "utv": return new double[] { 3.0, 1.6, 0.75, -1.0, 0.55, 1.75, 0.15, 0, 1 };
            default: return new double[] { 4.9, 1.95, 1.05, -2.25, 0.85, 1.85, 0.25, 0, 0 };
        }
    }
    static boolean has3D(String t) { return t == null || !(t.equals("arrow") || t.equals("dot") || t.equals("quad") || t.equals("bike")); }
    static double length(String t) { return model(t)[0]; }

    private static final class Part { double[][] ring; double base, top; String col; }
    private static void box(List<Part> P, double x0, double x1, double y0, double y1, double base, double top, String col, double bevel) {
        Part p = new Part();
        p.ring = bevel > 0
            ? new double[][] { { x0, y0 }, { x1, y0 }, { x1, y1 - bevel }, { x1 - bevel, y1 }, { x0 + bevel, y1 }, { x0, y1 - bevel } }
            : new double[][] { { x0, y0 }, { x1, y0 }, { x1, y1 }, { x0, y1 } };
        p.base = base; p.top = top; p.col = col; P.add(p);
    }
    private static String shade(String hex, double f) {
        int n = Integer.parseInt(hex.substring(1), 16);
        int[] c = { n >> 16, (n >> 8) & 255, n & 255 };
        for (int i = 0; i < 3; i++) c[i] = (int) Math.max(0, Math.min(255, Math.round(f < 0 ? c[i] * (1 + f) : c[i] + (255 - c[i]) * f)));
        return String.format("#%02x%02x%02x", c[0], c[1], c[2]);
    }

    static List<Part> parts(String type, String color) {
        double[] m = model(type);
        String c = color != null && color.matches("#[0-9a-fA-F]{6}") ? color : "#f4f4f2";
        double W = m[1] / 2, L = m[0] / 2, n = m[6];
        String glass = "#1c2630", dark = "#2a2a2a", tyre = "#141414";
        List<Part> P = new ArrayList<>();
        double wy = m[0] * 0.29, wl = Math.min(0.42, m[0] * 0.08);
        for (double y : new double[] { wy, -wy }) for (int s : new int[] { -1, 1 })
            box(P, s < 0 ? -W - 0.03 : W - 0.27, s < 0 ? -W + 0.27 : W + 0.03, y - wl, y + wl, 0, 0.74, tyre, 0);
        box(P, -W + 0.08, W - 0.08, -L + 0.06, L - 0.06, 0.22, 0.36, dark, 0);
        box(P, -W, W, -L, L, 0.36, m[2], c, n);
        if (m[8] > 0) {
            box(P, -W + 0.1, W - 0.1, m[3], m[4], m[2], m[2] + 0.08, dark, 0);
            for (double x : new double[] { -W + 0.08, W - 0.2 }) for (double y : new double[] { m[3], m[4] - 0.12 }) box(P, x, x + 0.12, y, y + 0.12, m[2], m[5], dark, 0);
            box(P, -W + 0.08, W - 0.08, m[3], m[4], m[5] - 0.06, m[5], dark, 0);
        } else {
            box(P, -W + 0.1, W - 0.1, m[3], m[4], m[2], m[5] - 0.14, glass, 0);
            box(P, -W + 0.13, W - 0.13, m[3] + 0.05, m[4] - 0.05, m[5] - 0.14, m[5], c, 0);
            if (m[7] == 0) box(P, -W + 0.25, W - 0.25, m[3] + 0.3, m[4] - 0.4, m[5], m[5] + 0.07, dark, 0);
        }
        if (m[7] > 0) box(P, -W + 0.12, W - 0.12, -L + 0.12, m[3] - 0.05, m[2] - 0.25, m[2] - 0.2, shade(c, -0.35), 0);
        for (int s : new int[] { -1, 1 }) {
            box(P, s < 0 ? -W + 0.12 : W - 0.42, s < 0 ? -W + 0.42 : W - 0.12, L - 0.05, L + 0.02, 0.7, 0.88, "#fff4c4", 0);
            box(P, s < 0 ? -W + 0.08 : W - 0.3, s < 0 ? -W + 0.3 : W - 0.08, -L - 0.02, -L + 0.05, 0.7, 0.9, "#c4141c", 0);
        }
        return P;
    }

    /** GeoJSON for the model at lon/lat, heading (degrees from north), scale (map metres per car metre). */
    static String geojson(String type, String color, double lon, double lat, double heading, double scale) {
        try {
            double h = Math.toRadians(heading), ch = Math.cos(h), sh = Math.sin(h);
            double kx = 1 / (111320 * Math.cos(Math.toRadians(lat))), ky = 1 / 110574.0;
            JSONArray feats = new JSONArray();
            for (Part p : parts(type, color)) {
                JSONArray ring = new JSONArray();
                for (int i = 0; i <= p.ring.length; i++) {
                    double[] q = p.ring[i % p.ring.length];
                    ring.put(new JSONArray().put(lon + (q[0] * ch + q[1] * sh) * scale * kx).put(lat + (-q[0] * sh + q[1] * ch) * scale * ky));
                }
                feats.put(new JSONObject().put("type", "Feature")
                    .put("properties", new JSONObject().put("base", p.base * scale).put("top", p.top * scale).put("color", p.col))
                    .put("geometry", new JSONObject().put("type", "Polygon").put("coordinates", new JSONArray().put(ring))));
            }
            return new JSONObject().put("type", "FeatureCollection").put("features", feats).toString();
        } catch (Exception e) { return "{\"type\":\"FeatureCollection\",\"features\":[]}"; }
    }

    /** Map metres per car metre so the model is about px pixels long at this zoom (never below real size). */
    static double scaleFor(String type, double lat, double zoom, double px) {
        double mpp = 40075016.686 * Math.cos(Math.toRadians(lat)) / (512 * Math.pow(2, zoom));
        return Math.max(1, px * mpp / length(type));
    }
}
