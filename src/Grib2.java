import javax.imageio.ImageIO;
import java.awt.image.Raster;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.stream.IntStream;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

final class Grib2 {

    float[] values;
    int nx, ny;

    private boolean lambert;
    private double lat1, lon1, dLat, dLon;

    private double n, f, rho0, lov, x1, y1, dx, dy;
    private static final double R = 6_371_229;

    static Grib2 decode(byte[] msg, int field) throws IOException {
        try {
            return new Grib2().read(msg, field);
        } catch (IndexOutOfBoundsException | IllegalArgumentException | NegativeArraySizeException e) {
            throw new IOException("Truncated or damaged GRIB2 data", e);
        }
    }

    private Grib2 read(byte[] msg, int field) throws IOException {
        if (msg.length < 20 || msg[0] != 'G' || msg[1] != 'R' || msg[2] != 'I' || msg[3] != 'B' || msg[7] != 2) {
            throw new IOException("Not a GRIB2 message");
        }
        ByteBuffer b = ByteBuffer.wrap(msg);
        int scan = 0, seen = 0, repr = -1, bitmap = -1;
        for (int at = 16; at + 5 <= msg.length; ) {
            if (msg[at] == '7' && msg[at + 1] == '7' && msg[at + 2] == '7' && msg[at + 3] == '7') break;
            int length = b.getInt(at), section = msg[at + 4];
            if (length < 5) throw new IOException("Bad GRIB2 section");
            if (section == 3) scan = grid(b, at);
            else if (section == 5) repr = at;
            else if (section == 6) {
                int indicator = msg[at + 5] & 0xFF;
                if (indicator == 0) bitmap = at + 6;
                else if (indicator == 255) bitmap = -1;
                else if (indicator != 254) throw new IOException("Unsupported GRIB2 bitmap");
            } else if (section == 7 && seen++ == field) {
                unpack(b, repr, at, length, bitmap);
                orient(scan);
                return this;
            }
            at += length;
        }
        throw new IOException("GRIB2 field not found");
    }

    private static int s32(ByteBuffer b, int at) {
        int v = b.getInt(at);
        return v < 0 ? -(v & 0x7FFFFFFF) : v;
    }

    private static int s16(ByteBuffer b, int at) {
        int v = b.getShort(at);
        return v < 0 ? -(v & 0x7FFF) : v;
    }

    private int grid(ByteBuffer b, int at) throws IOException {
        int template = b.getShort(at + 12);
        nx = b.getInt(at + 30);
        ny = b.getInt(at + 34);
        if (template == 0) {
            lat1 = s32(b, at + 46) / 1e6;
            lon1 = s32(b, at + 50) / 1e6;
            dLon = b.getInt(at + 63) / 1e6;
            dLat = b.getInt(at + 67) / 1e6;
            return b.get(at + 71) & 0xFF;
        }
        if (template != 30) throw new IOException("Unsupported GRIB2 grid template 3." + template);
        lambert = true;
        double la1 = Math.toRadians(s32(b, at + 38) / 1e6), lo1 = s32(b, at + 42) / 1e6;
        lov = s32(b, at + 51) / 1e6;
        dx = b.getInt(at + 55) / 1000.0;
        dy = b.getInt(at + 59) / 1000.0;
        double p1 = Math.toRadians(s32(b, at + 65) / 1e6), p2 = Math.toRadians(s32(b, at + 69) / 1e6);
        n = Math.abs(p1 - p2) < 1e-9 ? Math.sin(p1)
                : Math.log(Math.cos(p1) / Math.cos(p2)) / Math.log(half(p2) / half(p1));
        f = Math.cos(p1) * Math.pow(half(p1), n) / n;
        rho0 = R * f / Math.pow(half(p1), n);
        double rho = R * f / Math.pow(half(la1), n), theta = n * Math.toRadians(wrap(lo1 - lov));
        x1 = rho * Math.sin(theta);
        y1 = rho0 - rho * Math.cos(theta);
        return b.get(at + 64) & 0xFF;
    }

    private static double half(double lat) { return Math.tan(Math.PI / 4 + lat / 2); }

    private static double wrap(double degrees) { return ((degrees % 360) + 540) % 360 - 180; }

    private void orient(int scan) throws IOException {
        if ((scan & 0x30) != 0) throw new IOException("Unsupported GRIB2 scanning mode " + scan);
        if ((scan & 0x80) != 0) throw new IOException("East-to-west GRIB2 grids are not supported");
        boolean northward = (scan & 0x40) != 0;
        if (lambert) { if (!northward) dy = -dy; }
        else if (!northward) dLat = -dLat;
    }

