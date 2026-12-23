import java.awt.*;
import java.io.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.GZIPInputStream;

final class BaseMap {

    private static final int COUNTY = 0, ROAD = 1, BORDER = 2;
    private static final int[] COLORS = {0xFF555555, 0xFF873C32, 0xFFD7D7D7};
    private static final float[] WIDTHS = {0.7f, 1.0f, 1.3f};
    private static final int[] MIN_ZOOM = {6, 6, 0};

    private static final class City {
        String name;
        int population;
        double x, y;
    }

    private static final class Placed {
        final City city;
        final int x, y;

        Placed(City city, int x, int y) {
            this.city = city;
            this.x = x;
            this.y = y;
        }
    }

    private static final float[][] SEGMENTS = new float[COLORS.length][];
    private static final List<City> CITIES = new ArrayList<>();

    static {
        float[][] data = new float[COLORS.length][1 << 16];
        int[] used = new int[COLORS.length];
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(open())))) {
            for (int i = in.readInt(); i > 0; i--) {
                int layer = in.readByte(), n = in.readInt();
                float px = 0, py = 0;
                for (int k = 0; k < n; k++) {
                    float x = (float) nx(in.readFloat()), y = (float) ny(in.readFloat());
                    if (k > 0) {
                        if (used[layer] + 4 > data[layer].length) data[layer] = Arrays.copyOf(data[layer], data[layer].length * 2);
                        float[] d = data[layer];
                        int u = used[layer];
                        d[u] = px; d[u + 1] = py; d[u + 2] = x; d[u + 3] = y;
                        used[layer] = u + 4;
                    }
                    px = x;
                    py = y;
                }
            }
            for (int i = in.readInt(); i > 0; i--) {
                City c = new City();
                c.population = in.readInt();
                c.x = nx(in.readFloat());
                c.y = ny(in.readFloat());
                byte[] name = new byte[in.readUnsignedShort()];
                in.readFully(name);
                c.name = new String(name, "UTF-8");
                CITIES.add(c);
            }
        } catch (IOException e) {
            System.err.println("Map not loaded: " + e.getMessage());
        }
        for (int i = 0; i < SEGMENTS.length; i++) SEGMENTS[i] = Arrays.copyOf(data[i], used[i]);
    }

    private static final Font CITY_FONT = new Font("SansSerif", Font.PLAIN, 11);
    private static final Color CITY_COLOR = new Color(225, 225, 225);

    private List<Placed> placed = new ArrayList<>();
    private String placedFor = "";

    private static InputStream open() throws IOException {
        InputStream in = BaseMap.class.getResourceAsStream("/map.dat");
        if (in == null) in = BaseMap.class.getResourceAsStream("/resources/map.dat");
        if (in != null) return in;
        for (String path : new String[]{"map.dat", "resources/map.dat", "src/map.dat", "src/resources/map.dat"}) {
            File f = new File(path);
            if (f.isFile()) return new FileInputStream(f);
        }
        throw new FileNotFoundException("map.dat was not found. Put it in " + new File("").getAbsolutePath());
    }

    private static double nx(double lon) { return (lon + 180) / 360; }

    private static double ny(double lat) {
        double r = Math.toRadians(lat);
        return (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2;
    }

    void paint(GpuTexturePanel.Frame f, double cx, double cy, double scale, int w, int h, int zoom) {
        if (w <= 0 || h <= 0) return;
        for (int layer = 0; layer < SEGMENTS.length; layer++) {
            if (zoom < MIN_ZOOM[layer]) continue;
            f.lines(SEGMENTS[layer], COLORS[layer], WIDTHS[layer], cx, cy, scale);
        }

        String now = cx + "," + cy + "," + zoom + "," + w + "x" + h;
        if (!now.equals(placedFor)) {
            placedFor = now;
            placed = place(cx, cy, scale, w, h, zoom);
        }
        for (Placed p : placed) f.sprite(label(p.city.name, f.dpi()), p.x, p.y);
    }

    private static List<Placed> place(double cx, double cy, double scale, int w, int h, int zoom) {
        double left = cx - w / 2.0 / scale, right = left + w / scale, top = cy - h / 2.0 / scale, bottom = top + h / scale;
        int minPopulation = zoom <= 4 ? 1_000_000 : zoom == 5 ? 400_000 : zoom == 6 ? 100_000 : 0;
        FontMetrics fm = Sprites.metrics(CITY_FONT);
        List<Rectangle> used = new ArrayList<>();
        List<Placed> out = new ArrayList<>();
        for (City c : CITIES) {
            if (c.population < minPopulation || c.x < left || c.x > right || c.y < top || c.y > bottom) continue;
            int x = (int) ((c.x - cx) * scale + w / 2.0), y = (int) ((c.y - cy) * scale + h / 2.0);
            Rectangle box = new Rectangle(x - 3, y - 8, fm.stringWidth(c.name) + 12, 16);
            boolean clear = true;
            for (Rectangle u : used) if (u.intersects(box)) { clear = false; break; }
            if (!clear) continue;
            used.add(box);
            out.add(new Placed(c, x, y));
        }
        return out;
    }

    private static Sprites.Sprite label(String name, double dpi) {
        FontMetrics fm = Sprites.metrics(CITY_FONT);
        return Sprites.make("c|" + name, fm.stringWidth(name) + 13, 18, -3, -8, dpi, g -> {
            g.setFont(CITY_FONT);
            g.setColor(Color.BLACK);
            g.drawString(name, 9, 13);
            g.setColor(CITY_COLOR);
            g.drawString(name, 8, 12);
            g.fillRect(1, 6, 4, 4);
        });
    }
}
