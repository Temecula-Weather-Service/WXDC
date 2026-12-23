import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

public final class Level3Decoder1 {

    private Level3Decoder1() {}

    public static RadarSweep decode(byte[] file) throws IOException {
        try {
            return parse(inflateNoaaport(file));
        } catch (IndexOutOfBoundsException | IllegalArgumentException e) {
            throw new IOException("Truncated or unsupported Level III file", e);
        }
    }

    private static byte[] inflateNoaaport(byte[] file) throws IOException {
        int start = -1;
        for (int i = 0; i < Math.min(80, file.length - 1); i++) {
            if (file[i] == 0x78 && (file[i + 1] == (byte) 0xDA || file[i + 1] == (byte) 0x9C)) { start = i; break; }
        }
        if (start < 0) return file;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int pos = start;
        try {
            while (pos + 1 < file.length && file[pos] == 0x78) {
                Inflater inf = new Inflater();
                inf.setInput(file, pos, file.length - pos);
                while (!inf.finished()) {
                    int n = inf.inflate(buf);
                    if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break;
                    out.write(buf, 0, n);
                }
                pos = file.length - inf.getRemaining();
                inf.end();
            }
        } catch (DataFormatException e) {
            throw new IOException("Bad zlib data in Level III file", e);
        }
        return out.toByteArray();
    }

    private static RadarSweep parse(byte[] file) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(file);

        int m = -1;
        for (int i = 0; i + 120 < Math.min(file.length, 300); i++) {
            if (b.getShort(i + 18) != -1) continue;
            int code = b.getShort(i);
            if (code > 15 && code < 300 && code == b.getShort(i + 30)) { m = i; break; }
        }
        if (m < 0) throw new IOException("No Level III message found");

        int code = b.getShort(m);
        int p = m + 18;
        RadarSweep s = new RadarSweep();
        s.latitude = b.getInt(p + 2) / 1000.0;
        s.longitude = b.getInt(p + 6) / 1000.0;
        int volumeDay = b.getShort(p + 22) & 0xFFFF;
        int volumeSecond = b.getInt(p + 24);
        s.time = Instant.ofEpochSecond((volumeDay - 1L) * 86400 + volumeSecond);
        s.elevation = b.getShort(p + 40) / 10.0;
        int[] t = new int[16];
        for (int i = 0; i < 16; i++) t[i] = b.getShort(p + 42 + 2 * i) & 0xFFFF;
        boolean compressed = b.getShort(p + 82) == 1;
        int symbology = b.getInt(p + 90) * 2;

        configure(s, code, t);

        byte[] body = file;
        int sym = m + symbology;
        if (symbology <= 0 || sym + 16 > file.length) throw new IOException("Product has no radial data");
        if (compressed && file[sym] == 'B' && file[sym + 1] == 'Z') {
            body = BZip2.decompress(file, sym, file.length - sym);
            sym = 0;
        }
        ByteBuffer d = ByteBuffer.wrap(body);
        if (d.getShort(sym) != -1 || d.getShort(sym + 2) != 1) throw new IOException("Bad symbology block");
        int packet = sym + 16;

        int packetCode = d.getShort(packet) & 0xFFFF;
        if (packetCode != 0xAF1F && packetCode != 16) {
            throw new IOException("Unsupported Level III packet " + packetCode + " (product " + code + ")");
        }
        int firstBin = d.getShort(packet + 2);
        int bins = d.getShort(packet + 4) & 0xFFFF;
        int radials = d.getShort(packet + 12) & 0xFFFF;
        s.firstGate = (firstBin + 0.5) * s.gateSpacing;
        s.azimuth = new float[radials];
        s.width = new float[radials];
        s.levels = new char[radials][];

