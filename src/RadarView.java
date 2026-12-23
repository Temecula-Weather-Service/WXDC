import javax.swing.*;
import java.awt.*;
import java.awt.event.HierarchyEvent;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

public class RadarView extends JPanel {

    private static final DateTimeFormatter CLOCK =
            DateTimeFormatter.ofPattern("MM/dd HH:mm'Z'").withZone(ZoneOffset.UTC);

    private static final int LEVEL2_FRAMES = 10;
    private static final int LEVEL3_FRAMES = 30;
    private static final int MOSAIC_FRAMES = 30;

    private static final class Product {
        final String name;
        final RadarSweep.Kind kind;
        final String[][] codes;

        Product(String name, RadarSweep.Kind kind, String[][] codes) {
            this.name = name;
            this.kind = kind;
            this.codes = codes;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    private static final Product[] LEVEL3 = {
            new Product("Reflectivity", null, new String[][]{
                    {"N0B", "N0Q"}, {"N1B", "N1Q"}, {"N2B", "N2Q"}, {"N3B", "N3Q"}
            }),
            new Product("Velocity", null, new String[][]{
                    {"N0G", "N0U"}, {"N1G", "N1U"}, {"N2U"}, {"N3U"}
            }),
            new Product("Storm-Relative Velocity", null, new String[][]{
                    {"N0S"}, {"N1S"}, {"N2S"}, {"N3S"}
            }),
            new Product("Correlation Coefficient", null, new String[][]{
                    {"N0C"}, {"N1C"}, {"N2C"}, {"N3C"}
            }),
            new Product("Differential Reflectivity", null, new String[][]{
                    {"N0X"}, {"N1X"}, {"N2X"}, {"N3X"}
            }),
            new Product("Specific Differential Phase", null, new String[][]{
                    {"N0K"}, {"N1K"}, {"N2K"}, {"N3K"}
            }),
            new Product("Hydrometeor Class", null, new String[][]{
                    {"N0H"}, {"N1H"}, {"N2H"}, {"N3H"}
            }),

            new Product("Echo Tops", null, new String[][]{
                    {"NET"}, {"NET"}, {"NET"}, {"NET"}
            }),
            new Product("Enhanced Echo Tops", null, new String[][]{
                    {"EET"}, {"EET"}, {"EET"}, {"EET"}
            }),
            new Product("Vertically Integrated Liquid", null, new String[][]{
                    {"NVL"}, {"NVL"}, {"NVL"}, {"NVL"}
            }),
            new Product("Maximum Expected Hail Size", RadarSweep.Kind.MEHS, new String[][]{
                    {"NHI"}, {"NHI"}, {"NHI"}, {"NHI"}
            }),

            new Product("Normalized Rotation", RadarSweep.Kind.NROT, new String[][]{
                    {"N0G", "N0U"}, {"N1G", "N1U"}, {"N2U"}, {"N3U"}
            })
    };

    private static final Product[] LEVEL2 = {
            new Product("Reflectivity", RadarSweep.Kind.REFLECTIVITY, null),
            new Product("Velocity (not dealiased)", RadarSweep.Kind.VELOCITY, null),
            new Product("Spectrum Width", RadarSweep.Kind.SPECTRUM_WIDTH, null),
            new Product("Correlation Coefficient", RadarSweep.Kind.CC, null),
            new Product("Differential Reflectivity", RadarSweep.Kind.ZDR, null),
            new Product("Differential Phase", RadarSweep.Kind.PHI, null)
    };

    private final MapPanel map = new MapPanel();
    private final MapPanel map2 = new MapPanel();
    private final MapPanel map3 = new MapPanel();
    private final MapPanel map4 = new MapPanel();

    private final List<MapPanel> paneMaps = List.of(map, map2, map3, map4);
    private final JPanel panesPanel = new JPanel();
    private final List<JToggleButton> paneButtons = new ArrayList<>();
    private int paneCount = 1;
    private boolean syncingView;
    private StormTracks shownStormTracks;

    private static final class Pane {
        final MapPanel panel;
        final int number;
        final JComboBox<String> levelBox = new JComboBox<>(new String[]{"Level III", "Level II"});
        final JComboBox<Product> productBox = new JComboBox<>(LEVEL3);
        final JComboBox<String> tiltBox = new JComboBox<>(new String[]{
                "Tilt 1 (lowest)", "Tilt 2", "Tilt 3", "Tilt 4"});
        JPanel controls;
        boolean updating;
        boolean configured;
        int gen;
        RadarSweep[] sweeps = new RadarSweep[0];
        List<Instant> times = new ArrayList<>();
        String productName = "";
        String loadedKey = "";
        boolean loadComplete;
        int shownIndex = -1;

        Pane(MapPanel panel, int number) {
            this.panel = panel;
            this.number = number;
        }
    }

    private final List<Pane> extraPanes = new ArrayList<>();

    private static final class PaneIconButton extends JToggleButton {
        final int panes;

        PaneIconButton(int panes, String tip) {
            this.panes = panes;
            setToolTipText(tip);
            setFocusable(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setPreferredSize(new Dimension(36, 36));
            setMaximumSize(new Dimension(36, 36));
        }

        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setColor(Ui.PANEL);
            g2.fillRect(0, 0, getWidth(), getHeight());
            int size = 16, gap = 2;
            int x0 = (getWidth() - size) / 2, y0 = (getHeight() - size) / 2;
            g2.setColor(!isEnabled() ? Ui.NOTE : Ui.DARK_MODE ? Color.WHITE : Color.BLACK);
            if (panes == 1) {
                g2.fillRect(x0, y0, size, size);
            } else {
                int half = (size - gap) / 2;
                if (panes == 2) {
                    g2.fillRect(x0, y0, half, size);
                    g2.fillRect(x0 + half + gap, y0, half, size);
                } else {
                    g2.fillRect(x0, y0, half, half);
                    g2.fillRect(x0 + half + gap, y0, half, half);
                    g2.fillRect(x0, y0 + half + gap, half, half);
                    g2.fillRect(x0 + half + gap, y0 + half + gap, half, half);
                }
            }
            if (isSelected()) {
                g2.setColor(new Color(80, 160, 255));
                g2.setStroke(new BasicStroke(2f));
                g2.drawRect(x0 - 3, y0 - 3, size + 6, size + 6);
            }
            g2.dispose();
        }
    }

    private final PlaybackBar playback = new PlaybackBar();
    private final JLabel note = Ui.note(" ");

    private final JComboBox<String> siteBox;
    private final JComboBox<String> levelBox =
            new JComboBox<>(new String[]{"Level III", "Level II"});
    private final JComboBox<Product> productBox = new JComboBox<>(LEVEL3);
    private final JComboBox<String> tiltBox =
            new JComboBox<>(new String[]{
                    "Tilt 1 (lowest)", "Tilt 2", "Tilt 3", "Tilt 4"
            });
    private final JCheckBox warningsBox = new JCheckBox("Warnings");
    private final JCheckBox stormTracksBox = new JCheckBox("Storm tracks");
    private final JCheckBox severeWeatherBox = new JCheckBox("Severe weather data");
    private final JToggleButton tvsButton = new JToggleButton();
    private final JToggleButton hailButton = new JToggleButton();
    private final javax.swing.Timer liveDataPoll = new javax.swing.Timer(30_000, e -> checkForNewData());
    private volatile boolean livePollRunning;
    private volatile boolean severeFetchRunning;
    private final JCheckBox lightningBox = new JCheckBox("Historical lightning (NLDN)");
    private final JProgressBar warningsProgress = new JProgressBar(0, 100);
    private final JProgressBar lightningProgress = new JProgressBar(0, 100);
    private Map<Instant, StormTracks> stormTracksByTime = Map.of();
    private Map<Instant, SevereWeather> severeWeatherByTime = Map.of();
    private Map<Instant, List<LightningTile>> lightningByDate = Map.of();
    private String stormTracksSite;
    private String severeWeatherSite;
    private String lightningSite;
    private int stormTracksGen;
    private int severeWeatherGen;
    private int lightningGen;
    private final JCheckBox historicalBox = new JCheckBox("Historical mode");
    private final JComboBox<Integer> yearBox = new JComboBox<>();
    private final JComboBox<Integer> monthBox = new JComboBox<>();
    private final JComboBox<Integer> dayBox = new JComboBox<>();
    private final JComboBox<String> hourBox = new JComboBox<>();
    private final JComboBox<String> minuteBox = new JComboBox<>();

    private final Semaphore decoders = new Semaphore(
            Math.max(2, Math.min(8, Runtime.getRuntime().availableProcessors()))
    );

    private final ExecutorService pool = Executors.newFixedThreadPool(8, r -> {
        Thread t = new Thread(r, "radar-loader");
        t.setDaemon(true);
        return t;
    });

    private final List<Future<?>> jobs = new ArrayList<>();

    private final LinkedHashMap<String, byte[]> files =
            new LinkedHashMap<>(64, 0.75f, true);

    private long cachedBytes;
    private static final long CACHE_LIMIT = 200L * 1024 * 1024;

    private synchronized byte[] cached(String url) {
        return files.get(url);
    }

    private synchronized void cache(String url, byte[] data) {
        byte[] old = files.put(url, data);
        cachedBytes += data.length - (old == null ? 0 : old.length);

        Iterator<byte[]> oldest = files.values().iterator();

        while (cachedBytes > CACHE_LIMIT && files.size() > 1) {
            cachedBytes -= oldest.next().length;
            oldest.remove();
        }
    }

    private int generation;
    private RadarSweep[] sweeps = new RadarSweep[0];
    private boolean[] failed = new boolean[0];
    private List<Instant> times = new ArrayList<>();

    private static final int MRMS_FRAME_BYTES = 6_000_000;
    private static final int MRMS_STRIDE = 3;
    private final int mosaicCapacity = (int) Math.max(12, Math.min(40,
            Runtime.getRuntime().maxMemory() / 3 / MRMS_FRAME_BYTES));
    private final Map<String, BufferedImage> mosaicCache = Collections.synchronizedMap(
            new LinkedHashMap<String, BufferedImage>(64, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, BufferedImage> e) {
                    return size() > mosaicCapacity;
                }
            });
    private final Map<String, String> mosaicErrors = new ConcurrentHashMap<>();
    private List<String> mosaicUrls = new ArrayList<>();
    private FrameLoader mosaicLoader;

    private static final class CachedFrames {
        final RadarSweep[] sweeps;
        final boolean[] failed;
        final List<Instant> times;
        final int frame;

        CachedFrames(RadarSweep[] sweeps, boolean[] failed, List<Instant> times, int frame) {
            this.sweeps = sweeps;
            this.failed = failed;
            this.times = times;
            this.frame = frame;
        }
    }

    private final Map<String, CachedFrames> frameCache = new LinkedHashMap<>();
    private String frameCacheContext;
    private String loadedId;
    private Instant loadedUntil;
    private boolean loadedLevel2;
    private String loadedProduct;
    private int loadedTilt = -1;

    private List<String> scanUrls = new ArrayList<>();
    private String scanSite = "";
    private boolean scanLevel2;
    private Product scanProduct;
    private int scanTilt;

    private String[] frameUrls;

    private final Map<String, Instant> lastViewedTimes = new HashMap<>();

    private Instant carryFrameTime;

    private Instant carryWindowStart;

    private boolean mosaic = true;
    private boolean updating;

    private Instant lastRefresh = Instant.EPOCH;

    public RadarView() {
        super(new BorderLayout(12, 0));

        setBackground(Ui.BG);
        for (MapPanel p : paneMaps) p.setBorder(BorderFactory.createLineBorder(new Color(40, 52, 68)));

        JPanel sidebar = Ui.sidebar();

        add(Ui.scrollable(sidebar), BorderLayout.WEST);

        JPanel centerPanel = new JPanel(new BorderLayout(0, 4));
        centerPanel.setOpaque(false);
        JPanel paneBar = new JPanel(new BorderLayout(4, 0));
        paneBar.setOpaque(false);
        centerPanel.add(paneBar, BorderLayout.NORTH);

        JPanel paneBarRight = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 2));
        paneBarRight.setOpaque(false);
        panesPanel.setLayout(new GridLayout(1, 1, 4, 4));
        panesPanel.setBackground(Color.BLACK);
        for (MapPanel p : paneMaps) panesPanel.add(p);
        centerPanel.add(panesPanel, BorderLayout.CENTER);
        add(centerPanel, BorderLayout.CENTER);

        String[][] sites = Sites.ALL;

        String[] items = new String[sites.length + 1];
        items[0] = "National Mosaic";

