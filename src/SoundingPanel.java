import javax.swing.*;
import java.awt.*;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Line2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.util.ArrayList;
import java.util.List;

public class SoundingPanel extends JPanel {

    private SoundingData sounding;
    private SoundingParams params;

    private static final int VW = 1024, VH = 768;

    private static final Color BG = Color.BLACK;
    private static final Color ISOTHERM = new Color(190, 45, 45);
    private static final Color ISOTHERM_ZERO = new Color(230, 90, 90);
    private static final Color DRY_ADIABAT = new Color(150, 150, 150, 140);
    private static final Color MOIST_ADIABAT = new Color(70, 190, 70, 190);
    private static final Color MIXING = new Color(215, 215, 90, 190);
    private static final Color TEMP = new Color(235, 60, 60);
    private static final Color DEW = new Color(35, 140, 245);
    private static final Color PARCEL = new Color(40, 200, 210);
    private static final Color LABEL_YELLOW = new Color(225, 225, 90);
    private static final Color HODO_FRAME = new Color(205, 45, 45);

    private static final int L = 66, T = 45, R = 605, B = 722;
    private static final double P_TOP = 150;
    private double pBottom = 1000;
    private static final double T_LEFT = -40, T_RIGHT = 40;
    private static final double LEAN = 0.62;

    private static final double[] RING_STEPS = {15, 30, 45, 60, 75, 90};

    public SoundingPanel() {
        setBackground(BG);
        setPreferredSize(new Dimension(VW, VH));
    }

    public void setSounding(SoundingData data, SoundingParams calculated) {
        sounding = data;
        params = calculated;
        pBottom = 1000;
        if (data != null) {
            for (SoundingData.Level l : data.levels) {
                if (Double.isFinite(l.temperature) && Double.isFinite(l.pressure)) {
                    if (l.pressure > 1000) pBottom = 1050;
                    break;
                }
            }
        }
        repaint();
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        Graphics2D g = (Graphics2D) graphics.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);

        double scale = Math.min(getWidth() / (double) VW, getHeight() / (double) VH);
        g.translate((getWidth() - VW * scale) / 2, (getHeight() - VH * scale) / 2);
        g.scale(scale, scale);

        g.setColor(BG);
        g.fillRect(0, 0, VW, VH);

