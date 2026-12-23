import ucar.ma2.Array;
import ucar.nc2.Attribute;
import ucar.nc2.NetcdfFile;
import ucar.nc2.NetcdfFiles;
import ucar.nc2.Variable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

final class GoesReader {

    private GoesReader() {}

    private static final ExecutorService BANDS = Executors.newFixedThreadPool(
            Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors())), r -> {
                Thread t = new Thread(r, "goes-bands");
                t.setDaemon(true);
                return t;
            });

    static GoesGrid read(byte[] file) throws IOException {
        double dx, dy, scale, offset, height, major, minor, lon0;
        int nx, ny, fill;
        try (NetcdfFile nc = NetcdfFiles.openInMemory("goes.nc", file)) {
            Variable cmi = need(nc, "CMI"), xv = need(nc, "x"), yv = need(nc, "y");
            Variable proj = need(nc, "goes_imager_projection");

            double[] xs = scaled(xv), ys = scaled(yv);
            nx = xs.length; ny = ys.length;
            if (nx < 2 || ny < 2) throw new IOException("GOES file has an empty grid");
            dx = (xs[nx - 1] - xs[0]) / (nx - 1);
            dy = (ys[ny - 1] - ys[0]) / (ny - 1);
            scale = number(cmi, "scale_factor", 1);
            offset = number(cmi, "add_offset", 0);
            height = number(proj, "perspective_point_height", 35786023.0);
            major = number(proj, "semi_major_axis", 6378137.0);
            minor = number(proj, "semi_minor_axis", 6356752.31414);
            lon0 = number(proj, "longitude_of_projection_origin", -75.0);

            fill = 65535;
            Attribute f = cmi.findAttribute("_FillValue");
            if (f != null && f.getNumericValue() != null) fill = f.getNumericValue().intValue() & 0xFFFF;

            int[] shape = cmi.getShape();
            if (shape == null || shape.length < 2 || shape[0] != ny || shape[1] != nx) {
                throw new IOException("GOES file CMI does not match its x/y axes");
            }
            if ((long) nx * ny <= 4_000_000L) {
                Array a = cmi.read();
                if (a.getSize() != (long) nx * ny) throw new IOException("GOES file CMI does not match its x/y axes");
                return new GoesGrid(nx, ny, xs[0], ys[0], dx, dy, scale, offset,
                        fill, codes(a), height, major, minor, lon0);
            }

            double x0 = xs[0], y0 = ys[0];
            short[] raw = readBands(file, nx, ny);
            return new GoesGrid(nx, ny, x0, y0, dx, dy, scale, offset,
                    fill, raw, height, major, minor, lon0);
        }
    }

    private static short[] readBands(byte[] file, int nx, int ny) throws IOException {
        short[] raw = new short[nx * ny];
        int threads = Math.min(4, Math.max(1, Runtime.getRuntime().availableProcessors()));
        int bandRows = (ny + threads - 1) / threads;
        List<Future<?>> futures = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            final int r0 = t * bandRows;
            final int rows = Math.min(bandRows, ny - r0);
            if (rows <= 0) break;
            futures.add(BANDS.submit(() -> {
                try (NetcdfFile nc = NetcdfFiles.openInMemory("goes.nc", file)) {
                    Variable v = need(nc, "CMI");
                    Array a = v.read(new int[]{r0, 0}, new int[]{rows, nx});
                    short[] band = codes(a);
                    if (band.length != rows * nx) throw new IOException("GOES band size mismatch");
                    System.arraycopy(band, 0, raw, r0 * nx, band.length);
                }
                return null;
            }));
        }
        for (Future<?> f : futures) {
            try {
                f.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("GOES read interrupted", e);
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof IOException) throw (IOException) cause;
                throw new IOException("GOES band read failed", cause);
            }
        }
        return raw;
    }

    private static Variable need(NetcdfFile nc, String name) throws IOException {
        Variable v = nc.findVariable(name);
        if (v == null) throw new IOException("GOES file has no variable " + name);
        return v;
    }

    private static double number(Variable v, String attribute, double fallback) {
        Attribute a = v.findAttribute(attribute);
        return a == null || a.getNumericValue() == null ? fallback : a.getNumericValue().doubleValue();
    }

    private static double[] scaled(Variable v) throws IOException {
        Array a = v.read();
        double scale = number(v, "scale_factor", 1), offset = number(v, "add_offset", 0);
        double[] out = new double[(int) a.getSize()];
        for (int i = 0; i < out.length; i++) out[i] = a.getDouble(i) * scale + offset;
        return out;
    }

    private static short[] codes(Array a) throws IOException {
        Object data = a.get1DJavaArray(a.getDataType());
        if (data instanceof short[]) return (short[]) data;
        if (data instanceof int[]) {
            int[] in = (int[]) data;
            short[] out = new short[in.length];
            for (int i = 0; i < in.length; i++) out[i] = (short) in[i];
            return out;
        }
        throw new IOException("Unexpected CMI storage " + data.getClass().getSimpleName());
    }
}
