import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

final class Colormaps {

    enum Domain { RADAR, MODELS, SATELLITE }

    private static final class Override {
        final WxdcColors.Scale scale;
        final String units;
        final String path;

        Override(WxdcColors.Scale scale, String units, String path) {
            this.scale = scale;
            this.units = units;
            this.path = path;
        }
    }

    private static final Map<String, Override> OVERRIDES = new ConcurrentHashMap<>();
    private static final List<Runnable> LISTENERS = new CopyOnWriteArrayList<>();
    private static int version;

    private static final Path DIR = Path.of(System.getProperty("user.home"), ".wxdc", "colormaps");
    private static final Path INDEX = DIR.resolve("index.properties");

    static {
        load();
    }

    private Colormaps() {}

    static WxdcColors.Scale radarScale(String kind) {
        Override o = OVERRIDES.get(key(Domain.RADAR, kind));
        return o == null ? null : o.scale;
    }

    static WxdcColors.Scale modelScale(String product) {
        Override o = OVERRIDES.get(key(Domain.MODELS, product));
        return o == null ? null : o.scale;
    }

    static WxdcColors.Scale satelliteScale(String bandCode) {
        Override o = OVERRIDES.get(key(Domain.SATELLITE, bandCode));
        return o == null ? null : o.scale;
    }

    static String modelUnits(String product) {
        Override o = OVERRIDES.get(key(Domain.MODELS, product));
        if (o != null) return o.units;
        Models.Product p = Models.find(product);
        return p == null ? "" : p.units;
    }

    static String satelliteUnits(String bandCode) {
        Override o = OVERRIDES.get(key(Domain.SATELLITE, bandCode));
        return o == null ? "" : o.units;
    }

    static int version() {
        return version;
    }

    static void addListener(Runnable listener) {
        LISTENERS.add(listener);
    }

    static void setOverride(Domain domain, String product, Path source, String units) throws IOException {
        WxdcColors.Scale scale = WxdcColors.loadScale(source.toString());
        Files.createDirectories(DIR);
        String name = domain.name() + "__" + sanitize(product) + ".pal";
        Path target = DIR.resolve(name);
        if (!source.toAbsolutePath().normalize().equals(target.toAbsolutePath().normalize()))
            Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
        Properties index = readIndex();
        index.setProperty(key(domain, product), target + "\u001F" + units);
        writeIndex(index);
        OVERRIDES.put(key(domain, product), new Override(scale, units, target.toString()));
        refresh();
    }

    static void clearOverride(Domain domain, String product) throws IOException {
        String k = key(domain, product);
        Override old = OVERRIDES.remove(k);
        Properties index = readIndex();
        index.remove(k);
        writeIndex(index);
        if (old != null) {
            Path p = Path.of(old.path);
            try {
                if (p.startsWith(DIR)) Files.deleteIfExists(p);
            } catch (IOException ignored) {
            }
        }
        refresh();
    }

    private static void refresh() {
        version++;
        for (Runnable r : LISTENERS) {
            try {
                r.run();
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    }

    private static void load() {
        if (!Files.isRegularFile(INDEX)) return;
        Properties index = readIndex();
        for (String k : index.stringPropertyNames()) {
            String[] parts = index.getProperty(k).split("\u001F", 2);
            if (parts.length != 2) continue;
            try {
                WxdcColors.Scale scale = WxdcColors.loadScale(parts[0]);
                OVERRIDES.put(k, new Override(scale, parts[1], parts[0]));
            } catch (Exception e) {
                System.err.println("Could not load colormap " + parts[0] + ": " + e.getMessage());
            }
        }
    }

    private static Properties readIndex() {
        Properties p = new Properties();
        if (Files.isRegularFile(INDEX)) {
            try (var in = Files.newInputStream(INDEX)) {
                p.load(in);
            } catch (IOException ignored) {
            }
        }
        return p;
    }

    private static void writeIndex(Properties p) throws IOException {
        Files.createDirectories(DIR);
        Path temp = INDEX.resolveSibling(INDEX.getFileName() + ".tmp");
        try (var out = Files.newOutputStream(temp)) {
            p.store(out, "WXDC colormap overrides");
        }
        try {
            Files.move(temp, INDEX, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(temp, INDEX, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String key(Domain domain, String product) {
        return domain.name() + "|" + product;
    }

    private static String sanitize(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (Character.isLetterOrDigit(c) || c == '.' || c == '-' || c == '_') b.append(c);
            else b.append('_');
        }
        String out = b.toString();
        return out.isEmpty() ? "palette" : out;
    }

    static List<String> radarProducts() {
        List<String> out = new ArrayList<>();
        for (RadarSweep.Kind k : RadarSweep.Kind.values()) out.add(k.name());
        return out;
    }

    static List<String> modelProducts() {
        List<String> out = new ArrayList<>();
        for (Models.Product p : Models.PRODUCTS) out.add(p.name);
        return out;
    }

    static List<String> satelliteBands() {
        List<String> out = new ArrayList<>();
        for (SatelliteProvider.Band b : SatelliteProvider.BANDS) out.add(b.code);
        return out;
    }
}