    float sample(double lat, double lon) {
        double x, y;
        if (lambert) {
            double rho = R * f / Math.pow(half(Math.toRadians(lat)), n);
            double theta = n * Math.toRadians(wrap(lon - lov));
            x = (rho * Math.sin(theta) - x1) / dx;
            y = (rho0 - rho * Math.cos(theta) - y1) / dy;
        } else {
            x = ((lon - lon1) % 360 + 360) % 360 / dLon;
            y = (lat - lat1) / dLat;
        }
        boolean global = global();
        if (x < 0 || y < 0 || y > ny - 1 || (!global && x > nx - 1)) return Float.NaN;
        int i = (int) x, j = (int) y;
        int i2 = global ? (i + 1) % nx : Math.min(i + 1, nx - 1), j2 = Math.min(j + 1, ny - 1);
        double fx = x - i, fy = y - j;
        double low = values[j * nx + i] * (1 - fx) + values[j * nx + i2] * fx;
        double high = values[j2 * nx + i] * (1 - fx) + values[j2 * nx + i2] * fx;
        double v = low * (1 - fy) + high * fy;

        return Double.isNaN(v) ? values[(fy < 0.5 ? j : j2) * nx + (fx < 0.5 ? i : i2)] : (float) v;
    }

    boolean global() { return !lambert && nx * dLon > 359.9; }

    Grib2 geometry() {
        Grib2 g = new Grib2();
        g.nx = nx; g.ny = ny; g.lambert = lambert;
        g.lat1 = lat1; g.lon1 = lon1; g.dLat = dLat; g.dLon = dLon;
        g.n = n; g.f = f; g.rho0 = rho0; g.lov = lov; g.x1 = x1; g.y1 = y1; g.dx = dx; g.dy = dy;
        return g;
    }

    Grib2 scaledGeometry(int stride) {
        Grib2 g = geometry();
        g.nx = (nx + stride - 1) / stride;
        g.ny = (ny + stride - 1) / stride;
        if (lambert) { g.dx *= stride; g.dy *= stride; }
        else { g.dLat *= stride; g.dLon *= stride; }
        return g;
    }

    interface Rows {
        void locate(double lat, double[] gx, double[] gy);
    }

    Rows rows(double[] lons) {
        int count = lons.length;
        if (!lambert) {
            double[] column = new double[count];
            for (int i = 0; i < count; i++) column[i] = ((lons[i] - lon1) % 360 + 360) % 360 / dLon;
            return (lat, gx, gy) -> {
                System.arraycopy(column, 0, gx, 0, count);
                Arrays.fill(gy, (lat - lat1) / dLat);
            };
        }
        double[] sin = new double[count], cos = new double[count];
        for (int i = 0; i < count; i++) {
            double theta = n * Math.toRadians(wrap(lons[i] - lov));
            sin[i] = Math.sin(theta);
            cos[i] = Math.cos(theta);
        }
        double invDx = 1 / dx, invDy = 1 / dy;
        return (lat, gx, gy) -> {
            double rho = R * f / Math.pow(half(Math.toRadians(lat)), n);
            for (int i = 0; i < count; i++) {
                gx[i] = (rho * sin[i] - x1) * invDx;
                gy[i] = (rho0 - rho * cos[i] - y1) * invDy;
            }
        };
    }

    private static final class Bits {
        private final byte[] data;
        private int pos;
        private long buf;
        private int count;

        Bits(byte[] data, int byteOffset) { this.data = data; pos = byteOffset; }

        private void ensure(int n) {
            while (count < n) {
                buf = (buf << 8) | (data[pos++] & 0xFFL);
                count += 8;
            }
        }

        long next(int n) {
            if (n == 0) return 0;
            ensure(n);
            long v = (buf >>> (count - n)) & ((1L << n) - 1);
            count -= n;
            return v;
        }

        void align() { count -= count & 7; }

        long signed(int count) {
            long sign = next(1), magnitude = next(count - 1);
            return sign == 0 ? magnitude : -magnitude;
        }
    }