        Shape oldClip = g.getClip();
        g.clipRect(L, T, R - L, B - T);
        drawBackground(g);
        if (sounding != null && params != null) {
            drawParcel(g);
            drawProfile(g, false);
            drawProfile(g, true);
        }
        g.setClip(oldClip);

        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(1.6f));
        g.drawRect(L, T, R - L, B - T);

        drawAxisLabels(g);
        drawTitle(g);

        if (sounding == null || params == null) {
            g.setColor(Color.GRAY);
            g.setFont(new Font("SansSerif", Font.PLAIN, 16));
            g.drawString("No sounding loaded", L + 30, T + 40);
            drawHodographFrame(g, hodoScale(null));
        } else {
            drawLevelMarks(g);
            drawWindBarbs(g, 697);
            drawHodograph(g);
            drawParameterBoxes(g);
            drawValid(g);
        }
        g.dispose();
    }

    private double yPressure(double p) {
        return B - Math.log(pBottom / p) / Math.log(pBottom / P_TOP) * (B - T);
    }

    private double xTemperature(double t, double p) {
        double pxPerDeg = (R - L) / (T_RIGHT - T_LEFT);
        return L + (t - T_LEFT) * pxPerDeg + (B - yPressure(p)) * LEAN;
    }

    private interface Curve { double temperature(double p); }

    private Path2D buildCurve(Curve c, double pFrom, double pTo) {
        Path2D line = new Path2D.Double();
        int steps = 80;
        for (int i = 0; i <= steps; i++) {
            double p = pFrom * Math.pow(pTo / pFrom, i / (double) steps);
            double x = xTemperature(c.temperature(p), p), y = yPressure(p);
            if (i == 0) line.moveTo(x, y); else line.lineTo(x, y);
        }
        return line;
    }

    private double bgPBottom = Double.NaN;
    private List<Path2D> bgIsotherms, bgZeroIsotherm, bgDry, bgMoist, bgMixing;

    private void ensureBackground() {
        if (bgPBottom == pBottom) return;
        bgPBottom = pBottom;
        bgIsotherms = new ArrayList<>();
        bgZeroIsotherm = new ArrayList<>();
        for (int t = -160; t <= 60; t += 10) {
            final int iso = t;
            (t == 0 ? bgZeroIsotherm : bgIsotherms).add(buildCurve(p -> iso, pBottom, P_TOP));
        }
        bgDry = new ArrayList<>();
        for (int theta = 230; theta <= 520; theta += 10) {
            final int th = theta;
            bgDry.add(buildCurve(p -> th * Math.pow(p / 1000.0, 0.2854) - 273.15, pBottom, P_TOP));
        }
        bgMoist = new ArrayList<>();
        for (int t0 = -20; t0 <= 44; t0 += 4) {
            Path2D path = new Path2D.Double();
            double tk = t0 + 273.15, p = 1000;
            path.moveTo(xTemperature(t0, p), yPressure(p));
            while (p > P_TOP) {
                double next = Math.max(P_TOP, p - 10);
                tk = moistStep(tk, p, next);
                p = next;
                path.lineTo(xTemperature(tk - 273.15, p), yPressure(p));
            }
            bgMoist.add(path);
        }
        bgMixing = new ArrayList<>();
        for (double w : new double[]{1, 2, 3, 4, 6, 8, 10, 15, 20}) {
            final double ratio = w;
            bgMixing.add(buildCurve(p -> mixingTemp(ratio, p), pBottom, 600));
        }
    }

    private void drawBackground(Graphics2D g) {
        ensureBackground();
        g.setStroke(new BasicStroke(1f));
        g.setColor(ISOTHERM);
        for (Path2D p : bgIsotherms) g.draw(p);
        g.setColor(ISOTHERM_ZERO);
        for (Path2D p : bgZeroIsotherm) g.draw(p);
        g.setColor(DRY_ADIABAT);
        for (Path2D p : bgDry) g.draw(p);
        g.setColor(MOIST_ADIABAT);
        g.setStroke(new BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER,
                10f, new float[]{5f, 4f}, 0f));
        for (Path2D p : bgMoist) g.draw(p);
        g.setColor(MIXING);
        g.setStroke(new BasicStroke(1.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_MITER,
                10f, new float[]{0.1f, 4f}, 0f));
        for (Path2D p : bgMixing) g.draw(p);
        g.setStroke(new BasicStroke(2f));
        g.setColor(Color.WHITE);
        for (int p = 1000; p >= 200; p -= 100) {
            int y = (int) Math.round(yPressure(p));
            g.drawLine(L, y, R, y);
        }
    }

    private static double mixingTemp(double w, double p) {
        double e = w * p / (622.0 + w);
        double l = Math.log(e / 6.112);
        return 243.5 * l / (17.67 - l);
    }

    private static double moistStep(double tk, double p1, double p2) {
        double h = p2 - p1;
        double k1 = moistSlope(tk, p1);
        double k2 = moistSlope(tk + h * k1 / 2, p1 + h / 2);
        double k3 = moistSlope(tk + h * k2 / 2, p1 + h / 2);
        double k4 = moistSlope(tk + h * k3, p1 + h);
        return tk + h * (k1 + 2 * k2 + 2 * k3 + k4) / 6;
    }

    private static double moistSlope(double tk, double p) {
        final double rd = 287.05, cp = 1005.7, lv = 2.5e6, eps = 0.622;
        double es = 6.112 * Math.exp(17.67 * (tk - 273.15) / (tk - 273.15 + 243.5));
        double r = eps * es / Math.max(1, p - es);
        return (rd * tk + lv * r) / (p * (cp + lv * lv * r * eps / (rd * tk * tk)));
    }

    private void drawProfile(Graphics2D g, boolean temperature) {
        Path2D path = new Path2D.Double();
        boolean started = false;
        for (SoundingData.Level l : sounding.levels) {
            double value = temperature ? l.temperature : l.dewpoint;
            if (!Double.isFinite(value) || !Double.isFinite(l.pressure)) continue;
            double x = xTemperature(value, l.pressure), y = yPressure(l.pressure);
            if (!started) { path.moveTo(x, y); started = true; }
            else path.lineTo(x, y);
        }
        g.setColor(temperature ? TEMP : DEW);
        g.setStroke(new BasicStroke(2.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(path);
    }

    private void drawParcel(Graphics2D g) {
        Path2D path = new Path2D.Double();
        boolean started = false;
        for (double[] point : params.mu.trace) {
            double x = xTemperature(point[1], point[0]), y = yPressure(point[0]);
            if (!started) { path.moveTo(x, y); started = true; }
            else path.lineTo(x, y);
        }
        g.setColor(PARCEL);
        g.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(path);
    }

    private void drawLevelMarks(Graphics2D g) {
        g.setFont(new Font("SansSerif", Font.PLAIN, 13));
        g.setStroke(new BasicStroke(1f));
        double[] pressures = {params.mu.lclP, params.mu.lfcP, params.mu.elP};
        String[] names = {"LCL", "LFC", "EL"};
        double lastY = Double.POSITIVE_INFINITY;
        for (int i = 0; i < 3; i++) {
            double p = pressures[i];
            if (!Double.isFinite(p) || p < P_TOP || p > pBottom) continue;
            int y = (int) Math.round(yPressure(p));
            g.setColor(new Color(200, 200, 200));
            g.drawLine(R - 14, y, R, y);
            double textY = Math.min(y + 5, lastY - 14);
            g.setColor(Color.WHITE);
            g.drawString(names[i], R + 8, (int) textY);
            lastY = textY;
        }
    }

    private void drawAxisLabels(Graphics2D g) {
        Font small = new Font("SansSerif", Font.PLAIN, 14);
        g.setFont(small);
        g.setColor(Color.WHITE);
        FontMetrics fm = g.getFontMetrics();

        for (int p = 1000; p >= 200; p -= 100) {
            String s = String.valueOf(p);
            g.drawString(s, L - 6 - fm.stringWidth(s), (int) yPressure(p) - 3);
        }

        g.setFont(new Font("SansSerif", Font.PLAIN, 13));
        fm = g.getFontMetrics();
        g.drawString("km", 4, 50);
        g.drawString("hPa", 38, 50);
        g.setFont(new Font("SansSerif", Font.PLAIN, 10));
        g.drawString("ASL", 4, 62);
        g.drawString("STD", 4, 73);
        g.setFont(small);
        for (int km = 0; km <= 12; km++) {
            double p = pressureAtHeightKm(km);
            if (!Double.isFinite(p) || p > pBottom + 0.5 || p < P_TOP + 8) continue;
            String s = String.valueOf(km);
            g.drawString(s, 4, (int) yPressure(p) + 5);
        }

        for (int t = -40; t <= 40; t += 10) {
            String s = String.valueOf(t);
            int x = (int) Math.round(xTemperature(t, pBottom));
            if (x < L - 10 || x > R + 10) continue;
            g.drawString(s, x - fm.stringWidth(s) / 2, B + 17);
        }
        g.setFont(new Font("SansSerif", Font.PLAIN, 20));
        String axis = "Temperature (\u00B0C)";
        g.drawString(axis, (L + R) / 2 - g.getFontMetrics().stringWidth(axis) / 2, B + 40);

        g.setColor(LABEL_YELLOW);
        g.setFont(new Font("SansSerif", Font.PLAIN, 12));
        fm = g.getFontMetrics();
        double yMix = yPressure(600) - 3;
        for (double w : new double[]{1, 2, 3, 4, 6, 8, 10, 15, 20}) {
            double x = xTemperature(mixingTemp(w, 600), 600);
            String s = w == Math.rint(w) ? String.valueOf((int) w) : String.valueOf(w);
            if (x > L + 4 && x < R - 10) g.drawString(s, (float) (x - fm.stringWidth(s) / 2.0), (float) yMix + 18);
        }
        AffineTransform keep = g.getTransform();
        g.setFont(new Font("SansSerif", Font.PLAIN, 13));
        g.translate(R + 18, yPressure(600) + 5);
        g.rotate(-Math.PI / 2);
        g.drawString("Mixing Ratio (g/kg)", 0, 0);
        g.setTransform(keep);
    }

    private void drawTitle(Graphics2D g) {
        g.setColor(Color.WHITE);
        g.setFont(new Font("Serif", Font.PLAIN, 26));
        String title = sounding == null ? "Skew-T Log-P" : "Station " + sounding.station;
        g.drawString(title, L + 4, 32);
        if (sounding != null && params != null) {
            g.setFont(new Font("Serif", Font.PLAIN, 15));
            g.drawString(String.format("Sfc %.0f hPa / %.0f m MSL", params.sb.startP, params.surfaceElevation()),
                    L + 4 + 230, 31);
        }
    }

    private void drawValid(Graphics2D g) {

        String text = sounding.datetime == null ? "" : sounding.datetime;
        try {
            String[] parts = text.trim().split("[ T]");
            String[] d = parts[0].split("-");
            String[] months = {"JAN","FEB","MAR","APR","MAY","JUN","JUL","AUG","SEP","OCT","NOV","DEC"};
            text = parts[1].substring(0, 2) + "Z " + d[2] + months[Integer.parseInt(d[1]) - 1] + d[0];
        } catch (Exception ignored) { }
        g.setColor(Color.WHITE);
        g.setFont(new Font("SansSerif", Font.PLAIN, 14));
        g.drawString("valid:", 755, 706);
        g.setFont(new Font("SansSerif", Font.PLAIN, 24));
        g.drawString(text, 755, 735);
    }

    private double pressureAtHeightKm(double km) {
        if (sounding == null) {

            double h = km * 1000;
            return h <= 11000 ? 1013.25 * Math.pow(1 - 2.25577e-5 * h, 5.25588)
                    : 226.32 * Math.exp(-(h - 11000) / 6341.6);
        }
        double target = km * 1000;
        double pp = Double.NaN, ph = Double.NaN;
        for (SoundingData.Level l : sounding.levels) {
            if (!Double.isFinite(l.pressure) || !Double.isFinite(l.height)) continue;
            if (Double.isFinite(ph) && l.height >= target && ph <= target && l.height > ph) {
                double f = (target - ph) / (l.height - ph);
                return Math.exp(Math.log(pp) + f * (Math.log(l.pressure) - Math.log(pp)));
            }
            pp = l.pressure; ph = l.height;
        }
        return Double.NaN;
    }

    private static Color heightColor(double fraction) {
        Color[] stops = {
                new Color(0, 230, 255), new Color(0, 230, 80), new Color(255, 255, 0),
                new Color(255, 140, 0), new Color(255, 40, 40), new Color(255, 0, 220),
                new Color(255, 190, 255)
        };
        double f = Math.max(0, Math.min(1, fraction)) * (stops.length - 1);
        int i = Math.min(stops.length - 2, (int) f);
        double k = f - i;
        Color a = stops[i], b = stops[i + 1];
        return new Color((int) (a.getRed() + k * (b.getRed() - a.getRed())),
                (int) (a.getGreen() + k * (b.getGreen() - a.getGreen())),
                (int) (a.getBlue() + k * (b.getBlue() - a.getBlue())));
    }

    private Color pressureColor(double p) {
        return heightColor(Math.log(pBottom / p) / Math.log(pBottom / P_TOP));
    }

    private void drawWindBarbs(Graphics2D g, int x) {
        g.setColor(new Color(220, 220, 220));
        g.setStroke(new BasicStroke(1f));
        g.drawLine(x, T, x, B);
        double lastY = Double.POSITIVE_INFINITY;
        for (SoundingData.Level l : sounding.levels) {
            if (!Double.isFinite(l.pressure) || !Double.isFinite(l.windDirection)
                    || !Double.isFinite(l.windSpeed) || l.windSpeed < 0) continue;
            double y = yPressure(l.pressure);
            if (y < T || y > B || lastY - y < 9) continue;
            drawOneWindBarb(g, x, y, l.windDirection, l.windSpeed, pressureColor(l.pressure));
            lastY = y;
        }
    }

    private void drawOneWindBarb(Graphics2D g, double x, double y,
                                 double direction, double speed, Color color) {
        g.setColor(color);
        g.setStroke(new BasicStroke(1.1f));
        int remaining = (int) (Math.round(speed / 5.0) * 5);
        if (remaining == 0) {
            g.draw(new Ellipse2D.Double(x - 2.5, y - 2.5, 5, 5));
            return;
        }
        double angle = Math.toRadians(direction);
        double dx = Math.sin(angle), dy = -Math.cos(angle);
        double fx = -dy, fy = dx;
        if (sounding.latitude < 0) { fx = -fx; fy = -fy; }

        double length = 26;
        g.draw(new Line2D.Double(x, y, x + dx * length, y + dy * length));
        double at = length;
        while (remaining >= 50) {
            Path2D flag = new Path2D.Double();
            flag.moveTo(x + dx * at, y + dy * at);
            flag.lineTo(x + dx * at + fx * 9, y + dy * at + fy * 9);
            flag.lineTo(x + dx * (at - 6), y + dy * (at - 6));
            flag.closePath();
            g.fill(flag);
            at -= 7;
            remaining -= 50;
        }
        while (remaining >= 10) {
            feather(g, x + dx * at, y + dy * at, fx, fy, dx, dy, 9);
            at -= 4;
            remaining -= 10;
        }
        if (remaining >= 5) {
            if (at == length) at -= 4;
            feather(g, x + dx * at, y + dy * at, fx, fy, dx, dy, 4.5);
        }
    }

    private void feather(Graphics2D g, double x, double y, double fx, double fy,
                         double dx, double dy, double size) {
        g.draw(new Line2D.Double(x, y, x + fx * size + dx * size * 0.35, y + fy * size + dy * size * 0.35));
    }

    private static final int HX = 743, HY = 44, HW = 188, HH = 182;

    private double hodoScale(List<double[]> pts) {
        double max = 0;
        if (pts != null) for (double[] q : pts) max = Math.max(max, Math.hypot(q[0], q[1]));
        double ring = 45;
        for (double r : RING_STEPS) { ring = r; if (r >= max * 1.05 && r >= 45) break; }
        return ring;
    }

    private List<double[]> hodoPoints() {
        List<double[]> pts = new ArrayList<>();
        double ground = Double.NaN;
        for (SoundingData.Level l : sounding.levels) {
            if (!Double.isFinite(ground) && Double.isFinite(l.height)) ground = l.height;
            if (!Double.isFinite(l.pressure) || !Double.isFinite(l.windDirection)
                    || !Double.isFinite(l.windSpeed) || l.windSpeed < 0 || !Double.isFinite(l.height)) continue;
            if (l.height - ground > 9000) break;
            double r = Math.toRadians(l.windDirection);
            pts.add(new double[]{-l.windSpeed * Math.sin(r), -l.windSpeed * Math.cos(r), l.pressure});
        }
        return pts;
    }

    private void drawHodographFrame(Graphics2D g, double ringMax) {
        double cx = HX + HW / 2.0, cy = HY + HH / 2.0;
        double pxPerKt = (Math.min(HW, HH) / 2.0 - 4) / ringMax;
        Shape old = g.getClip();
        g.clipRect(HX, HY, HW, HH);
        g.setStroke(new BasicStroke(1f));
        g.setColor(new Color(235, 235, 235));
        g.draw(new Line2D.Double(HX, cy, HX + HW, cy));
        g.draw(new Line2D.Double(cx, HY, cx, HY + HH));
        g.setColor(new Color(200, 200, 200));
        g.setFont(new Font("SansSerif", Font.PLAIN, 12));
        for (double r = 15; r <= ringMax + 0.1; r += 15) {
            double rad = r * pxPerKt;
            g.draw(new Ellipse2D.Double(cx - rad, cy - rad, 2 * rad, 2 * rad));
            double a = Math.toRadians(225);
            g.drawString(String.valueOf((int) r), (float) (cx + Math.cos(a) * rad - 5),
                    (float) (cy - Math.sin(a) * rad + 4));
        }
        g.setClip(old);
        g.setColor(Color.WHITE);
        g.setFont(new Font("SansSerif", Font.PLAIN, 13));
        g.drawString("knots", HX + 6, HY + 14);
        g.setColor(HODO_FRAME);
        g.setStroke(new BasicStroke(2f));
        g.drawRect(HX, HY, HW, HH);
    }

    private void drawHodograph(Graphics2D g) {
        List<double[]> pts = hodoPoints();
        double ringMax = hodoScale(pts);
        drawHodographFrame(g, ringMax);
        if (pts.size() < 2) return;
        double cx = HX + HW / 2.0, cy = HY + HH / 2.0;
        double k = (Math.min(HW, HH) / 2.0 - 4) / ringMax;

        Shape old = g.getClip();
        g.clipRect(HX + 1, HY + 1, HW - 2, HH - 2);
        g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        for (int i = 1; i < pts.size(); i++) {
            double[] a = pts.get(i - 1), b = pts.get(i);
            g.setColor(pressureColor(b[2]));
            g.draw(new Line2D.Double(cx + a[0] * k, cy - a[1] * k, cx + b[0] * k, cy - b[1] * k));
        }

        double[] storm = params.southern ? params.lm : params.rm;
        if (storm != null) {
            double sx = cx + storm[0] * k, sy = cy - storm[1] * k;
            g.setColor(Color.WHITE);
            g.setStroke(new BasicStroke(1.8f));
            g.draw(new Line2D.Double(cx, cy, sx, sy));
            double ang = Math.atan2(sy - cy, sx - cx);
            Path2D head = new Path2D.Double();
            head.moveTo(sx, sy);
            head.lineTo(sx - 9 * Math.cos(ang - 0.4), sy - 9 * Math.sin(ang - 0.4));
            head.lineTo(sx - 9 * Math.cos(ang + 0.4), sy - 9 * Math.sin(ang + 0.4));
            head.closePath();
            g.fill(head);
        }
        g.setClip(old);
    }

    private static String num(double v, String f) {
        return Double.isFinite(v) ? String.format(f, v + 0.0) : "--";
    }

    private static double thetaE(double p, double t, double td) {
        double tk = t + 273.15, tdk = Math.min(td, t) + 273.15;
        double e = 6.112 * Math.exp(17.67 * (tdk - 273.15) / (tdk - 273.15 + 243.5));
        double r = 0.622 * e / (p - e);
        double tlcl = 1.0 / (1.0 / (tdk - 56) + Math.log(tk / tdk) / 800.0) + 56;
        double thl = tk * Math.pow(1000 / (p - e), 0.2854) * Math.pow(tk / tlcl, 0.28 * r);
        return thl * Math.exp((3.376 / tlcl - 0.00254) * r * 1000 * (1 + 0.81 * r));
    }

    private void box(Graphics2D g, int x, int y, int w, int h, String header, String[][] rows) {
        g.setColor(Color.BLACK);
        g.fillRect(x, y, w, h);
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(1.3f));
        g.drawRect(x, y, w, h);
        Font f = new Font("SansSerif", Font.PLAIN, 13);
        g.setFont(f);
        FontMetrics fm = g.getFontMetrics();
        int ty = y + 16;
        if (header != null) {
            g.drawString(header, x + (w - fm.stringWidth(header)) / 2, ty);
            g.drawLine(x, ty + 4, x + w, ty + 4);
            ty += 20;
        }
        for (String[] r : rows) {
            g.drawString(r[0], x + 6, ty);
            g.drawString(r[1], x + w - 8 - fm.stringWidth(r[1]), ty);
            ty += 16;
        }
    }

    private void drawParameterBoxes(Graphics2D g) {
        SoundingParams.Parcel sb = params.sb, mu = params.mu;
        int x = 768, w = 140;

        box(g, x, 280, w, 70, null, new String[][]{
                {"KI", num(params.kIndex, "%.0f")},
                {"SHOW", num(params.showalter, "%.1f")},
                {"TT", num(params.totalTotals, "%.0f")},
                {"PPW(mm)", num(params.pw, "%.1f")}});

        box(g, x, 352, w, 120, "Surface", new String[][]{
                {"Temp(\u00B0C)", num(sb.startT, "%.1f")},
                {"Dewp(\u00B0C)", num(sb.startTd, "%.1f")},
                {"\u03B8E(K)", num(thetaE(sb.startP, sb.startT, sb.startTd), "%.0f")},
                {"LI", num(sb.li, "%.0f")},
                {"CAPE(J/kg)", num(sb.cape, "%.0f")},
                {"CIN(J/kg)", num(sb.cin, "%.0f")}});

        box(g, x, 474, w, 106, "Most Unstable", new String[][]{
                {"Press(mb)", num(mu.startP, "%.0f")},
                {"\u03B8E(K)", num(thetaE(mu.startP, mu.startT, mu.startTd), "%.0f")},
                {"LI", num(mu.li, "%.0f")},
                {"CAPE(J/kg)", num(mu.cape, "%.0f")},
                {"CIN(J/kg)", num(mu.cin, "%.0f")}});

        double[] storm = params.southern ? params.lm : params.rm;
        box(g, x, 582, w, 106, "Hodograph", new String[][]{
                {"EHI 0-3", num(params.ehi03, "%.1f")},
                {"SRH 0-3", num(params.srh03, "%.0f")},
                {"StmDir", storm == null ? "--" : String.format("%.0f\u00B0", SoundingParams.dir(storm))},
                {"StmSpd(kt)", storm == null ? "--" : String.format("%.0f", SoundingParams.mag(storm))}});
    }
}