        List<MapPanel.Marker> markers = new ArrayList<>();

        for (int i = 0; i < sites.length; i++) {
            items[i + 1] = sites[i][0] + " - " + sites[i][1];

            markers.add(new MapPanel.Marker(
                    sites[i][0],
                    Double.parseDouble(sites[i][2]),
                    Double.parseDouble(sites[i][3])
            ));
        }

        siteBox = new JComboBox<>(items);
        for (MapPanel p : paneMaps) p.setMarkers(markers);
        for (MapPanel p : paneMaps) p.addSelectionListener(rect -> {
        });
        for (MapPanel p : paneMaps) wireViewSync(p);

        int savedPanes = SettingsStore.getInt("radar.panes", 1);
        paneCount = savedPanes == 2 || savedPanes == 4 ? savedPanes : 1;
        ButtonGroup paneGroup = new ButtonGroup();
        for (int n : new int[]{1, 2, 4}) {
            PaneIconButton b = new PaneIconButton(n,
                    n == 1 ? "One pane" : n == 2 ? "Two panes" : "Four panes");
            b.setSelected(n == paneCount);
            b.addActionListener(e -> setPaneCount(n));
            paneGroup.add(b);
            paneButtons.add(b);
            paneBarRight.add(b);
        }
        JPanel overlayButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
        overlayButtons.setOpaque(false);
        BufferedImage tvsToolbarImage = Sprites.loadImage("radar-toolbar-tvs", "/icons/tvs/1.png",
                "/resources/icons/tvs/1.png", "src/resources/icons/tvs/1.png", "resources/icons/tvs/1.png");
        if (tvsToolbarImage != null) {
            tvsButton.setIcon(new ImageIcon(tvsToolbarImage.getScaledInstance(26, 26, Image.SCALE_SMOOTH)));
        }
        BufferedImage hailToolbarImage = Sprites.loadImage("radar-toolbar-hail", "/icons/hail/1.png",
                "/resources/icons/hail/1.png", "src/resources/icons/hail/1.png", "resources/icons/hail/1.png");
        if (hailToolbarImage != null) {
            hailButton.setIcon(new ImageIcon(hailToolbarImage.getScaledInstance(26, 26, Image.SCALE_SMOOTH)));
        }
        styleOverlayButton(tvsButton, "Toggle TVS markers");
        styleOverlayButton(hailButton, "Toggle hail markers");
        tvsButton.setSelected(SettingsStore.getBoolean("radar.tvs",
                SettingsStore.getBoolean("radar.severeWeather", false)));
        hailButton.setSelected(SettingsStore.getBoolean("radar.hail",
                SettingsStore.getBoolean("radar.severeWeather", false)));
        tvsButton.addActionListener(e -> updateSevereOverlayButtons());
        hailButton.addActionListener(e -> updateSevereOverlayButtons());
        overlayButtons.add(tvsButton);
        overlayButtons.add(hailButton);
        JPanel rightControls = new JPanel(new BorderLayout(8, 0));
        rightControls.setOpaque(false);
        rightControls.add(overlayButtons, BorderLayout.WEST);
        rightControls.add(paneBarRight, BorderLayout.EAST);
        paneBar.add(rightControls, BorderLayout.EAST);

        int savedSite = findSiteIndex(
                items,
                SettingsStore.getString("radar.site", "National Mosaic")
        );

        siteBox.setSelectedIndex(savedSite);

        // First launch defaults to Level II; an existing saved choice is preserved.
        int savedLevel = SettingsStore.getInt("radar.level", 1);
        levelBox.setSelectedIndex(Math.max(0, Math.min(1, savedLevel)));

        productBox.setModel(new DefaultComboBoxModel<>(
                levelBox.getSelectedIndex() == 1 ? LEVEL2 : LEVEL3
        ));

        int savedProduct = SettingsStore.getInt("radar.product", 0);
        productBox.setSelectedIndex(
                Math.max(0, Math.min(productBox.getItemCount() - 1, savedProduct))
        );

        int savedTilt = SettingsStore.getInt("radar.tilt", 0);
        tiltBox.setSelectedIndex(Math.max(0, Math.min(3, savedTilt)));

        int savedDelay = SettingsStore.getInt("radar.playbackDelay", 300);
        playback.setDelay(Math.max(50, Math.min(5000, savedDelay)));

        int curYear = java.time.Year.now().getValue();
        for (int y = 1990; y <= curYear; y++) yearBox.addItem(y);
        yearBox.setSelectedItem(curYear);
        for (int m = 1; m <= 12; m++) monthBox.addItem(m);
        monthBox.setSelectedItem(java.time.LocalDate.now().getMonthValue());
        for (int d = 1; d <= 31; d++) dayBox.addItem(d);
        dayBox.setSelectedItem(java.time.LocalDate.now().getDayOfMonth());
        for (int h = 0; h < 24; h++) hourBox.addItem(String.format("%02d", h));
        for (int m = 0; m < 60; m += 15) minuteBox.addItem(String.format("%02d", m));
        hourBox.setSelectedIndex(12);
        minuteBox.setSelectedIndex(0);

        yearBox.setPreferredSize(new Dimension(72, 22));
        monthBox.setPreferredSize(new Dimension(52, 22));
        dayBox.setPreferredSize(new Dimension(52, 22));
        hourBox.setPreferredSize(new Dimension(52, 22));
        minuteBox.setPreferredSize(new Dimension(52, 22));

