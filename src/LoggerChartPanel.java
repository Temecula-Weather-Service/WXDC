import javax.swing.*;
import java.awt.*;
import java.awt.geom.Path2D;
import java.util.List;
import java.util.Locale;

final class LoggerChartPanel extends JPanel {
    private static final Color BACKGROUND = new Color(13, 20, 28);
    private static final Color GRID = new Color(58, 70, 84);
    private static final Color TEXT = new Color(226, 232, 240);
    private static final Color MUTED = new Color(160, 174, 190);
    private static final Color[] COLORS = {
            new Color(0, 205, 70),
            new Color(255, 45, 45),
            new Color(255, 205, 0)
    };
    private static final String[] NAMES = {"Temperature", "Pressure", "Humidity"};
    private static final String[] UNITS = {"C", "hPa", "%"};

    private String title = "";
    private double[] elapsed = new double[0];
    private double[][] series = {new double[0], new double[0], new double[0]};
    private final double[] mins = new double[3];
    private final double[] maxs = new double[3];
    private double xMin = 0;
    private double xMax = 1;

    LoggerChartPanel() {
        setBackground(BACKGROUND);
        setPreferredSize(new Dimension(800, 520));
    }

    void setData(String title, List<Double> elapsed, List<Double> temperature, List<Double> pressure, List<Double> humidity) {
        int n = Math.min(Math.min(elapsed.size(), temperature.size()), Math.min(pressure.size(), humidity.size()));
        this.title = title == null ? "" : title;
        this.elapsed = new double[n];
        this.series = new double[][]{new double[n], new double[n], new double[n]};
        for (int i = 0; i < n; i++) {
            this.elapsed[i] = elapsed.get(i);
            this.series[0][i] = temperature.get(i);
            this.series[1][i] = pressure.get(i);
            this.series[2][i] = humidity.get(i);
        }
        if (n == 0) {
            xMin = 0;
            xMax = 1;
        } else {
            xMin = this.elapsed[0];
            xMax = this.elapsed[0];
            for (double v : this.elapsed) {
                xMin = Math.min(xMin, v);
                xMax = Math.max(xMax, v);
            }
            if (xMax <= xMin) xMax = xMin + 1;
        }
        for (int s = 0; s < 3; s++) {
            if (n == 0) {
                mins[s] = 0;
                maxs[s] = 0;
            } else {
                double lo = this.series[s][0], hi = this.series[s][0];
                for (double v : this.series[s]) {
                    lo = Math.min(lo, v);
                    hi = Math.max(hi, v);
                }
                mins[s] = lo;
                maxs[s] = hi;
            }
        }
        repaint();
    }

