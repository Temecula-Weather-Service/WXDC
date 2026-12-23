import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.stream.IntStream;

final class ModelImage extends BufferedImage {

    private static final int PREVIEW_WIDTH = 450;
    private final Grib2 grid;
    private final String product;
    private final Packed fill, contours;
    private final double interval;
    private volatile int[] colorsCache;
    private int paletteVersion = Integer.MIN_VALUE;

    private static final ThreadLocal<double[][]> ROW_SCRATCH =
            ThreadLocal.withInitial(() -> new double[2][]);

    private int[] colors() {
        int version = Colormaps.version();
        int[] c = colorsCache;
        if (c == null || paletteVersion != version) {
            c = new int[65536];
            for (int i = 1; i < c.length; i++) c[i] = ModelColors.argb(product, fill.value(i), fill.min, fill.min + 65534f * fill.step);
            colorsCache = c;
            paletteVersion = version;
        }
        return c;
    }

    private static final class Packed {
        final short[] codes;
        final float min, step;

        Packed(float[] v) {
            float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
            for (float a : v) if (!Float.isNaN(a)) { lo = Math.min(lo, a); hi = Math.max(hi, a); }
            min = lo <= hi ? lo : 0;
            step = hi > lo ? (hi - lo) / 65534 : 1;
            codes = new short[v.length];
            for (int i = 0; i < v.length; i++) {
                if (!Float.isNaN(v[i])) codes[i] = (short) (1 + Math.round((v[i] - min) / step));
            }
        }

        int code(int i) { return codes[i] & 0xFFFF; }

        float value(double code) { return (float) (min + (code - 1) * step); }

        double at(double x, double y, int nx, int ny, boolean global, boolean smooth, boolean edge) {
            if (Double.isNaN(x) || Double.isNaN(y)) return 0;
            if (edge) {

                final double margin = 1.0;
                if (x < -margin || x > nx - 1 + margin || y < -margin || y > ny - 1 + margin) return 0;
                x = Math.max(0, Math.min(nx - 1, x));
                y = Math.max(0, Math.min(ny - 1, y));
                if (smooth) {
                    int i = (int) x, j = (int) y;
                    int i2 = global ? (i + 1) % nx : Math.min(i + 1, nx - 1), j2 = Math.min(j + 1, ny - 1);
                    int a = code(j * nx + i), b = code(j * nx + i2), c = code(j2 * nx + i), d = code(j2 * nx + i2);
                    if (a != 0 && b != 0 && c != 0 && d != 0) {
                        double fx = x - i, fy = y - j;
                        double low = a + (b - a) * fx, high = c + (d - c) * fx;
                        return low + (high - low) * fy;
                    }
                }
                int i = (int) Math.round(x), j = (int) Math.round(y);
                return code(j * nx + (global ? i % nx : i));
            }
            if (!(x >= -0.5 && y >= -0.5 && y < ny - 0.5 && (global || x < nx - 0.5))) return 0;
            if (smooth) {
                int i = (int) x, j = (int) y;
                int i2 = global ? (i + 1) % nx : Math.min(i + 1, nx - 1), j2 = Math.min(j + 1, ny - 1);
                int a = code(j * nx + i), b = code(j * nx + i2), c = code(j2 * nx + i), d = code(j2 * nx + i2);
                if (a != 0 && b != 0 && c != 0 && d != 0) {
                    double fx = x - i, fy = y - j;
                    double low = a + (b - a) * fx, high = c + (d - c) * fx;
                    return low + (high - low) * fy;
                }

            }
            int i = (int) (x + 0.5), j = (int) (y + 0.5);
            return code(j * nx + (global ? i % nx : i));
        }
    }

    static ModelImage of(Grib2 grid, String product, float[] values, float[] contourValues, double interval) {
        double left = nx(Models.WEST), right = nx(Models.EAST), top = ny(Models.NORTH), bottom = ny(Models.SOUTH);
        double scale = PREVIEW_WIDTH / (right - left);
        int h = (int) Math.round((bottom - top) * scale);
        ModelImage img = new ModelImage(PREVIEW_WIDTH, h, grid.geometry(), product, new Packed(values),
                contourValues == null ? null : new Packed(contourValues), interval);
        return img;
    }

