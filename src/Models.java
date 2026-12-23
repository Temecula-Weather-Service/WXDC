import java.awt.image.BufferedImage;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.DoubleConsumer;

public final class Models {

    private Models() {}

    public static final double WEST = -125, SOUTH = 23, EAST = -66, NORTH = 50;

    public static final List<String> GROUP_ORDER = List.of(
            "Temperature", "Precipitation", "Wind", "Pressure", "Moisture",
            "Severe / Instability", "Upper Air", "Other");

    public static final Map<String, List<Product>> GROUPS;

    public static final Spec[] SPECS = {
            new Spec("HRRR", 1, 2, 18, 1, true),
            new Spec("RRFS", 1, 3, 18, 1, true),
            new Spec("GFS", 6, 5, 240, 3, false),
            new Spec("NAM 12km", 6, 5, 84, 1, true),
            new Spec("NAM 32km", 6, 5, 84, 1, true),
    };

    public static class Spec {
        public final String name;
        public final int cycleStep;
        public final int lagHours;
        public final int maxHour;
        public final int hourStep;
        public final boolean convectionAllowing;

        Spec(String name, int cycleStep, int lagHours, int maxHour, int hourStep, boolean cam) {
            this.name = name; this.cycleStep = cycleStep; this.lagHours = lagHours;
            this.maxHour = maxHour; this.hourStep = hourStep; this.convectionAllowing = cam;
        }

        public int maxHourFor(LocalDateTime run) {
            boolean longRun = run.getHour() % 6 == 0;
            if (name.equals("HRRR")) return longRun ? 48 : 18;
            if (name.equals("RRFS")) return longRun ? 84 : 18;
            if (name.startsWith("NAM")) return 84;
            return maxHour;
        }
    }

    public static class Product {
        public final String name;
        public final boolean camOnly;
        public String group;
        public String gribName;
        public String gribLevel;
        public float gribScale = 1;
        public float gribOffset;
        public String units;

        Product(String name, boolean camOnly) {
            this.name = name; this.camOnly = camOnly;
        }

        Product(String name, String group, String gribName, String gribLevel,
                float gribScale, float gribOffset, String units, boolean camOnly) {
            this(name, camOnly);
            this.group = group; this.gribName = gribName; this.gribLevel = gribLevel;
            this.gribScale = gribScale; this.gribOffset = gribOffset; this.units = units;
        }
    }

