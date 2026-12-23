import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Level3Sweep {
    private Level3Sweep() {}

    private static final Pattern SITE_IN_NAME = Pattern.compile("(?:^|[^A-Z])([KP][A-Z]{3})(?:[^A-Z]|$)");

    static RadarSweep from(Level3Product p) throws IOException {
        RadarSweep.Kind kind = kindOf(p.code);
        if (kind == null) throw new IOException("Level III product " + p.code + " (" + p.name() + ") is not a displayable base product");

        if (p.code == 59) return mehsSweep(p);

        Level3Product.Grid g = null;
        Level3Product.Grid raster = null;
        for (Level3Product.Grid cand : p.grids) {
            if ("radial".equals(cand.type) && cand.levels != null && cand.levels.length > 0 && g == null) g = cand;
            if ("raster".equals(cand.type) && cand.levels != null && cand.levels.length > 0 && raster == null) raster = cand;
        }
        if (g == null && raster == null)
            throw new IOException("Level III product " + p.code + " (" + p.name() + ") has no radial or raster data");

        RadarSweep s = new RadarSweep();
        s.kind = kind;
        s.latitude = p.latitude;
        s.longitude = p.longitude;
        s.time = p.volumeTime != null ? p.volumeTime : (p.productTime != null ? p.productTime : p.messageTime);
        s.elevation = elevationOf(p);
        s.site = siteOf(p);
        s.lut = lutOf(p, s.kind);

        if (g == null) {
            sampleRaster(s, raster);
            return s;
        }

        int binsUpFront = 0;
        for (int r = 0; r < g.levels.length; r++) binsUpFront = Math.max(binsUpFront, g.levels[r].length);
        s.gateSpacing = spacingOf(p.code, g, binsUpFront);
        s.firstGate = (g.firstBin + 0.5) * s.gateSpacing;

        int n = g.levels.length;
        s.azimuth = new float[n];
        s.width = new float[n];
        s.levels = new char[n][];
        int bins = 0;
        for (int r = 0; r < n; r++) bins = Math.max(bins, g.levels[r].length);
        for (int r = 0; r < n; r++) {
            double start = g.startAzimuth != null && r < g.startAzimuth.length ? g.startAzimuth[r] : 0;
            double delta = g.deltaAzimuth != null && r < g.deltaAzimuth.length ? g.deltaAzimuth[r] : 1.0;
            s.azimuth[r] = (float) ((start + delta / 2) % 360);
            if (s.azimuth[r] < 0) s.azimuth[r] += 360;
            s.width[r] = (float) delta;
            char[] row = new char[bins];
            char[] src = g.levels[r];
            System.arraycopy(src, 0, row, 0, Math.min(src.length, bins));
            s.levels[r] = row;
        }
        return s;
    }

    private static void sampleRaster(RadarSweep s, Level3Product.Grid g) {
        int rows = g.levels.length;
        int cols = 0;
        for (char[] r : g.levels) cols = Math.max(cols, r.length);

        double cellKm = g.cellI > 0 ? g.cellI * 0.25 : (g.cellJ > 0 ? g.cellJ * 0.25 : 1.0);
        double originEastKm = g.startI * 0.25;
        double originNorthKm = g.startJ * 0.25;

        double maxDistKm = Math.hypot(cols, rows) * cellKm / 2 + 1;
        int gates = Math.max(1, (int) Math.ceil(maxDistKm / cellKm));
        s.gateSpacing = cellKm * 1000.0;
        s.firstGate = 0.5 * s.gateSpacing;

        s.azimuth = new float[360];
        s.width = new float[360];
        s.levels = new char[360][gates];
        for (int az = 0; az < 360; az++) {
            s.azimuth[az] = az;
            s.width[az] = 1.0f;
            double rad = Math.toRadians(az);
            double sin = Math.sin(rad), cos = Math.cos(rad);
            char[] row = s.levels[az];
            for (int gate = 0; gate < gates; gate++) {
                double d = (gate + 0.5) * cellKm;
                double east = d * sin, north = d * cos;
                int col = (int) Math.round((east - originEastKm) / cellKm + (cols - 1) / 2.0);
                int r = (int) Math.round((rows - 1) / 2.0 - (north - originNorthKm) / cellKm);
                if (r < 0 || r >= rows || col < 0 || col >= g.levels[r].length) continue;
                int v = g.levels[r][col];
                row[gate] = (char) Math.max(0, Math.min(0xFFFF, v));
            }
        }
    }

    private static RadarSweep mehsSweep(Level3Product p) {
        RadarSweep s = new RadarSweep();
        s.kind = RadarSweep.Kind.MEHS;
        s.latitude = p.latitude;
        s.longitude = p.longitude;
        s.time = p.volumeTime != null ? p.volumeTime : (p.productTime != null ? p.productTime : p.messageTime);
        s.elevation = elevationOf(p);
        s.site = siteOf(p);
        s.gateSpacing = 1000.0;
        s.firstGate = 500.0;
        double inches = p.dependent[0] / 100.0;
        s.azimuth = new float[]{0};
        s.width = new float[]{1.0f};
        s.levels = new char[][]{{0}};
        s.lut = new float[]{(float) inches};
        return s;
    }

    private static double elevationOf(Level3Product p) {
        if (!Double.isNaN(p.elevationAngle)) return p.elevationAngle;
        if (p.dependent[2] != 0) return p.dependent[2] / 10.0;
        if (p.dependent[0] != 0) return p.dependent[0] / 10.0;
        return 0;
    }

    private static String siteOf(Level3Product p) {
        if (p.source != null) {
            Matcher m = SITE_IN_NAME.matcher(p.source.toUpperCase());
            if (m.find()) return m.group(1);
        }
        if (p.awipsId != null && p.awipsId.length() >= 3)
            return "K" + p.awipsId.substring(p.awipsId.length() - 3).toUpperCase();
        return "";
    }

    private static float[] lutOf(Level3Product p, RadarSweep.Kind kind) {
        int size = Math.max(256, p.scale == null ? 256 : p.scale.size());
        float[] lut = new float[size];
        java.util.Arrays.fill(lut, Float.NaN);
        if (p.scale == null) return lut;
        boolean toKnots = (kind == RadarSweep.Kind.VELOCITY || kind == RadarSweep.Kind.SPECTRUM_WIDTH)
                && "m/s".equals(p.scale.units);
        for (int i = 0; i < p.scale.size() && i < size; i++) {
            if ("RF".equals(p.scale.label(i))) { lut[i] = RadarSweep.RANGE_FOLDED; continue; }
            float v = p.scale.value(i);
            lut[i] = toKnots && !Float.isNaN(v) ? v * 1.943844f : v;
        }
        return lut;
    }

    static RadarSweep.Kind kindOf(int code) {
        if (code >= 16 && code <= 21 || code == 32 || code == 33 || code >= 35 && code <= 38
                || code >= 63 && code <= 67 || code == 89 || code == 90 || code >= 95 && code <= 98
                || code == 94 || code == 153 || code == 180 || code == 181 || code == 186 || code == 187)
            return RadarSweep.Kind.REFLECTIVITY;
        if (code >= 28 && code <= 30) return RadarSweep.Kind.SPECTRUM_WIDTH;
        if (code >= 22 && code <= 27 || code == 51 || code == 55 || code == 56
                || code == 93 || code == 99 || code == 154 || code == 155 || code == 182 || code == 183)
            return RadarSweep.Kind.VELOCITY;
        if (code == 159) return RadarSweep.Kind.ZDR;
        if (code == 161 || code == 167) return RadarSweep.Kind.CC;
        if (code == 163) return RadarSweep.Kind.KDP;
        if (code == 165 || code == 177) return RadarSweep.Kind.HYDROMETEOR;
        if (code == 41 || code == 135) return RadarSweep.Kind.ECHO_TOPS;
        if (code == 57 || code == 134) return RadarSweep.Kind.VIL;
        if (code == 59) return RadarSweep.Kind.MEHS;
        return null;
    }

    private static double spacingOf(int code, Level3Product.Grid g, int bins) {
        if (g.packet == 0xAF1F && g.rangeScale > 0.01 && g.rangeScale < 20) return g.rangeScale * 1000.0;
        switch (code) {
            case 19: case 27: case 56: case 94: case 135: return 1000;
            case 20: return 2000;
            case 21: return 4000;
            case 153: case 99: case 154: case 159: case 161: case 163: case 165: case 167: case 177:
                return 250;
            default:
                if (bins > 600) return 250;
                return g.rangeScale > 0.01 && g.rangeScale < 20 ? g.rangeScale * 1000.0 : 1000;
        }
    }
}
