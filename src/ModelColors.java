import java.awt.*;
import java.awt.image.BufferedImage;

final class ModelColors {
    private ModelColors() {}

    private static final int[] STOPS = {
            0x243B8A, 0x167FC1, 0x20B9C5, 0x43C77A,
            0xD4D64A, 0xF29A38, 0xD9473D, 0x873E9E
    };

    static String units(String product) {
        if (product == null) return "";
        if ("Composite Reflectivity".equals(product)) return "dBZ";
        Models.Product p = Models.find(product);
        return p == null ? "" : p.units;
    }

    private static WxdcColors.Scale scale(String product) {
        if (product == null) return null;
        WxdcColors.Scale custom = Colormaps.modelScale(product);
        if (custom != null) return custom;
        return "Composite Reflectivity".equals(product) ? null : WxdcColors.builtIn("models", product);
    }

    static int argb(String product, float value, float minimum, float maximum) {
        if (Float.isNaN(value)) return 0;
        WxdcColors.Scale table = scale(product);
        if (table != null) return table.color(value);
        if ("Composite Reflectivity".equals(product)) {
            return value < 5 ? 0 : RadarRenderer.argb(RadarSweep.Kind.REFLECTIVITY, value);
        }
        double t = maximum > minimum ? (value - minimum) / (maximum - minimum) : 0.5;
        t = Math.max(0.0, Math.min(1.0, t));
        double scaled = t * (STOPS.length - 1);
        int i = Math.min(STOPS.length - 2, (int) scaled);
        double f = scaled - i;
        int a = STOPS[i], b = STOPS[i + 1];
        int r = mix((a >>> 16) & 255, (b >>> 16) & 255, f);
        int g = mix((a >>> 8) & 255, (b >>> 8) & 255, f);
        int bl = mix(a & 255, b & 255, f);
        return 0xE6000000 | (r << 16) | (g << 8) | bl;
    }

    private static int mix(int a, int b, double t) {
        return (int) Math.round(a + (b - a) * t);
    }

    static BufferedImage legend(String product) {
        WxdcColors.Scale table = scale(product);
        if (table != null) {
            int w = 340;
            BufferedImage img = new BufferedImage(w + 60, 26, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = img.createGraphics();
            g.setFont(new Font("SansSerif", Font.PLAIN, 10));
            for (int x = 0; x < w; x++) {
                g.setColor(new Color(table.colorAtIndex(1 + 254.0 * x / (w - 1)), true));
                g.fillRect(x, 0, 1, 10);
            }
            g.setColor(Color.WHITE);
            int last = table.tickLabel.length - 1;
            for (int i : new int[]{0, last / 2, last}) {
                int x = (int) Math.round((w - 1) * (table.tickPixel[i] - 1) / 254.0);
                int width = g.getFontMetrics().stringWidth(table.tickLabel[i]);
                g.drawString(table.tickLabel[i], Math.max(0, Math.min(w - width, x - width / 2)), 22);
            }
            g.drawString(units(product), w + 5, 10);
            g.dispose();
            return img;
        }
        if ("Composite Reflectivity".equals(product)) {
            int w = 340, h = 26;
            BufferedImage img = new BufferedImage(w + 48, h, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = img.createGraphics();
            g.setFont(new Font("SansSerif", Font.PLAIN, 10));
            for (int x = 0; x < w; x++) {
                float dbz = 5 + 70f * x / (w - 1);
                g.setColor(new Color(RadarRenderer.argb(RadarSweep.Kind.REFLECTIVITY, dbz), true));
                g.fillRect(x, 0, 1, 10);
            }
            g.setColor(Color.WHITE);
            g.drawString("5", 0, 22); g.drawString("75 dBZ", w - 42, 22);
            g.dispose();
            return img;
        }
        int w = 340;
        BufferedImage img = new BufferedImage(w + 60, 26, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setFont(new Font("SansSerif", Font.PLAIN, 10));
        for (int x = 0; x < w; x++) {
            double t = x / (double) (w - 1);
            double scaled = t * (STOPS.length - 1);
            int i = Math.min(STOPS.length - 2, (int) scaled);
            double f = scaled - i;
            int a = STOPS[i], b = STOPS[i + 1];
            g.setColor(new Color(mix((a >>> 16) & 255, (b >>> 16) & 255, f),
                    mix((a >>> 8) & 255, (b >>> 8) & 255, f),
                    mix(a & 255, b & 255, f)));
            g.fillRect(x, 0, 1, 10);
        }
        g.setColor(Color.WHITE);
        g.drawString("Grid minimum", 0, 22);
        g.drawString("Grid maximum", w - 72, 22);
        String units = units(product);
        if (!units.isEmpty()) g.drawString(units, w + 5, 10);
        g.dispose();
        return img;
    }
}