    private void unpack(ByteBuffer b, int s5, int s7, int s7Length, int bitmap) throws IOException {
        if (s5 < 0 || nx <= 0 || ny <= 0) throw new IOException("Incomplete GRIB2 message");
        int points = b.getInt(s5 + 5), template = b.getShort(s5 + 9);
        float reference = b.getFloat(s5 + 11);
        double binary = Math.pow(2, s16(b, s5 + 15)), decimal = Math.pow(10, -s16(b, s5 + 17));
        int bits = b.get(s5 + 19) & 0xFF;
        byte[] data = b.array();

        if (template == 41 && bitmap < 0) {
            values = new float[nx * ny];
            if (points != values.length) throw new IOException("GRIB2 point count does not match grid");
            try {
                if (pngFloat(data, s7 + 5, s7Length - 5, values, reference, binary, decimal)) return;
            } catch (RuntimeException | DataFormatException ignored) {

            }
        }

        double[] x = new double[points];
        if (template == 0) {
            if (bits > 0) {
                Bits in = new Bits(data, s7 + 5);
                for (int i = 0; i < points; i++) x[i] = in.next(bits);
            }
        } else if (template == 2 || template == 3) {
            complex(b, s5, s7, bits, template == 3, x);
        } else if (template == 41) {
            png(data, s7 + 5, s7Length - 5, x);
        } else {
            throw new IOException("Unsupported GRIB2 packing 5." + template);
        }

        values = new float[nx * ny];
        if (bitmap < 0 && points != values.length) throw new IOException("GRIB2 point count does not match grid");
        for (int i = 0, k = 0; i < values.length; i++) {
            boolean present = bitmap < 0 || (data[bitmap + (i >> 3)] & (0x80 >> (i & 7))) != 0;
            values[i] = present ? (float) ((reference + x[k++] * binary) * decimal) : Float.NaN;
        }
    }

    private static void complex(ByteBuffer b, int s5, int s7, int bits, boolean differenced, double[] x)
            throws IOException {
        int missing = b.get(s5 + 22);
        int groups = b.getInt(s5 + 31);
        int widthReference = b.get(s5 + 35) & 0xFF, widthBits = b.get(s5 + 36) & 0xFF;
        int lengthReference = b.getInt(s5 + 37), increment = b.get(s5 + 41) & 0xFF;
        int lastLength = b.getInt(s5 + 42), lengthBits = b.get(s5 + 46) & 0xFF;
        Arrays.fill(x, Double.NaN);
        if (groups == 0) return;

        Bits in = new Bits(b.array(), s7 + 5);
        int order = 0;
        long first = 0, second = 0, minimum = 0;
        if (differenced) {
            order = b.get(s5 + 47);
            int size = 8 * (b.get(s5 + 48) & 0xFF);
            if (order < 1 || order > 2) throw new IOException("Unsupported GRIB2 differencing order " + order);
            if (size > 0) {
                first = in.signed(size);
                if (order == 2) second = in.signed(size);
                minimum = in.signed(size);
            }
        }
        long[] reference = new long[groups];
        int[] width = new int[groups], length = new int[groups];
        for (int g = 0; g < groups; g++) reference[g] = in.next(bits);
        in.align();
        for (int g = 0; g < groups; g++) width[g] = widthReference + (int) in.next(widthBits);
        in.align();
        for (int g = 0; g < groups; g++) length[g] = lengthReference + increment * (int) in.next(lengthBits);
        length[groups - 1] = lastLength;
        in.align();

        int i = 0;
        for (int g = 0; g < groups; g++) {
            int w = width[g];
            for (int k = 0; k < length[g]; k++, i++) {
                long raw = w == 0 ? 0 : in.next(w);
                long code = w == 0 ? reference[g] : raw;
                long top = (1L << (w == 0 ? bits : w)) - 1;
                boolean gap = (missing >= 1 && code == top) || (missing == 2 && code == top - 1);
                if (!gap) x[i] = reference[g] + raw;
            }
        }
        if (order == 0) return;

        double previous = 0, before = 0;
        int count = 0;
        for (i = 0; i < x.length; i++) {
            if (Double.isNaN(x[i])) continue;
            if (count == 0) x[i] = first;
            else if (count == 1 && order == 2) x[i] = second;
            else x[i] += minimum + (order == 1 ? previous : 2 * previous - before);
            before = previous;
            previous = x[i];
            count++;
        }
    }