    public static final Product[] PRODUCTS = {
            new Product("Composite Reflectivity", "Radar", "REFC", "entire atmosphere", 1, 0, "dBZ", false),
            new Product("1 h Precipitation", "Precipitation", null, null, 1, 0, "in", false),
            new Product("3 h Precipitation", "Precipitation", null, null, 1, 0, "in", false),
            new Product("6 h Precipitation", "Precipitation", null, null, 1, 0, "in", false),
            new Product("Total Precipitable Water", "Moisture", "PWAT", "entire atmosphere", 1 / 25.4f, 0, "in", false),
            new Product("2 m Temperature", "Temperature", "TMP", "2 m above ground", 1.8f, -459.67f, "F", false),
            new Product("2 m Dewpoint", "Temperature", "DPT", "2 m above ground", 1.8f, -459.67f, "F", false),
            new Product("10 m Wind Gust", "Wind", "GUST", "surface", 1.943844f, 0, "kt", false),
            new Product("MSLP", "Pressure", "PRMSL", "mean sea level", 0.01f, 0, "hPa", false),
            new Product("SBCAPE", "Severe / Instability", "CAPE", "surface", 1, 0, "J/kg", false),
            new Product("MLCAPE", "Severe / Instability", "CAPE", "90-0 mb above ground", 1, 0, "J/kg", false),
            new Product("MUCAPE", "Severe / Instability", "CAPE", "255-0 mb above ground", 1, 0, "J/kg", false),
            new Product("SBCIN", "Severe / Instability", "CIN", "surface", 1, 0, "J/kg", false),
            new Product("0-1 km SRH", "Severe / Instability", "HLCY", "1000-0 m above ground", 1, 0, "m2/s2", false),
            new Product("0-3 km SRH", "Severe / Instability", "HLCY", "3000-0 m above ground", 1, 0, "m2/s2", false),
            new Product("Effective SRH", "Severe / Instability", null, null, 1, 0, "m2/s2", false),
            new Product("0-6 km Bulk Shear", "Severe / Instability", null, null, 1, 0, "kt", false),
            new Product("Significant Tornado Parameter", "Severe / Instability", null, null, 1, 0, "", false),
            new Product("Supercell Composite", "Severe / Instability", null, null, 1, 0, "(approx.)", false),
            new Product("Updraft Helicity 2-5 km", "Severe / Instability", "MXUPHL", "5000-2000 m above ground", 1, 0, "m2/s2", true),
            new Product("500 mb Heights / Wind", "Upper Air", null, null, 1, 0, "kt", false),
            new Product("700 mb Temperature", "Upper Air", "TMP", "700 mb", 1, -273.15f, "C", false),
            new Product("850 mb Temperature", "Upper Air", "TMP", "850 mb", 1, -273.15f, "C", false),
            new Product("10 m Wind", "Wind", "UGRD", "10 m above ground", 1.943844f, 0, "kt", false),
            new Product("500 mb Wind", "Upper Air", "UGRD", "500 mb", 1.943844f, 0, "kt", false),
            new Product("2 m Relative Humidity", "Moisture", "RH", "2 m above ground", 1, 0, "%", false),
            new Product("700 mb Relative Humidity", "Moisture", "RH", "700 mb", 1, 0, "%", false),
            new Product("850 mb Relative Humidity", "Moisture", "RH", "850 mb", 1, 0, "%", false),
            new Product("500 mb Relative Humidity", "Moisture", "RH", "500 mb", 1, 0, "%", false),
            new Product("Total Cloud Cover", "Other", "TCDC", "entire atmosphere", 1, 0, "%", false),
            new Product("Surface Pressure", "Pressure", "PRES", "surface", 0.01f, 0, "hPa", false),
            new Product("12 h Precipitation", "Precipitation", null, null, 1, 0, "in", false),
            new Product("24 h Precipitation", "Precipitation", null, null, 1, 0, "in", false),
            new Product("48 h Precipitation", "Precipitation", null, null, 1, 0, "in", false),
    };

    static {
        Map<String, List<Product>> map = new LinkedHashMap<>();
        for (String g : GROUP_ORDER) map.put(g, new ArrayList<>());
        map.putIfAbsent("Other", new ArrayList<>());
        for (Product p : PRODUCTS) {
            if (!map.containsKey(p.group)) map.put(p.group, new ArrayList<>());
            map.get(p.group).add(p);
        }
        GROUPS = Map.copyOf(map);
    }

    public static Product find(String name) {
        for (Product p : PRODUCTS) if (p.name.equals(name)) return p;
        return null;
    }

    public static boolean available(Spec s, Product p) {
        if (p.name.equals("Effective SRH")) return s.name.equals("RRFS");
        if (p.name.equals("MLCAPE") || p.name.equals("MUCAPE")
                || p.name.equals("0-1 km SRH") || p.name.equals("Significant Tornado Parameter")) {
            return s.name.equals("NAM 32km");
        }
        if (p.name.equals("Updraft Helicity 2-5 km")) return s.name.equals("HRRR") || s.name.equals("RRFS");
        if (p.name.equals("Supercell Composite")) return s.convectionAllowing;
        if (p.name.startsWith("12 h Precipitation") || p.name.startsWith("24 h Precipitation")
                || p.name.startsWith("48 h Precipitation") || p.name.equals("3 h Precipitation")
                || p.name.equals("6 h Precipitation")) return true;
        return !p.camOnly || s.convectionAllowing;
    }

    public interface Provider {
        BufferedImage fetch(Spec spec, Product product, LocalDateTime run, int hour,
                            DoubleConsumer progress) throws Exception;
    }
}
