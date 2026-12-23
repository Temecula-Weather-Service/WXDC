import java.time.Instant;
import java.util.Arrays;

public final class RadarSweep {

    public static final float RANGE_FOLDED = -99999f;

    public enum Kind { REFLECTIVITY, VELOCITY, SPECTRUM_WIDTH, ZDR, CC, KDP, PHI, HYDROMETEOR, ECHO_TOPS, VIL, MEHS, NROT }

    public Kind kind;
    public String site = "";
    public double latitude, longitude;
    public double elevation;
    public Instant time;
    public double firstGate, gateSpacing;
    public double nyquist = Double.NaN;

    public float[] azimuth;
    public float[] width;
    public char[][] levels;
    public float[] lut;

    public float value(int radial, int gate) {
        char[] r = levels[radial];
        if (gate < 0 || gate >= r.length || r[gate] >= lut.length) return Float.NaN;
        return lut[r[gate]];
    }

    public int maxGates() {
        int n = 0;
        for (char[] r : levels) n = Math.max(n, r.length);
        return n;
    }

    public String units() {
        switch (kind) {
            case REFLECTIVITY: return "dBZ";
            case VELOCITY: case SPECTRUM_WIDTH: return "kt";
            case ZDR: return "dB";
            case KDP: return "deg/km";
            case PHI: return "deg";
            case ECHO_TOPS: return "kft";
            case VIL: return "kg/m2";
            case MEHS: return "in";
            case NROT: return "NROT";
            default: return "";
        }
    }

    public RadarSweep dealias() {
        if (kind != RadarSweep.Kind.VELOCITY || !(nyquist > 0) || azimuth == null || levels == null) return this;
        int n = azimuth.length;
        int maxGates = maxGates();
        if (n == 0 || maxGates == 0) return this;

        final double KT_TO_MS = 1.943844;
        double min = -nyquist * KT_TO_MS;
        double max = nyquist * KT_TO_MS;
        if (!(max > min)) return this;
        double period = 2 * max;

        RadarSweep out = new RadarSweep();
        out.kind = kind;
        out.site = site;
        out.latitude = latitude;
        out.longitude = longitude;
        out.elevation = elevation;
        out.time = time;
        out.firstGate = firstGate;
        out.gateSpacing = gateSpacing;
        out.nyquist = nyquist;
        out.azimuth = azimuth.clone();
        out.width = width.clone();
        out.levels = new char[n][maxGates];

        int codes = 512;
        out.lut = new float[codes];
        Arrays.fill(out.lut, Float.NaN);
        out.lut[1] = RANGE_FOLDED;
        for (int i = 2; i < codes; i++)
            out.lut[i] = (float) (min + (max - min) * (i - 2) / (codes - 3));

        for (int r = 0; r < n; r++) {
            char[] oldRow = levels[r];
            float median = median(oldRow, lut);
            for (int g = 0; g < maxGates; g++) {
                float v = g < oldRow.length ? lut[oldRow[g]] : Float.NaN;
                if (Float.isNaN(v)) {
                    out.levels[r][g] = 0;
                } else if (v == RANGE_FOLDED) {
                    out.levels[r][g] = 1;
                } else {
                    double unwrapped = v + period * Math.round((median - v) / period);
                    int code = 2 + (int) Math.round((unwrapped - min) / (max - min) * (codes - 3));
                    out.levels[r][g] = (char) Math.max(2, Math.min(codes - 1, code));
                }
            }
        }
        return out;
    }

    private static float median(char[] row, float[] lut) {
        float[] vals = new float[row.length];
        int n = 0;
        for (int g = 0; g < row.length; g++) {
            float v = g < row.length ? lut[row[g]] : Float.NaN;
            if (!Float.isNaN(v) && v != RANGE_FOLDED) vals[n++] = v;
        }
        if (n == 0) return 0;
        java.util.Arrays.sort(vals, 0, n);
        return n % 2 == 1 ? vals[n / 2] : (vals[n / 2 - 1] + vals[n / 2]) / 2;
    }
}
