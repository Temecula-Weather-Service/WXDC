import java.nio.ByteBuffer;
import java.util.*;

final class Xdr {
    private Xdr() {}

    private static String string(ByteBuffer b) {
        int n = b.getInt();
        if (n < 0 || n > b.remaining()) throw new IllegalStateException("bad string length");
        String s = Packets.ascii(b, n);
        b.position(b.position() + (4 - n % 4) % 4);
        return s;
    }

    private static Map<String, String> parameters(ByteBuffer b) {
        int n = b.getInt();
        b.getInt();
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            m.put(string(b), string(b));
            if (i < n - 1) b.getInt();
        }
        return m;
    }

    static Map<String, Object> product(ByteBuffer b) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", string(b));
        m.put("description", string(b));
        m.put("code", b.getInt());
        m.put("type", b.getInt());
        m.put("time", b.getInt() & 0xffffffffL);
        m.put("radar", string(b));
        m.put("latitude", b.getFloat());
        m.put("longitude", b.getFloat());
        m.put("height", b.getFloat());
        m.put("volumeTime", b.getInt() & 0xffffffffL);
        m.put("elevationTime", b.getInt() & 0xffffffffL);
        m.put("elevation", b.getFloat());
        for (String k : new String[]{"volume", "mode", "vcp", "elevationNumber", "compression", "size"})
            m.put(k, b.getInt());
        m.put("parameters", parameters(b));
        int n = b.getInt();
        b.getInt();
        List<Object> components = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int type = b.getInt();
            Map<String, Object> c = new LinkedHashMap<>();
            if (type == 1) {
                c.put("description", string(b));
                c.put("gateWidth", b.getFloat());
                c.put("firstGate", b.getFloat());
                c.put("parameters", parameters(b));
                int rads = b.getInt();
                List<Object> list = new ArrayList<>();
                for (int r = 0; r < rads; r++) {
                    Map<String, Object> x = new LinkedHashMap<>();
                    x.put("azimuth", b.getFloat());
                    x.put("elevation", b.getFloat());
                    x.put("width", b.getFloat());
                    x.put("bins", b.getInt());
                    x.put("attributes", string(b));
                    int len = b.getInt();
                    if (len < 0 || len > b.remaining() / 4) throw new IllegalStateException("bad array length");
                    int[] data = new int[len];
                    for (int k = 0; k < data.length; k++) data[k] = b.getInt();
                    x.put("data", data);
                    list.add(x);
                }
                c.put("radials", list);
            } else if (type == 4) {
                c.put("parameters", parameters(b));
                c.put("text", string(b));
            } else {
                c.put("unsupportedComponent", type);
                components.add(c);
                break;
            }
            components.add(c);
            if (i < n - 1) b.getInt();
        }
        m.put("components", components);
        return m;
    }
}