    String product() { return product; }

    float sample(double lat, double lon, boolean smooth) {
        double[] gx = {0}, gy = {0};
        grid.rows(new double[]{lon}).locate(lat, gx, gy);
        double code = fill.at(gx[0], gy[0], grid.nx, grid.ny, grid.global(), smooth, false);
        return code == 0 ? Float.NaN : fill.value(code);
    }

    private ModelImage(int w, int h, Grib2 grid, String product, Packed fill, Packed contours, double interval) {
        super(w, h, BufferedImage.TYPE_INT_ARGB);
        this.grid = grid;
        this.product = product;
        this.fill = fill;
        this.contours = contours;
        this.interval = interval;
    }

    private static double nx(double lon) { return (lon + 180) / 360; }

    private static double ny(double lat) {
        double r = Math.toRadians(lat);
        return (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2;
    }

    BufferedImage render(int w, int h, double cx, double cy, double scale, boolean smooth, int line) {
        return render(w, h, cx, cy, scale, smooth, line, false);
    }

    BufferedImage render(int w, int h, double cx, double cy, double scale, boolean smooth, int line, boolean extend) {
        int[] colors = colors();

        double[] lons = new double[w];
        for (int x = 0; x < w; x++) lons[x] = (cx + (x + 0.5 - w / 2.0) / scale) * 360 - 180;
        Grib2.Rows rows = grid.rows(lons);

        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        int[] pixels = ((DataBufferInt) img.getRaster().getDataBuffer()).getData();
        int[] band = contours == null ? null : new int[w * h];
        int nx = grid.nx, ny = grid.ny;
        boolean global = grid.global();

        java.util.stream.IntStream fillRows = IntStream.range(0, h);
        if ((long) w * h > 1 << 18) fillRows = fillRows.parallel();
        fillRows.forEach(y -> {
            if (band != null) java.util.Arrays.fill(band, y * w, (y + 1) * w, Integer.MIN_VALUE);
            double my = cy + (y + 0.5 - h / 2.0) / scale;
            double lat = Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * my))));
            if (!extend && (lat < Models.SOUTH || lat > Models.NORTH)) return;
            double[] gx = ROW_SCRATCH.get()[0], gy = ROW_SCRATCH.get()[1];
            if (gx == null || gx.length < w) {
                gx = new double[w];
                gy = new double[w];
                double[][] scratch = ROW_SCRATCH.get();
                scratch[0] = gx;
                scratch[1] = gy;
            }
            rows.locate(lat, gx, gy);
            for (int x = 0; x < w; x++) {
                if (!extend && (lons[x] < Models.WEST || lons[x] > Models.EAST)) continue;
                double code = fill.at(gx[x], gy[x], nx, ny, global, smooth, extend);
                pixels[y * w + x] = colors[(int) (code + 0.5)];
                if (band == null) continue;
                double c = contours.at(gx[x], gy[x], nx, ny, global, true, extend);
                if (c >= 1) band[y * w + x] = (int) Math.floor(contours.value(c) / interval);
            }
        });

        if (band != null) {
            java.util.stream.IntStream contourRows = IntStream.range(0, h);
            if ((long) w * h > 1 << 18) contourRows = contourRows.parallel();
            contourRows.forEach(y -> {
                for (int x = 0; x < w; x++) {
                    int i = y * w + x, b = band[i];
                    if (b == Integer.MIN_VALUE) continue;
                    if ((x >= line && band[i - line] != Integer.MIN_VALUE && band[i - line] != b)
                            || (y >= line && band[i - line * w] != Integer.MIN_VALUE && band[i - line * w] != b)) {
                        pixels[i] = 0xFFFFFFFF;
                    }
                }
            });
        }
        return img;
    }
}
