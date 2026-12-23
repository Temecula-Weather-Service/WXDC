import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class Packets {
    private Packets() {}

    static String ascii(ByteBuffer b, int n) {
        byte[] s = new byte[n];
        b.get(s);
        return new String(s, StandardCharsets.ISO_8859_1);
    }

    private static int u16(ByteBuffer b) { return b.getShort() & 0xffff; }

    private static Map<String, Object> map(int code) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("packet", code);
        return m;
    }

    static List<Map<String, Object>> readAll(Level3Product p, ByteBuffer b, int end, boolean sym, int layer) {
        List<Map<String, Object>> out = new ArrayList<>();
        double scale = sym ? 0.25 : 1;
        end = Math.min(end, b.limit());
        while (b.position() + 2 <= end) {
            int code = u16(b);
            if (code == 0xAF1F) p.grids.add(radial(b, layer, true));
            else if (code == 16) p.grids.add(radial(b, layer, false));
            else if (code == 0xBA07 || code == 0xBA0F) p.grids.add(raster(b, layer));
            else if (code == 17 || code == 18) p.grids.add(precip(b, layer, code));
            else {
                Map<String, Object> m = one(p, b, code, scale, sym);
                if (m == null) break;
                out.add(m);
            }
        }
        return out;
    }

    private static Level3Product.Grid radial(ByteBuffer b, int layer, boolean rle) {
        Level3Product.Grid g = new Level3Product.Grid();
        g.type = "radial";
        g.packet = rle ? 0xAF1F : 16;
        g.layer = layer;
        g.firstBin = u16(b);
        int bins = u16(b);
        g.iCenter = b.getShort() * 0.25;
        g.jCenter = b.getShort() * 0.25;
        g.rangeScale = b.getShort() / 1000.0;
        int n = u16(b);
        g.levels = new char[n][];
        g.startAzimuth = new double[n];
        g.deltaAzimuth = new double[n];
        for (int r = 0; r < n; r++) {
            int len = u16(b) * (rle ? 2 : 1);
            g.startAzimuth[r] = b.getShort() / 10.0;
            g.deltaAzimuth[r] = b.getShort() / 10.0;
            byte[] raw = new byte[len];
            b.get(raw);
            if (rle) {
                g.levels[r] = runLength(raw);
            } else {
                g.levels[r] = new char[Math.min(len, bins)];
                for (int i = 0; i < g.levels[r].length; i++) g.levels[r][i] = (char) (raw[i] & 255);
            }
        }
        return g;
    }

    private static char[] runLength(byte[] raw) {
        int n = 0;
        for (byte x : raw) n += (x & 255) >> 4;
        char[] out = new char[n];
        int i = 0;
        for (byte x : raw)
            for (int k = (x & 255) >> 4; k > 0; k--) out[i++] = (char) (x & 15);
        return out;
    }

    private static Level3Product.Grid raster(ByteBuffer b, int layer) {
        Level3Product.Grid g = new Level3Product.Grid();
        g.type = "raster";
        g.layer = layer;
        b.getInt();
        g.startI = b.getShort();
        g.startJ = b.getShort();
        g.cellI = b.getShort();
        b.getShort();
        g.cellJ = b.getShort();
        b.getShort();
        int rows = u16(b);
        b.getShort();
        g.levels = new char[rows][];
        for (int r = 0; r < rows; r++) {
            byte[] raw = new byte[u16(b)];
            b.get(raw);
            g.levels[r] = runLength(raw);
        }
        return g;
    }

    private static Level3Product.Grid precip(ByteBuffer b, int layer, int code) {
        Level3Product.Grid g = new Level3Product.Grid();
        g.type = "precip";
        g.layer = layer;
        b.getShort();
        b.getShort();
        u16(b);
        int rows = u16(b);
        g.levels = new char[rows][];
        for (int r = 0; r < rows; r++) {
            byte[] raw = new byte[u16(b)];
            b.get(raw);
            if (code == 18) {
                g.levels[r] = runLength(raw);
                continue;
            }
            int n = 0;
            for (int i = 0; i + 1 < raw.length; i += 2) n += raw[i] & 255;
            g.levels[r] = new char[n];
            for (int i = 0, k = 0; i + 1 < raw.length; i += 2)
                for (int j = raw[i] & 255; j > 0; j--) g.levels[r][k++] = (char) (raw[i + 1] & 255);
        }
        return g;
    }

    private static List<double[]> points(ByteBuffer b, int end, int size, double scale) {
        List<double[]> out = new ArrayList<>();
        while (b.position() + size * 2 <= end) {
            double[] v = new double[size];
            for (int i = 0; i < size; i++) v[i] = b.getShort() * scale;
            out.add(v);
        }
        return out;
    }

    private static Map<String, Object> one(Level3Product p, ByteBuffer b, int code, double s, boolean sym) {
        Map<String, Object> m = map(code);
        if (code == 0x0802) {
            b.getShort();
            m.put("level", u16(b));
            return m;
        }
        if (code == 0x0E03) {
            b.getShort();
            double x = b.getShort() * s, y = b.getShort() * s;
            int n = u16(b);
            List<double[]> pts = points(b, b.position() + n, 2, s);
            pts.add(0, new double[]{x, y});
            m.put("points", pts);
            return m;
        }
        if (code == 28 || code == 29) {
            b.getShort();
            int n = b.getInt();
            int end = b.position() + n;
            ByteBuffer x = b.slice();
            x.limit(n);
            b.position(end);
            try {
                if (code == 28) m.putAll(Xdr.product(x));
                else p.warnings.add("packet 29 not decoded");
            } catch (RuntimeException e) {
                p.warnings.add("generic packet not decoded: " + e);
            }
            return m;
        }
        boolean known = code >= 1 && code <= 26 || code == 0x3501;
        if (!known) p.warnings.add("unknown packet " + code);
        if (b.remaining() < 2) return null;
        int len = u16(b), end = b.position() + len;
        if (end > b.limit()) {
            p.warnings.add("packet " + code + " overruns file");
            return null;
        }
        switch (code) {
            case 1: case 2: case 8:
                if (code == 8) m.put("color", u16(b));
                m.put("x", b.getShort() * s);
                m.put("y", b.getShort() * s);
                m.put("text", ascii(b, end - b.position()));
                break;
            case 3: case 11: case 25:
                m.put("circles", points3(b, end, s));
                break;
            case 4: {
                List<Map<String, Object>> barbs = new ArrayList<>();
                while (b.position() + 10 <= end) {
                    Map<String, Object> w = new LinkedHashMap<>();
                    w.put("color", (int) b.getShort());
                    w.put("x", b.getShort() * s);
                    w.put("y", b.getShort() * s);
                    w.put("direction", (int) b.getShort());
                    w.put("speed", (int) b.getShort());
                    barbs.add(w);
                }
                m.put("barbs", barbs);
                break;
            }
            case 5:
                m.put("arrows", points(b, end, 5, 1));
                break;
            case 6: case 9:
                if (code == 9) m.put("color", (int) b.getShort());
                m.put("points", points(b, end, 2, s));
                break;
            case 7: case 10: case 0x3501:
                if (code == 10) m.put("color", (int) b.getShort());
                m.put("segments", points(b, end, 4, s));
                break;
            case 12: case 13: case 14: case 26:
                m.put("positions", points(b, end, 2, s));
                break;
            case 15: {
                List<Map<String, Object>> ids = new ArrayList<>();
                while (b.position() + 6 <= end) {
                    Map<String, Object> c = new LinkedHashMap<>();
                    c.put("x", b.getShort() * s);
                    c.put("y", b.getShort() * s);
                    c.put("id", ascii(b, 2));
                    ids.add(c);
                }
                m.put("cells", ids);
                break;
            }
            case 19: {
                List<Map<String, Object>> hail = new ArrayList<>();
                while (b.position() + 10 <= end) {
                    Map<String, Object> h = new LinkedHashMap<>();
                    h.put("x", b.getShort() * s);
                    h.put("y", b.getShort() * s);
                    h.put("poh", (int) b.getShort());
                    h.put("posh", (int) b.getShort());
                    h.put("maxSize", u16(b));
                    hail.add(h);
                }
                m.put("hail", hail);
                break;
            }
            case 20: {
                List<Map<String, Object>> f = new ArrayList<>();
                while (b.position() + 8 <= end) {
                    Map<String, Object> c = new LinkedHashMap<>();
                    c.put("x", b.getShort() * s);
                    c.put("y", b.getShort() * s);
                    int kind = u16(b), attr = u16(b);
                    c.put("kind", kind);
                    c.put("attribute", kind >= 5 && kind <= 8 ? attr : attr * s);
                    f.add(c);
                }
                m.put("features", f);
                break;
            }
            case 21: {
                m.put("id", ascii(b, 2));
                m.put("x", b.getShort() * s);
                m.put("y", b.getShort() * s);
                Map<Object, Object> trends = new LinkedHashMap<>();
                while (b.position() + 4 <= end) {
                    int kind = b.getShort();
                    trends.put(kind, trend(b));
                }
                m.put("trends", trends);
                break;
            }
            case 22:
                m.put("times", trend(b));
                break;
            case 23: case 24:
                m.put("packets", readAll(p, b, end, sym, 0));
                break;
            default:
                break;
        }
        b.position(end);
        return m;
    }

    private static List<double[]> points3(ByteBuffer b, int end, double s) {
        return points(b, end, 3, s);
    }

    private static int[] trend(ByteBuffer b) {
        int n = b.get() & 255, latest = b.get() & 255;
        int[] raw = new int[n], out = new int[n];
        for (int i = 0; i < n; i++) raw[i] = b.getShort();
        for (int i = 0; i < n; i++) out[i] = raw[(i + latest) % n];
        return out;
    }
}