        int at = packet + 14;
        for (int r = 0; r < radials; r++) {
            int count = d.getShort(at) & 0xFFFF;
            float startAngle = d.getShort(at + 2) / 10f, delta = d.getShort(at + 4) / 10f;
            at += 6;
            s.azimuth[r] = (startAngle + delta / 2) % 360;
            s.width[r] = delta;
            char[] row = new char[bins];
            if (packetCode == 16) {
                for (int g = 0; g < Math.min(count, bins); g++) row[g] = (char) (body[at + g] & 0xFF);
                at += count + (count & 1);
            } else {
                int g = 0;
                for (int i = 0; i < count * 2; i++) {
                    int v = body[at + i] & 0xFF;
                    int run = Math.min(v >> 4, bins - g);
                    char val = (char) (v & 15);
                    if (run == 1) row[g++] = val;
                    else { Arrays.fill(row, g, g + run, val); g += run; }
                }
                at += count * 2;
            }
            s.levels[r] = row;
        }
        return s;
    }

    private static final Map<String, float[]> LUT_CACHE = new ConcurrentHashMap<>();

    private static final float[] HYDRO_LUT = buildHydroLut();

    private static float[] buildHydroLut() {
        float[] lut = new float[256];
        Arrays.fill(lut, Float.NaN);
        for (int i = 10; i < 150; i++) lut[i] = i / 10;
        lut[150] = RadarSweep.RANGE_FOLDED;
        return lut;
    }

    private static float[] cachedLut(int code, int[] t, Supplier<float[]> build) {
        return LUT_CACHE.computeIfAbsent(code + Arrays.toString(t), k -> build.get());
    }

    private static void configure(RadarSweep s, int code, int[] t) throws IOException {
        switch (code) {
            case 19: rle(s, RadarSweep.Kind.REFLECTIVITY, 1000, t, code); break;
            case 20: rle(s, RadarSweep.Kind.REFLECTIVITY, 2000, t, code); break;
            case 27: rle(s, RadarSweep.Kind.VELOCITY, 1000, t, code); break;
            case 56: rle(s, RadarSweep.Kind.VELOCITY, 1000, t, code); break;
            case 94: minStep(s, RadarSweep.Kind.REFLECTIVITY, 1000, t, 1f, code); break;
            case 153: minStep(s, RadarSweep.Kind.REFLECTIVITY, 250, t, 1f, code); break;
            case 99: case 154: minStep(s, RadarSweep.Kind.VELOCITY, 250, t, 1.943844f, code); break;
            case 159: scaled(s, RadarSweep.Kind.ZDR, t, code); break;
            case 161: scaled(s, RadarSweep.Kind.CC, t, code); break;
            case 163: scaled(s, RadarSweep.Kind.KDP, t, code); break;
            case 165:
                s.kind = RadarSweep.Kind.HYDROMETEOR;
                s.gateSpacing = 250;
                s.lut = HYDRO_LUT;
                break;
            default:
                throw new IOException("Level III product " + code + " is not supported yet");
        }
    }

    private static void minStep(RadarSweep s, RadarSweep.Kind kind, int spacing, int[] t, float toUnits, int code) {
        s.kind = kind;
        s.gateSpacing = spacing;
        s.lut = cachedLut(code, t, () -> {
            float[] lut = new float[256];
            Arrays.fill(lut, Float.NaN);
            lut[1] = RadarSweep.RANGE_FOLDED;
            float min = (short) t[0] / 10f, step = t[1] / 10f;
            for (int i = 0; i < Math.min(t[2], 254); i++) lut[i + 2] = (min + i * step) * toUnits;
            return lut;
        });
    }

    private static void scaled(RadarSweep s, RadarSweep.Kind kind, int[] t, int code) {
        s.kind = kind;
        s.gateSpacing = 250;
        s.lut = cachedLut(code, t, () -> {
            float scale = Float.intBitsToFloat((t[0] << 16) | t[1]);
            float offset = Float.intBitsToFloat((t[2] << 16) | t[3]);
            int max = t[5], leading = t[6], trailing = t[7];
            float[] lut = new float[Math.max(256, max + 1)];
            Arrays.fill(lut, Float.NaN);
            if (leading > 1) lut[1] = RadarSweep.RANGE_FOLDED;
            for (int i = leading; i <= max - trailing; i++) lut[i] = (i - offset) / scale;
            return lut;
        });
    }

    private static void rle(RadarSweep s, RadarSweep.Kind kind, int spacing, int[] t, int code) {
        s.kind = kind;
        s.gateSpacing = spacing;
        s.lut = cachedLut(code, t, () -> {
            float[] lut = new float[16];
            for (int i = 0; i < 16; i++) {
                int flags = t[i] >> 8, value = t[i] & 0xFF;
                float v = value;
                if ((flags & 0x80) != 0) {
                    v = value == 3 ? RadarSweep.RANGE_FOLDED : Float.NaN;
                } else {
                    if ((flags & 0x40) != 0) v *= 0.01f;
                    else if ((flags & 0x20) != 0) v *= 0.05f;
                    else if ((flags & 0x10) != 0) v *= 0.1f;
                    if ((flags & 0x01) != 0) v = -v;
                }
                lut[i] = v;
            }
            return lut;
        });
    }
}
