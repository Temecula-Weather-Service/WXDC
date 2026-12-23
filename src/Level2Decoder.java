import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.GZIPInputStream;

public final class Level2Decoder {

    private final RadarSweep.Kind want;
    private final int tilt;

    private final List<Double> angles = new ArrayList<>();
    private int lastElevationNumber = -1;
    private boolean collecting, done;

    private final RadarSweep out = new RadarSweep();
    private float[] azA = new float[1024], azW = new float[1024];
    private int azCount;
    private final List<char[]> rows = new ArrayList<>();
    private double scale, offset;
    private int wordSize = 8;
    private final byte want0, want1, want2;

    private static final Map<String, float[]> LUT_CACHE = new ConcurrentHashMap<>();

    private Level2Decoder(RadarSweep.Kind want, int tilt) {
        this.want = want;
        this.tilt = tilt;
        out.kind = want;
        String name = momentName(want);
        want0 = (byte) name.charAt(0);
        want1 = (byte) name.charAt(1);
        want2 = (byte) name.charAt(2);
    }

    public static RadarSweep decode(byte[] file, RadarSweep.Kind want, int tilt) throws IOException {
        if (file.length > 2 && file[0] == 0x1f && file[1] == (byte) 0x8b) {
            file = new GZIPInputStream(new ByteArrayInputStream(file)).readAllBytes();
        }
        if (file.length < 32) throw new IOException("File too short to be Level II");
        String head = new String(file, 0, 4, StandardCharsets.US_ASCII);
        if (!head.equals("AR2V") && !head.equals("ARCH")) throw new IOException("Not a Level II file");

        Level2Decoder d = new Level2Decoder(want, tilt);
        d.out.site = new String(file, 20, 4, StandardCharsets.US_ASCII).trim();

        if (file[28] == 'B' && file[29] == 'Z') {
            int pos = 24;
            while (pos + 4 < file.length && !d.done) {
                int size = Math.abs(ByteBuffer.wrap(file, pos, 4).getInt());
                pos += 4;
                if (size <= 0 || size > file.length - pos) break;
                byte[] record = BZip2.decompress(file, pos, size);
                d.messages(record, 0);
                pos += size;
            }
        } else {
            d.messages(file, 24);
        }
        return d.finish();
    }

    private void messages(byte[] data, int pos) {
        ByteBuffer b = ByteBuffer.wrap(data);
        while (pos + 28 <= data.length && !done) {
            int header = pos + 12;
            int size = b.getShort(header) & 0xFFFF;
            int type = b.get(header + 3) & 0xFF;
            int body = header + 16;
            if (type == 31) {
                int next = header + size * 2;
                if (next > data.length || size < 8) break;
                message31(b, body);
                pos = next;
            } else {
                if (type == 1 && pos + 2432 <= data.length) message1(b, body);
                pos += 2432;
            }
        }
    }

    private void message31(ByteBuffer b, int start) {
        Instant time = julian(b.getShort(start + 8) & 0xFFFF, b.getInt(start + 4));
        float azimuth = b.getFloat(start + 12);
        float width = b.get(start + 20) == 1 ? 0.5f : 1.0f;
        int elevationNumber = b.get(start + 22) & 0xFF;
        float elevation = b.getFloat(start + 24);
        int blocks = b.getShort(start + 30) & 0xFFFF;

        int moment = -1, radial = -1;
        double nyquist = Double.NaN;
        for (int i = 0; i < blocks; i++) {
            int p = start + b.getInt(start + 32 + 4 * i);
            if (p <= start || p + 8 > b.limit()) continue;
            byte c1 = b.get(p + 1), c2 = b.get(p + 2), c3 = b.get(p + 3);
            if (c1 == 'V' && c2 == 'O' && c3 == 'L') {
                out.latitude = b.getFloat(p + 8);
                out.longitude = b.getFloat(p + 12);
            } else if (c1 == 'R' && c2 == 'A' && c3 == 'D') {
                radial = p;
            } else if (c1 == want0 && c2 == want1 && c3 == want2) {
                moment = p;
            }
        }
        if (radial >= 0) nyquist = b.getShort(radial + 16) / 100.0;
        if (!select(elevationNumber, elevation, moment >= 0) || moment < 0) return;

        int gates = b.getShort(moment + 8) & 0xFFFF;
        out.firstGate = b.getShort(moment + 10);
        out.gateSpacing = b.getShort(moment + 12);
        wordSize = b.get(moment + 19) & 0xFF;
        scale = b.getFloat(moment + 20);
        offset = b.getFloat(moment + 24);
        char[] row = new char[gates];
        int data = moment + 28;
        byte[] raw = b.array();
        int off = b.arrayOffset();
        if (wordSize == 16) {
            for (int g = 0; g < gates; g++) {
                int p = off + data + 2 * g;
                row[g] = (char) (((raw[p] & 0xFF) << 8) | (raw[p + 1] & 0xFF));
            }
        } else {
            int p = off + data;
            for (int g = 0; g < gates; g++) row[g] = (char) (raw[p + g] & 0xFF);
        }
        add(azimuth, width, elevation, time, nyquist, row);
    }