        JPanel datePanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 3, 0));
        datePanel.setOpaque(false);
        datePanel.setAlignmentX(Component.CENTER_ALIGNMENT);
        datePanel.setMaximumSize(new Dimension(Integer.MAX_VALUE, 24));
        datePanel.add(yearBox); datePanel.add(monthBox); datePanel.add(dayBox);

        JPanel timePanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 3, 0));
        timePanel.setOpaque(false);
        timePanel.setAlignmentX(Component.CENTER_ALIGNMENT);
        timePanel.setMaximumSize(new Dimension(Integer.MAX_VALUE, 24));
        timePanel.add(hourBox); timePanel.add(new JLabel(":")); timePanel.add(minuteBox);

        historicalBox.addActionListener(e -> {
            boolean on = historicalBox.isSelected();
            yearBox.setEnabled(on); monthBox.setEnabled(on); dayBox.setEnabled(on);
            hourBox.setEnabled(on); minuteBox.setEnabled(on);
            reload();
        });
        yearBox.setEnabled(false); monthBox.setEnabled(false); dayBox.setEnabled(false);
        hourBox.setEnabled(false); minuteBox.setEnabled(false);

        add(sidebar, "RADAR (OR CLICK ONE ON THE MAP)", siteBox);
        sidebar.add(Ui.label("HISTORICAL"));
        historicalBox.setAlignmentX(Component.CENTER_ALIGNMENT);
        sidebar.add(historicalBox);
        sidebar.add(datePanel);
        sidebar.add(Ui.gap(4));
        sidebar.add(timePanel);
        sidebar.add(Ui.gap(8));
        add(sidebar, "DATA", levelBox);
        add(sidebar, "PRODUCT", productBox);
        add(sidebar, "TILT", tiltBox);
        for (int k = 2; k <= 4; k++) extraPanes.add(makeExtraPane(k, paneMaps.get(k - 1), sidebar));
        add(sidebar, "PLAYBACK", playback);

        sidebar.add(Ui.gap(6));

        JButton saveProduct = Ui.button("Save product files");
        saveProduct.setToolTipText("Download all tilts of the current radar product for a range of frames");
        sidebar.add(saveProduct);

        sidebar.add(Ui.gap(10));

        JButton refresh = Ui.button("Refresh frames");
        sidebar.add(refresh);

        sidebar.add(Ui.gap(6));

        JButton open = Ui.button("Open radar file...");
        sidebar.add(open);

        sidebar.add(Ui.gap(10));
        JCheckBox smoothing = map.smoothingBox();

        smoothing.setSelected(
                SettingsStore.getBoolean("radar.smoothing", false)
        );

        smoothing.addActionListener(e ->
                SettingsStore.saveBoolean(
                        "radar.smoothing",
                        smoothing.isSelected()
                )
        );
        smoothing.addActionListener(e -> {
            for (Pane pane : extraPanes) pane.panel.setSmoothing(smoothing.isSelected());
        });
        for (Pane pane : extraPanes) pane.panel.setSmoothing(smoothing.isSelected());

        sidebar.add(smoothing);
        sidebar.add(Ui.gap(8));

        JCheckBox probeBox = map.centerProbeBox("radar.centerProbe");
        probeBox.addActionListener(e -> setCenterProbeAll(probeBox.isSelected()));
        setCenterProbeAll(probeBox.isSelected());
        sidebar.add(probeBox);
        sidebar.add(Ui.gap(8));

        warningsBox.setSelected(SettingsStore.getBoolean("radar.warnings", false));
        warningsBox.setAlignmentX(Component.CENTER_ALIGNMENT);
        warningsBox.setToolTipText("NWS warnings: red severe thunderstorm, pink tornado, "
                + "green flood, blue special weather statement");
        warningsBox.addActionListener(e -> {
            SettingsStore.saveBoolean("radar.warnings", warningsBox.isSelected());
            for (MapPanel p : paneMaps) p.setWarningsOn(warningsBox.isSelected());
            if (warningsBox.isSelected()) fetchWarnings();
        });
        sidebar.add(warningsBox);
        warningsProgress.setIndeterminate(true);
        warningsProgress.setStringPainted(false);
        warningsProgress.setMaximumSize(new Dimension(280, 10));
        warningsProgress.setAlignmentX(Component.CENTER_ALIGNMENT);
        warningsProgress.setVisible(false);
        sidebar.add(warningsProgress);
        sidebar.add(Ui.gap(4));

        stormTracksBox.setSelected(SettingsStore.getBoolean("radar.stormTracks", false));
        stormTracksBox.setAlignmentX(Component.CENTER_ALIGNMENT);
        stormTracksBox.setHorizontalAlignment(SwingConstants.CENTER);
        stormTracksBox.setToolTipText("Level III storm tracks (NST) for this radar: thin white past and "
                + "forecast tracks with storm cell IDs; hover a track for its mesocyclone/hail attributes. Single-site mode only.");
        stormTracksBox.addActionListener(e -> {
            SettingsStore.saveBoolean("radar.stormTracks", stormTracksBox.isSelected());
            if (stormTracksBox.isSelected()) fetchStormTracks();
            else setStormTracksAll(null);
        });
        sidebar.add(stormTracksBox);
        sidebar.add(Ui.gap(8));

        severeWeatherBox.setSelected(tvsButton.isSelected() || hailButton.isSelected());
        severeWeatherBox.setVisible(false);
        for (MapPanel p : paneMaps) {
            p.setTvsOn(tvsButton.isSelected());
            p.setHailOn(hailButton.isSelected());
        }
        if (severeWeatherBox.isSelected()) fetchSevereWeather();

        lightningBox.setSelected(SettingsStore.getBoolean("radar.lightning", false));
        lightningBox.setAlignmentX(Component.CENTER_ALIGNMENT);
        lightningBox.setHorizontalAlignment(SwingConstants.CENTER);
        lightningBox.setToolTipText("NLDN cloud-to-ground lightning from NCEI SWDI tile summaries "
                + "(1986–present). Draws tiles for the current frame's date near the radar. Single-site mode only.");
        lightningBox.addActionListener(e -> {
            SettingsStore.saveBoolean("radar.lightning", lightningBox.isSelected());
            if (lightningBox.isSelected()) fetchLightning();
            else setLightningAll(null);
        });
        sidebar.add(lightningBox);
        lightningProgress.setIndeterminate(true);
        lightningProgress.setStringPainted(false);
        lightningProgress.setMaximumSize(new Dimension(280, 10));
        lightningProgress.setAlignmentX(Component.CENTER_ALIGNMENT);
        lightningProgress.setVisible(false);
        sidebar.add(lightningProgress);
        sidebar.add(Ui.gap(4));

        sidebar.add(note);
        sidebar.add(Box.createVerticalGlue());

        for (MapPanel p : paneMaps) p.setWarningsOn(warningsBox.isSelected());
        if (warningsBox.isSelected()) fetchWarnings();
        if (severeWeatherBox.isSelected()) fetchSevereWeather();
        if (lightningBox.isSelected()) fetchLightning();

        javax.swing.Timer warningsTimer = new javax.swing.Timer(5 * 60_000, e -> {
            if (warningsBox.isSelected()) fetchWarnings();
        });
        warningsTimer.start();

        int initialSite = siteBox.getSelectedIndex();

        if (initialSite <= 0) {
            setSelectedMarkerAll(null);
            map.setView(38.5, -96.0, 4);
        } else {
            setSelectedMarkerAll(sites[initialSite - 1][0]);

            map.setView(
                    Double.parseDouble(sites[initialSite - 1][2]),
                    Double.parseDouble(sites[initialSite - 1][3]),
                    7
            );
        }
        mosaic = initialSite <= 0;
        applyPaneLayout();

        for (MapPanel p : paneMaps) p.setMarkerListener(id -> {
            for (int i = 0; i < sites.length; i++) {
                if (sites[i][0].equals(id)) {
                    siteBox.setSelectedIndex(i + 1);
                    break;
                }
            }
        });

        siteBox.addActionListener(e -> {
            SettingsStore.saveString(
                    "radar.site",
                    (String) siteBox.getSelectedItem()
            );

            int i = siteBox.getSelectedIndex();

            if (i <= 0) {
                setSelectedMarkerAll(null);
                map.setView(38.5, -96.0, 4);
            } else {
                setSelectedMarkerAll(sites[i - 1][0]);

                map.setView(
                        Double.parseDouble(sites[i - 1][2]),
                        Double.parseDouble(sites[i - 1][3]),
                        7
                );
            }

            reload();
        });

        levelBox.addActionListener(e -> {
            SettingsStore.saveInt(
                    "radar.level",
                    levelBox.getSelectedIndex()
            );

            int keep = productBox.getSelectedIndex();

            updating = true;

            productBox.setModel(new DefaultComboBoxModel<>(
                    levelBox.getSelectedIndex() == 1 ? LEVEL2 : LEVEL3
            ));

            productBox.setSelectedIndex(
                    keep >= 0 && keep < productBox.getItemCount() ? keep : 0
            );

            updating = false;

            SettingsStore.saveInt(
                    "radar.product",
                    productBox.getSelectedIndex()
            );

            reload(true);
        });

        productBox.addActionListener(e -> {
            if (!updating) {
                SettingsStore.saveInt(
                        "radar.product",
                        productBox.getSelectedIndex()
                );

                reload(true);
            }
        });

        tiltBox.addActionListener(e -> {
            SettingsStore.saveInt(
                    "radar.tilt",
                    tiltBox.getSelectedIndex()
            );

            reload(true);
        });

        refresh.addActionListener(e -> reload());
        open.addActionListener(e -> openFile());

        saveProduct.addActionListener(e -> saveProductFiles());

        playback.setOnFrame(this::showFrame);

        playback.setReady(i -> {
            if (mosaic) {
                String url = i >= 0 && i < mosaicUrls.size() ? mosaicUrls.get(i) : null;
                return url == null || mosaicCache.containsKey(url) || mosaicErrors.containsKey(url);
            }
            return i < sweeps.length && (sweeps[i] != null || failed[i]);
        });

        playback.setOnPlay(() -> {
            if (mosaic && mosaicLoader != null) mosaicLoader.moveTo(playback.getFrame());
        });

        liveDataPoll.setRepeats(true);
        addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) == 0) return;
            if (isShowing()) {
                liveDataPoll.start();
                if (Instant.now().getEpochSecond() - lastRefresh.getEpochSecond() >= 300) reload();
            } else {
                liveDataPoll.stop();
            }
        });
    }

    private static void styleOverlayButton(JToggleButton button, String tooltip) {
        button.setText(null);
        button.setFocusable(false);
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        button.setHorizontalAlignment(SwingConstants.CENTER);
        button.setVerticalAlignment(SwingConstants.CENTER);
        button.setPreferredSize(new Dimension(36, 36));
        button.setMinimumSize(new Dimension(36, 36));
        button.setMaximumSize(new Dimension(36, 36));
        button.setMargin(new Insets(1, 1, 1, 1));
        button.setToolTipText(tooltip);
    }

    private void updateSevereOverlayButtons() {
        boolean tvs = tvsButton.isSelected();
        boolean hail = hailButton.isSelected();
        SettingsStore.saveBoolean("radar.tvs", tvs);
        SettingsStore.saveBoolean("radar.hail", hail);
        severeWeatherBox.setSelected(tvs || hail);
        for (MapPanel panel : paneMaps) {
            panel.setTvsOn(tvs);
            panel.setHailOn(hail);
        }
        if (tvs || hail) fetchSevereWeather();
        else {
            ++severeWeatherGen;
            severeWeatherByTime = Map.of();
            setSevereWeatherAll(null);
        }
    }

    private Instant selectedInstant() {
        int y = (Integer) yearBox.getSelectedItem();
        int m = (Integer) monthBox.getSelectedItem();
        int d = (Integer) dayBox.getSelectedItem();
        int hh = Integer.parseInt((String) hourBox.getSelectedItem());
        int mm = Integer.parseInt((String) minuteBox.getSelectedItem());
        return java.time.LocalDateTime.of(y, m, d, hh, mm).toInstant(java.time.ZoneOffset.UTC);
    }

    private static int findSiteIndex(String[] items, String saved) {
        for (int i = 0; i < items.length; i++) {
            if (items[i].equals(saved)) {
                return i;
            }
        }

        return 0;
    }

    private static void add(JPanel sidebar, String label, JComponent c) {
        sidebar.add(Ui.label(label));

        if (c instanceof JComboBox) {
            Ui.style(c);
        }

        c.setAlignmentX(Component.CENTER_ALIGNMENT);
        sidebar.add(c);
        sidebar.add(Ui.gap(8));
    }

    private void wireViewSync(MapPanel src) {
        src.setViewListener(v -> {
            if (syncingView) return;
            syncingView = true;
            try {
                for (MapPanel p : paneMaps) if (p != src) p.applyView(v[0], v[1], (int) v[2]);
            } finally {
                syncingView = false;
            }
        });
    }

    private void setSelectedMarkerAll(String id) {
        for (MapPanel p : paneMaps) p.setSelectedMarker(id);
    }

    private void setCenterProbeAll(boolean on) {
        for (MapPanel p : paneMaps) p.setCenterProbe(on);
    }

    private void setStormTracksAll(StormTracks tracks) {
        shownStormTracks = tracks;
        for (MapPanel p : paneMaps) p.setStormTracks(tracks);
    }

    private int laidOutPanes = -1;

    private void applyPaneLayout() {
        int n = mosaic ? 1 : paneCount;
        for (int i = 0; i < paneMaps.size(); i++) paneMaps.get(i).setVisible(i < n);
        if (n != laidOutPanes) {

            laidOutPanes = n;
            panesPanel.setLayout(n == 1 ? new GridLayout(1, 1, 4, 4)
                    : n == 2 ? new GridLayout(1, 2, 4, 4) : new GridLayout(2, 2, 4, 4));
            panesPanel.removeAll();
            for (int i = 0; i < n; i++) panesPanel.add(paneMaps.get(i));
        }
        for (Pane pane : extraPanes) pane.controls.setVisible(!mosaic && pane.number <= paneCount);
        for (JToggleButton b : paneButtons) b.setEnabled(!mosaic);
        if (!mosaic) {
            double[] v = map.viewState();
            for (int i = 1; i < paneMaps.size(); i++) paneMaps.get(i).applyView(v[0], v[1], (int) v[2]);
        }
        panesPanel.revalidate();
        panesPanel.repaint();
        revalidate();
    }

    private void setPaneCount(int n) {
        paneCount = n == 2 || n == 4 ? n : 1;
        SettingsStore.saveInt("radar.panes", paneCount);
        for (JToggleButton b : paneButtons)
            if (b instanceof PaneIconButton ib) ib.setSelected(ib.panes == paneCount);

        for (Pane pane : extraPanes) {
            if (pane.number <= paneCount && !pane.configured) {
                pane.updating = true;
                // New panes also start on Level II Reflectivity.
                pane.levelBox.setSelectedIndex(1);
                pane.productBox.setModel(new DefaultComboBoxModel<>(LEVEL2));
                pane.productBox.setSelectedIndex(0);
                pane.tiltBox.setSelectedIndex(0);
                pane.updating = false;
                pane.configured = true;
                savePaneSettings(pane);
            }
        }
        applyPaneLayout();
        loadVisibleExtraPanes();
    }

    private static void savePaneSettings(Pane pane) {
        String prefix = "radar.pane" + pane.number + ".";
        SettingsStore.saveInt(prefix + "level", pane.levelBox.getSelectedIndex());
        SettingsStore.saveInt(prefix + "product", pane.productBox.getSelectedIndex());
        SettingsStore.saveInt(prefix + "tilt", pane.tiltBox.getSelectedIndex());
    }

    private Pane makeExtraPane(int number, MapPanel panel, JPanel sidebar) {
        Pane pane = new Pane(panel, number);
        String prefix = "radar.pane" + number + ".";
        int lvl = Math.max(0, Math.min(1, SettingsStore.getInt(prefix + "level", 1)));
        pane.levelBox.setSelectedIndex(lvl);
        pane.productBox.setModel(new DefaultComboBoxModel<>(lvl == 1 ? LEVEL2 : LEVEL3));
        pane.productBox.setSelectedIndex(Math.max(0, Math.min(pane.productBox.getItemCount() - 1,
                SettingsStore.getInt(prefix + "product", 0))));
        pane.tiltBox.setSelectedIndex(Math.max(0, Math.min(3, SettingsStore.getInt(prefix + "tilt", 0))));
        pane.configured = SettingsStore.getString(prefix + "product", null) != null;
        for (JComboBox<?> c : new JComboBox<?>[]{pane.levelBox, pane.productBox, pane.tiltBox}) Ui.style(c);

        pane.levelBox.addActionListener(e -> {
            if (pane.updating) return;
            pane.configured = true;
            int keep = pane.productBox.getSelectedIndex();
            pane.updating = true;
            pane.productBox.setModel(new DefaultComboBoxModel<>(
                    pane.levelBox.getSelectedIndex() == 1 ? LEVEL2 : LEVEL3));
            pane.productBox.setSelectedIndex(
                    keep >= 0 && keep < pane.productBox.getItemCount() ? keep : 0);
            pane.updating = false;
            savePaneSettings(pane);
            loadExtraPane(pane);
        });
        pane.productBox.addActionListener(e -> {
            if (pane.updating) return;
            pane.configured = true;
            savePaneSettings(pane);
            loadExtraPane(pane);
        });
        pane.tiltBox.addActionListener(e -> {
            if (pane.updating) return;
            pane.configured = true;
            savePaneSettings(pane);
            loadExtraPane(pane);
        });

        JPanel block = new JPanel(new BorderLayout(6, 0));
        block.setOpaque(false);
        block.setMaximumSize(new Dimension(280, 124));
        JLabel num = new JLabel(String.valueOf(number), SwingConstants.CENTER);
        num.setFont(new Font("SansSerif", Font.BOLD, 16));
        num.setForeground(Ui.TEXT);
        num.setPreferredSize(new Dimension(24, 0));
        JPanel combos = new JPanel();
        combos.setOpaque(false);
        combos.setLayout(new BoxLayout(combos, BoxLayout.Y_AXIS));
        for (JComboBox<?> c : new JComboBox<?>[]{pane.levelBox, pane.productBox, pane.tiltBox}) {
            c.setAlignmentX(Component.CENTER_ALIGNMENT);
            combos.add(c);
            combos.add(Ui.gap(4));
        }
        block.add(num, BorderLayout.WEST);
        block.add(combos, BorderLayout.CENTER);
        pane.controls = block;
        sidebar.add(block);
        sidebar.add(Ui.gap(8));
        return pane;
    }

    private Instant currentUntil() {
        return historicalBox.isSelected() ? selectedInstant() : null;
    }

    private Instant currentShownTime() {
        if (!mosaic && loadedProduct != null && !times.isEmpty()) {
            int f = Math.max(0, Math.min(times.size() - 1, playback.getFrame()));
            return actualTime(f);
        }
        return carryFrameTime;
    }

    private Instant actualTime(int f) {
        if (f >= 0 && f < sweeps.length && sweeps[f] != null && sweeps[f].time != null) return sweeps[f].time;
        return f >= 0 && f < times.size() ? times.get(f) : null;
    }

    private Instant currentWindowStart() {
        if (!mosaic && loadedProduct != null && !times.isEmpty()) return actualTime(0);
        return carryWindowStart;
    }

    private void loadVisibleExtraPanes() {
        if (mosaic) return;
        for (Pane pane : extraPanes) if (pane.number <= paneCount) loadExtraPane(pane);
    }

    private void loadExtraPane(Pane pane) {
        if (mosaic || pane.number > paneCount) return;
        int site = siteBox.getSelectedIndex();
        if (site <= 0) return;
        String id = Sites.ALL[site - 1][0];
        final double lat = Double.parseDouble(Sites.ALL[site - 1][2]);
        final double lon = Double.parseDouble(Sites.ALL[site - 1][3]);
        Instant until = currentUntil();
        Product product = (Product) pane.productBox.getSelectedItem();
        if (product == null) return;
        boolean level2 = pane.levelBox.getSelectedIndex() == 1 || product.codes == null;
        int tilt = pane.tiltBox.getSelectedIndex();

        String key = (level2 ? "II" : "III") + "|" + product.name + "|" + tilt + "|" + id + "|" + until;
        if (key.equals(pane.loadedKey) && pane.loadComplete) {

            Instant ws = currentWindowStart();
            Instant earliest = paneEarliestTime(pane);
            if (ws == null || earliest == null || !earliest.isAfter(ws)) {
                showPaneAtTime(pane, currentShownTime());
                return;
            }
        }
        pane.loadedKey = key;
        pane.loadComplete = false;
        pane.productName = product.name;
        pane.sweeps = new RadarSweep[0];
        pane.times = new ArrayList<>();
        pane.shownIndex = -1;
        pane.panel.clearOverlay();
        pane.panel.setAttribution("NEXRAD Level " + (level2 ? "II" : "III") + " via AWS");
        pane.panel.setCaption(id + " · loading " + product.name + "...");

        final int gen = ++pane.gen;

        final Instant windowStart = currentWindowStart();
        final int want = windowStart != null
                ? (level2 ? LEVEL2_FRAMES * 4 : LEVEL3_FRAMES * 4)
                : (level2 ? LEVEL2_FRAMES : LEVEL3_FRAMES);
        jobs.add(pool.submit(() -> {
            try {
                final List<RadarSource.Scan> scans = level2
                        ? RadarSource.level2(id, want, until)
                        : RadarSource.level3(id, level3Codes(product, tilt), want, until);

                SwingUtilities.invokeLater(() -> {
                    if (gen != pane.gen || mosaic) return;
                    pane.panel.setAttribution(radarAttribution(scans, level2));
                    if (scans.isEmpty()) {
                        pane.panel.setCaption(id + " · no recent " + product.name + " files");
                        return;
                    }
                    if (RadarSource.isNceiTar(scans.get(0).url)) {
                        loadExtraPaneNcei(pane, scans, id, lat, lon, product, tilt, until, gen);
                    } else {
                        List<RadarSource.Scan> usable = scans;
                        if (windowStart != null) {
                            int first = scans.size();
                            for (int i = 0; i < scans.size(); i++)
                                if (!scans.get(i).time.isBefore(windowStart)) { first = i; break; }
                            if (first < scans.size())
                                usable = scans.subList(Math.max(0, first - 1), scans.size());
                        }
                        startExtraPaneFrames(pane, usable, id, lat, lon, level2, product, tilt, gen);
                    }
                });
            } catch (InterruptedException ignored) {

            } catch (Exception ignored) {

            }
        }));
    }

    private RadarSweep decodeRadarData(byte[] data, String url, boolean level2, Product product, int tilt)
            throws IOException {
        return level2 ? Level2Decoder.decode(data, product.kind, tilt) : decodeLevel3(data, url);
    }

    private String radarAttribution(List<RadarSource.Scan> scans, boolean level2) {
        return "NEXRAD Level " + (level2 ? "II" : "III") + " via AWS";
    }

    private void startExtraPaneFrames(Pane pane, List<RadarSource.Scan> scans, String id, double lat, double lon,
                                      boolean level2, Product product, int tilt, int gen) {
        int n = scans.size();
        pane.sweeps = new RadarSweep[n];
        pane.times = new ArrayList<>();
        for (RadarSource.Scan s : scans) pane.times.add(s.time);
        int[] finished = {0};

        for (int k = n - 1; k >= 0; k--) {
            final int i = k;
            final String url = scans.get(i).url;
            jobs.add(pool.submit(() -> {
                RadarSweep sweep = null;
                try {
                    byte[] data = cached(url);
                    if (data == null) {
                        data = RadarSource.get(url);
                        cache(url, data);
                    }
                    decoders.acquire();
                    try {
                        sweep = decodeRadarData(data, url, level2, product, tilt);
                        sweep = dealiasIfNeeded(sweep);
                        if (!level2 && product.kind == RadarSweep.Kind.NROT && sweep != null
                                && sweep.kind == RadarSweep.Kind.VELOCITY) {
                            sweep = NormalizedRotation.from(sweep);
                        }
                    } finally {
                        decoders.release();
                    }
                    sweep.site = id;
                    if (sweep.latitude == 0) {
                        sweep.latitude = lat;
                        sweep.longitude = lon;
                    }
                } catch (InterruptedException ignored) {
                    return;
                } catch (Exception ex) {
                    sweep = null;
                }

                final RadarSweep result = sweep;
                SwingUtilities.invokeLater(() -> {
                    if (gen != pane.gen || mosaic) return;
                    pane.sweeps[i] = result;
                    if (++finished[0] == n) pane.loadComplete = true;
                    List<RadarSweep> loop = new ArrayList<>();
                    for (RadarSweep sw : pane.sweeps) if (sw != null) loop.add(sw);
                    pane.panel.setRadarLoop(loop);
                    if (result != null) showPaneAtTime(pane, currentShownTime());
                });
            }));
        }
    }

    private void loadExtraPaneNcei(Pane pane, List<RadarSource.Scan> scans, String id, double lat, double lon,
                                   Product product, int tilt, Instant until, int gen) {
        jobs.add(pool.submit(() -> {
            Map<Instant, RadarSweep> bestByTime = new LinkedHashMap<>();
            Map<Instant, Integer> bestPriority = new HashMap<>();
            try {
                for (RadarSource.Scan scan : scans) {
                    byte[] data = cached(scan.url);
                    if (data == null) {
                        data = RadarSource.get(scan.url);
                        cache(scan.url, data);
                    }
                    decoders.acquire();
                    try {
                        for (Level3Product p : Level3Decoder.decodeAllMatching(scan.url, data,
                                header -> matchesProduct(header, product, tilt))) {
                            if (!matchesProduct(p, product, tilt)) continue;
                            RadarSweep s;
                            try {
                                s = Level3Sweep.from(p);
                            } catch (IOException ignored) {
                                continue;
                            }
                            s = dealiasIfNeeded(s);
                            if (product.kind == RadarSweep.Kind.NROT) {
                                if (s.kind != RadarSweep.Kind.VELOCITY) continue;
                                s = NormalizedRotation.from(s);
                            }
                            s.site = id;
                            if (s.latitude == 0) { s.latitude = lat; s.longitude = lon; }
                            int priority = variantPriority(p.code);
                            Integer held = bestPriority.get(s.time);
                            if (held == null || priority > held) {
                                bestPriority.put(s.time, priority);
                                bestByTime.put(s.time, s);
                            }
                        }
                    } finally {
                        decoders.release();
                    }
                }
            } catch (InterruptedException ignored) {
                return;
            } catch (Exception ignored) {
                return;
            }

            List<RadarSweep> frames = new ArrayList<>(bestByTime.values());
            frames.sort(Comparator.comparing(s -> s.time == null ? Instant.EPOCH : s.time));
            if (until != null && frames.size() > LEVEL3_FRAMES) {
                List<RadarSweep> nearest = new ArrayList<>(frames);
                nearest.sort(Comparator.comparingLong(
                        s -> Math.abs((s.time == null ? until : s.time).toEpochMilli() - until.toEpochMilli())));
                frames = new ArrayList<>(nearest.subList(0, LEVEL3_FRAMES));
                frames.sort(Comparator.comparing(s -> s.time == null ? Instant.EPOCH : s.time));
            } else if (frames.size() > LEVEL3_FRAMES) {
                frames = new ArrayList<>(frames.subList(frames.size() - LEVEL3_FRAMES, frames.size()));
            }

            final List<RadarSweep> picked = frames;
            SwingUtilities.invokeLater(() -> {
                if (gen != pane.gen || mosaic) return;
                if (picked.isEmpty()) {
                    pane.panel.setCaption(id + " · no " + product.name + " in NCEI archive for that date");
                    return;
                }
                pane.sweeps = picked.toArray(new RadarSweep[0]);
                pane.loadComplete = true;
                pane.times = new ArrayList<>();
                for (RadarSweep s : pane.sweeps) pane.times.add(s.time);
                pane.panel.setRadarLoop(new ArrayList<>(picked));
                showPaneAtTime(pane, currentShownTime());
            });
        }));
    }

    private void showPaneFrame(Pane pane, int i) {
        if (i < 0 || i >= pane.sweeps.length || pane.sweeps[i] == null) return;
        RadarSweep s = pane.sweeps[i];
        pane.shownIndex = i;
        pane.panel.setRadar(s);
        pane.panel.setCaption(String.format(
                "%s · %s · %.1f° · %s", s.site, pane.productName, s.elevation, CLOCK.format(s.time)));
        if (warningsBox.isSelected() && i < pane.times.size()) pane.panel.setWarningsAt(pane.times.get(i));
        pane.panel.setStormTracks(shownStormTracks);
    }

    private void showPaneAtTime(Pane pane, Instant t) {
        int i = nearestLoadedIndex(pane, t);
        if (i >= 0) showPaneFrame(pane, i);
    }

    private static Instant paneEarliestTime(Pane pane) {
        Instant best = null;
        for (int i = 0; i < pane.sweeps.length; i++) {
            if (pane.sweeps[i] == null) continue;
            Instant tt = pane.sweeps[i].time;
            if (tt == null && i < pane.times.size()) tt = pane.times.get(i);
            if (tt != null && (best == null || tt.isBefore(best))) best = tt;
        }
        return best;
    }

    private static int nearestLoadedIndex(Pane pane, Instant t) {
        if (t == null) {
            for (int i = pane.sweeps.length - 1; i >= 0; i--) if (pane.sweeps[i] != null) return i;
            return -1;
        }
        int best = -1;
        long bestDiff = Long.MAX_VALUE;
        for (int i = 0; i < pane.sweeps.length; i++) {
            if (pane.sweeps[i] == null) continue;
            Instant tt = pane.sweeps[i].time;
            if (tt == null && i < pane.times.size()) tt = pane.times.get(i);
            long diff = Math.abs((tt == null ? 0 : tt.toEpochMilli()) - t.toEpochMilli());
            if (diff < bestDiff) { bestDiff = diff; best = i; }
        }
        return best;
    }

    private void cancel() {
        generation++;

        if (mosaicLoader != null) mosaicLoader.stop();

        for (Future<?> f : jobs) {
            f.cancel(true);
        }

        jobs.clear();
        for (Pane pane : extraPanes) pane.gen++;
        sweeps = new RadarSweep[0];
        times = new ArrayList<>();
        loadedId = null;
        loadedProduct = null;
        loadedTilt = -1;

        scanUrls.clear();
        scanSite = "";
        scanLevel2 = false;
        scanProduct = null;
        scanTilt = -1;
        frameUrls = null;
    }

    private static String frameKey(boolean level2, String product, int tilt) {
        return (level2 ? "II" : "III") + "|" + product + "|" + tilt;
    }

    private static String frameContext(String id, Instant until) {
        return id + "|" + until;
    }

    private void rememberLoaded(String id, Instant until, boolean level2, String product, int tilt) {
        loadedId = id;
        loadedUntil = until;
        loadedLevel2 = level2;
        loadedProduct = product;
        loadedTilt = tilt;
    }

    private void snapshotCurrentFrames() {
        if (loadedId == null || loadedProduct == null || sweeps.length == 0 || sweeps.length != times.size()) return;

        String ctx = frameContext(loadedId, loadedUntil);
        if (!ctx.equals(frameCacheContext)) {
            frameCache.clear();
            frameCacheContext = ctx;
        }

        boolean[] f = failed.length == sweeps.length ? failed.clone() : new boolean[sweeps.length];
        for (int i = 0; i < sweeps.length; i++) if (sweeps[i] == null) f[i] = true;

        int frame = Math.max(0, Math.min(sweeps.length - 1, playback.getFrame()));
        rememberViewedTime(loadedLevel2, loadedProduct, loadedTilt, times.get(frame), true);
        frameCache.put(frameKey(loadedLevel2, loadedProduct, loadedTilt),
                new CachedFrames(Arrays.copyOf(sweeps, sweeps.length), f, new ArrayList<>(times), frame));
    }

    private Instant rememberedTime(boolean level2, String product, int tilt) {
        String key = frameKey(level2, product, tilt);
        Instant t = lastViewedTimes.get(key);
        if (t == null) {
            String v = SettingsStore.getString("radar.viewTime." + key, null);
            if (v != null) {
                try {
                    t = Instant.ofEpochSecond(Long.parseLong(v));
                    lastViewedTimes.put(key, t);
                } catch (RuntimeException ignored) {
                }
            }
        }
        return t;
    }

    private void rememberViewedTime(boolean level2, String product, int tilt, Instant t, boolean persist) {
        if (product == null || t == null) return;
        String key = frameKey(level2, product, tilt);
        lastViewedTimes.put(key, t);
        if (persist) SettingsStore.saveString("radar.viewTime." + key, Long.toString(t.getEpochSecond()));
    }

    private void captureCarryFrameTime() {
        carryFrameTime = null;
        carryWindowStart = null;
        if (times.isEmpty()) return;
        int frame = Math.max(0, Math.min(times.size() - 1, playback.getFrame()));
        carryFrameTime = times.get(frame);
        carryWindowStart = times.get(0);
    }

    private int initialIndex(List<Instant> frameTimes, boolean level2, String product, int tilt) {
        return nearestIndex(frameTimes,
                carryFrameTime != null ? carryFrameTime : rememberedTime(level2, product, tilt));
    }

    private static int nearestIndex(List<Instant> times, Instant target) {
        if (times.isEmpty()) return 0;
        if (target == null) return times.size() - 1;
        int best = 0;
        long bestDiff = Long.MAX_VALUE;
        for (int i = 0; i < times.size(); i++) {
            Instant tt = times.get(i);
            if (tt == null) continue;
            long diff = Math.abs(tt.toEpochMilli() - target.toEpochMilli());
            if (diff < bestDiff) {
                bestDiff = diff;
                best = i;
            }
        }
        return best;
    }

    private boolean restoreCachedFrames(String id, Instant until, boolean level2, Product product, int tilt) {
        CachedFrames c = frameCache.get(frameKey(level2, product.name, tilt));
        if (c == null || c.sweeps.length == 0) return false;

        sweeps = Arrays.copyOf(c.sweeps, c.sweeps.length);
        failed = c.failed.clone();
        times = new ArrayList<>(c.times);

        List<Instant> labels = new ArrayList<>(times);
        int frame = carryFrameTime != null ? nearestIndex(times, carryFrameTime) : c.frame;
        playback.setFrames(sweeps.length, frame, i -> CLOCK.format(labels.get(i)));
        playback.setProgress(100);

        List<RadarSweep> loop = new ArrayList<>();
        for (RadarSweep sw : sweeps) if (sw != null) loop.add(sw);
        map.setRadarLoop(loop);

        rememberLoaded(id, until, level2, product.name, tilt);
        if (warningsBox.isSelected()) fetchWarnings();
        if (sweeps[frame] == null) {
            frame = sweeps.length - 1;
            while (frame > 0 && sweeps[frame] == null) frame--;
        }
        showFrame(frame);
        return true;
    }

    private void reload() {
        reload(false);
    }

    private static String[] level3Codes(Product product, int tilt) {
        if (product == null || product.codes == null || product.codes.length == 0) {
            throw new IllegalStateException("Selected radar product is Level II; Level III product codes are unavailable");
        }
        return product.codes[Math.max(0, Math.min(product.codes.length - 1, tilt))];
    }

    private void reload(boolean reuseCachedFrames) {
        captureCarryFrameTime();
        snapshotCurrentFrames();
        cancel();

        lastRefresh = Instant.now();

        int site = siteBox.getSelectedIndex();
        mosaic = site <= 0;

        levelBox.setEnabled(!mosaic);
        productBox.setEnabled(!mosaic);
        tiltBox.setEnabled(!mosaic);
        applyPaneLayout();

        note.setText(" ");

        if (mosaic) {
            setStormTracksAll(null);
            loadMosaic();
            return;
        }

        Product product = (Product) productBox.getSelectedItem();
        boolean level2 = levelBox.getSelectedIndex() == 1 || (product != null && product.codes == null);

        int tilt = tiltBox.getSelectedIndex();

        String id = Sites.ALL[site - 1][0];

        double lat = Double.parseDouble(Sites.ALL[site - 1][2]);
        double lon = Double.parseDouble(Sites.ALL[site - 1][3]);

        final Instant until = historicalBox.isSelected() ? selectedInstant() : null;

        if (stormTracksBox.isSelected()) fetchStormTracks(id, until);
        if (severeWeatherBox.isSelected()) fetchSevereWeather(id, until);

        String ctx = frameContext(id, until);
        if (!ctx.equals(frameCacheContext)) {
            frameCache.clear();
            frameCacheContext = ctx;
            reuseCachedFrames = false;
        }

        for (MapPanel p : paneMaps)
            p.setAttribution("NEXRAD Level " + (level2 ? "II" : "III") + " via AWS");
        map.clearOverlay();

        if (reuseCachedFrames && restoreCachedFrames(id, until, level2, product, tilt)) {
            loadVisibleExtraPanes();
            return;
        }

        map.setCaption(id + " · listing files...");

        playback.setFrames(1, 0, i -> " ");
        playback.setProgress(0);

        final int gen = generation;

        jobs.add(pool.submit(() -> {
            try {
                final List<RadarSource.Scan> scans = level2
                        ? RadarSource.level2(id, LEVEL2_FRAMES, until)
                        : RadarSource.level3(id, level3Codes(product, tilt), LEVEL3_FRAMES, until);

                SwingUtilities.invokeLater(() -> {
                    if (gen != generation) return;
                    for (MapPanel p : paneMaps) p.setAttribution(radarAttribution(scans, level2));

                    if (scans.isEmpty()) {
                        map.setCaption(id + " · no recent " + product.name + " files");
                        return;
                    }

                    if (RadarSource.isNceiTar(scans.get(0).url)) {
                        scanUrls = new ArrayList<>();
                        for (RadarSource.Scan s : scans) scanUrls.add(s.url);
                        scanSite = id;
                        scanLevel2 = false;
                        scanProduct = product;
                        scanTilt = tilt;
                        loadNceiFrames(scans, id, lat, lon, product, tilt, until, gen);
                    } else {
                        startFrames(scans, id, lat, lon, level2, product, tilt, until);
                    }
                });

            } catch (InterruptedException ignored) {

            } catch (Exception ex) {
                fail(gen, ex);
            }
        }));

        loadVisibleExtraPanes();
    }

    private void startFrames(
            List<RadarSource.Scan> scans,
            String id,
            double lat,
            double lon,
            boolean level2,
            Product product,
            int tilt,
            Instant until
    ) {
        int n = scans.size();
        int gen = generation;

        scanUrls = new ArrayList<>();
        for (RadarSource.Scan s : scans) scanUrls.add(s.url);
        frameUrls = new String[scans.size()];
        for (int i = 0; i < scans.size(); i++) frameUrls[i] = scans.get(i).url;
        scanSite = id;
        scanLevel2 = level2;
        scanProduct = product;
        scanTilt = tilt;

        rememberLoaded(id, until, level2, product.name, tilt);

        sweeps = new RadarSweep[n];
        failed = new boolean[n];

        for (RadarSource.Scan s : scans) {
            times.add(s.time);
        }

        List<Instant> labels = new ArrayList<>(times);

        playback.setFrames(n, initialIndex(times, level2, product.name, tilt),
                i -> CLOCK.format(labels.get(i)));

        if (warningsBox.isSelected()) fetchWarnings();

        map.setCaption(id + " · loading " + product.name + "...");

        int[] finished = {0};

        int target = playback.getFrame();
        decodeFrame(target, scans.get(target).url, gen, finished, n,
                id, lat, lon, level2, product, tilt);

        for (int k = n - 1; k >= 0; k--) {
            if (k == target) continue;
            decodeFrame(k, scans.get(k).url, gen, finished, n,
                    id, lat, lon, level2, product, tilt);
        }
    }

    private static RadarSweep dealiasIfNeeded(RadarSweep sweep) {
        if (sweep == null || sweep.kind != RadarSweep.Kind.VELOCITY) return sweep;
        return SettingsStore.getBoolean("radar.dealias", false) ? sweep.dealias() : sweep;
    }

    private void decodeFrame(int i, String url, int gen, int[] finished, int n,
                             String id, double lat, double lon, boolean level2,
                             Product product, int tilt) {
        jobs.add(pool.submit(() -> {
            RadarSweep sweep = null;
            Exception error = null;

            try {
                byte[] data = cached(url);

                if (data == null) {
                    data = RadarSource.get(url);
                    cache(url, data);
                }

                decoders.acquire();

                try {
                    sweep = decodeRadarData(data, url, level2, product, tilt);
                    if (!level2 && product.kind == RadarSweep.Kind.NROT && sweep != null
                            && sweep.kind == RadarSweep.Kind.VELOCITY) {
                        sweep = NormalizedRotation.from(sweep);
                    }
                } finally {
                    decoders.release();
                }

                sweep.site = id;

                if (sweep.latitude == 0) {
                    sweep.latitude = lat;
                    sweep.longitude = lon;
                }

            } catch (InterruptedException ignored) {
                return;
            } catch (Exception ex) {
                error = ex;
                System.err.println("[WXDC radar decode] " + url + " failed: "
                        + ex.getClass().getSimpleName() + ": " + ex.getMessage());
            }

            final RadarSweep result = sweep;
            final Exception failure = error;

            SwingUtilities.invokeLater(() -> {
                if (gen != generation) return;

                sweeps[i] = result;
                failed[i] = result == null;

                java.util.List<RadarSweep> loop = new java.util.ArrayList<>();
                for (RadarSweep sw : sweeps) {
                    if (sw != null) loop.add(sw);
                }
                map.setRadarLoop(loop);

                playback.setProgress(++finished[0] * 100 / n);

                if (failure != null) {
                    note.setText("<html>" + failure.getMessage() + "</html>");
                }

                if (result != null && playback.getFrame() == i) {
                    showFrame(i);
                }
            });
        }));
    }

    private static RadarSweep decodeLevel3(byte[] data, String nameHint) throws IOException {
        try {
            for (Level3Product p : Level3Decoder.decodeAll(nameHint, data)) {
                try {
                    return Level3Sweep.from(p);
                } catch (IOException ignored) {

                }
            }
        } catch (RuntimeException ignored) {
        }
        return Level3Decoder1.decode(data);
    }

    private static RadarSweep.Kind expectedKind(Product product) {
        switch (product.name) {
            case "Velocity": case "Storm-Relative Velocity":
                return RadarSweep.Kind.VELOCITY;
            case "Normalized Rotation": return RadarSweep.Kind.VELOCITY;
            case "Correlation Coefficient": return RadarSweep.Kind.CC;
            case "Differential Reflectivity": return RadarSweep.Kind.ZDR;
            case "Specific Differential Phase": return RadarSweep.Kind.KDP;
            case "Hydrometeor Class": return RadarSweep.Kind.HYDROMETEOR;
            case "Echo Tops": case "Enhanced Echo Tops": return RadarSweep.Kind.ECHO_TOPS;
            case "Vertically Integrated Liquid": return RadarSweep.Kind.VIL;
            default: return RadarSweep.Kind.REFLECTIVITY;
        }
    }

    private static boolean matchesProduct(Level3Product p, Product product, int tilt) {
        String[] accepted = acceptedAwips(product.name, tilt);
        if (accepted == null) {
            RadarSweep.Kind want = expectedKind(product);
            return want != null && Level3Sweep.kindOf(p.code) == want
                    && (p.elevationNumber <= 0 || p.elevationNumber - 1 == tilt);
        }
        String aw = p.awipsId != null && p.awipsId.length() >= 3
                ? p.awipsId.substring(0, 3).toUpperCase(Locale.ROOT) : "";
        for (String a : accepted) if (a.equals(aw)) return true;
        return false;
    }

    private static String[] acceptedAwips(String productName, int tilt) {
        String n = "N" + tilt;
        switch (productName) {
            case "Reflectivity": return new String[]{n + "R", n + "B", n + "Q", n + "Z"};
            case "Velocity": case "Normalized Rotation": return new String[]{n + "V", n + "G", n + "U", n + "W"};
            case "Storm-Relative Velocity": return new String[]{n + "S"};
            case "Correlation Coefficient": return new String[]{n + "C"};
            case "Differential Reflectivity": return new String[]{n + "X"};
            case "Specific Differential Phase": return new String[]{n + "K"};
            case "Hydrometeor Class": return new String[]{n + "H"};
            case "Echo Tops": return new String[]{"NET"};
            case "Enhanced Echo Tops": return new String[]{"EET"};
            case "Vertically Integrated Liquid": return new String[]{"NVL", "NDV"};
            default: return null;
        }
    }

    private static int variantPriority(int code) {
        switch (code) {
            case 153: case 154: case 99: case 159: case 161: case 163: case 165: case 167: case 177:
            case 182: case 183:
                return 100;
            case 94: case 93:
                return 90;
            case 19: case 27: case 56:
                return 50;
            case 20: case 25: case 26:
                return 40;
            default:
                return 10;
        }
    }

    private void loadNceiFrames(List<RadarSource.Scan> scans, String id, double lat, double lon,
                                  Product product, int tilt, Instant until, int gen) {
        map.setCaption(id + " · loading NCEI archive " + product.name + "...");
        playback.setProgress(0);

        jobs.add(pool.submit(() -> {

            Map<Instant, RadarSweep> bestByTime = new LinkedHashMap<>();
            Map<Instant, Integer> bestPriority = new HashMap<>();
            Map<Instant, String> timeToScanUrl = new HashMap<>();

            try {
                for (RadarSource.Scan scan : scans) {
                    byte[] data = cached(scan.url);
                    if (data == null) {
                        data = RadarSource.get(scan.url);
                        cache(scan.url, data);
                    }

                    decoders.acquire();
                    try {
                        for (Level3Product p : Level3Decoder.decodeAllMatching(scan.url, data,
                                header -> matchesProduct(header, product, tilt))) {
                            if (!matchesProduct(p, product, tilt)) continue;
                            RadarSweep s;
                            try {
                                s = Level3Sweep.from(p);
                            } catch (IOException ignored) {
                                continue;
                            }
                            s = dealiasIfNeeded(s);
                            if (product.kind == RadarSweep.Kind.NROT) {
                                if (s.kind != RadarSweep.Kind.VELOCITY) continue;
                                s = NormalizedRotation.from(s);
                            }
                            s.site = id;
                            if (s.latitude == 0) { s.latitude = lat; s.longitude = lon; }
                            int priority = variantPriority(p.code);
                            Integer held = bestPriority.get(s.time);
                            if (held == null || priority > held) {
                                bestPriority.put(s.time, priority);
                                bestByTime.put(s.time, s);
                            }
                        }
                    } finally {
                        decoders.release();
                    }
                }
            } catch (InterruptedException ignored) {
                return;
            } catch (Exception ex) {
                fail(gen, ex);
                return;
            }

            List<RadarSweep> frames = new ArrayList<>(bestByTime.values());
            frames.sort(Comparator.comparing(s -> s.time == null ? Instant.EPOCH : s.time));
            if (until != null && frames.size() > LEVEL3_FRAMES) {
                List<RadarSweep> nearest = new ArrayList<>(frames);
                nearest.sort(Comparator.comparingLong(
                        s -> Math.abs((s.time == null ? until : s.time).toEpochMilli() - until.toEpochMilli())));
                frames = new ArrayList<>(nearest.subList(0, LEVEL3_FRAMES));
                frames.sort(Comparator.comparing(s -> s.time == null ? Instant.EPOCH : s.time));
            } else if (frames.size() > LEVEL3_FRAMES) {
                frames = new ArrayList<>(frames.subList(frames.size() - LEVEL3_FRAMES, frames.size()));
            }

            final List<RadarSweep> picked = frames;

            SwingUtilities.invokeLater(() -> {
                if (gen != generation) return;

                if (picked.isEmpty()) {
                    map.setCaption(id + " · no " + product.name + " in NCEI archive for that date");
                    playback.setProgress(100);
                    return;
                }

                sweeps = picked.toArray(new RadarSweep[0]);
                failed = new boolean[sweeps.length];
                times = new ArrayList<>();
                frameUrls = new String[sweeps.length];
                for (int i = 0; i < sweeps.length; i++) {
                    times.add(sweeps[i].time);
                    frameUrls[i] = timeToScanUrl.get(sweeps[i].time);
                }

                rememberLoaded(id, until, false, product.name, tilt);

                List<Instant> labels = new ArrayList<>(times);
                int initial = initialIndex(times, false, product.name, tilt);
                playback.setFrames(sweeps.length, initial, i -> CLOCK.format(labels.get(i)));
                playback.setProgress(100);
                map.setRadarLoop(new ArrayList<>(picked));
                if (warningsBox.isSelected()) fetchWarnings();
                showFrame(initial);
            });
        }));
    }

    private void fetchStormTracks() {
        int site = siteBox.getSelectedIndex();
        if (site <= 0) return;
        fetchStormTracks(Sites.ALL[site - 1][0], historicalBox.isSelected() ? selectedInstant() : null);
    }

    private void fetchStormTracks(String id, Instant until) {
        final int gen = ++stormTracksGen;
        jobs.add(pool.submit(() -> {
            Map<Instant, StormTracks> byTime = new TreeMap<>();
            Map<Instant, List<double[]>> mesoByTime = new TreeMap<>();
            Map<Instant, List<StormTracks.Hail>> hailByTime = new TreeMap<>();
            try {
                for (Level3Product p : stormProducts(id, until, "NST", 58))
                    if (p.volumeTime != null) byTime.put(p.volumeTime, StormTracks.from(p));
                for (Level3Product p : stormProducts(id, until, "NMD", 141))
                    if (p.volumeTime != null) mesoByTime.put(p.volumeTime, StormTracks.mesoPoints(p));
                for (Level3Product p : stormProducts(id, until, "NHI", 59))
                    if (p.volumeTime != null) hailByTime.put(p.volumeTime, StormTracks.hailEntries(p));
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception ignored) {
                return;
            }
            for (Map.Entry<Instant, StormTracks> e : byTime.entrySet())
                e.getValue().associate(nearestList(mesoByTime, e.getKey()), nearestList(hailByTime, e.getKey()));
            final Map<Instant, StormTracks> result = byTime;
            SwingUtilities.invokeLater(() -> {
                if (gen != stormTracksGen || !stormTracksBox.isSelected() || mosaic) return;
                stormTracksByTime = result;
                stormTracksSite = id;
                applyStormTracks(playback.getFrame());
            });
        }));
    }

    private List<Level3Product> stormProducts(String id, Instant until, String awips, int code) throws Exception {
        List<RadarSource.Scan> scans = RadarSource.level3(id, new String[]{awips}, LEVEL3_FRAMES, until);
        if (code != 58 && !scans.isEmpty() && RadarSource.isNceiTar(scans.get(0).url) && scans.size() > 2)
            scans = scans.subList(0, 2);
        List<Level3Product> out = new ArrayList<>();
        for (RadarSource.Scan scan : scans) {
            byte[] data = cached(scan.url);
            if (data == null) {
                data = RadarSource.get(scan.url);
                cache(scan.url, data);
            }
            decoders.acquire();
            try {
                Iterable<Level3Product> products = RadarSource.isNceiTar(scan.url)
                        ? Level3Decoder.decodeAllMatching(scan.url, data, header -> header.code == code)
                        : Level3Decoder.decodeAll(scan.url, data);
                for (Level3Product p : products) if (p.code == code) out.add(p);
            } finally {
                decoders.release();
            }
        }
        return out;
    }

    private static <T> List<T> nearestList(Map<Instant, List<T>> byTime, Instant at) {
        List<T> best = List.of();
        long bestDiff = Long.MAX_VALUE;
        for (Map.Entry<Instant, List<T>> e : byTime.entrySet()) {
            long diff = Math.abs(e.getKey().toEpochMilli() - at.toEpochMilli());
            if (diff < bestDiff) { bestDiff = diff; best = e.getValue(); }
        }
        return bestDiff <= 12 * 60_000L ? best : List.of();
    }

    private void applyStormTracks(int frame) {
        if (mosaic || !stormTracksBox.isSelected()) { setStormTracksAll(null); return; }
        if (frame < 0 || frame >= sweeps.length || sweeps[frame] == null) return;
        if (stormTracksSite == null || !stormTracksSite.equals(sweeps[frame].site)) { setStormTracksAll(null); return; }
        Instant at = sweeps[frame].time;
        StormTracks best = null;
        long bestDiff = Long.MAX_VALUE;
        for (Map.Entry<Instant, StormTracks> e : stormTracksByTime.entrySet()) {
            long diff = Math.abs(e.getKey().toEpochMilli() - at.toEpochMilli());
            if (diff < bestDiff) { bestDiff = diff; best = e.getValue(); }
        }
        setStormTracksAll(best != null && bestDiff <= 12 * 60_000L ? best : null);
    }

    private void checkForNewData() {
        if (!isShowing() || historicalBox.isSelected() || updating || livePollRunning) return;
        livePollRunning = true;
        final boolean checkMosaic = siteBox.getSelectedIndex() <= 0;
        final int selectedSite = siteBox.getSelectedIndex();
        final Product product = (Product) productBox.getSelectedItem();
        final boolean level2 = levelBox.getSelectedIndex() == 1 || (product != null && product.codes == null);
        final String productName = product == null ? "" : product.name;
        final int tilt = tiltBox.getSelectedIndex();
        final String site = checkMosaic ? "" : Sites.ALL[selectedSite - 1][0];
        Instant currentLatest = times.stream().filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(Instant.EPOCH);
        final Instant displayedLatest = currentLatest;
        pool.submit(() -> {
            try {
                List<RadarSource.Scan> candidates;
                if (checkMosaic) {
                    candidates = RadarSource.mrmsRecent(1, Instant.now(), 5);
                } else if (product == null) {
                    return;
                } else {
                    candidates = level2 ? RadarSource.level2(site, 1, null)
                            : RadarSource.level3(site, level3Codes(product, tilt), 1, null);
                }
                Instant newest = candidates.stream().map(scan -> scan.time).filter(Objects::nonNull)
                        .max(Comparator.naturalOrder()).orElse(null);
                if (newest != null && newest.isAfter(displayedLatest.plusSeconds(2))) {
                    SwingUtilities.invokeLater(() -> {
                        if (isShowing() && !historicalBox.isSelected()
                                && siteBox.getSelectedIndex() == selectedSite
                                && levelBox.getSelectedIndex() == (level2 ? 1 : 0)
                                && tiltBox.getSelectedIndex() == tilt
                                && Objects.equals(((Product) productBox.getSelectedItem()) == null ? ""
                                        : ((Product) productBox.getSelectedItem()).name, productName)) {
                            System.out.println("[WXDC live] new radar data " + newest + " > " + displayedLatest
                                    + "; refreshing frames");
                            if (!times.isEmpty()) {
                                playback.setFrames(times.size(), times.size() - 1,
                                        i -> CLOCK.format(times.get(i)));
                            }
                            reload();
                        }
                    });
                } else if (tvsButton.isSelected() || hailButton.isSelected()) {
                    fetchSevereWeather(site, null);
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } catch (Exception ex) {
                System.out.println("[WXDC live] poll failed: " + ex.getMessage());
            } finally {
                livePollRunning = false;
            }
        });
    }

    private void fetchSevereWeather() {
        int site = siteBox.getSelectedIndex();
        if (site <= 0) return;
        fetchSevereWeather(Sites.ALL[site - 1][0], historicalBox.isSelected() ? selectedInstant() : null);
    }

    private void fetchSevereWeather(String id, Instant until) {
        if (severeFetchRunning) return;
        severeFetchRunning = true;
        final int gen = ++severeWeatherGen;
        jobs.add(pool.submit(() -> {
            Map<Instant, SevereWeather> byTime = new TreeMap<>();
            int nProd = 0;
            try {
                // Only fetch TVS and hail products for the severe-weather icon overlay.
                // NMD is the separate mesocyclone-detection product and is intentionally omitted.
                for (int code : new int[]{61, 59}) {
                    String awips = code == 61 ? "TVS" : "NHI";
                    for (Level3Product p : stormProducts(id, until, awips, code)) {
                        nProd++;
                        if (p.volumeTime != null) {
                            SevereWeather sw = SevereWeather.from(p);
                            SevereWeather.log(p, sw);
                            byTime.merge(p.volumeTime, sw, (a, b) -> {
                                List<SevereWeather.Tvs> tvs = new ArrayList<>(a.tvs);
                                tvs.addAll(b.tvs);
                                List<SevereWeather.Hail> hail = new ArrayList<>(a.hail);
                                hail.addAll(b.hail);
                                return new SevereWeather(a.time, tvs, List.of(), hail);
                            });
                        }
                    }
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                severeFetchRunning = false;
                return;
            } catch (Exception ignored) {
                severeFetchRunning = false;
                return;
            }
            severeFetchRunning = false;
            System.out.println("[WXDC severe] fetch " + id + " until=" + until + " products=" + nProd
                    + " times=" + byTime.size());
            final Map<Instant, SevereWeather> result = byTime;
            SwingUtilities.invokeLater(() -> {
                if (gen != severeWeatherGen || !severeWeatherBox.isSelected() || mosaic) return;
                severeWeatherByTime = result;
                severeWeatherSite = id;
                applySevereWeather(playback.getFrame());
            });
        }));
    }

    private void setSevereWeatherAll(SevereWeather sw) {
        for (MapPanel p : paneMaps) p.setSevereWeather(sw);
    }

    private void applySevereWeather(int frame) {
        if (mosaic || !severeWeatherBox.isSelected()) { setSevereWeatherAll(null); return; }
        if (frame < 0 || frame >= sweeps.length || sweeps[frame] == null) return;
        if (severeWeatherSite == null || !severeWeatherSite.equals(sweeps[frame].site)) { setSevereWeatherAll(null); return; }
        Instant at = sweeps[frame].time;
        SevereWeather best = null;
        long bestDiff = Long.MAX_VALUE;
        for (Map.Entry<Instant, SevereWeather> e : severeWeatherByTime.entrySet()) {
            long diff = Math.abs(e.getKey().toEpochMilli() - at.toEpochMilli());
            if (diff < bestDiff) { bestDiff = diff; best = e.getValue(); }
        }
        boolean matched = best != null && bestDiff <= 12 * 60_000L;
        System.out.println("[WXDC severe apply] site=" + severeWeatherSite + " frame=" + at
                + " matched=" + matched + " diffSeconds="
                + (best == null ? "none" : String.format(Locale.ROOT, "%.1f", bestDiff / 1000.0))
                + " tvs=" + (matched ? best.tvs.size() : 0)
                + " hail=" + (matched ? best.hail.size() : 0));
        setSevereWeatherAll(matched ? best : null);
    }

    private void fetchLightning() {
        int site = siteBox.getSelectedIndex();
        if (site <= 0) return;
        int f = playback.getFrame();
        if (f < 0 || f >= sweeps.length || sweeps[f] == null) return;
        fetchLightning(Sites.ALL[site - 1][0], sweeps[f].time.truncatedTo(java.time.temporal.ChronoUnit.DAYS));
    }

    private void fetchLightning(String id, Instant day) {
        final int gen = ++lightningGen;
        jobs.add(pool.submit(() -> {
            List<LightningTile> tiles = List.of();
            String error = null;
            try {
                int year = java.time.LocalDateTime.ofInstant(day, java.time.ZoneOffset.UTC).getYear();
                byte[] csv = null;
                for (String host : new String[]{
                        "https://www.ncei.noaa.gov/pub/data/swdi/database-csv/v2/",
                        "https://www1.ncdc.noaa.gov/pub/data/swdi/database-csv/v2/",
                        "https://www.ncdc.noaa.gov/pub/data/swdi/database-csv/v2/"}) {
                    String url = host + "nldn-tiles-" + year + ".csv.gz";
                    csv = cached(url);
                    if (csv == null) {
                        try { csv = RadarSource.get(url); cache(url, csv); }
                        catch (Exception ignored) { csv = null; }
                    }
                    if (csv != null) break;
                }
                if (csv == null) { error = "could not fetch NLDN tiles for " + year; }
                else {
                    tiles = LightningTile.loadForDate(csv, day);
                    double[] ll = siteLatLon(id);
                    if (ll != null) {
                        tiles = tiles.stream()
                                .filter(t -> t.distanceKm(ll[0], ll[1]) <= 300)
                                .toList();
                    }
                    if (tiles.isEmpty()) error = "no lightning tiles for " + day;
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception e) {
                error = e.getMessage();
            }
            final List<LightningTile> result = tiles;
            final String err = error;
            SwingUtilities.invokeLater(() -> {
                if (gen != lightningGen || !lightningBox.isSelected() || mosaic) return;
                if (err != null) { note.setText("<html>" + err + "</html>"); return; }
                lightningByDate = new LinkedHashMap<>(lightningByDate);
                lightningByDate.put(day, result);
                lightningSite = id;
                applyLightning(playback.getFrame());
            });
        }));
    }

    private void setLightningAll(List<LightningTile> tiles) {
        for (MapPanel p : paneMaps) p.setLightning(tiles);
    }

    private double[] siteLatLon(String id) {
        for (String[] s : Sites.ALL) {
            if (s[0].equals(id)) {
                return new double[]{Double.parseDouble(s[2]), Double.parseDouble(s[3])};
            }
        }
        return null;
    }

    private void applyLightning(int frame) {
        if (mosaic || !lightningBox.isSelected()) { setLightningAll(null); return; }
        if (frame < 0 || frame >= sweeps.length || sweeps[frame] == null) return;
        if (lightningSite == null || !lightningSite.equals(sweeps[frame].site)) { setLightningAll(null); return; }
        Instant day = sweeps[frame].time.truncatedTo(java.time.temporal.ChronoUnit.DAYS);
        List<LightningTile> tiles = lightningByDate.get(day);
        if (tiles == null) {
            fetchLightning();
            setLightningAll(List.of());
            return;
        }
        setLightningAll(tiles);
    }

    private void fetchWarnings() {
        if (times.isEmpty()) {
            fetchWarnings(null, null);
            return;
        }
        SwingUtilities.invokeLater(() -> warningsProgress.setVisible(true));
        fetchWarnings(times.get(0).minusSeconds(3600), times.get(times.size() - 1).plusSeconds(3600));
    }

    private void fetchWarnings(Instant from, Instant to) {
        pool.submit(() -> {
            List<Warnings.Alert> alerts;
            try {
                alerts = Warnings.fetch(from, to);
            } catch (Exception ignored) {
                SwingUtilities.invokeLater(() -> warningsProgress.setVisible(false));
                return;
            }
            List<Warnings.Alert> result = alerts;

            for (Warnings.Alert w : result) {
                if (w.productId != null) pool.submit(() -> Warnings.enrich(w));
            }

            SwingUtilities.invokeLater(() -> {
                warningsProgress.setVisible(false);
                if (!warningsBox.isSelected()) return;
                for (MapPanel p : paneMaps) p.setWarnings(result);
            });
        });
    }

    private void fail(int gen, Exception ex) {
        SwingUtilities.invokeLater(() -> {
            if (gen != generation) return;

            map.setCaption("Radar download failed");

            note.setText("<html>"
                    + (ex.getMessage() == null ? ex.toString() : ex.getMessage())
                    + "</html>");
        });
    }

    private void showFrame(int i) {
        if (mosaic) {
            setStormTracksAll(null);
            setSevereWeatherAll(null);
            setLightningAll(null);
            if (i < 0 || i >= times.size()) return;

            if (warningsBox.isSelected()) map.setWarningsAt(times.get(i));

            map.setCaption(
                    "National Mosaic · MRMS Composite Reflectivity · "
                            + CLOCK.format(times.get(i))
            );

            String url = i < mosaicUrls.size() ? mosaicUrls.get(i) : null;
            BufferedImage img = url == null ? null : mosaicCache.get(url);
            String error = url == null ? null : mosaicErrors.get(url);
            if (error != null) note.setText("<html>" + error + "</html>");
            else if (img != null) note.setText(" ");
            if (img != null) {
                map.setOverlayImage(img, Models.WEST, Models.SOUTH, Models.EAST, Models.NORTH, 0.85f);
                map.setLegend(ModelColors.legend("Composite Reflectivity"));
            } else {
                map.clearOverlay();
            }
            showMosaicLoaded();
            if (mosaicLoader != null) mosaicLoader.moveTo(i);
            return;
        }

        if (i < 0 || i >= sweeps.length || sweeps[i] == null) return;

        if (loadedProduct != null && i < times.size())
            rememberViewedTime(loadedLevel2, loadedProduct, loadedTilt, times.get(i), false);

        if (warningsBox.isSelected() && i < times.size()) map.setWarningsAt(times.get(i));
        show(sweeps[i], ((Product) productBox.getSelectedItem()).name);
        applyStormTracks(i);
        applySevereWeather(i);
        applyLightning(i);
        Instant shownAt = actualTime(i);
        if (shownAt != null)
            for (Pane pane : extraPanes)
                if (pane.number <= paneCount) showPaneAtTime(pane, shownAt);
    }

    private void show(RadarSweep s, String name) {
        if (stormTracksSite == null || !stormTracksSite.equals(s.site)) setStormTracksAll(null);
        if (severeWeatherSite == null || !severeWeatherSite.equals(s.site)) setSevereWeatherAll(null);
        if (lightningSite == null || !lightningSite.equals(s.site)) setLightningAll(null);
        map.setRadar(s);

        map.setCaption(String.format(
                "%s · %s · %.1f° · %s",
                s.site, name, s.elevation, CLOCK.format(s.time)
        ));
    }

    private void loadMosaic() {
        map.setAttribution("Mosaic: MRMS composite reflectivity via AWS Open Data");
        map.setCaption("National Mosaic · listing MRMS files...");
        playback.setFrames(1, 0, i -> " ");
        playback.setProgress(0);
        mosaicUrls = new ArrayList<>();

        final int gen = generation;

        jobs.add(pool.submit(() -> {
            try {
                List<RadarSource.Scan> scans = RadarSource.mrmsRecent(MOSAIC_FRAMES, Instant.now(), 5);
                SwingUtilities.invokeLater(() -> {
                    if (gen == generation) adoptMosaic(scans);
                });
            } catch (InterruptedException ignored) {

            } catch (Exception ex) {
                fail(gen, ex);
            }
        }));
    }

    private void adoptMosaic(List<RadarSource.Scan> scans) {
        if (scans.isEmpty()) {
            map.setCaption("National Mosaic · no MRMS files found");
            playback.setProgress(100);
            return;
        }

        times = new ArrayList<>();
        mosaicUrls = new ArrayList<>();
        for (RadarSource.Scan s : scans) {
            times.add(s.time);
            mosaicUrls.add(s.url);
        }
        mosaicErrors.clear();

        List<Instant> labels = new ArrayList<>(times);
        List<String> urls = new ArrayList<>(mosaicUrls);
        int n = scans.size();
        playback.setFrames(n, n - 1, i -> CLOCK.format(labels.get(i)));
        showFrame(n - 1);

        if (warningsBox.isSelected()) fetchWarnings();

        long memory = Runtime.getRuntime().maxMemory();
        int threads = (int) Math.max(1, Math.min(3, memory / 700_000_000L));
        mosaicLoader = new FrameLoader(threads);
        final int gen = generation;
        mosaicLoader.start(n, mosaicCapacity, playback.getFrame(),
                i -> urls.get(i) != null && (mosaicCache.containsKey(urls.get(i))
                        || mosaicErrors.containsKey(urls.get(i))),
                i -> loadMosaicFrame(gen, urls.get(i)));
        showMosaicLoaded();
    }

    private void loadMosaicFrame(int gen, String url) {
        try {
            mosaicCache.put(url, decodeMrms(url));
        } catch (InterruptedException ex) {
            return;
        } catch (OutOfMemoryError ex) {
            mosaicErrors.put(url, "Out of memory. Start Java with a larger -Xmx.");
        } catch (Exception ex) {
            if (Thread.currentThread().isInterrupted()) return;
            mosaicErrors.put(url, ex.getMessage() == null ? ex.toString() : ex.getMessage());
        }
        SwingUtilities.invokeLater(() -> {
            if (gen != generation) return;
            int shown = playback.getFrame();
            String shownUrl = shown >= 0 && shown < mosaicUrls.size() ? mosaicUrls.get(shown) : null;
            if (url.equals(shownUrl)) showFrame(shown);
            else showMosaicLoaded();
        });
    }

    private BufferedImage decodeMrms(String url) throws Exception {
        byte[] gz = cached(url);
        if (gz == null) {
            gz = RadarSource.get(url);
            cache(url, gz);
        }
        byte[] grib = Compression.gunzip(gz);
        Grib2 decoded = Grib2.decode(grib, 0);
        int stride = MRMS_STRIDE;
        int nw = (decoded.nx + stride - 1) / stride;
        int nh = (decoded.ny + stride - 1) / stride;
        float[] values = decoded.values;
        int nx = decoded.nx, ny = decoded.ny;
        float[] ds = new float[nw * nh];
        IntStream.range(0, nh).parallel().forEach(oy -> {
            int y0 = oy * stride;
            for (int ox = 0; ox < nw; ox++) {
                int x0 = ox * stride;
                float best = Float.NaN;
                for (int dy = 0; dy < stride; dy++) {
                    int y = y0 + dy;
                    if (y >= ny) break;
                    int rowAt = y * nx;
                    for (int dx = 0; dx < stride; dx++) {
                        int x = x0 + dx;
                        if (x >= nx) break;
                        float v = values[rowAt + x];
                        if (Float.isNaN(v) || v <= -900f || v == -99f) continue;
                        if (Float.isNaN(best) || v > best) best = v;
                    }
                }
                ds[oy * nw + ox] = best;
            }
        });
        return ModelImage.of(decoded.scaledGeometry(stride), "Composite Reflectivity", ds, null, 60);
    }

    private void showMosaicLoaded() {
        if (mosaicUrls.isEmpty()) return;
        int ready = 0;
        for (String url : mosaicUrls) if (mosaicCache.containsKey(url)) ready++;
        playback.setProgress(ready * 100 / mosaicUrls.size());
    }

    public MapPanel map() { return map; }

    public boolean isDealiasing() { return SettingsStore.getBoolean("radar.dealias", false); }

    public void setDealiasing(boolean on) { SettingsStore.saveBoolean("radar.dealias", on); }

    public void reloadView() { reload(); }

    public void openLocalFile() { openFile(); }

    private void openFile() {
        JFileChooser chooser = new JFileChooser();

        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }

        Path path = chooser.getSelectedFile().toPath();

        cancel();

        mosaic = false;
        lastRefresh = Instant.now();

        boolean level2Product = levelBox.getSelectedIndex() == 1;

        RadarSweep.Kind kind = level2Product
                ? ((Product) productBox.getSelectedItem()).kind
                : RadarSweep.Kind.REFLECTIVITY;

        int tilt = tiltBox.getSelectedIndex();
        int gen = generation;

        productBox.setEnabled(true);
        tiltBox.setEnabled(true);
        levelBox.setEnabled(true);

        map.clearOverlay();
        map.setCaption("Decoding " + path.getFileName() + "...");

        playback.setFrames(1, 0, i -> path.getFileName().toString());

        jobs.add(pool.submit(() -> {
            try {
                byte[] data = Files.readAllBytes(path);

                RadarSweep s = isLevel2(data)
                        ? Level2Decoder.decode(data, kind, tilt)
                        : decodeLevel3(data, path.getFileName().toString());

                s = dealiasIfNeeded(s);

                if (((Product) productBox.getSelectedItem()).kind == RadarSweep.Kind.NROT
                        && s.kind == RadarSweep.Kind.VELOCITY) {
                    s = NormalizedRotation.from(s);
                }

                if (s.latitude == 0) {
                    locate(s);
                }

                final RadarSweep result = s;
                SwingUtilities.invokeLater(() -> {
                    if (gen != generation) return;

                    sweeps = new RadarSweep[]{result};
                    failed = new boolean[1];

                    map.setAttribution("Local file");
                    map.setView(result.latitude, result.longitude, 7);

                    show(result, result.kind.toString().replace('_', ' '));

                    if (warningsBox.isSelected()) {
                        map.setWarningsAt(result.time);
                        fetchWarnings(result.time.minusSeconds(3600), result.time.plusSeconds(3600));
                    }

                    playback.setProgress(100);
                });

            } catch (Exception ex) {
                fail(gen, ex);
            }
        }));
    }

    private void saveProductFiles() {
        if (mosaic) {
            note.setText("Downloads are not available for the national mosaic.");
            return;
        }
        if (times.isEmpty()) {
            note.setText("No frames to download.");
            return;
        }

        JDialog dlg = new JDialog((java.awt.Window) null, "Save product files", java.awt.Dialog.ModalityType.DOCUMENT_MODAL);
        dlg.setLayout(new BorderLayout(6, 6));

        JPanel sliderPanel = new JPanel(new GridLayout(2, 1, 4, 4));
        sliderPanel.setBorder(BorderFactory.createEmptyBorder(8, 8, 4, 8));

        JLabel startLabel = new JLabel("Start frame: 0");
        JSlider startSlider = new JSlider(0, times.size() - 1, 0);
        startSlider.setMajorTickSpacing(Math.max(1, times.size() / 10));
        startSlider.setPaintTicks(true);
        startSlider.setPaintLabels(true);

        JLabel endLabel = new JLabel("End frame: " + (times.size() - 1));
        JSlider endSlider = new JSlider(0, times.size() - 1, times.size() - 1);
        endSlider.setMajorTickSpacing(Math.max(1, times.size() / 10));
        endSlider.setPaintTicks(true);
        endSlider.setPaintLabels(true);

        startSlider.addChangeListener(e -> startLabel.setText("Start frame: " + startSlider.getValue()));
        endSlider.addChangeListener(e -> endLabel.setText("End frame: " + endSlider.getValue()));

        sliderPanel.add(startLabel);
        sliderPanel.add(startSlider);
        sliderPanel.add(endLabel);
        sliderPanel.add(endSlider);

        JPanel buttonPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        JButton saveBtn = new JButton("Save");
        JButton cancelBtn = new JButton("Cancel");
        buttonPanel.add(saveBtn);
        buttonPanel.add(cancelBtn);

        dlg.add(sliderPanel, BorderLayout.CENTER);
        dlg.add(buttonPanel, BorderLayout.SOUTH);
        dlg.pack();
        dlg.setLocationRelativeTo(this);
        dlg.setResizable(false);

        cancelBtn.addActionListener(e -> dlg.dispose());

        saveBtn.addActionListener(ev -> {
            int s = startSlider.getValue();
            int end = endSlider.getValue();
            if (s > end) {
                note.setText("Start frame must be <= end frame.");
                return;
            }
            dlg.dispose();

            JFileChooser chooser = new JFileChooser();
            chooser.setDialogTitle("Save product files as ZIP");
            String prod = scanProduct == null ? "radar" : scanProduct.name.replace(' ', '_');
            Instant a = times.get(s);
            Instant b = times.get(Math.min(end, times.size() - 1));
            String stamp = "";
            if (a != null && b != null) stamp = "_" + fileStamp(a) + "_to_" + fileStamp(b);
            chooser.setSelectedFile(new File(scanSite + "_" + prod + stamp + ".zip"));
            if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
                return;
            }
            File out = chooser.getSelectedFile();

            List<Integer> frames = new ArrayList<>();
            for (int i = s; i <= end && i < times.size(); i++) frames.add(i);

            playback.setProgress(0);
            pool.submit(() -> {
                int n = 0;
                boolean reportedEmpty = false;
                try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(out))) {
                    for (int fi = 0; fi < frames.size(); fi++) {
                        int f = frames.get(fi);
                        Instant target = times.get(f);
                        try {
                            List<DownloadEntry> entries = allTiltsFor(f, target);
                            if (entries.isEmpty() && !reportedEmpty) {
                                reportedEmpty = true;
                                SwingUtilities.invokeLater(() ->
                                        note.setText("<html>No product files found for frame " + f +
                                                " (check sidebar for details)</html>"));
                            }
                            for (DownloadEntry e : entries) {
                                zos.putNextEntry(new ZipEntry(e.name));
                                zos.write(e.bytes);
                                zos.closeEntry();
                                n++;
                            }
                        } catch (Exception ex) {
                            String msg = ex.getMessage() == null ? ex.toString() : ex.getMessage();
                            SwingUtilities.invokeLater(() ->
                                    note.setText("<html>Save error frame " + f + ": " + msg + "</html>"));
                        }
                        final int pct = (fi + 1) * 100 / frames.size();
                        SwingUtilities.invokeLater(() -> playback.setProgress(pct));
                    }
                    final int saved = n;
                    SwingUtilities.invokeLater(() -> {
                        playback.setProgress(100);
                        note.setText("Saved " + saved + " product files to " + out.getName());
                    });
                } catch (Exception ex) {
                    String msg = ex.getMessage() == null ? ex.toString() : ex.getMessage();
                    SwingUtilities.invokeLater(() ->
                            note.setText("<html>Save failed: " + msg + "</html>"));
                }
            });
        });

        dlg.setVisible(true);
    }

    private static final class DownloadEntry {
        final String name;
        final byte[] bytes;

        DownloadEntry(String name, byte[] bytes) {
            this.name = name;
            this.bytes = bytes;
        }
    }

    private List<DownloadEntry> allTiltsFor(int f, Instant target) throws Exception {
        List<DownloadEntry> out = new ArrayList<>();
        List<Exception> failures = new ArrayList<>();
        String url = f >= 0 && f < frameUrls.length ? frameUrls[f] : null;
        if (url == null) return out;

        if (scanLevel2) {
            out.add(new DownloadEntry(entryName(url, f), fetchRaw(url)));
            return out;
        }
        if (RadarSource.isNceiTar(url)) {

            byte[] tar = fetchRaw(url);
            Set<String> accepted = new HashSet<>();
            for (int t = 0; t < scanProduct.codes.length; t++) {
                String[] codes = acceptedAwips(scanProduct.name, t);
                if (codes != null) {
                    for (String c : codes) accepted.add(c);
                }
            }
            for (Level3Decoder.Member m : Level3Decoder.extractMatchingMembers(url, tar,
                    header -> {
                        String aw = header.awipsId != null && header.awipsId.length() >= 3
                                ? header.awipsId.substring(0, 3).toUpperCase(Locale.ROOT) : "";
                        return accepted.contains(aw);
                    })) {
                out.add(new DownloadEntry(memberEntryName(url, m.name()), m.bytes()));
            }
        } else {

            String[] parts = splitS3Url(url);
            if (parts != null) {
                String site = parts[0];
                String stamp = parts[1];
                for (int t = 0; t < scanProduct.codes.length; t++) {
                    String[] codes = acceptedAwips(scanProduct.name, t);
                    if (codes == null) continue;
                    for (String code : codes) {
                        String newUrl = "https://unidata-nexrad-level3.s3.amazonaws.com/"
                                + site + "_" + code + "_" + stamp;
                        try {
                            out.add(new DownloadEntry(entryName(newUrl, f), fetchRaw(newUrl)));
                        } catch (Exception ex) {
                            failures.add(ex);
                        }
                    }
                }
            } else {
                out.add(new DownloadEntry(entryName(url, f), fetchRaw(url)));
            }
        }
        if (out.isEmpty() && !failures.isEmpty()) {
            throw failures.get(0);
        }
        return out;
    }

    private static String[] splitS3Url(String url) {
        int slash = url.lastIndexOf('/');
        String name = slash >= 0 ? url.substring(slash + 1) : url;

        int first = name.indexOf('_');
        int second = name.indexOf('_', first + 1);
        if (first <= 0 || second <= first) return null;
        String site = name.substring(0, first);
        String stamp = name.substring(second + 1);
        return new String[]{site, stamp};
    }

    private byte[] fetchRaw(String url) throws Exception {
        byte[] data = cached(url);
        if (data == null) {
            data = RadarSource.get(url);
            cache(url, data);
        }
        return data;
    }

    private static String fileStamp(Instant t) {
        return CLOCK.format(t).replace(':', '-').replace(' ', '_');
    }

    private String entryName(String url, int i) {
        int slash = url.lastIndexOf('/');
        String name = slash >= 0 ? url.substring(slash + 1) : ("frame_" + i);
        return name.isEmpty() ? ("frame_" + i) : name;
    }

    private String memberEntryName(String tarUrl, String memberName) {
        int slash = tarUrl.lastIndexOf('/');
        String day = slash >= 0 ? tarUrl.substring(slash + 1) : tarUrl;
        String base = memberName.isEmpty() ? "member" : memberName;
        int dot = base.lastIndexOf('.');
        String ext = dot > 0 ? base.substring(dot) : ".bin";
        return day.replace(".tar.Z", "").replace(".tar.gz", "").replace(".tar", "")
                + "_" + base.replace(".tar", "") + ext;
    }

    private static boolean isLevel2(byte[] d) {
        if (d.length < 4) return false;

        String head = new String(
                d, 0, 4,
                java.nio.charset.StandardCharsets.US_ASCII
        );

        return head.equals("AR2V")
                || head.equals("ARCH")
                || (d[0] == 0x1f && d[1] == (byte) 0x8b);
    }

    private static void locate(RadarSweep s) throws IOException {
        for (String[] site : Sites.ALL) {
            if (site[0].equals(s.site)) {
                s.latitude = Double.parseDouble(site[2]);
                s.longitude = Double.parseDouble(site[3]);
                return;
            }
        }

        throw new IOException(
                "This file has no radar location and "
                        + s.site + " is not in the site list."
        );
    }
}
