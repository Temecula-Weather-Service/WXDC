import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

final class WxdcColors {
    private WxdcColors() {}

    static final double REFLECTIVITY_FLOOR = Double.NEGATIVE_INFINITY;
    static final int HCA_FOLDED = 0xFFFF00FF;

    static final class Scale {
        final int[] map;
        final double[] value, pixel;
        final double[] tickValue, tickPixel;
        final String[] tickLabel;
        final int folded;

        Scale(int[] map, double[] value, double[] pixel,
              double[] tickValue, double[] tickPixel, String[] tickLabel, int folded) {
            this.map = map; this.value = value; this.pixel = pixel;
            this.tickValue = tickValue; this.tickPixel = tickPixel;
            this.tickLabel = tickLabel; this.folded = folded;
        }

        double index(double v) {
            int i = 1;
            while (i < value.length - 1 && v > value[i]) i++;
            double den = value[i] - value[i - 1];
            double t = den == 0 ? 0 : (v - value[i - 1]) / den;
            return pixel[i - 1] + t * (pixel[i] - pixel[i - 1]);
        }
        int color(double v) {
            return map[(int)Math.round(Math.max(0, Math.min(255, index(v))))];
        }
        int colorAtIndex(double p) {
            return map[(int)Math.round(Math.max(0, Math.min(255, p)))];
        }
    }

    private static final int[] RAMP = {
            0xFF243B8A, 0xFF167FC1, 0xFF20B9C5, 0xFF43C77A,
            0xFFD4D64A, 0xFFF29A38, 0xFFD9473D, 0xFF873E9E
    };
    private static final int[] DIVERGING = {
            0xFF243B8A, 0xFF398BCB, 0xFFB8DCE8, 0xFFF5F5F5,
            0xFFF4C16B, 0xFFD9473D
    };

    private static final java.util.Map<String, java.util.Optional<Scale>> BUILT_IN =
            new java.util.concurrent.ConcurrentHashMap<>();

    static Scale builtIn(String folder, String product) {
        String name = product.replaceAll("[^\\p{L}\\p{N}._-]", "_") + ".pal";
        String path = "colormaps/" + folder + "/" + name;
        return BUILT_IN.computeIfAbsent(path, p -> {
            try {
                java.io.InputStream in = WxdcColors.class.getResourceAsStream("/" + p);
                if (in == null) in = Files.newInputStream(Path.of("src/resources", p));
                try (BufferedReader r = new BufferedReader(
                        new java.io.InputStreamReader(in, StandardCharsets.UTF_8))) {
                    return java.util.Optional.of(parse(r));
                }
            } catch (IOException e) {
                System.err.println("Could not load built-in colormap " + p + ": " + e.getMessage());
                return java.util.Optional.empty();
            }
        }).orElse(null);
    }

    static Scale of(RadarSweep.Kind kind) {
        Scale table = builtIn("radar", kind.name());
        if (table != null) return table;
        switch (kind) {
            case VELOCITY: return build(-100, 100, "kt", DIVERGING);
            case SPECTRUM_WIDTH: return build(0, 60, "kt", RAMP);
            case ZDR: return build(-2, 8, "dB", DIVERGING);
            case CC: return build(0.7, 1.0, "", RAMP);
            case KDP: return build(-2, 10, "deg/km", DIVERGING);
            case PHI: return build(0, 360, "deg", RAMP);
            case ECHO_TOPS: return build(0, 70, "kft", RAMP);
            case VIL: return build(0, 80, "kg/m2", RAMP);
            case MEHS: return build(0, 6, "in", RAMP);
            case NROT: return build(0, 10, "NROT", RAMP);
            default: return build(5, 75, "dBZ", RAMP);
        }
    }

    private static Scale build(double min, double max, String units, int[] stops) {
        int[] map = new int[256];
        map[0] = 0;
        for (int i = 1; i < 256; i++) {
            double t = (i - 1) / 254.0 * (stops.length - 1);
            int k = Math.min(stops.length - 2, (int)t);
            map[i] = lerp(stops[k], stops[k + 1], t - k);
        }
        double[] values = {min, max}, pixels = {1, 255};
        int n = 8;
        double[] tv = new double[n], tp = new double[n];
        String[] labels = new String[n];
        for (int i = 0; i < n; i++) {
            tv[i] = min + (max - min) * i / (n - 1);
            tp[i] = 1 + 254.0 * i / (n - 1);
            labels[i] = Math.abs(tv[i] - Math.rint(tv[i])) < 1e-8
                    ? Long.toString(Math.round(tv[i])) : String.format(java.util.Locale.ROOT, "%.2f", tv[i]);
        }
        return new Scale(map, values, pixels, tv, tp, labels, 0xFFFF00FF);
    }