    void clearData() {
        title = "";
        elapsed = new double[0];
        series = new double[][]{new double[0], new double[0], new double[0]};
        xMin = 0;
        xMax = 1;
        repaint();
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        super.paintComponent(graphics);
        Graphics2D g = (Graphics2D) graphics.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth();
            int h = getHeight();
            g.setColor(BACKGROUND);
            g.fillRect(0, 0, w, h);
            if (w < 80 || h < 80) return;

            int left = 68;
            int right = w - 28;
            int top = 46;
            int bottom = h - 48;
            int plotW = Math.max(10, right - left);
            int plotH = Math.max(10, bottom - top);

            g.setFont(new Font("SansSerif", Font.BOLD, 14));
            g.setColor(TEXT);
            if (!title.isEmpty()) drawCentered(g, title, w / 2, 24);

            g.setFont(new Font("SansSerif", Font.PLAIN, 11));
            g.setColor(GRID);
            g.setStroke(new BasicStroke(1));
            FontMetrics fm = g.getFontMetrics();
            for (int i = 0; i <= 4; i++) {
                int y = top + i * plotH / 4;
                g.drawLine(left, y, right, y);
                String label = (100 - i * 25) + "%";
                g.setColor(MUTED);
                g.drawString(label, left - fm.stringWidth(label) - 8, y + 4);
                g.setColor(GRID);
            }
            for (int i = 0; i <= 5; i++) {
                int x = left + i * plotW / 5;
                g.drawLine(x, top, x, bottom);
                double value = xMin + (xMax - xMin) * i / 5.0;
                String label = formatElapsed(value);
                g.setColor(MUTED);
                drawCentered(g, label, x, bottom + 20);
                g.setColor(GRID);
            }
            g.setColor(new Color(105, 122, 140));
            g.drawRect(left, top, plotW, plotH);
            drawCentered(g, "elapsed_seconds", w / 2, h - 8);

            if (elapsed.length == 0) {
                g.setColor(TEXT);
                g.setFont(new Font("SansSerif", Font.BOLD, 15));
                drawCentered(g, "No numeric data", w / 2, h / 2);
                return;
            }

            int[] order = {2, 1, 0};
            for (int index : order) drawSeries(g, index, left, top, plotW, plotH);
            drawLegend(g, left, top + 20, right);
        } finally {
            g.dispose();
        }
    }

    private void drawSeries(Graphics2D g, int s, int left, int top, int plotW, int plotH) {
        Path2D path = new Path2D.Double();
        double lo = mins[s];
        double hi = maxs[s];
        for (int i = 0; i < elapsed.length; i++) {
            double xFraction = xMax > xMin ? (elapsed[i] - xMin) / (xMax - xMin) : 0.5;
            double yFraction = hi > lo ? (series[s][i] - lo) / (hi - lo) : 0.5;
            double x = left + xFraction * plotW;
            double y = top + (1 - yFraction) * plotH;
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        g.setColor(COLORS[s]);
        g.setStroke(new BasicStroke(2.25f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(path);
        if (elapsed.length <= 240) {
            for (int i = 0; i < elapsed.length; i++) {
                double xFraction = xMax > xMin ? (elapsed[i] - xMin) / (xMax - xMin) : 0.5;
                double yFraction = hi > lo ? (series[s][i] - lo) / (hi - lo) : 0.5;
                int x = (int) Math.round(left + xFraction * plotW);
                int y = (int) Math.round(top + (1 - yFraction) * plotH);
                g.fillOval(x - 2, y - 2, 4, 4);
            }
        }
    }

    private void drawLegend(Graphics2D g, int left, int y, int right) {
        g.setFont(new Font("SansSerif", Font.PLAIN, 12));
        FontMetrics fm = g.getFontMetrics();
        int x = left + 10;
        int baseline = y;
        for (int s = 0; s < 3; s++) {
            String label = NAMES[s] + " " + formatValue(mins[s]) + " to " + formatValue(maxs[s]) + " " + UNITS[s];
            int width = 30 + fm.stringWidth(label);
            if (x + width > right && x > left + 10) {
                x = left + 10;
                baseline += 16;
            }
            g.setColor(COLORS[s]);
            g.setStroke(new BasicStroke(3));
            g.drawLine(x, baseline - 4, x + 22, baseline - 4);
            g.setColor(TEXT);
            g.drawString(label, x + 28, baseline);
            x += width + 18;
        }
        g.setColor(MUTED);
        g.setFont(new Font("SansSerif", Font.ITALIC, 11));
        g.drawString("Each series is scaled to its own min-max range.", left + 10, y + 34);
    }

    private static void drawCentered(Graphics2D g, String text, int x, int y) {
        FontMetrics fm = g.getFontMetrics();
        g.drawString(text, x - fm.stringWidth(text) / 2, y);
    }

    private static String formatValue(double v) {
        return String.format(Locale.US, "%.2f", v);
    }

    private static String formatElapsed(double v) {
        double span = Math.abs(v);
        if (span >= 3600) return String.format(Locale.US, "%.2fh", v / 3600.0);
        if (span >= 120) return String.format(Locale.US, "%.0fm", v / 60.0);
        return String.format(Locale.US, "%.0fs", v);
    }
}
