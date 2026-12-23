import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.stream.IntStream;

final class RadarRenderer {

    static final double EARTH = 6_371_000, EFFECTIVE = EARTH * 4 / 3;
    static final int BINS = 3600;

    private RadarRenderer() {}

    private static final int[] HCA_CLASSES = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 14};
    private static final String[] HCA_NAMES = {"", "Biological", "Ground clutter", "Ice crystals", "Dry snow",
            "Wet snow", "Rain", "Heavy rain", "Big drops", "Graupel", "Hail", "Large hail", "Giant hail", "TBD", "Unknown"};

    static WxdcColors.Scale scaleFor(RadarSweep.Kind kind) {
        WxdcColors.Scale custom = Colormaps.radarScale(kind.name());
        return custom != null ? custom : WxdcColors.of(kind);
    }

    static int argb(RadarSweep.Kind kind, float v) {
        return argb(kind, v, scaleFor(kind));
    }

    static int argb(RadarSweep.Kind kind, float v, WxdcColors.Scale scale) {
        if (Float.isNaN(v)) return 0;
        if (kind == RadarSweep.Kind.HYDROMETEOR) {
            return v == RadarSweep.RANGE_FOLDED ? WxdcColors.HCA_FOLDED : WxdcColors.hydrometeor((int) v);
        }
        if (v == RadarSweep.RANGE_FOLDED) return scale.folded;
        if (kind == RadarSweep.Kind.REFLECTIVITY && v < WxdcColors.REFLECTIVITY_FLOOR) return 0;
        return scale.color(v);
    }

    private static final int CELL = 30;

    static Dimension legendSize(RadarSweep.Kind kind) {
        if (kind == RadarSweep.Kind.HYDROMETEOR) return new Dimension(160, 14 + 13 * HCA_CLASSES.length);
        return new Dimension(10 + CELL * (scaleFor(kind).tickValue.length - 1) + 60, 30);
    }

    static void drawLegend(Graphics2D g, RadarSweep.Kind kind, int height) {
        g.setFont(new Font("SansSerif", Font.PLAIN, 10));
        if (kind == RadarSweep.Kind.HYDROMETEOR) {
            int y = height - 14 - 13 * HCA_CLASSES.length;
            for (int cls : HCA_CLASSES) {
                g.setColor(new Color(WxdcColors.hydrometeor(cls)));
                g.fillRect(10, y, 12, 11);
                g.setColor(Color.WHITE);
                g.drawString(HCA_NAMES[cls], 27, y + 9);
                y += 13;
            }
            return;
        }

        WxdcColors.Scale t = scaleFor(kind);
        int n = t.tickValue.length, x = 10, y = height - 30;
        for (int i = 0; i < n; i++, x += CELL) {
            if (i + 1 < n) {
                for (int dx = 0; dx < CELL; dx++) {
                    double p = t.tickPixel[i] + (t.tickPixel[i + 1] - t.tickPixel[i]) * (dx + 0.5) / CELL;
                    g.setColor(new Color(t.colorAtIndex(p), true));
                    g.fillRect(x + dx, y, 1, 10);
                }
            }
            g.setColor(Color.WHITE);
            g.drawString(t.tickLabel[i], x, y + 21);
        }
        RadarSweep s = new RadarSweep();
        s.kind = kind;

        g.drawString(s.units(), x + 4, y + 9);
    }

    private static final Map<RadarSweep, int[]> INDEX_CACHE = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<RadarSweep, int[]> COLOR_CACHE = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<RadarSweep, int[][]> NEIGHBOURS_CACHE = Collections.synchronizedMap(new WeakHashMap<>());

    static void clearCaches() {
        synchronized (COLOR_CACHE) { COLOR_CACHE.clear(); }
    }

    static int[] azimuthIndexOf(RadarSweep s) {
        int[] index = INDEX_CACHE.get(s);
        if (index == null) {
            index = azimuthIndex(s);
            INDEX_CACHE.put(s, index);
        }
        return index;
    }

    static int[] colorsOf(RadarSweep s) {
        return colorsOf(s, scaleFor(s.kind));
    }

    static int[] colorsOf(RadarSweep s, WxdcColors.Scale palette) {
        if (palette == null) palette = scaleFor(s.kind);
        if (palette == scaleFor(s.kind)) {
            int[] colors = COLOR_CACHE.get(s);
            if (colors == null) {
                colors = new int[s.lut.length];
                for (int i = 0; i < colors.length; i++) colors[i] = argb(s.kind, s.lut[i], palette);
                COLOR_CACHE.put(s, colors);
            }
            return colors;
        }
        int[] colors = new int[s.lut.length];
        for (int i = 0; i < colors.length; i++) colors[i] = argb(s.kind, s.lut[i], palette);
        return colors;
    }

    static int[][] neighboursOf(RadarSweep s) {
        int[][] around = NEIGHBOURS_CACHE.get(s);
        if (around == null) {
            around = neighbours(s);
            NEIGHBOURS_CACHE.put(s, around);
        }
        return around;
    }

    private static int[] azimuthIndex(RadarSweep s) {
        int[] index = new int[BINS];
        Arrays.fill(index, -1);
        for (int r = 0; r < s.azimuth.length; r++) {
            double half = s.width[r] / 2 + 0.1;
            int from = (int) Math.floor((s.azimuth[r] - half) * 10), to = (int) Math.ceil((s.azimuth[r] + half) * 10);
            for (int b = from; b < to; b++) {
                int k = ((b % BINS) + BINS) % BINS;
                if (index[k] < 0 || Math.abs(diff(s.azimuth[r], k / 10.0)) < Math.abs(diff(s.azimuth[index[k]], k / 10.0))) {
                    index[k] = r;
                }
            }
        }
        return index;
    }

    private static double diff(double a, double b) { return ((a - b) % 360 + 540) % 360 - 180; }

    static double slant(double ground, double elevationRad) {
        double angle = ground / EFFECTIVE;
        return EFFECTIVE * Math.sin(angle) / Math.cos(elevationRad + angle);
    }

    static BufferedImage render(RadarSweep s, int w, int h, double cx, double cy, double scale, boolean smooth) {
        return render(s, w, h, cx, cy, scale, smooth, scaleFor(s.kind));
    }

    static BufferedImage render(RadarSweep s, int w, int h, double cx, double cy, double scale, boolean smooth,
                                WxdcColors.Scale palette) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        int[] pixels = new int[w * h];
        int[] index = azimuthIndexOf(s);
        int[] colors = colorsOf(s, palette);

        double lat0 = Math.toRadians(s.latitude), sin0 = Math.sin(lat0), cos0 = Math.cos(lat0);
        double el = Math.toRadians(s.elevation);
        double maxRange = s.firstGate + s.maxGates() * s.gateSpacing;

        boolean blend = smooth && s.kind != RadarSweep.Kind.HYDROMETEOR;
        int[][] around = blend ? neighboursOf(s) : null;
        double jump = jumpLimit(s);

        double[] sinDl = new double[w], cosDl = new double[w];
        for (int x = 0; x < w; x++) {
            double lon = (cx + (x + 0.5 - w / 2.0) / scale) * 360 - 180;
            double dl = Math.toRadians(lon - s.longitude);
            sinDl[x] = Math.sin(dl);
            cosDl[x] = Math.cos(dl);
        }

        java.util.stream.IntStream rows = IntStream.range(0, h);
        if ((long) w * h > 1 << 18) rows = rows.parallel();
        rows.forEach(y -> {
            double my = cy + (y + 0.5 - h / 2.0) / scale;
            double lat = Math.atan(Math.sinh(Math.PI * (1 - 2 * my)));
            double sin = Math.sin(lat), cos = Math.cos(lat);
            if (Math.abs(lat - lat0) * EARTH > maxRange) return;
            for (int x = 0; x < w; x++) {
                double east = sinDl[x] * cos;
                double north = cos0 * sin - sin0 * cos * cosDl[x];
                double ground = EARTH * Math.atan2(Math.hypot(east, north), sin0 * sin + cos0 * cos * cosDl[x]);
                if (ground > maxRange) continue;
                double az = Math.toDegrees(Math.atan2(east, north));
                if (az < 0) az += 360;
                int r = index[(int) (az * 10) % BINS];
                if (r < 0) continue;
                double position = (slant(ground, el) - s.firstGate) / s.gateSpacing;
                int gate = (int) Math.floor(position + 0.5);
                if (blend) {
                    pixels[y * w + x] = smoothed(s, around, r, az, position, jump, palette);
                    continue;
                }
                char[] row = s.levels[r];
                if (gate >= 0 && gate < row.length && row[gate] < colors.length) pixels[y * w + x] = colors[row[gate]];
            }
        });
        img.setRGB(0, 0, w, h, pixels, 0, w);
        return img;
    }

    static int[][] neighbours(RadarSweep s) {
        int n = s.azimuth.length;
        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) order[i] = i;
        Arrays.sort(order, (a, b) -> Float.compare(s.azimuth[a], s.azimuth[b]));
        int[][] out = new int[2][n];
        for (int i = 0; i < n; i++) {
            out[0][order[i]] = order[(i + n - 1) % n];
            out[1][order[i]] = order[(i + 1) % n];
        }
        return out;
    }

    static double jumpLimit(RadarSweep s) {
        if (s.kind == RadarSweep.Kind.PHI) return 180;
        if (s.kind != RadarSweep.Kind.VELOCITY) return Double.POSITIVE_INFINITY;
        return s.nyquist > 0 ? s.nyquist * 1.943844 : 80;
    }

    private static int smoothed(RadarSweep s, int[][] around, int r, double az, double position, double jump,
                                WxdcColors.Scale palette) {
        float v = smoothedValue(s, around, r, az, position, jump);
        return Float.isNaN(v) ? 0 : argb(s.kind, v, palette);
    }

    static float smoothedValue(RadarSweep s, int[][] around, int r, double az, double position, double jump) {
        double off = diff(az, s.azimuth[r]);
        int r2 = around[off < 0 ? 0 : 1][r];
        double apart = diff(s.azimuth[r2], s.azimuth[r]);

        double across = off * apart > 0 && Math.abs(apart) <= (s.width[r] + s.width[r2]) * 0.75
                ? Math.min(1, off / apart) : 0;

        int low = (int) Math.floor(position);
        double along = position - low;
        float own = s.value(r, along < 0.5 ? low : low + 1);
        if (own == RadarSweep.RANGE_FOLDED) return own;

        double sum = 0, weight = 0, min = Double.MAX_VALUE, max = -Double.MAX_VALUE;
        for (int corner = 0; corner < 4; corner++) {
            boolean far = corner >= 2, out = (corner & 1) == 1;
            double share = (far ? across : 1 - across) * (out ? along : 1 - along);
            if (share <= 0) continue;
            float v = s.value(far ? r2 : r, out ? low + 1 : low);
            if (Float.isNaN(v) || v == RadarSweep.RANGE_FOLDED) continue;
            sum += v * share;
            weight += share;
            min = Math.min(min, v);
            max = Math.max(max, v);
        }
        if (max - min > jump) return own;
        return weight < 0.5 ? Float.NaN : (float) (sum / weight);
    }

    static String readout(RadarSweep s, double latDeg, double lonDeg) {
        return readout(s, latDeg, lonDeg, false);
    }

    static String readout(RadarSweep s, double latDeg, double lonDeg, boolean smoothed) {
        double lat0 = Math.toRadians(s.latitude), lat = Math.toRadians(latDeg);
        double dl = Math.toRadians(lonDeg - s.longitude);
        double east = Math.sin(dl) * Math.cos(lat);
        double north = Math.cos(lat0) * Math.sin(lat) - Math.sin(lat0) * Math.cos(lat) * Math.cos(dl);
        double ground = EARTH * Math.atan2(Math.hypot(east, north),
                Math.sin(lat0) * Math.sin(lat) + Math.cos(lat0) * Math.cos(lat) * Math.cos(dl));
        double az = (Math.toDegrees(Math.atan2(east, north)) + 360) % 360;
        double el = Math.toRadians(s.elevation);
        double range = slant(ground, el);
        int gate = (int) Math.floor((range - s.firstGate) / s.gateSpacing + 0.5);
        if (gate < 0 || gate >= s.maxGates()) return null;
        int r = azimuthIndexOf(s)[(int) (az * 10) % BINS];
        if (r < 0) return null;

        float v = s.value(r, gate);
        if (smoothed && s.kind != RadarSweep.Kind.HYDROMETEOR) {
            double position = (range - s.firstGate) / s.gateSpacing;
            v = smoothedValue(s, neighboursOf(s), r, az, position, jumpLimit(s));
        }
        String value;
        if (Float.isNaN(v)) value = "--";
        else if (v == RadarSweep.RANGE_FOLDED) value = "range folded";
        else if (s.kind == RadarSweep.Kind.HYDROMETEOR) value = HCA_NAMES[Math.min((int) v, HCA_NAMES.length - 1)];
        else if (s.kind == RadarSweep.Kind.NROT) {

            double shear = NormalizedRotation.physicalShear(v, range);
            if (Math.abs(shear) < 0.00005) shear = 0;
            value = String.format("NROT %.2f (%.4f s^-1)", v, shear);
        }
        else if (s.kind == RadarSweep.Kind.VELOCITY) {
            value = String.format("%.1f kt (%d mph)", v, Math.round(v * 1.15078));
        }
        else value = String.format(s.kind == RadarSweep.Kind.CC ? "%.3f" : "%.1f %s", v, s.units());
        double height = Math.sqrt(range * range + EFFECTIVE * EFFECTIVE
                + 2 * range * EFFECTIVE * Math.sin(el)) - EFFECTIVE;
        return String.format("%s   %03.0f° / %.1f nmi   beam %,.0f ft", value, az, ground / 1852, height * 3.28084);
    }
}