    private static void png(byte[] data, int offset, int length, double[] x) throws IOException {
        if (length == 0) return;
        try {
            if (pngFast(data, offset, length, x)) return;
        } catch (RuntimeException | DataFormatException ignored) {

        }
        Raster r = ImageIO.read(new ByteArrayInputStream(data, offset, length)).getRaster();
        int w = r.getWidth(), bands = r.getNumBands(), depth = r.getSampleModel().getSampleSize(0);
        int[] pixels = new int[w * r.getHeight() * bands];
        r.getPixels(0, 0, w, r.getHeight(), pixels);
        for (int i = 0; i < x.length; i++) {
            long v = 0;
            int at = i * bands;
            for (int band = 0; band < bands; band++) v = (v << depth) | (pixels[at + band] & 0xFFFFFFFFL);
            x[i] = v;
        }
    }

    private static boolean pngFast(byte[] data, int offset, int length, double[] x)
            throws IOException, DataFormatException {
        int end = offset + length;
        if (length < 8 || (data[offset] & 0xFF) != 0x89 || data[offset + 1] != 'P'
                || data[offset + 2] != 'N' || data[offset + 3] != 'G') return false;
        int w = 0, h = 0, depth = 0, colorType = -1, interlace = 0;
        ByteArrayOutputStream idat = null;
        for (int at = offset + 8; at + 12 <= end; ) {
            int chunkLen = ByteBuffer.wrap(data, at, 4).getInt();
            if (chunkLen < 0 || at + 12 + chunkLen > end + 4) return false;
            String type = new String(data, at + 4, 4, java.nio.charset.StandardCharsets.US_ASCII);
            int body = at + 8;
            if ("IHDR".equals(type)) {
                w = ByteBuffer.wrap(data, body, 4).getInt();
                h = ByteBuffer.wrap(data, body + 4, 4).getInt();
                depth = data[body + 8] & 0xFF;
                colorType = data[body + 9] & 0xFF;
                interlace = data[body + 12] & 0xFF;
            } else if ("IDAT".equals(type)) {
                if (idat == null) idat = new ByteArrayOutputStream(Math.min(1 << 24, length));
                idat.write(data, body, chunkLen);
            } else if ("IEND".equals(type)) {
                break;
            }
            at = body + chunkLen + 4;
        }
        if (idat == null || w <= 0 || h <= 0 || interlace != 0) return false;
        int channels;
        switch (colorType) {
            case 0: case 3: channels = 1; break;
            case 2: channels = 3; break;
            case 4: channels = 2; break;
            case 6: channels = 4; break;
            default: return false;
        }
        if (depth != 1 && depth != 2 && depth != 4 && depth != 8 && depth != 16) return false;
        if (depth < 8 && channels != 1) return false;
        if ((long) w * h > x.length) return false;

        int bitsPerPixel = channels * depth;
        int rowBytes = (int) (((long) w * bitsPerPixel + 7) / 8);
        long expected = (long) h * (rowBytes + 1);
        if (expected > Integer.MAX_VALUE - 8) return false;
        byte[] raw = new byte[(int) expected];
        Inflater inf = new Inflater();
        try {
            inf.setInput(idat.toByteArray());
            int got = 0;
            while (got < raw.length && !inf.finished()) {
                int n = inf.inflate(raw, got, raw.length - got);
                if (n == 0) {
                    if (inf.needsInput() || inf.needsDictionary()) return false;
                    break;
                }
                got += n;
            }
            if (got < raw.length) return false;
        } finally {
            inf.end();
        }

        int bpp = Math.max(1, bitsPerPixel / 8);
        if (depth < 8) bpp = 1;
        byte[] prev = new byte[rowBytes];
        byte[] cur = new byte[rowBytes];
        int stride = rowBytes + 1;
        for (int row = 0; row < h; row++) {
            int src = row * stride + 1;
            int filter = raw[row * stride] & 0xFF;
            switch (filter) {
                case 0:
                    System.arraycopy(raw, src, cur, 0, rowBytes);
                    break;
                case 1:
                    for (int i = 0; i < rowBytes; i++) {
                        int left = i >= bpp ? cur[i - bpp] & 0xFF : 0;
                        cur[i] = (byte) ((raw[src + i] & 0xFF) + left);
                    }
                    break;
                case 2:
                    for (int i = 0; i < rowBytes; i++) cur[i] = (byte) ((raw[src + i] & 0xFF) + (prev[i] & 0xFF));
                    break;
                case 3:
                    for (int i = 0; i < rowBytes; i++) {
                        int left = i >= bpp ? cur[i - bpp] & 0xFF : 0;
                        int up = prev[i] & 0xFF;
                        cur[i] = (byte) ((raw[src + i] & 0xFF) + ((left + up) >> 1));
                    }
                    break;
                case 4:
                    for (int i = 0; i < rowBytes; i++) {
                        int left = i >= bpp ? cur[i - bpp] & 0xFF : 0;
                        int up = prev[i] & 0xFF;
                        int upLeft = i >= bpp ? prev[i - bpp] & 0xFF : 0;
                        cur[i] = (byte) ((raw[src + i] & 0xFF) + paeth(left, up, upLeft));
                    }
                    break;
                default:
                    return false;
            }
            int base = row * w;
            int limit = Math.min(w, x.length - base);
            if (depth == 16) {
                int bytesPerPixel = channels * 2;
                for (int p = 0; p < limit; p++) {
                    long v = 0;
                    int at = p * bytesPerPixel;
                    for (int b = 0; b < channels; b++) {
                        v = (v << 16) | (((cur[at + b * 2] & 0xFF) << 8) | (cur[at + b * 2 + 1] & 0xFF));
                    }
                    x[base + p] = v;
                }
            } else if (depth == 8) {
                for (int p = 0; p < limit; p++) {
                    long v = 0;
                    int at = p * channels;
                    for (int b = 0; b < channels; b++) v = (v << 8) | (cur[at + b] & 0xFF);
                    x[base + p] = v;
                }
            } else {
                int mask = (1 << depth) - 1;
                for (int p = 0; p < limit; p++) {
                    int bitPos = p * depth;
                    int shift = 8 - depth - (bitPos & 7);
                    x[base + p] = (cur[bitPos >> 3] >> shift) & mask;
                }
            }
            byte[] swap = prev; prev = cur; cur = swap;
        }
        return true;
    }

