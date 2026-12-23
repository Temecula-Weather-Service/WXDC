import java.awt.*;
import java.awt.geom.Ellipse2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.InputStream;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.imageio.ImageIO;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

final class Sprites {

    static final class Sprite {
        final BufferedImage image;
        final double ox, oy;

        Sprite(BufferedImage image, double ox, double oy) {
            this.image = image;
            this.ox = ox;
            this.oy = oy;
        }
    }

    interface Painter {
        void paint(Graphics2D g);
    }

    private static final Map<String, Sprite> CACHE = new LinkedHashMap<String, Sprite>(256, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, Sprite> e) {
            return size() > 1500;
        }
    };

    private static final Map<String, BufferedImage> IMAGE_CACHE = new HashMap<>();

    private static final Graphics2D SCRATCH = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB).createGraphics();

    private Sprites() {}

    static FontMetrics metrics(Font font) {
        return SCRATCH.getFontMetrics(font);
    }

    static Sprite make(String key, double w, double h, double ox, double oy, double dpi, Painter painter) {
        String full = key + "@" + dpi;
        Sprite hit = CACHE.get(full);
        if (hit != null) return hit;
        BufferedImage img = new BufferedImage(Math.max(1, (int) Math.ceil(w * dpi)), Math.max(1, (int) Math.ceil(h * dpi)),
                BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.scale(dpi, dpi);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
        painter.paint(g);
        g.dispose();
        Sprite s = new Sprite(img, ox, oy);
        CACHE.put(full, s);
        return s;
    }

    static Sprite text(String text, Font font, Color color, Color shadow, double dpi) {
        FontMetrics fm = metrics(font);
        int pad = 2;
        double w = fm.stringWidth(text) + 2 * pad + 1, h = fm.getHeight() + 2 * pad + 1;
        int ascent = fm.getAscent();
        String key = "t|" + font.getFamily() + font.getStyle() + font.getSize() + "|" + color.getRGB() + "|"
                + (shadow == null ? 0 : shadow.getRGB()) + "|" + text;
        return make(key, w, h, -pad, -(ascent + pad), dpi, g -> {
            g.setFont(font);
            if (shadow != null) {
                g.setColor(shadow);
                g.drawString(text, pad + 1, ascent + pad + 1);
            }
            g.setColor(color);
            g.drawString(text, pad, ascent + pad);
        });
    }

    static Sprite pill(String text, Font font, Color background, Color color, int height, int baseline, double dpi) {
        FontMetrics fm = metrics(font);
        int w = fm.stringWidth(text) + 16;
        String key = "p|" + font.getFamily() + font.getStyle() + font.getSize() + "|" + background.getRGB() + "|"
                + color.getRGB() + "|" + height + "|" + baseline + "|" + text;
        return make(key, w, height, 0, 0, dpi, g -> {
            g.setColor(background);
            g.fillRoundRect(0, 0, w, height, 8, 8);
            g.setFont(font);
            g.setColor(color);
            g.drawString(text, 8, baseline);
        });
    }

    static Sprite box(String text, Font font, Color background, Color color, Color border, int height, int baseline, double dpi) {
        FontMetrics fm = metrics(font);
        int w = fm.stringWidth(text) + 16;
        String key = "b|" + font.getFamily() + font.getStyle() + font.getSize() + "|" + background.getRGB() + "|"
                + color.getRGB() + "|" + border.getRGB() + "|" + height + "|" + baseline + "|" + text;
        return make(key, w, height, 0, 0, dpi, g -> {
            g.setColor(background);
            g.fillRect(0, 0, w, height);
            g.setColor(border);
            g.drawRect(0, 0, w - 1, height - 1);
            g.setFont(font);
            g.setColor(color);
            g.drawString(text, 8, baseline);
        });
    }

    static Sprite crosshair(double dpi) {
        double size = 36, c = size / 2;
        return make("cross", size, size, -c, -c, dpi, g -> {
            int mid = (int) c, edge = (int) size;
            g.setColor(Color.WHITE);
            g.setStroke(new BasicStroke(2.0f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
            g.drawLine(0, mid, edge, mid);
            g.drawLine(mid, 0, mid, edge);
        });
    }

    static Sprite stormDot(double dpi) {
        return make("sdot", 5, 5, -2.5, -2.5, dpi, g -> {
            g.setColor(Color.WHITE);
            g.fillOval(0, 0, 5, 5);
        });
    }

    static Sprite dot(Color color, double dpi) {
        return make("ddot|" + color.getRGB(), 6, 6, -3, -3, dpi, g -> {
            g.setColor(color);
            g.fillOval(0, 0, 6, 6);
            g.setColor(Color.BLACK);
            g.drawOval(0, 0, 6, 6);
        });
    }

    static Sprite dot(boolean selected, double dpi) {
        double r = selected ? 6 : 4;
        double size = 2 * r + 2;
        return make("d|" + selected, size, size, -size / 2, -size / 2, dpi, g -> {
            Ellipse2D circle = new Ellipse2D.Double(1, 1, 2 * r, 2 * r);
            g.setColor(selected ? new Color(255, 210, 60) : new Color(230, 240, 255));
            g.fill(circle);
            g.setColor(Color.BLACK);
            g.draw(circle);
        });
    }

    static BufferedImage loadImage(String key, String... paths) {
        BufferedImage hit = IMAGE_CACHE.get(key);
        if (hit != null) return hit;
        for (String p : paths) {
            try (InputStream in = Sprites.class.getResourceAsStream(p)) {
                if (in != null) {
                    BufferedImage img = ImageIO.read(in);
                    if (img != null) { IMAGE_CACHE.put(key, img); return img; }
                }
            } catch (Exception ignored) {}
        }
        for (String p : paths) {
            if (p.startsWith("/")) continue;
            try {
                BufferedImage img = ImageIO.read(new File(p));
                if (img != null) { IMAGE_CACHE.put(key, img); return img; }
            } catch (Exception ignored) {}
        }
        return null;
    }

    static BufferedImage loadZipImage(String key, String zipPath, String entryName) {
        BufferedImage hit = IMAGE_CACHE.get(key);
        if (hit != null) return hit;
        try (ZipFile zf = new ZipFile(new File(zipPath))) {
            ZipEntry e = zf.getEntry(entryName);
            if (e == null) return null;
            try (InputStream in = zf.getInputStream(e)) {
                BufferedImage img = ImageIO.read(in);
                if (img != null) IMAGE_CACHE.put(key, img);
                return img;
            }
        } catch (Exception ignored) {}
        return null;
    }

    static Sprite sheet(BufferedImage sheet, int x, int y, int w, int h, double dpi) {
        String full = "sheet|" + System.identityHashCode(sheet) + "|" + x + "," + y + "," + w + "," + h + "@" + dpi;
        Sprite hit = CACHE.get(full);
        if (hit != null) return hit;
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.drawImage(sheet, 0, 0, w, h, x, y, x + w, y + h, null);
        g.dispose();
        Sprite s = new Sprite(img, -w / 2.0, -h / 2.0);
        CACHE.put(full, s);
        return s;
    }
}
