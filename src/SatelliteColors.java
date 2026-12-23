import java.awt.*;
import java.awt.image.BufferedImage;

final class SatelliteColors {

    private SatelliteColors() {}

    enum Kind { INFRARED, WATER_VAPOR, VISIBLE }

    private static WxdcColors.Scale table(SatelliteProvider.Band band) {
        WxdcColors.Scale custom = Colormaps.satelliteScale(band.code);
        return custom != null ? custom : WxdcColors.builtIn("satellite", band.code);
    }

    private static double offsetFor(Kind kind, WxdcColors.Scale table) {
        return kind != Kind.VISIBLE && table.value[table.value.length - 1] < 150 ? 273.15 : 0;
    }

    static int[] lut(SatelliteProvider.Band band, double scale, double offset) {
        WxdcColors.Scale table = table(band);
        int[] lut = new int[65536];
        if (table == null) return lut;
        double shift = offsetFor(band.kind, table);
        for (int c = 0; c < lut.length; c++) {
            double v = c * scale + offset;
            if (!Double.isNaN(v)) lut[c] = 0xFF000000 | table.color(v - shift);
        }
        return lut;
    }

    static double valueOf(SatelliteProvider.Band band, int argb) {
        WxdcColors.Scale table = table(band);
        if (table == null) return Double.NaN;
        int best = 1;
        long bestDist = Long.MAX_VALUE;
        for (int i = 1; i < 256; i++) {
            int c = table.map[i];
            long r = (c >> 16 & 255) - (argb >> 16 & 255), g = (c >> 8 & 255) - (argb >> 8 & 255),
                    b = (c & 255) - (argb & 255);
            long dist = r * r + g * g + b * b;
            if (dist < bestDist) { bestDist = dist; best = i; }
        }
        double min = table.value[0], max = table.value[table.value.length - 1];
        double v = min + (max - min) * (best - 1) / 254.0;
        return band.kind != Kind.VISIBLE && offsetFor(band.kind, table) == 0 ? v - 273.15 : v;
    }

    static BufferedImage legend(SatelliteProvider.Band band) {
        int w = 340, bar = 10;
        BufferedImage img = new BufferedImage(w + 70, 26, BufferedImage.TYPE_INT_ARGB);
        WxdcColors.Scale table = table(band);
        if (table == null) return img;
        Graphics2D g = img.createGraphics();
        g.setFont(new Font("SansSerif", Font.PLAIN, 10));
        for (int x = 0; x < w; x++) {
            g.setColor(new Color(table.colorAtIndex(1 + 254.0 * x / (w - 1))));
            g.fillRect(x, 0, 1, bar);
        }
        g.setColor(Color.WHITE);
        double min = table.value[0], max = table.value[table.value.length - 1];
        for (int i = 0; i <= 4; i++) {
            int x = i * (w - 1) / 4;
            double v = min + (max - min) * i / 4;
            String s = band.kind == Kind.VISIBLE ? String.format("%.2f", v) : Long.toString(Math.round(v));
            int width = g.getFontMetrics().stringWidth(s);
            g.drawLine(x, bar, x, bar + 3);
            g.drawString(s, Math.max(0, x - width / 2), 23);
        }
        String units = band.kind == Kind.VISIBLE ? "reflectance"
                : offsetFor(band.kind, table) == 0 ? "K" : "\u00B0C";
        g.drawString(units, w + 5, bar);
        g.dispose();
        return img;
    }
}
