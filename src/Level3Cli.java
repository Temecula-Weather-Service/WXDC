import java.io.*;
import java.lang.reflect.Array;
import java.nio.file.*;
import java.util.*;

public final class Level3Cli {
    public static void main(String[] args) throws IOException {
        boolean json = args.length > 0 && args[0].equals("--json");
        if (args.length <= (json ? 1 : 0)) {
            System.err.println("usage: Level3Cli [--json] <product | .tar | .tar.Z | .tar.gz> ...");
            System.exit(2);
        }
        int[] count = new int[2];
        PrintStream out = new PrintStream(new BufferedOutputStream(new FileOutputStream(FileDescriptor.out)), false, "UTF-8");
        Level3Decoder.Handler h = new Level3Decoder.Handler() {
            public void product(Level3Product p) {
                count[0]++;
                if (json) { write(out, toMap(p)); out.println(); }
                else {
                    out.printf("%s  %s code=%d (%s) %s lat=%.3f lon=%.3f el=%s grids=%d symbols=%d textPages=%d%n",
                            p.source, p.awipsId, p.code, p.name(), p.volumeTime, p.latitude, p.longitude,
                            p.elevationAngle, p.grids.size(), p.symbols.size(), p.textPages.size());
                    for (String w : p.warnings) out.println("    warning: " + w);
                }
            }
            public void error(String name, Exception e) {
                count[1]++;
                System.err.println(name + ": " + e.getMessage());
            }
        };
        for (int i = json ? 1 : 0; i < args.length; i++) Level3Decoder.decodeFile(Paths.get(args[i]), h);
        out.flush();
        System.err.println("decoded " + count[0] + ", failed " + count[1]);
        if (count[1] > 0) System.exit(1);
    }

    private static Map<String, Object> toMap(Level3Product p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("source", p.source);
        m.put("wmoHeader", p.wmoHeader);
        m.put("awipsId", p.awipsId);
        m.put("code", p.code);
        m.put("name", p.name());
        m.put("volumeTime", String.valueOf(p.volumeTime));
        m.put("productTime", String.valueOf(p.productTime));
        m.put("latitude", p.latitude);
        m.put("longitude", p.longitude);
        m.put("heightFeet", p.heightFeet);
        m.put("vcp", p.vcp);
        m.put("elevationAngle", p.elevationAngle);
        m.put("dependent", p.dependent);
        if (p.scale != null) {
            float[] v = new float[p.scale.size()];
            String[] l = new String[v.length];
            for (int i = 0; i < v.length; i++) { v[i] = p.scale.value(i); l[i] = p.scale.label(i); }
            m.put("units", p.scale.units);
            m.put("levelValues", v);
            m.put("levelLabels", l);
        }
        List<Object> grids = new ArrayList<>();
        for (Level3Product.Grid g : p.grids) {
            Map<String, Object> x = new LinkedHashMap<>();
            x.put("type", g.type);
            if (g.startAzimuth != null) {
                x.put("firstBin", g.firstBin);
                x.put("rangeScale", g.rangeScale);
                x.put("startAzimuth", g.startAzimuth);
                x.put("deltaAzimuth", g.deltaAzimuth);
            } else if (g.type.equals("raster")) {
                x.put("startI", g.startI);
                x.put("startJ", g.startJ);
                x.put("cellI", g.cellI);
                x.put("cellJ", g.cellJ);
            }
            x.put("levels", g.levels);
            grids.add(x);
        }
        m.put("grids", grids);
        m.put("symbols", p.symbols);
        m.put("graphicPages", p.graphicPages);
        m.put("textPages", p.textPages);
        m.put("warnings", p.warnings);
        return m;
    }

    private static void write(PrintStream o, Object v) {
        if (v == null) o.print("null");
        else if (v instanceof Number) {
            double d = ((Number) v).doubleValue();
            o.print(Double.isNaN(d) || Double.isInfinite(d) ? "null" : v.toString());
        } else if (v instanceof Boolean) o.print(v);
        else if (v instanceof String) {
            o.print('"');
            for (char c : ((String) v).toCharArray()) {
                if (c == '"' || c == '\\') o.print("\\" + c);
                else if (c < 32 || c > 126) o.printf("\\u%04x", (int) c);
                else o.print(c);
            }
            o.print('"');
        } else if (v instanceof Map) {
            o.print('{');
            String sep = "";
            for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) {
                o.print(sep);
                write(o, String.valueOf(e.getKey()));
                o.print(':');
                write(o, e.getValue());
                sep = ",";
            }
            o.print('}');
        } else {
            o.print('[');
            String sep = "";
            if (v.getClass().isArray()) {
                for (int i = 0, n = Array.getLength(v); i < n; i++) { o.print(sep); write(o, Array.get(v, i)); sep = ","; }
            } else {
                for (Object x : (Iterable<?>) v) { o.print(sep); write(o, x); sep = ","; }
            }
            o.print(']');
        }
    }
}
