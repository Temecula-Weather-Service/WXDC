import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.util.*;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public class MapPanel extends JPanel {

    public static class Marker {
        public final String id;
        public final double lat, lon;
        public Marker(String id, double lat, double lon) { this.id = id; this.lat = lat; this.lon = lon; }
    }

    private static final int TILE = 256;
    private static final int MIN_ZOOM = 3, MAX_ZOOM = 18;
    private static final ExecutorService POOL = Executors.newFixedThreadPool(8, r -> {
        Thread t = new Thread(r, "map-tiles");
        t.setDaemon(true);
        return t;
    });

    private final BaseMap lines = new BaseMap();

    private final GpuTexturePanel gpu = new GpuTexturePanel();

    private double cx = 0.5, cy = 0.5;
    private int zoom = 4;

    private BufferedImage overlayImage;
    private SatelliteProvider.Band overlayBand;
    private double west, south, east, north;
    private float imageOpacity = 0.85f;
    private BufferedImage legend;
    private BufferedImage selWhite;

    private boolean panningEnabled = true;
    private Rectangle selectionRect = null;
    private Point dragStart = null;
    private java.util.function.Consumer<Rectangle> selectionListener = null;

    private RadarSweep radar;
    private boolean cpuRadar;
    private volatile String radarView = "";
    private int radarWidth, radarHeight;
    private double radarX, radarY, radarScale;
    private boolean radarSmooth;
    private final Set<RadarSweep> radarLoading = ConcurrentHashMap.newKeySet();
    private final Map<RadarSweep, BufferedImage> radarImages = Collections.synchronizedMap(new LinkedHashMap<RadarSweep, BufferedImage>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<RadarSweep, BufferedImage> e) {
            long bytes = 4L * Math.max(1, radarWidth) * Math.max(1, radarHeight);
            return size() > Math.max(8, Math.min(40, Runtime.getRuntime().maxMemory() / 4 / bytes));
        }
    });

    private final Map<RadarSweep, double[]> radarImageViews = Collections.synchronizedMap(new WeakHashMap<>());

    private List<RadarSweep> radarLoop = new ArrayList<>();
    private final ExecutorService painter = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "radar-painter");
        t.setDaemon(true);
        return t;
    });
    private final javax.swing.Timer settle = new javax.swing.Timer(150, e -> drawAhead());

    private final javax.swing.Timer warningsSettle = new javax.swing.Timer(120, e -> queueWarningsRaster());
    private Point cursor;
    private boolean centerProbe;

    private List<Warnings.Alert> warnings;
    private volatile boolean warningsOn;
    private java.time.Instant warningsAt;
    private int warningsVersion;
    private Warnings.Alert hoverWarning;
    private String hoverSevereTooltip;
    private Point hoverSeverePoint;
    private boolean tvsOn = true;
    private boolean hailOn = true;
    private final Map<Integer, BufferedImage> tvsIcons = new HashMap<>();
    private final Map<Integer, BufferedImage> hailIcons = new HashMap<>();
    private JDialog warningDialog;
    private BufferedImage warningsImage;
    private volatile String warningsView = "";
    private double warnNx0, warnNy0, warnNx1, warnNy1;
    private boolean warningsQueued;
    private int warnRasterZoom = -1, warnRasterW, warnRasterH;
    private final IdentityHashMap<Warnings.Alert, double[]> warnBoxes = new IdentityHashMap<>();

    private final JCheckBox smooth = new JCheckBox("Smoothing");
    private static final class Drawn {
        final BufferedImage image;
        final double x, y, scale;

        Drawn(BufferedImage image, double x, double y, double scale) {
            this.image = image;
            this.x = x;
            this.y = y;
            this.scale = scale;
        }
    }
    private volatile Drawn modelDrawing;
    private volatile ModelImage modelDrawn;
    private volatile String modelView = "";

    private String caption = "";
    private String attribution = "";
    private List<Marker> markers = new ArrayList<>();
    private String selectedMarker;
    private Consumer<String> markerListener;
    private Consumer<double[]> viewListener;

    public MapPanel() {
        setBackground(Color.BLACK);
        setView(38.5, -96.0, 4);
        settle.setRepeats(false);
        warningsSettle.setRepeats(false);

        setLayout(null);
        gpu.setScene(this::paintScene);
        add(gpu);
        smooth.setFocusable(false);
        smooth.setOpaque(false);
        smooth.setEnabled(false);
        smooth.setAlignmentX(Component.CENTER_ALIGNMENT);
        smooth.setFont(new Font("SansSerif", Font.PLAIN, 13));
        smooth.setToolTipText("Blend neighbouring radar gates and model grid points instead of drawing each one flat");
        smooth.addActionListener(e -> repaint());

        MouseAdapter mouse = new MouseAdapter() {
            Point press, last;

            @Override public void mousePressed(MouseEvent e) {
                press = last = e.getPoint();
                if (!panningEnabled) {
                    dragStart = e.getPoint();
                    selectionRect = new Rectangle(dragStart.x, dragStart.y, 0, 0);
                    repaint();
                }
            }

            @Override public void mouseDragged(MouseEvent e) {
                if (!panningEnabled && dragStart != null) {
                    int x = Math.min(dragStart.x, e.getX());
                    int y = Math.min(dragStart.y, e.getY());
                    int w = Math.abs(e.getX() - dragStart.x);
                    int h = Math.abs(e.getY() - dragStart.y);
                    selectionRect = new Rectangle(x, y, w, h);
                    repaint();
                    return;
                }
                double s = scale();
                cx -= (e.getX() - last.x) / s;
                cy = Math.max(0, Math.min(1, cy - (e.getY() - last.y) / s));
                last = e.getPoint();
                repaint();
                fireViewChanged();
            }

            @Override public void mouseReleased(MouseEvent e) {
                if (!panningEnabled && dragStart != null) {
                    Rectangle rect = selectionRect;
                    selectionRect = null;
                    dragStart = null;
                    repaint();
                    if (rect != null && rect.width > 8 && rect.height > 8 && selectionListener != null) {
                        selectionListener.accept(rect);
                    }
                    return;
                }
                if (press == null || press.distance(e.getPoint()) > 4) return;
                if (markerListener != null) {
                    Marker best = null;
                    double bestD = 12;
                    for (Marker m : markers) {
                        double d = Point.distance(sx(m.lon), sy(m.lat), e.getX(), e.getY());
                        if (d < bestD) { bestD = d; best = m; }
                    }
                    if (best != null) {
                        markerListener.accept(best.id);
                        return;
                    }
                }
                Warnings.Alert hit = hitWarning(e.getPoint());
                if (hit != null) showWarningText(hit);
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
        gpu.addMouseListener(mouse);
        gpu.addMouseMotionListener(mouse);
        MouseAdapter hover = new MouseAdapter() {

            @Override public void mouseMoved(MouseEvent e) {
                cursor = e.getPoint();
                Warnings.Alert hit = hitWarning(cursor);
                StormTracks.Cell trackHit = hit == null ? hitTrack(cursor) : null;
                String severeHit = hit == null && trackHit == null ? hitSevere(cursor) : null;
                if (hit != hoverWarning || trackHit != hoverTrack || severeHit != null
                        || !Objects.equals(severeHit, hoverSevereTooltip)) {
                    hoverWarning = hit;
                    hoverTrack = trackHit;
                    hoverSevereTooltip = severeHit;
                    hoverSeverePoint = severeHit == null ? null : cursor;
                    repaint();
                }
            }
            @Override public void mouseExited(MouseEvent e) {
                cursor = null;
                boolean wasHovering = hoverWarning != null || hoverTrack != null || hoverSevereTooltip != null;
                hoverWarning = null;
                hoverTrack = null;
                hoverSevereTooltip = null;
                hoverSeverePoint = null;
                if (wasHovering || radar != null) repaint();
            }
        };
        addMouseListener(hover);
        addMouseMotionListener(hover);
        gpu.addMouseListener(hover);
        gpu.addMouseMotionListener(hover);

        java.awt.event.MouseWheelListener wheel = e -> {
            int nz = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, zoom - (int) Math.signum(e.getPreciseWheelRotation())));
            if (nz == zoom) return;

            double dx = e.getX() - getWidth() / 2.0, dy = e.getY() - getHeight() / 2.0;
            double ux = cx + dx / scale(), uy = cy + dy / scale();
            zoom = nz;
            cx = ux - dx / scale();
            cy = Math.max(0, Math.min(1, uy - dy / scale()));
            repaint();
            fireViewChanged();
        };
        addMouseWheelListener(wheel);
        gpu.addMouseWheelListener(wheel);
        Colormaps.addListener(this::onColormapsChanged);
    }

    private void onColormapsChanged() {
        RadarRenderer.clearCaches();
        synchronized (radarImages) {
            radarImages.clear();
            radarImageViews.clear();
        }
        radarLoop.clear();
        radarView = "";
        cpuRadar = false;
        radarLoading.clear();
        warningsVersion++;
        warningsImage = null;
        warningsView = "";
        repaint();
    }

    public void refreshWarnings() {
        warningsVersion++;
        warningsImage = null;
        warningsView = "";
        repaint();
    }

    @Override public void doLayout() {
        gpu.setBounds(0, 0, getWidth(), getHeight());
    }

    public void setView(double lat, double lon, int z) {
        zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, z));
        cx = nx(lon);
        cy = ny(lat);
        repaint();
        fireViewChanged();
    }

    public double[] viewState() { return new double[]{cx, cy, zoom}; }

    public void applyView(double ncx, double ncy, int z) {
        zoom = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, z));
        cx = ncx;
        cy = Math.max(0, Math.min(1, ncy));
        repaint();
    }

    public void setViewListener(Consumer<double[]> l) { viewListener = l; }

    private void fireViewChanged() {
        if (viewListener != null) viewListener.accept(viewState());
    }

    public void setOverlayImage(BufferedImage img, double w, double s, double e, double n, float opacity) {
        overlayImage = img;
        west = w; south = s; east = e; north = n;
        imageOpacity = opacity;
        radar = null;
        showSmooth();
        repaint();
    }

    public void setSmoothing(boolean on) { smooth.setSelected(on); repaint(); }

    public boolean isSmoothing() { return smooth.isSelected(); }

    public void zoomIn() { zoomBy(1); }

    public void zoomOut() { zoomBy(-1); }

    public void zoomReset() { zoomTo(zoomLevel(3)); }

    private void zoomBy(int delta) { zoomTo(zoomLevel(zoom + delta)); }

    private int zoomLevel(int z) { return Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, z)); }

    private void zoomTo(int z) {
        double lon = cx * 360 - 180;
        double lat = Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * cy))));
        setView(lat, lon, z);
    }

    public JCheckBox smoothingBox() { return smooth; }

    public void setCenterProbe(boolean on) { centerProbe = on; repaint(); }

    public boolean isCenterProbe() { return centerProbe; }

    private JCheckBox centerProbeCheck;

    public JCheckBox centerProbeBox(String settingsKey) {
        if (centerProbeCheck == null) {
            centerProbeCheck = new JCheckBox("Center crosshair");
            centerProbeCheck.setMaximumSize(new Dimension(280, 30));
            centerProbeCheck.setAlignmentX(Component.CENTER_ALIGNMENT);
            centerProbeCheck.setHorizontalAlignment(SwingConstants.CENTER);
            centerProbeCheck.setFont(new Font("SansSerif", Font.PLAIN, 13));
            centerProbeCheck.setForeground(Ui.TEXT);
            centerProbeCheck.setOpaque(false);
            centerProbeCheck.setFocusable(false);
            centerProbeCheck.setToolTipText("Show a fixed crosshair in the center of the map and read the "
                    + "value under it (dBZ, kt/mph, NROT, temperature, ...) as you pan and zoom");
            centerProbeCheck.addActionListener(e -> {
                SettingsStore.saveBoolean(settingsKey, centerProbeCheck.isSelected());
                setCenterProbe(centerProbeCheck.isSelected());
            });
        }
        centerProbeCheck.setSelected(SettingsStore.getBoolean(settingsKey, false));
        setCenterProbe(centerProbeCheck.isSelected());
        return centerProbeCheck;
    }

    public void setOverlayBand(SatelliteProvider.Band band) { overlayBand = band; }

    public void setLegend(BufferedImage img) { legend = img; repaint(); }

    public void setRadar(RadarSweep sweep) {
        radar = sweep;
        overlayImage = null;
        showSmooth();
        repaint();
    }

    public void setRadarLoop(List<RadarSweep> sweeps) {
        radarLoop = new ArrayList<>(sweeps);
        settle.restart();
    }

    public void setWarnings(List<Warnings.Alert> alerts) {
        warnings = alerts == null ? null : new ArrayList<>(alerts);
        warningsVersion++;
        hoverWarning = null;
        warningsView = "";
        warningsImage = null;
        warnRasterZoom = -1;
        warnBoxes.clear();
        if (warnings != null) for (Warnings.Alert a : warnings) warnBoxes.put(a, bboxOf(a));
        repaint();
    }

    private static double[] bboxOf(Warnings.Alert a) {
        double minLon = Double.POSITIVE_INFINITY, maxLon = Double.NEGATIVE_INFINITY;
        double minLat = Double.POSITIVE_INFINITY, maxLat = Double.NEGATIVE_INFINITY;
        for (double[] ring : a.rings) {
            for (int i = 0; i + 1 < ring.length; i += 2) {
                minLon = Math.min(minLon, ring[i]); maxLon = Math.max(maxLon, ring[i]);
                minLat = Math.min(minLat, ring[i + 1]); maxLat = Math.max(maxLat, ring[i + 1]);
            }
        }
        return new double[]{minLon, maxLon, minLat, maxLat};
    }

    public void setWarningsAt(java.time.Instant t) {
        if (warningsAt == null ? t != null : !warningsAt.equals(t)) {
            warningsAt = t;
            warningsVersion++;
            repaint();
        }
    }

    public void setWarningsOn(boolean on) {
        warningsOn = on;
        if (!on) hoverWarning = null;
        repaint();
    }

    private StormTracks stormTracks;
    private float[] stormPastSegments, stormForecastSegments;

    private SevereWeather severeWeather;

    private BufferedImage hailSheet;
    private BufferedImage tvsSheet;

    private List<LightningTile> lightning;

    public void setStormTracks(StormTracks tracks) {
        stormTracks = tracks;
        hoverTrack = null;
        stormPastSegments = tracks == null ? null : segments(tracks, true);
        stormForecastSegments = tracks == null ? null : segments(tracks, false);
        repaint();
    }

    public void setSevereWeather(SevereWeather sw) {
        severeWeather = sw;
        repaint();
    }

    public void setTvsOn(boolean on) {
        tvsOn = on;
        if (!on) { hoverSevereTooltip = null; hoverSeverePoint = null; }
        repaint();
    }

    public void setHailOn(boolean on) {
        hailOn = on;
        if (!on) { hoverSevereTooltip = null; hoverSeverePoint = null; }
        repaint();
    }

    public void setLightning(List<LightningTile> tiles) {
        lightning = tiles == null ? null : new ArrayList<>(tiles);
        repaint();
    }

    private static float[] segments(StormTracks tracks, boolean past) {
        List<Float> out = new ArrayList<>();
        for (StormTracks.Cell cell : tracks.cells) {
            List<double[]> line = past ? cell.past : cell.forecast;
            for (int i = 0; i + 1 < line.size(); i++) {
                double[] a = line.get(i), b = line.get(i + 1);
                out.add((float) nx(a[1])); out.add((float) ny(a[0]));
                out.add((float) nx(b[1])); out.add((float) ny(b[0]));
            }
        }
        float[] arr = new float[out.size()];
        for (int i = 0; i < arr.length; i++) arr[i] = out.get(i);
        return arr;
    }

    private static final Font STORM_FONT = new Font("SansSerif", Font.BOLD, 11);
    private StormTracks.Cell hoverTrack;

    private void drawStormTracks(GpuTexturePanel.Frame f, double dpi) {
        if (stormTracks == null) return;
        if (stormPastSegments != null && stormPastSegments.length >= 4)
            f.lines(stormPastSegments, 0xFFFFFFFF, 2f, cx, cy, scale());
        if (stormForecastSegments != null && stormForecastSegments.length >= 4)
            f.lines(stormForecastSegments, 0xFFFFFFFF, 2f, cx, cy, scale());
        Sprites.Sprite dot = Sprites.stormDot(dpi);
        for (StormTracks.Cell cell : stormTracks.cells) {
            for (double[] m : cell.pastMarks) {
                double x = sx(m[1]), y = sy(m[0]);
                if (x >= -10 && y >= -10 && x <= getWidth() + 10 && y <= getHeight() + 10) f.sprite(dot, x, y);
            }
            for (double[] m : cell.forecastMarks) {
                double x = sx(m[1]), y = sy(m[0]);
                if (x >= -10 && y >= -10 && x <= getWidth() + 10 && y <= getHeight() + 10) f.sprite(dot, x, y);
            }
            double x = sx(cell.lon), y = sy(cell.lat);
            if (x < -30 || y < -30 || x > getWidth() + 30 || y > getHeight() + 30) continue;
            f.sprite(dot, x, y);
            f.sprite(Sprites.text(cell.id, STORM_FONT, Color.WHITE, Color.BLACK, dpi), (int) x + 7, (int) y - 4);
        }
    }

    private static final Font SEVERE_FONT = new Font("SansSerif", Font.BOLD, 10);

    private BufferedImage tvsIcon(int strength) {
        int value = Math.max(0, Math.min(19, strength));
        return tvsIcons.computeIfAbsent(value, v -> Sprites.loadImage("tvs-icon-" + v,
                "/icons/tvs/" + v + ".png", "src/resources/icons/tvs/" + v + ".png",
                "resources/icons/tvs/" + v + ".png"));
    }

    private BufferedImage hailIcon(double inches) {
        int value = Math.max(0, Math.min(19, (int) Math.round((inches - 0.5) * 8.0)));
        return hailIcons.computeIfAbsent(value, v -> Sprites.loadImage("hail-icon-" + v,
                "/icons/hail/" + v + ".png", "src/resources/icons/hail/" + v + ".png",
                "resources/icons/hail/" + v + ".png"));
    }

    private static Color hailColor(double inches) {
        if (inches < 1.00) return new Color(0, 205, 70);
        if (inches < 1.25) return new Color(145, 220, 35);
        if (inches < 1.50) return new Color(245, 220, 0);
        if (inches < 1.75) return new Color(255, 145, 0);
        if (inches < 2.00) return new Color(235, 45, 35);
        if (inches < 2.50) return new Color(220, 35, 190);
        return new Color(150, 65, 220);
    }

    private void drawSevereWeather(GpuTexturePanel.Frame f, double dpi) {
        if (severeWeather == null) return;
        if (tvsOn) {
            for (SevereWeather.Tvs t : severeWeather.tvs) {
                double x = sx(t.lon), y = sy(t.lat);
                if (x < -18 || y < -18 || x > getWidth() + 18 || y > getHeight() + 18) continue;
                BufferedImage icon = tvsIcon(t.strength);
                if (icon != null) {
                    double size = 24 * dpi;
                    f.imageDevice(icon, (x - 12) * dpi, (y - 12) * dpi,
                            (x + 12) * dpi, (y + 12) * dpi, 0, 0, 1, 1, 1f, true);
                } else {
                    f.sprite(Sprites.dot(new Color(220, 45, 45), dpi), x, y);
                    f.sprite(Sprites.text("TVS " + t.strength, SEVERE_FONT, Color.WHITE, Color.BLACK, dpi),
                            (int) x + 7, (int) y - 5);
                }
            }
        }
        if (hailOn) {
            for (SevereWeather.Hail h : severeWeather.hail) {
                double x = sx(h.lon), y = sy(h.lat);
                if (x < -18 || y < -18 || x > getWidth() + 18 || y > getHeight() + 18) continue;
                double size = Math.max(12, Math.min(25, 12 + h.sizeIn * 5));
                BufferedImage icon = hailIcon(h.sizeIn);
                if (icon != null) {
                    f.imageDevice(icon, (x - size / 2) * dpi, (y - size / 2) * dpi,
                            (x + size / 2) * dpi, (y + size / 2) * dpi, 0, 0, 1, 1, 1f, true);
                } else {
                    Sprites.Sprite fallback = Sprites.dot(hailColor(h.sizeIn), dpi);
                    f.sprite(fallback, x, y);
                }
            }
        }
    }

    private String hitSevere(Point p) {
        if (severeWeather == null || p == null) return null;
        double best = 13.0;
        String text = null;
        if (tvsOn) {
            for (SevereWeather.Tvs t : severeWeather.tvs) {
                double d = Math.hypot(sx(t.lon) - p.x, sy(t.lat) - p.y);
                if (d < best) { best = d; text = "TVS " + t.strength; }
            }
        }
        if (hailOn) {
            for (SevereWeather.Hail h : severeWeather.hail) {
                double d = Math.hypot(sx(h.lon) - p.x, sy(h.lat) - p.y);
                if (d < best) {
                    best = d;
                    text = "Hail: " + String.format(Locale.ROOT, "%.2fIN", h.sizeIn);
                }
            }
        }
        return text;
    }

    private void drawSevereTooltip(GpuTexturePanel.Frame f, double dpi) {
        if (hoverSevereTooltip == null || hoverSeverePoint == null) return;
        String text = hoverSevereTooltip;
        FontMetrics fm = Sprites.metrics(TOOLTIP_FONT);
        int wdt = fm.stringWidth(text) + 12, hgt = fm.getHeight() + 8;
        Color bg = Ui.PANEL, fg = Ui.TEXT, border = Ui.BORDER;
        Sprites.Sprite sprite = Sprites.make("severe-tip|" + text + "|" + bg.getRGB(), wdt, hgt, 0, 0, dpi, g -> {
            g.setColor(bg); g.fillRect(0, 0, wdt, hgt);
            g.setColor(border); g.drawRect(0, 0, wdt - 1, hgt - 1);
            g.setColor(fg); g.setFont(TOOLTIP_FONT); g.drawString(text, 5, 4 + fm.getAscent());
        });
        int x = hoverSeverePoint.x + 12, y = hoverSeverePoint.y - hgt - 12;
        if (x + wdt > getWidth()) x = hoverSeverePoint.x - wdt - 12;
        if (y < 2) y = hoverSeverePoint.y + 16;
        f.sprite(sprite, x, y);
    }

    private void drawLightning(GpuTexturePanel.Frame f, double dpi) {
        if (lightning == null) return;
        Sprites.Sprite ltgDot = Sprites.dot(new Color(255, 255, 0), dpi);
        for (LightningTile t : lightning) {
            double r = 2 + Math.min(6, Math.sqrt(t.count) / 2.0);
            Sprites.Sprite dot = Sprites.make("ltg|" + t.count, r * 2, r * 2, -r, -r, dpi, g -> {
                g.setColor(new Color(255, 255, 0));
                g.fillOval(0, 0, (int) (r * 2), (int) (r * 2));
                g.setColor(Color.BLACK);
                g.drawOval(0, 0, (int) (r * 2), (int) (r * 2));
            });
            double x = sx(t.lon), y = sy(t.lat);
            if (x < -10 || y < -10 || x > getWidth() + 10 || y > getHeight() + 10) continue;
            f.sprite(dot, x, y);
        }
    }

    private StormTracks.Cell hitTrack(Point p) {
        if (stormTracks == null || p == null) return null;
        StormTracks.Cell best = null;
        double bestDist = 7;
        for (StormTracks.Cell cell : stormTracks.cells) {
            double d = Math.hypot(sx(cell.lon) - p.x, sy(cell.lat) - p.y);
            for (double[] m : cell.pastMarks) d = Math.min(d, Math.hypot(sx(m[1]) - p.x, sy(m[0]) - p.y));
            for (double[] m : cell.forecastMarks) d = Math.min(d, Math.hypot(sx(m[1]) - p.x, sy(m[0]) - p.y));
            for (List<double[]> line : List.of(cell.past, cell.forecast)) {
                for (int i = 0; i + 1 < line.size(); i++) {
                    double x0 = sx(line.get(i)[1]), y0 = sy(line.get(i)[0]);
                    double x1 = sx(line.get(i + 1)[1]), y1 = sy(line.get(i + 1)[0]);
                    double dx = x1 - x0, dy = y1 - y0, len2 = dx * dx + dy * dy;
                    double t = len2 == 0 ? 0 : Math.max(0, Math.min(1, ((p.x - x0) * dx + (p.y - y0) * dy) / len2));
                    d = Math.min(d, Math.hypot(p.x - (x0 + t * dx), p.y - (y0 + t * dy)));
                }
            }
            if (d < bestDist) { bestDist = d; best = cell; }
        }
        return best;
    }

    private String trackTooltip(StormTracks.Cell cell) {
        StringBuilder sb = new StringBuilder();
        sb.append("Storm ").append(cell.id).append(" · ").append(cell.classification());
        if (!cell.forecastMarks.isEmpty()) {
            double[] m = cell.forecastMarks.get(0);
            double[] br = StormTracks.bearingRange(cell.lat, cell.lon, m[0], m[1]);
            sb.append("\nMovement ").append(Math.round(br[0])).append("° at ")
                    .append(Math.round(br[1] * 4 / 1.852)).append(" kt");
        } else {
            sb.append("\nNew storm");
        }
        if (!Double.isNaN(cell.hailSizeIn)) {
            sb.append("\nHail max ").append(String.format("%.2f", cell.hailSizeIn)).append(" in");
            if (cell.hailPoh >= 0) sb.append(" · POH ").append(cell.hailPoh).append("%");
            if (cell.hailPosh >= 0) sb.append(" · POSH ").append(cell.hailPosh).append("%");
        }
        double[] br = StormTracks.bearingRange(stormTracks.latitude, stormTracks.longitude, cell.lat, cell.lon);
        sb.append("\n").append(Math.round(br[1] / 1.852)).append(" nm / ").append(Math.round(br[0])).append("° from radar");
        sb.append("\nPast ").append(cell.pastMarks.size()).append(" · Forecast +").append(cell.forecastMarks.size() * 15).append(" min");
        return sb.toString();
    }

    private void drawStormTrackTooltip(GpuTexturePanel.Frame f, double dpi) {
        if (hoverTrack == null || cursor == null || hoverWarning != null) return;
        String text = trackTooltip(hoverTrack);
        String[] lines = text.split("\n");
        FontMetrics fm = Sprites.metrics(TOOLTIP_FONT);
        int maxW = 0;
        for (String ln : lines) maxW = Math.max(maxW, fm.stringWidth(ln));
        int wdt = maxW + 9, hgt = fm.getHeight() * lines.length + 7;
        Color bg = Ui.PANEL, fg = Ui.TEXT, border = Ui.BORDER;
        Sprites.Sprite sprite = Sprites.make("stipM|" + bg.getRGB() + "|" + fg.getRGB() + "|" + border.getRGB() + "|" + text, wdt, hgt, 0, 0, dpi, g -> {
            g.setColor(bg);
            g.fillRect(0, 0, wdt, hgt);
            g.setColor(border);
            g.drawRect(0, 0, wdt - 1, hgt - 1);
            g.setColor(fg);
            g.setFont(TOOLTIP_FONT);
            int y = 3 + fm.getAscent();
            for (String ln : lines) {
                g.drawString(ln, 4, y);
                y += fm.getHeight();
            }
        });
        int x = cursor.x + 12, y = cursor.y - hgt - 12;
        if (x + wdt > getWidth()) x = cursor.x - wdt - 12;
        if (y < 2) y = cursor.y + 16;
        f.sprite(sprite, x, y);
    }

    public void clearOverlay() {
        radarLoop = new ArrayList<>();
        legend = null;
        radar = null;
        overlayImage = null;
        modelDrawing = null;
        modelDrawn = null;
        showSmooth();
        repaint();
    }

    public void setPanningEnabled(boolean enabled) {
        panningEnabled = enabled;
        if (!enabled) {
            selectionRect = null;
            dragStart = null;
        }
        repaint();
    }

    public boolean isPanningEnabled() {
        return panningEnabled;
    }

    public void setSelectionRect(Rectangle rect) {
        selectionRect = rect;
        repaint();
    }

    public Rectangle getSelectionRect() {
        return selectionRect;
    }

    public void addSelectionListener(java.util.function.Consumer<Rectangle> listener) {
        selectionListener = listener;
    }

    private void showSmooth() {
        boolean usable = overlayImage instanceof ModelImage
                || (radar != null && radar.kind != RadarSweep.Kind.HYDROMETEOR);
        if (smooth.isEnabled() != usable) smooth.setEnabled(usable);
    }

    public void setCaption(String text) { caption = text; repaint(); }
    public void setAttribution(String text) { attribution = text; repaint(); }
    public void setMarkers(List<Marker> list) { markers = list; repaint(); }
    public void setSelectedMarker(String id) { selectedMarker = id; repaint(); }
    public void setMarkerListener(Consumer<String> l) { markerListener = l; }

    private double scale() { return TILE * Math.pow(2, zoom); }

    private static double nx(double lon) { return (lon + 180) / 360; }

    private static double ny(double lat) {
        double r = Math.toRadians(lat);
        return (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2;
    }

    private double sx(double lon) { return (nx(lon) - cx) * scale() + getWidth() / 2.0; }
    private double sy(double lat) { return (ny(lat) - cy) * scale() + getHeight() / 2.0; }

    @Override public void repaint() {
        super.repaint();

        if (gpu != null && !glRepaintPending) {
            glRepaintPending = true;
            gpu.repaint();
        }
    }

    private boolean glRepaintPending;
    private double lastDpi = 1;

    private void paintScene(GpuTexturePanel.Frame f) {
        glRepaintPending = false;
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        double dpi = f.dpi();
        lastDpi = dpi;
        if (radar != null) {
            drawRadar(f, dpi);
        } else if (overlayImage instanceof ModelImage) {
            drawModel(f, (ModelImage) overlayImage, dpi);
        } else if (overlayImage != null) {
            drawGeoImage(f, overlayImage, dpi);
        }
        drawStormTracks(f, dpi);
        drawSevereWeather(f, dpi);
        drawLightning(f, dpi);
        drawWarnings(f, dpi);
        lines.paint(f, cx, cy, scale(), w, h, zoom);
        drawMarkers(f, dpi);
        drawText(f, dpi);
        drawWarningTooltip(f, dpi);
        drawStormTrackTooltip(f, dpi);
        drawSevereTooltip(f, dpi);
        if (selectionRect != null) {
            if (selWhite == null) {
                selWhite = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB);
                selWhite.setRGB(0, 0, 0xFFFFFFFF);
            }
            int rx = selectionRect.x, ry = selectionRect.y, rw = selectionRect.width, rh = selectionRect.height;
            double d = dpi;
            f.imageDevice(selWhite, rx * d, ry * d, (rx + rw) * d, (ry + 1) * d, 0, 0, 1, 1, 1f, false);
            f.imageDevice(selWhite, rx * d, (ry + rh - 1) * d, (rx + rw) * d, (ry + rh) * d, 0, 0, 1, 1, 1f, false);
            f.imageDevice(selWhite, rx * d, ry * d, (rx + 1) * d, (ry + rh) * d, 0, 0, 1, 1, 1f, false);
            f.imageDevice(selWhite, (rx + rw - 1) * d, ry * d, (rx + rw) * d, (ry + rh) * d, 0, 0, 1, 1, 1f, false);
        }
        if (centerProbe) drawCenterProbe(f, dpi);
        if (overlayImage != null && legend != null)
            f.image(legend, 10, h - legend.getHeight() - 6, legend.getWidth(), legend.getHeight(), 1f, true);
        if (radar != null) drawRadarInfo(f, dpi);
    }

    private void drawGeoImage(GpuTexturePanel.Frame f, BufferedImage img, double dpi) {
        if (img instanceof GoesImage goes) {
            drawGoesBleeding(f, goes, dpi);
            return;
        }
        f.imageDevice(img, sx(west) * dpi, sy(north) * dpi, sx(east) * dpi, sy(south) * dpi,
                0, 0, 1, 1, imageOpacity, false);
    }

    static final class BleedOp {
        final double x0, y0, x1, y1, u0, v0, u1, v1;

        BleedOp(double x0, double y0, double x1, double y1, double u0, double v0, double u1, double v1) {
            this.x0 = x0; this.y0 = y0; this.x1 = x1; this.y1 = y1;
            this.u0 = u0; this.v0 = v0; this.u1 = u1; this.v1 = v1;
        }
    }

    static List<BleedOp> goesBleed(double x0, double y0, double x1, double y1,
                                  double vx0, double vy0, double vx1, double vy1) {
        List<BleedOp> ops = new ArrayList<>();
        if (x0 <= vx0 && x1 >= vx1 && y0 <= vy0 && y1 >= vy1) {
            ops.add(new BleedOp(x0, y0, x1, y1, 0, 0, 1, 1));
            return ops;
        }

        double bw = x1 - x0, bh = y1 - y0;
        double left = Math.max(0, vx0 - x0), right = Math.max(0, vx1 - x1);
        double top = Math.max(0, vy0 - y0), bottom = Math.max(0, vy1 - y1);
        double duL = bw > 0 ? left / bw : 0, duR = bw > 0 ? right / bw : 0;
        double dvT = bh > 0 ? top / bh : 0, dvB = bh > 0 ? bottom / bh : 0;

        ops.add(new BleedOp(x0, y0, x1, y1, 0, 0, 1, 1));
        if (left > 0) ops.add(new BleedOp(x0 - left, y0, x0, y1, -duL, 0, 0, 1));
        if (right > 0) ops.add(new BleedOp(x1, y0, x1 + right, y1, 1, 0, 1 + duR, 1));
        if (top > 0) ops.add(new BleedOp(x0, y0 - top, x1, y0, 0, -dvT, 1, 0));
        if (bottom > 0) ops.add(new BleedOp(x0, y1, x1, y1 + bottom, 0, 1, 1, 1 + dvB));
        if (left > 0 && top > 0)
            ops.add(new BleedOp(x0 - left, y0 - top, x0, y0, -duL, -dvT, 0, 0));
        if (right > 0 && top > 0)
            ops.add(new BleedOp(x1, y0 - top, x1 + right, y0, 1, -dvT, 1 + duR, 0));
        if (left > 0 && bottom > 0)
            ops.add(new BleedOp(x0 - left, y1, x0, y1 + bottom, -duL, 1, 0, 1 + dvB));
        if (right > 0 && bottom > 0)
            ops.add(new BleedOp(x1, y1, x1 + right, y1 + bottom, 1, 1, 1 + duR, 1 + dvB));
        return ops;
    }

    private void drawGoesBleeding(GpuTexturePanel.Frame f, GoesImage img, double dpi) {
        double x0 = sx(west) * dpi, x1 = sx(east) * dpi;
        double y0 = sy(north) * dpi, y1 = sy(south) * dpi;
        for (BleedOp op : goesBleed(x0, y0, x1, y1, 0, 0, getWidth() * dpi, getHeight() * dpi)) {
            f.imageDevice(img, op.x0, op.y0, op.x1, op.y1, op.u0, op.v0, op.u1, op.v1,
                    imageOpacity, false);
        }
    }

    private void drawModel(GpuTexturePanel.Frame f, ModelImage model, double dpi) {
        int w = (int) Math.ceil(getWidth() * dpi), h = (int) Math.ceil(getHeight() * dpi);
        boolean blend = smooth.isSelected();
        String view = cx + "," + cy + "," + zoom + "," + w + "x" + h + "," + dpi + "," + blend;
        if (model != modelDrawn || !view.equals(modelView)) {
            modelDrawn = model;
            modelView = view;
            double renderX = deviceX(w, dpi), renderY = deviceY(h, dpi), renderScale = scale() * dpi;
            int contourWidth = Math.max(1, (int) Math.round(dpi));
            painter.execute(() -> {
                if (model != modelDrawn || !view.equals(modelView)) return;
                BufferedImage rendered = model.render(w, h, renderX, renderY, renderScale, blend, contourWidth, true);
                SwingUtilities.invokeLater(() -> {
                    if (model == modelDrawn && view.equals(modelView)) {
                        modelDrawing = new Drawn(rendered, renderX, renderY, renderScale);
                        repaint();
                    }
                });
            });
        }
        Drawn d = modelDrawing;
        if (d == null) {
            drawGeoImage(f, model, dpi);
            return;
        }
        double s = scale();
        double worldW = d.image.getWidth() / d.scale, worldH = d.image.getHeight() / d.scale;
        double x0 = ((d.x - worldW / 2 - cx) * s + getWidth() / 2.0) * dpi;
        double y0 = ((d.y - worldH / 2 - cy) * s + getHeight() / 2.0) * dpi;
        boolean exact = Math.abs(d.scale - s * dpi) < 1e-9 * d.scale;
        f.imageDevice(d.image, x0, y0, x0 + worldW * s * dpi, y0 + worldH * s * dpi, 0, 0, 1, 1, imageOpacity, !exact);
    }

    private double deviceX(int w, double dpi) { return cx + (w / dpi - getWidth()) / 2 / scale(); }
    private double deviceY(int h, double dpi) { return cy + (h / dpi - getHeight()) / 2 / scale(); }

    private void drawRadar(GpuTexturePanel.Frame f, double dpi) {
        WxdcColors.Scale palette = Colormaps.radarScale(radar.kind.name());
        if (!cpuRadar) {
            if (f.radar(radar, cx, cy, scale(), smooth.isSelected(), 0.85f, palette)) return;
            cpuRadar = true;
        }
        drawRadarCpu(f, dpi);
    }

    private void drawRadarCpu(GpuTexturePanel.Frame f, double dpi) {
        int w = (int) Math.ceil(getWidth() * dpi), h = (int) Math.ceil(getHeight() * dpi);
        WxdcColors.Scale palette = Colormaps.radarScale(radar.kind.name());
        boolean blend = smooth.isSelected();
        String view = cx + "," + cy + "," + zoom + "," + w + "x" + h + "," + dpi + "," + blend + ","
                + (palette == null ? "default" : "custom");
            if (!view.equals(radarView)) {
                radarView = view;
                radarWidth = w;
                radarHeight = h;
            radarX = deviceX(w, dpi);
            radarY = deviceY(h, dpi);
            radarScale = scale() * dpi;
            radarSmooth = blend;
            settle.restart();
        }
        RadarSweep requested = radar;
        BufferedImage img;
        double[] iv;
        synchronized (radarImages) {
            img = radarImages.get(requested);
            iv = img == null ? null : radarImageViews.get(requested);
        }
        boolean exact = img != null && iv != null && iv[0] == radarX && iv[1] == radarY && iv[2] == radarScale
                && img.getWidth() == radarWidth && img.getHeight() == radarHeight;
        if (img != null && iv != null) {
            if (exact) {
                f.imageDevice(img, 0, 0, img.getWidth(), img.getHeight(), 0, 0, 1, 1, 0.85f, false);
            } else {

                double cur = scale() * dpi;
                double iw = img.getWidth() / 2.0 / iv[2], ih = img.getHeight() / 2.0 / iv[2];
                double x0 = (iv[0] - iw - cx) * cur + getWidth() * dpi / 2.0;
                double x1 = (iv[0] + iw - cx) * cur + getWidth() * dpi / 2.0;
                double y0 = (iv[1] - ih - cy) * cur + getHeight() * dpi / 2.0;
                double y1 = (iv[1] + ih - cy) * cur + getHeight() * dpi / 2.0;
                f.imageDevice(img, x0, y0, x1, y1, 0, 0, 1, 1, 0.85f, true);
            }
        }
        if (!exact && radarLoading.add(requested)) {
            int rw = radarWidth, rh = radarHeight;
            double rx = radarX, ry = radarY, rs = radarScale;
            boolean smoothNow = radarSmooth;
            WxdcColors.Scale paletteNow = palette;
            painter.execute(() -> {
                BufferedImage rendered = RadarRenderer.render(requested, rw, rh, rx, ry, rs, smoothNow, paletteNow);
                synchronized (radarImages) {
                    radarImages.put(requested, rendered);
                    radarImageViews.put(requested, new double[]{rx, ry, rs});
                }
                radarLoading.remove(requested);
                SwingUtilities.invokeLater(this::repaint);
            });
        }
    }

    private void drawAhead() {
        int w = radarWidth, h = radarHeight;
        if (w <= 0 || h <= 0 || radarView.isEmpty()) return;
        String view = radarView;
        double x = radarX, y = radarY, s = radarScale;
        boolean blend = radarSmooth;
        long room = Math.max(8, Math.min(40, Runtime.getRuntime().maxMemory() / 4 / (4L * w * h)));
        for (int i = radarLoop.size() - 1; i >= 0 && i >= radarLoop.size() - room; i--) {
            RadarSweep sweep = radarLoop.get(i);
            double[] iv;
            synchronized (radarImages) { iv = radarImages.containsKey(sweep) ? radarImageViews.get(sweep) : null; }
            if (iv != null && iv[0] == x && iv[1] == y && iv[2] == s) continue;
            painter.execute(() -> {
                if (!view.equals(radarView)) return;
                BufferedImage img = RadarRenderer.render(sweep, w, h, x, y, s, blend,
                        Colormaps.radarScale(sweep.kind.name()));
                SwingUtilities.invokeLater(() -> {
                    if (view.equals(radarView)) synchronized (radarImages) {
                        radarImages.put(sweep, img);
                        radarImageViews.put(sweep, new double[]{x, y, s});
                    }
                });
            });
        }
    }

    private String warningsKey() {
        return cx + "," + cy + "," + zoom + "," + getWidth() + "x" + getHeight() + "|" + warningsVersion;
    }

    private void drawWarnings(GpuTexturePanel.Frame f, double dpi) {
        if (warnings == null || !warningsOn) return;
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        String view = warningsKey();
        if (!view.equals(warningsView) && !warningsQueued) {
            if (warningsImage == null || warnRasterZoom != zoom || warnRasterW != w || warnRasterH != h) {

                warningsSettle.stop();
                queueWarningsRaster();
            } else {

                warningsSettle.restart();
            }
        }
        BufferedImage img = warningsImage;
        if (img == null) return;
        double x0 = (warnNx0 - cx) * scale() + w / 2.0;
        double y0 = (warnNy0 - cy) * scale() + h / 2.0;
        double x1 = (warnNx1 - cx) * scale() + w / 2.0;
        double y1 = (warnNy1 - cy) * scale() + h / 2.0;
        f.imageDevice(img, x0 * dpi, y0 * dpi, x1 * dpi, y1 * dpi, 0, 0, 1, 1, 1f, true);
    }

    private void queueWarningsRaster() {
        if (warningsQueued || warnings == null || !warningsOn) return;
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        String wanted = warningsKey();
        if (wanted.equals(warningsView)) return;
        warningsQueued = true;
        List<Warnings.Alert> snapshot = warnings;
        java.time.Instant at = warningsAt;
        int wz = zoom;
        double rcx = cx, rcy = cy, rScale = scale();
        painter.execute(() -> {
            BufferedImage img = renderWarnings(snapshot, at, w, h, rcx, rcy, rScale, lastDpi);
            SwingUtilities.invokeLater(() -> {
                warningsQueued = false;
                if (wz == zoom && w == getWidth() && h == getHeight()) {

                    warningsImage = img;
                    warningsView = wanted;
                    warnRasterZoom = wz;
                    warnRasterW = w;
                    warnRasterH = h;
                    warnNx0 = rcx - w / 2.0 / rScale;
                    warnNy0 = rcy - h / 2.0 / rScale;
                    warnNx1 = rcx + w / 2.0 / rScale;
                    warnNy1 = rcy + h / 2.0 / rScale;
                }
                repaint();
            });
        });
    }

    private static BufferedImage renderWarnings(List<Warnings.Alert> alerts, java.time.Instant at, int w, int h,
                                                double cx, double cy, double scale, double dpi) {
        int iw = Math.max(1, (int) Math.ceil(w * dpi)), ih = Math.max(1, (int) Math.ceil(h * dpi));
        BufferedImage img = new BufferedImage(iw, ih, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            for (Warnings.Alert alert : alerts) {
                if (at != null && !alert.activeAt(at)) continue;
                Path2D path = new Path2D.Double();
                for (double[] ring : alert.rings) {
                    for (int i = 0; i + 1 < ring.length; i += 2) {
                        double px = ((nx(ring[i]) - cx) * scale + w / 2.0) * dpi;
                        double py = ((ny(ring[i + 1]) - cy) * scale + h / 2.0) * dpi;
                        if (i == 0) path.moveTo(px, py); else path.lineTo(px, py);
                    }
                    path.closePath();
                }
                boolean dashed = !alert.category.warning;
                float[] dash = dashed ? new float[]{(float) (9 * dpi), (float) (6 * dpi)} : null;
                g.setColor(Warnings.outlineColor());
                g.setStroke(dashed
                        ? new BasicStroke((float) ((Warnings.outlineWidth() + 2.4) * dpi), BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER,
                                (float) (1.6 * dpi), dash, 0f)
                        : new BasicStroke((float) ((Warnings.outlineWidth() + 2.4) * dpi)));
                g.draw(path);
                g.setColor(alert.category.stroke());
                g.setStroke(dashed
                        ? new BasicStroke((float) (Warnings.outlineWidth() * dpi), BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER,
                                (float) (1.6 * dpi), dash, 0f)
                        : new BasicStroke((float) (Warnings.outlineWidth() * dpi)));
                g.draw(path);
            }
        } finally {
            g.dispose();
        }
        return img;
    }

    private Warnings.Alert hitWarning(Point p) {
        if (warnings == null || !warningsOn || p == null) return null;
        double tolerance = Math.max(5.0, Warnings.outlineWidth() + 3.0);
        Warnings.Alert found = null;
        double best = tolerance;
        for (Warnings.Alert alert : warnings) {
            if (warningsAt != null && !alert.activeAt(warningsAt)) continue;
            for (double[] ring : alert.rings) {
                if (ring.length < 4) continue;
                int count = ring.length / 2;
                for (int i = 0; i < count; i++) {
                    int j = (i + 1) % count;
                    double x0 = sx(ring[i * 2]), y0 = sy(ring[i * 2 + 1]);
                    double x1 = sx(ring[j * 2]), y1 = sy(ring[j * 2 + 1]);
                    double dx = x1 - x0, dy = y1 - y0;
                    double len2 = dx * dx + dy * dy;
                    double t = len2 == 0 ? 0 : Math.max(0, Math.min(1,
                            ((p.x - x0) * dx + (p.y - y0) * dy) / len2));
                    double d = Math.hypot(p.x - (x0 + t * dx), p.y - (y0 + t * dy));
                    if (d < best) { best = d; found = alert; }
                }
            }
        }
        return found;
    }

    private static boolean insideRing(double[] ring, double lon, double lat) {
        boolean in = false;
        for (int i = 0, j = ring.length - 2; i < ring.length; j = i, i += 2) {
            double xi = ring[i], yi = ring[i + 1], xj = ring[j], yj = ring[j + 1];
            if ((yi > lat) != (yj > lat) && lon < (xj - xi) * (lat - yi) / (yj - yi) + xi) in = !in;
        }
        return in;
    }

    private void drawWarningTooltip(GpuTexturePanel.Frame f, double dpi) {
        if (hoverWarning == null || cursor == null || !warningsOn) return;
        String text = hoverWarning.tooltip(warningsAt);
        String[] lines = text.split("\n");
        FontMetrics fm = Sprites.metrics(TOOLTIP_FONT);
        int maxW = 0;
        for (String ln : lines) maxW = Math.max(maxW, fm.stringWidth(ln));
        int wdt = maxW + 9, hgt = fm.getHeight() * lines.length + 7;
        Color bg = Ui.PANEL, fg = Ui.TEXT, border = Ui.BORDER;
        Sprites.Sprite sprite = Sprites.make("wtipM|" + bg.getRGB() + "|" + fg.getRGB() + "|" + border.getRGB() + "|" + text, wdt, hgt, 0, 0, dpi, g -> {
            g.setColor(bg);
            g.fillRect(0, 0, wdt, hgt);
            g.setColor(border);
            g.drawRect(0, 0, wdt - 1, hgt - 1);
            g.setColor(fg);
            g.setFont(TOOLTIP_FONT);
            int y = 3 + fm.getAscent();
            for (String ln : lines) {
                g.drawString(ln, 4, y);
                y += fm.getHeight();
            }
        });
        int x = cursor.x + 12, y = cursor.y - hgt - 12;
        if (x + wdt > getWidth()) x = cursor.x - wdt - 12;
        if (y < 2) y = cursor.y + 16;
        f.sprite(sprite, x, y);
    }

    private void showWarningText(Warnings.Alert alert) {
        if (warningDialog != null) warningDialog.dispose();
        String text = alert.description != null ? alert.description
                : alert.headline != null ? alert.headline : alert.event;
        JTextArea area = new JTextArea(text);
        area.setEditable(false);
        area.setLineWrap(true);
        area.setWrapStyleWord(true);
        area.setFont(new Font("SansSerif", Font.PLAIN, 13));
        JScrollPane scroll = new JScrollPane(area);
        Window owner = SwingUtilities.getWindowAncestor(this);
        warningDialog = new JDialog(owner, alert.event, Dialog.ModalityType.MODELESS);
        warningDialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
        warningDialog.add(scroll);
        warningDialog.setSize(560, 420);
        warningDialog.setLocationRelativeTo(this);
        warningDialog.setVisible(true);

        if (alert.description == null && alert.productId != null) {
            area.setText(alert.event + "\n\nLoading warning text...");
            JDialog dialog = warningDialog;
            POOL.submit(() -> {
                Warnings.enrich(alert);
                SwingUtilities.invokeLater(() -> {
                    if (warningDialog == dialog && dialog.isDisplayable())
                        area.setText(alert.description != null ? alert.description : alert.event);
                    repaint();
                });
            });
        }
    }

    private void drawCenterProbe(GpuTexturePanel.Frame f, double dpi) {
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        double px = w / 2.0, py = h / 2.0;
        f.sprite(Sprites.crosshair(dpi), px, py);

        double lon = cx * 360 - 180;
        double lat = Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * cy))));
        String text = probeReadout(lat, lon);
        Sprites.Sprite box = Sprites.box(text, READOUT_FONT, Ui.PANEL, Ui.TEXT, Ui.BORDER, 24, 16, dpi);
        double bw = box.image.getWidth() / dpi, bh = box.image.getHeight() / dpi;
        double x = px + 18, y = py + 18;
        if (x + bw > w - 4) x = px - bw - 18;
        if (y + bh > h - 4) y = py - bh - 18;
        f.sprite(box, Math.max(4, x), Math.max(4, y));
    }

    private String probeReadout(double lat, double lon) {
        if (radar != null) {
            String text = RadarRenderer.readout(radar, lat, lon, smooth.isSelected());
            if (text != null) return text;
        } else if (overlayImage instanceof ModelImage model) {
            float v = model.sample(lat, lon, smooth.isSelected());
            if (!Float.isNaN(v)) {
                String units = ModelColors.units(model.product());
                String value = model.product() != null && model.product().contains("Precip")
                        ? String.format("%.2f", v) : String.format("%.1f", v);
                return units.isEmpty() ? String.format("%s   %.2f°, %.2f°", value, lat, lon)
                        : String.format("%s %s   %.2f°, %.2f°", value, units, lat, lon);
            }
        } else if (overlayImage instanceof GoesImage goes && overlayBand != null) {
            String text = satelliteReadout(goes, lat, lon);
            if (text != null) return text;
        }
        return String.format("%.2f°, %.2f° · no data", lat, lon);
    }

    private String satelliteReadout(GoesImage goes, double lat, double lon) {
        if (lon < goes.west || lon > goes.east || lat < goes.south || lat > goes.north) return null;
        double fx = (nx(lon) - nx(goes.west)) / (nx(goes.east) - nx(goes.west)) * goes.getWidth();
        double fy = (ny(lat) - ny(goes.north)) / (ny(goes.south) - ny(goes.north)) * goes.getHeight();
        int px = (int) Math.floor(fx), py = (int) Math.floor(fy);
        if (px < 0 || py < 0 || px >= goes.getWidth() || py >= goes.getHeight()) return null;
        int argb;
        if (smooth.isSelected()) {
            double ax = fx - px, ay = fy - py;
            double a = 0, r = 0, g = 0, b = 0;
            for (int dy = 0; dy <= 1; dy++) for (int dx = 0; dx <= 1; dx++) {
                int x = px + dx, y = py + dy;
                if (x >= goes.getWidth() || y >= goes.getHeight()) continue;
                double wgt = (dx == 0 ? 1 - ax : ax) * (dy == 0 ? 1 - ay : ay);
                int p = goes.getRGB(x, y);
                a += wgt * (p >>> 24); r += wgt * (p >> 16 & 255); g += wgt * (p >> 8 & 255); b += wgt * (p & 255);
            }
            if (a < 10) return null;
            argb = (int) Math.round(a) << 24 | (int) Math.round(r) << 16 | (int) Math.round(g) << 8 | (int) Math.round(b);
        } else {
            argb = goes.getRGB(px, py);
            if (argb >>> 24 < 10) return null;
        }
        double v = SatelliteColors.valueOf(overlayBand, argb);
        return overlayBand.kind == SatelliteColors.Kind.VISIBLE
                ? String.format("%.3f reflectance   %.2f°, %.2f°", v, lat, lon)
                : String.format("%.1f °C   %.2f°, %.2f°", v, lat, lon);
    }

    private void drawRadarInfo(GpuTexturePanel.Frame f, double dpi) {
        Dimension size = RadarRenderer.legendSize(radar.kind);
        RadarSweep.Kind kind = radar.kind;
        Sprites.Sprite legendSprite = Sprites.make("l|" + kind, size.width, size.height, 0, 0, dpi,
                g -> RadarRenderer.drawLegend(g, kind, size.height));
        f.sprite(legendSprite, 0, getHeight() - size.height);
        if (cursor == null || centerProbe) return;
        double mx = cx + (cursor.x - getWidth() / 2.0) / scale(), my = cy + (cursor.y - getHeight() / 2.0) / scale();
        double lat = Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * my))));
        String text = RadarRenderer.readout(radar, lat, mx * 360 - 180);
        if (text == null) return;
        f.sprite(Sprites.box(text, READOUT_FONT, Ui.PANEL, Ui.TEXT, Ui.BORDER, 24, 16, dpi), 10, 42);
    }

    private static final Font MARKER_FONT = new Font("SansSerif", Font.BOLD, 10);
    private static final Font TOOLTIP_FONT = new Font("Dialog", Font.PLAIN, 12);
    private static final Font READOUT_FONT = new Font("SansSerif", Font.BOLD, 12);
    private static final Font CAPTION_FONT = new Font("SansSerif", Font.BOLD, 13);
    private static final Font SMALL_FONT = new Font("SansSerif", Font.PLAIN, 10);

    private void drawMarkers(GpuTexturePanel.Frame f, double dpi) {
        for (Marker m : markers) {
            double x = sx(m.lon), y = sy(m.lat);
            if (x < -10 || y < -10 || x > getWidth() + 10 || y > getHeight() + 10) continue;
            boolean selected = m.id.equals(selectedMarker);
            f.sprite(Sprites.dot(selected, dpi), x, y);
            if (selected || zoom >= 6) f.sprite(Sprites.text(m.id, MARKER_FONT, Color.WHITE, null, dpi), (int) x + 8, (int) y + 4);
        }
    }

    private void drawText(GpuTexturePanel.Frame f, double dpi) {
        if (!caption.isEmpty()) {
            f.sprite(Sprites.box(caption, CAPTION_FONT, Ui.PANEL, Ui.TEXT, Ui.BORDER, 26, 18, dpi), 10, 10);
        }
        String text = attribution.isEmpty() ? "Map: Natural Earth" : attribution + "  ·  Map: Natural Earth";
        int width = Sprites.metrics(SMALL_FONT).stringWidth(text);
        f.sprite(Sprites.text(text, SMALL_FONT, new Color(170, 180, 195), null, dpi), getWidth() - width - 8, getHeight() - 8);
    }

    private void calculate() {

    }
}