    private void message1(ByteBuffer b, int start) {
        Instant time = julian(b.getShort(start + 4) & 0xFFFF, b.getInt(start));
        float azimuth = (b.getShort(start + 8) & 0xFFFF) * (180f / 32768f);
        float elevation = (b.getShort(start + 14) & 0xFFFF) * (180f / 32768f);
        int elevationNumber = b.getShort(start + 16) & 0xFFFF;

        boolean reflectivity = want == RadarSweep.Kind.REFLECTIVITY;
        if (!reflectivity && want != RadarSweep.Kind.VELOCITY && want != RadarSweep.Kind.SPECTRUM_WIDTH) return;
        int gates = b.getShort(start + (reflectivity ? 26 : 28)) & 0xFFFF;
        int pointer = b.getShort(start + (reflectivity ? 36 : want == RadarSweep.Kind.VELOCITY ? 38 : 40)) & 0xFFFF;
        boolean present = gates > 0 && pointer > 0 && start + pointer + gates <= b.limit();
        if (!select(elevationNumber, elevation, present) || !present) return;

        out.firstGate = b.getShort(start + (reflectivity ? 18 : 20));
        out.gateSpacing = b.getShort(start + (reflectivity ? 22 : 24)) & 0xFFFF;
        wordSize = 8;
        if (reflectivity) { scale = 2; offset = 66; }
        else if (want == RadarSweep.Kind.VELOCITY) { scale = b.getShort(start + 42) == 4 ? 1 : 2; offset = 129; }
        else { scale = 2; offset = 129; }
        double nyquist = b.getShort(start + 60) / 100.0;
        char[] row = new char[gates];
        byte[] raw = b.array();
        int off = b.arrayOffset();
        int p = off + start + pointer;
        for (int g = 0; g < gates; g++) row[g] = (char) (raw[p + g] & 0xFF);
        add(azimuth, 1.0f, elevation, time, nyquist, row);
    }

    private boolean select(int elevationNumber, float elevation, boolean hasMoment) {
        if (elevationNumber != lastElevationNumber) {
            if (collecting) { done = true; return false; }
            if (!hasMoment) return false;
            lastElevationNumber = elevationNumber;

            boolean seen = false;
            for (double a : angles) if (Math.abs(a - elevation) < 0.25) seen = true;
            if (!seen) {
                angles.add((double) elevation);
                collecting = angles.size() - 1 == tilt;
            }
        }
        return collecting;
    }

    private void add(float azimuth, float width, float elevation, Instant time, double nyquist, char[] row) {
        if (rows.isEmpty()) {
            out.elevation = elevation;
            out.time = time;
            out.nyquist = nyquist;
        }
        if (azCount == azA.length) {
            azA = Arrays.copyOf(azA, azA.length * 2);
            azW = Arrays.copyOf(azW, azW.length * 2);
        }
        azA[azCount] = azimuth;
        azW[azCount] = width;
        azCount++;
        rows.add(row);
    }

    private RadarSweep finish() throws IOException {
        if (rows.isEmpty()) {
            throw new IOException("This volume has no " + momentName(want) + " data at tilt " + (tilt + 1));
        }
        int n = rows.size();
        out.azimuth = Arrays.copyOf(azA, n);
        out.width = Arrays.copyOf(azW, n);
        out.levels = rows.toArray(new char[0][]);
        float toKnots = want == RadarSweep.Kind.VELOCITY || want == RadarSweep.Kind.SPECTRUM_WIDTH ? 1.943844f : 1f;
        String key = wordSize + "|" + scale + "|" + offset + "|" + toKnots;
        out.lut = LUT_CACHE.computeIfAbsent(key, k -> {
            float[] lut = new float[1 << wordSize];
            lut[0] = Float.NaN;
            lut[1] = RadarSweep.RANGE_FOLDED;
            for (int i = 2; i < lut.length; i++) lut[i] = (float) ((i - offset) / scale) * toKnots;
            return lut;
        });
        return out;
    }

    private static String momentName(RadarSweep.Kind k) {
        switch (k) {
            case REFLECTIVITY: return "REF";
            case VELOCITY: return "VEL";
            case SPECTRUM_WIDTH: return "SW ";
            case ZDR: return "ZDR";
            case CC: return "RHO";
            case PHI: return "PHI";
            default: return "---";
        }
    }

    private static Instant julian(int day, int millis) {
        return Instant.ofEpochMilli((day - 1L) * 86_400_000L + millis);
    }
}