    private static final class PngRows {
        byte[] unf;
        int w, h, depth, channels, rowBytes;
    }

    private static PngRows pngUnfiltered(byte[] data, int offset, int length)
            throws IOException, DataFormatException {
        int end = offset + length;
        if (length < 33 || (data[offset] & 0xFF) != 0x89 || data[offset + 1] != 'P'
                || data[offset + 2] != 'N' || data[offset + 3] != 'G') return null;
        int w = 0, h = 0, depth = 0, colorType = -1, interlace = 0;
        ByteArrayOutputStream idat = null;
        for (int at = offset + 8; at + 12 <= end; ) {
            int chunkLen = ByteBuffer.wrap(data, at, 4).getInt();
            if (chunkLen < 0 || at + 12 + chunkLen > end + 4) return null;
            String type = new String(data, at + 4, 4, java.nio.charset.StandardCharsets.US_ASCII);
            int body = at + 8;
            if ("IHDR".equals(type)) {
                w = ByteBuffer.wrap(data, body, 4).getInt();
                h = ByteBuffer.wrap(data, body + 4, 4).getInt();
                depth = data[body + 8] & 0xFF;
                colorType = data[body + 9] & 0xFF;
                interlace = data[body + 12] & 0xFF;
            } else if ("IDAT".equals(type)) {
                if (idat == null) idat = new ByteArrayOutputStream(Math.min(1 << 24, length));
                idat.write(data, body, chunkLen);
            } else if ("IEND".equals(type)) {
                break;
            }
            at = body + chunkLen + 4;
        }
        if (idat == null || w <= 0 || h <= 0 || interlace != 0) return null;
        int channels;
        switch (colorType) {
            case 0: case 3: channels = 1; break;
            case 2: channels = 3; break;
            case 4: channels = 2; break;
            case 6: channels = 4; break;
            default: return null;
        }
        if (depth != 1 && depth != 2 && depth != 4 && depth != 8 && depth != 16) return null;
        if (depth < 8 && channels != 1) return null;
        int bitsPerPixel = channels * depth;
        int rowBytes = (int) (((long) w * bitsPerPixel + 7) / 8);
        long expected = (long) h * (rowBytes + 1);
        if (expected > Integer.MAX_VALUE - 8 || (long) h * rowBytes > Integer.MAX_VALUE - 8) return null;
        byte[] raw = new byte[(int) expected];
        Inflater inf = new Inflater();
        try {
            inf.setInput(idat.toByteArray());
            int got = 0;
            while (got < raw.length && !inf.finished()) {
                int n = inf.inflate(raw, got, raw.length - got);
                if (n == 0) {
                    if (inf.needsInput() || inf.needsDictionary()) return null;
                    break;
                }
                got += n;
            }
            if (got < raw.length) return null;
        } finally {
            inf.end();
        }
        PngRows out = new PngRows();
        out.w = w; out.h = h; out.depth = depth; out.channels = channels; out.rowBytes = rowBytes;
        out.unf = new byte[h * rowBytes];
        int bpp = depth < 8 ? 1 : Math.max(1, bitsPerPixel / 8);
        int stride = rowBytes + 1;
        for (int row = 0; row < h; row++) {
            int src = row * stride + 1;
            int dst = row * rowBytes;
            int upBase = dst - rowBytes;
            boolean hasUp = row > 0;
            switch (raw[row * stride] & 0xFF) {
                case 0:
                    System.arraycopy(raw, src, out.unf, dst, rowBytes);
                    break;
                case 1:
                    for (int i = 0; i < rowBytes; i++) {
                        int left = i >= bpp ? out.unf[dst + i - bpp] & 0xFF : 0;
                        out.unf[dst + i] = (byte) ((raw[src + i] & 0xFF) + left);
                    }
                    break;
                case 2:
                    for (int i = 0; i < rowBytes; i++) {
                        int up = hasUp ? out.unf[upBase + i] & 0xFF : 0;
                        out.unf[dst + i] = (byte) ((raw[src + i] & 0xFF) + up);
                    }
                    break;
                case 3:
                    for (int i = 0; i < rowBytes; i++) {
                        int left = i >= bpp ? out.unf[dst + i - bpp] & 0xFF : 0;
                        int up = hasUp ? out.unf[upBase + i] & 0xFF : 0;
                        out.unf[dst + i] = (byte) ((raw[src + i] & 0xFF) + ((left + up) >> 1));
                    }
                    break;
                case 4:
                    for (int i = 0; i < rowBytes; i++) {
                        int left = i >= bpp ? out.unf[dst + i - bpp] & 0xFF : 0;
                        int up = hasUp ? out.unf[upBase + i] & 0xFF : 0;
                        int upLeft = hasUp && i >= bpp ? out.unf[upBase + i - bpp] & 0xFF : 0;
                        out.unf[dst + i] = (byte) ((raw[src + i] & 0xFF) + paeth(left, up, upLeft));
                    }
                    break;
                default:
                    return null;
            }
        }
        return out;
    }