    static int hydrometeor(int cls) {

        int[] colors = {0, 0xFF8A8A8A, 0xFF777777, 0xFFB7D8F2, 0xFF70A9D8,
                0xFF4FC3B1, 0xFF35A853, 0xFFE4D84A, 0xFFF49A35, 0xFFD94B3D,
                0xFF9B3C9B, 0xFF6D2C91, 0xFFB0B0B0, 0, 0xFFEEEEEE};
        return cls > 0 && cls < colors.length ? colors[cls] : 0;
    }

    static Scale loadScale(String file) throws IOException {
        try (BufferedReader r = Files.newBufferedReader(Path.of(file), StandardCharsets.UTF_8)) {
            return parse(r);
        }
    }

    private static Scale parse(BufferedReader r) throws IOException {
        List<double[]> points = new ArrayList<>();
        int folded = HCA_FOLDED;
        String line;
            while ((line = r.readLine()) != null) {
                String s = line.trim();
                if (s.isEmpty() || s.startsWith(";") || s.startsWith("#")) continue;
                if (!(s.startsWith("Color ") || s.startsWith("Color4 "))) continue;
                String[] t = s.split("\\s+");
                int channels = t[0].equals("Color4") ? 4 : 3;
                if (t.length < channels + 2) continue;
                double v = Double.parseDouble(t[1]);
                int rr = channel(t[2]), gg = channel(t[3]), bb = channel(t[4]);
                int aa = channels == 4 ? channel(t[5]) : 255;
                int argb = (aa << 24) | (rr << 16) | (gg << 8) | bb;
                points.add(new double[]{v, argb});
            }
        if (points.size() < 2) throw new IOException("PAL file needs at least two Color entries");
        points.sort(Comparator.comparingDouble(a -> a[0]));
        double min = points.get(0)[0], max = points.get(points.size() - 1)[0];
        if (!(max > min)) throw new IOException("PAL value range must increase");
        int[] map = new int[256]; map[0] = 0;
        for (int i = 1; i < 256; i++) {
            double v = min + (max - min) * (i - 1) / 254.0;
            int j = 1;
            while (j < points.size() - 1 && v > points.get(j)[0]) j++;
            double[] a = points.get(j - 1), b = points.get(j);
            double f = (v - a[0]) / (b[0] - a[0]);
            map[i] = lerp((int)a[1], (int)b[1], f);
        }
        int n = Math.min(9, Math.max(3, points.size()));
        double[] tv = new double[n], tp = new double[n]; String[] labels = new String[n];
        for (int i = 0; i < n; i++) {
            tv[i] = min + (max - min) * i / (n - 1);
            tp[i] = 1 + 254.0 * i / (n - 1);
            labels[i] = Math.abs(tv[i] - Math.rint(tv[i])) < 1e-8
                    ? Long.toString(Math.round(tv[i])) : new java.math.BigDecimal(tv[i]).setScale(2, java.math.RoundingMode.HALF_UP)
                    .stripTrailingZeros().toPlainString();
        }
        return new Scale(map, new double[]{min,max}, new double[]{1,255}, tv,tp,labels,folded);
    }

    private static int channel(String s) {
        return Math.max(0, Math.min(255, (int)Math.round(Double.parseDouble(s))));
    }
    private static int lerp(int a, int b, double t) {
        int aa = (a >>> 24) & 255, ar = (a >>> 16) & 255, ag = (a >>> 8) & 255, ab = a & 255;
        int ba = (b >>> 24) & 255, br = (b >>> 16) & 255, bg = (b >>> 8) & 255, bb = b & 255;
        return (ch(aa,ba,t)<<24)|(ch(ar,br,t)<<16)|(ch(ag,bg,t)<<8)|ch(ab,bb,t);
    }
    private static int ch(int a,int b,double t) { return (int)Math.round(a+(b-a)*t); }
}
