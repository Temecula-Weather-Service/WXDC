import java.util.Arrays;

public final class LevelScale {
    private static final String[] FLAGS = {"", "TH", "ND", "RF", "BI", "GC", "IC", "GR", "WS", "DS",
            "RA", "HR", "BD", "HA", "UK"};
    private static final String[] HCA = {"ND", "BI", "GC", "IC", "DS", "WS", "RA", "HR", "BD", "GR",
            "HA", "LH", "GH", "UK", "RF"};

    private final float[] values;
    private final String[] labels;
    public final String units;

    private LevelScale(float[] values, String[] labels, String units) {
        this.values = values;
        this.labels = labels;
        this.units = units;
    }

    public float value(int level) {
        return level >= 0 && level < values.length ? values[level] : Float.NaN;
    }

    public String label(int level) {
        return level >= 0 && level < labels.length ? labels[level] : null;
    }

    public int size() { return values.length; }

    private static float[] missing(int n) {
        float[] v = new float[n];
        Arrays.fill(v, Float.NaN);
        return v;
    }

    private static double float16(int v) {
        int frac = v & 0x3ff, exp = (v >> 10) & 0x1f;
        double x = exp != 0 ? Math.pow(2, exp - 16) * (1 + frac / 1024.0) : frac / 512.0;
        return (v & 0x8000) != 0 ? -x : x;
    }

    private static float float32(int hi, int lo) {
        return Float.intBitsToFloat((hi << 16) | (lo & 0xffff));
    }

    static LevelScale forProduct(int code, int[] t) {
        switch (code) {
            case 32: case 94: case 153: case 180: case 186:
                return linear(t, 0.1, 2, 255, "dBZ", false);
            case 93: case 99: case 154: case 182:
                return linear(t, 0.1, 2, 255, "m/s", true);
            case 155:
                return linear(t, 0.1, 129, 167, "m/s", true);
            case 81:
                return linear(t, 0.001, 1, 254, "dBA", false);
            case 138:
                return linear(t, 0.01, 2, 255, "in", false);
            case 134: return vil(t);
            case 135: return echoTops(t);
            case 159: return generic(t, "dB");
            case 161: case 167: return generic(t, "ratio");
            case 163: return generic(t, "deg/km");
            case 168: return generic(t, "deg");
            case 170: case 172: case 173: case 174: case 175: return generic(t, "0.01 in");
            case 176: return generic(t, "0.001 in/hr");
            case 165: case 177: return hydrometeor();
            case 156: case 157: return eddy(t);
            default: return legacy(t);
        }
    }

    private static LevelScale linear(int[] t, double incScale, int first, int last, String units, boolean fold) {
        float[] v = missing(256);
        String[] l = new String[256];
        double min = (short) t[0] * 0.1, inc = t[1] * incScale;
        int n = Math.max(0, Math.min(t[2], last - first + 1));
        for (int i = 0; i < n; i++) v[first + i] = (float) (min + i * inc);
        l[0] = "TH";
        if (fold) l[1] = "RF";
        return new LevelScale(v, l, units);
    }

    private static LevelScale vil(int[] t) {
        float[] v = missing(256);
        String[] l = new String[256];
        double linScale = float16(t[0]), linOffset = float16(t[1]);
        double logScale = float16(t[3]), logOffset = float16(t[4]);
        for (int i = 2; i < 255; i++)
            v[i] = (float) (i < t[2] ? (i - linOffset) / linScale : Math.exp((i - logOffset) / logScale));
        l[0] = "TH";
        l[1] = "FLAGGED";
        return new LevelScale(v, l, "kg/m^2");
    }

    private static LevelScale echoTops(int[] t) {
        float[] v = missing(256);
        String[] l = new String[256];
        for (int i = 2; i < 256; i++) {
            v[i] = (float) (((i & t[0]) - t[2]) / (double) t[1]);
            if ((i & t[3]) != 0) l[i] = "TOPPED";
        }
        l[0] = "TH";
        l[1] = "BAD";
        return new LevelScale(v, l, "kft");
    }

    private static LevelScale generic(int[] t, String units) {
        int max = t[5], leading = t[6], trailing = t[7];
        float[] v = missing(max + 1);
        String[] l = new String[max + 1];
        double scale = float32(t[0], t[1]), offset = float32(t[2], t[3]);
        for (int i = leading; i <= max - trailing; i++) v[i] = (float) ((i - offset) / scale);
        if (leading > 0 && max >= 0) l[0] = "TH";
        if (leading > 1 && max >= 1) l[1] = "RF";
        return new LevelScale(v, l, units);
    }

    private static LevelScale hydrometeor() {
        float[] v = missing(256);
        String[] l = new String[256];
        for (int i = 10; i < 256; i++) v[i] = i / 10;
        for (int i = 0; i < 150; i += 10) l[i] = HCA[i / 10];
        v[150] = Float.NaN;
        l[150] = "RF";
        return new LevelScale(v, l, "class");
    }

    private static LevelScale eddy(int[] t) {
        int n = t[2];
        float[] v = missing(n);
        for (int i = t[3]; i < n; i++) v[i] = (float) ((short) t[0] / 1000.0 * i + (short) t[1] / 1000.0);
        return new LevelScale(v, new String[n], "");
    }

    private static LevelScale legacy(int[] t) {
        float[] v = missing(16);
        String[] l = new String[16];
        for (int i = 0; i < 16; i++) {
            int flags = t[i] >> 8;
            double x = t[i] & 0xff;
            if ((flags & 0x80) != 0) {
                l[i] = x < FLAGS.length ? FLAGS[(int) x] : "?";
                continue;
            }
            if ((flags & 0x40) != 0) x *= 0.01;
            else if ((flags & 0x20) != 0) x *= 0.05;
            else if ((flags & 0x10) != 0) x *= 0.1;
            if ((flags & 0x01) != 0) x = -x;
            v[i] = (float) x;
            if ((flags & 0x08) != 0) l[i] = ">" + (float) x;
            else if ((flags & 0x04) != 0) l[i] = "<" + (float) x;
        }
        return new LevelScale(v, l, "");
    }
}