    private static boolean pngFloat(byte[] data, int offset, int length, float[] values,
                                    double reference, double binary, double decimal)
            throws IOException, DataFormatException {
        if (length == 0) {
            Arrays.fill(values, (float) (reference * decimal));
            return true;
        }
        PngRows img = pngUnfiltered(data, offset, length);
        if (img == null || (long) img.w * img.h != values.length) return false;
        byte[] unf = img.unf;
        int w = img.w, rowBytes = img.rowBytes, channels = img.channels, depth = img.depth;
        IntStream.range(0, img.h).parallel().forEach(row -> {
            int base = row * w;
            int rowAt = row * rowBytes;
            if (depth == 16 && channels == 1) {
                for (int p = 0; p < w; p++) {
                    int at = rowAt + p * 2;
                    int code = ((unf[at] & 0xFF) << 8) | (unf[at + 1] & 0xFF);
                    values[base + p] = (float) ((reference + code * binary) * decimal);
                }
            } else if (depth == 16) {
                int bppx = channels * 2;
                for (int p = 0; p < w; p++) {
                    long v = 0;
                    int at = rowAt + p * bppx;
                    for (int b = 0; b < channels; b++)
                        v = (v << 16) | (((unf[at + b * 2] & 0xFF) << 8) | (unf[at + b * 2 + 1] & 0xFF));
                    values[base + p] = (float) ((reference + v * binary) * decimal);
                }
            } else if (depth == 8) {
                for (int p = 0; p < w; p++) {
                    long v = 0;
                    int at = rowAt + p * channels;
                    for (int b = 0; b < channels; b++) v = (v << 8) | (unf[at + b] & 0xFF);
                    values[base + p] = (float) ((reference + v * binary) * decimal);
                }
            } else {
                int mask = (1 << depth) - 1;
                for (int p = 0; p < w; p++) {
                    int bitPos = p * depth;
                    int shift = 8 - depth - (bitPos & 7);
                    int code = (unf[rowAt + (bitPos >> 3)] >> shift) & mask;
                    values[base + p] = (float) ((reference + code * binary) * decimal);
                }
            }
        });
        return true;
    }

    private static int paeth(int left, int up, int upLeft) {
        int p = left + up - upLeft;
        int pa = Math.abs(p - left), pb = Math.abs(p - up), pc = Math.abs(p - upLeft);
        if (pa <= pb && pa <= pc) return left;
        if (pb <= pc) return up;
        return upLeft;
    }
}
