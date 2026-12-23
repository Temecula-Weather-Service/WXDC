import javax.swing.*;
import javax.swing.event.ListSelectionEvent;
import javax.swing.event.ListSelectionListener;
import java.awt.*;
import java.awt.event.HierarchyEvent;
import java.awt.image.BufferedImage;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.DateTimeException;
import java.util.*;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntFunction;

public class ProductView extends JPanel {

    public enum Mode { MODELS, SATELLITE }

    private static final DateTimeFormatter RUN_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH'Z'");
    private static final DateTimeFormatter VALID_FMT = DateTimeFormatter.ofPattern("EEE MM/dd HH'Z'", Locale.US);
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmm");
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("MM/dd HH:mm'Z'");
    private final Mode mode;
    private final MapPanel map = new MapPanel();
    private final PlaybackBar playback = new PlaybackBar();
    private final JPanel sidebar = Ui.sidebar();
    private final JLabel note = Ui.note(" ");
    private boolean updating;

    public MapPanel map() { return map; }

    private final GribProvider provider = new GribProvider();

    private static final int FRAME_BYTES = 8_500_000;
    private final int capacity = (int) Math.max(40, Math.min(320, Runtime.getRuntime().maxMemory() / 3 / FRAME_BYTES));
    private final Map<String, BufferedImage> modelCache = Collections.synchronizedMap(
            new LinkedHashMap<String, BufferedImage>(128, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, BufferedImage> e) {
                    return size() > capacity;
                }
            });
    private final Map<String, String> modelErrors = new ConcurrentHashMap<>();

    private final FrameLoader loader = new FrameLoader(
            (int) Math.max(2, Math.min(8, Runtime.getRuntime().maxMemory() / 250_000_000)));
    private final List<LocalDateTime> runs = new ArrayList<>();
    private Models.Spec spec = Models.SPECS[0];
    private JComboBox<String> modelBox, runBox;
    private JList<String> productList;
    private DefaultListModel<String> productModel;
    private JLabel hourValue;
    private LocalDate selectedDate = LocalDate.now(ZoneOffset.UTC);
    private boolean recentRuns = true;
    private JComboBox<Integer> yearBox, monthBox, dayBox;
    private JCheckBox historicalBox;
    private JButton loadDateButton, latestButton, downloadButton;

    private static final int SAT_FRAME_BYTES = 12_000_000;
    private static final SatelliteProvider.Sector SAT_SECTOR =
            new SatelliteProvider.Sector("CONUS (faster)", "CMIPC", 5, 30, 10, true);
    private final SatelliteProvider satProvider = new SatelliteProvider();
    private final int satCapacity = (int) Math.max(24, Math.min(40,
            Runtime.getRuntime().maxMemory() / 3 / SAT_FRAME_BYTES));
    private final Map<String, BufferedImage> satCache = Collections.synchronizedMap(
            new LinkedHashMap<String, BufferedImage>(64, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, BufferedImage> e) {
                    return size() > satCapacity;
                }
            });
    private final Map<String, String> satErrors = new ConcurrentHashMap<>();
    private List<SatelliteProvider.Scan> satScans = new ArrayList<>();
    private SatelliteProvider.Sat sat = SatelliteProvider.SATS[0];
    private SatelliteProvider.Band satBand = SatelliteProvider.BANDS[0];
    private FrameLoader satLoader;
    private int satGeneration;
    private LocalDateTime lastRefresh = LocalDateTime.MIN;
    private JComboBox<String> siteBox, tileProductBox;

    private static final String[][] SATELLITES = {
            {"GOES-East (GOES-19)", "GOES-East", "38.0", "-90.0"},
            {"GOES-West (GOES-18)", "GOES-West", "35.0", "-125.0"},
    };

    public ProductView(Mode mode) {
        super(new BorderLayout(12, 0));
        this.mode = mode;
        playback.setAlignmentX(Component.CENTER_ALIGNMENT);
        setBackground(Ui.BG);
        map.setBorder(BorderFactory.createLineBorder(new Color(40, 52, 68)));
        add(Ui.scrollable(sidebar), BorderLayout.WEST);
        add(map, BorderLayout.CENTER);

        switch (mode) {
            case MODELS: buildModels(); break;
            default: buildSatellite(); break;
        }
        sidebar.add(Box.createVerticalGlue());

        addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && isShowing() && mode == Mode.MODELS) {
                loadLoop();
            }
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && isShowing()
                    && mode != Mode.MODELS
                    && Duration.between(lastRefresh, LocalDateTime.now(ZoneOffset.UTC)).toMinutes() >= 5) {
                refreshSatellite();
            }
        });
    }

    private void buildModels() {
        map.setView(38.5, -96.0, 4);

        sidebar.add(Ui.label("WEATHER MODEL"));
        String[] names = Arrays.stream(Models.SPECS).map(s -> s.name).toArray(String[]::new);
        modelBox = new JComboBox<>(names);
        Ui.style(modelBox);
        sidebar.add(modelBox);
        sidebar.add(Ui.gap(14));

        sidebar.add(Ui.label("RUN DATE"));
        int curYear = java.time.Year.now().getValue();
        yearBox = new JComboBox<>();
        monthBox = new JComboBox<>();
        dayBox = new JComboBox<>();
        for (int y = 1990; y <= curYear; y++) yearBox.addItem(y);
        yearBox.setSelectedItem(selectedDate.getYear());
        for (int m = 1; m <= 12; m++) monthBox.addItem(m);
        monthBox.setSelectedItem(selectedDate.getMonthValue());
        for (int d = 1; d <= 31; d++) dayBox.addItem(d);
        dayBox.setSelectedItem(selectedDate.getDayOfMonth());
        yearBox.setPreferredSize(new Dimension(72, 22));
        monthBox.setPreferredSize(new Dimension(52, 22));
        dayBox.setPreferredSize(new Dimension(52, 22));
        JPanel datePanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 3, 0));
        datePanel.setOpaque(false);
        datePanel.setAlignmentX(Component.CENTER_ALIGNMENT);
        datePanel.setMaximumSize(new Dimension(Integer.MAX_VALUE, 24));
        datePanel.add(yearBox); datePanel.add(monthBox); datePanel.add(dayBox);
        sidebar.add(datePanel);

        historicalBox = new JCheckBox("Historical mode");
        historicalBox.setAlignmentX(Component.CENTER_ALIGNMENT);
        historicalBox.addActionListener(e -> {
            boolean on = historicalBox.isSelected();
            yearBox.setEnabled(on); monthBox.setEnabled(on); dayBox.setEnabled(on);
            recentRuns = !on;
            if (!on) {
                selectedDate = LocalDate.now(ZoneOffset.UTC);
                yearBox.setSelectedItem(selectedDate.getYear());
                monthBox.setSelectedItem(selectedDate.getMonthValue());
                dayBox.setSelectedItem(selectedDate.getDayOfMonth());
            }
            rebuildRuns();
            rebuildFrames(playback.getFrame());
        });
        sidebar.add(historicalBox);

        JPanel dateButtons = new JPanel(new GridLayout(1, 2, 4, 0));
        dateButtons.setOpaque(false);
        dateButtons.setAlignmentX(Component.CENTER_ALIGNMENT);
        loadDateButton = Ui.button("Refresh model");
        latestButton = Ui.button("Latest");
        for (JButton button : new JButton[]{loadDateButton, latestButton}) {
            button.setPreferredSize(new Dimension(88, 26));
            button.setMaximumSize(new Dimension(88, 26));
            button.setFont(Ui.FONT_SMALL);
            dateButtons.add(button);
        }
        sidebar.add(dateButtons);

        downloadButton = Ui.button("Download file");
        sidebar.add(downloadButton);
        sidebar.add(Ui.gap(14));

        sidebar.add(Ui.label("MODEL RUN"));
        runBox = new JComboBox<>();
        Ui.style(runBox);
        sidebar.add(runBox);
        sidebar.add(Ui.gap(14));

        sidebar.add(Ui.label("FORECAST HOUR"));
        hourValue = Ui.value("F00");
        sidebar.add(hourValue);
        sidebar.add(Ui.gap(14));

        sidebar.add(Ui.label("PLAYBACK"));
        sidebar.add(playback);
        sidebar.add(Ui.gap(14));

        sidebar.add(Ui.label("PRODUCT"));
        productModel = new DefaultListModel<>();
        productList = new JList<>(productModel);
        productList.setFont(Ui.FONT);
        productList.setAlignmentX(Component.CENTER_ALIGNMENT);
        productList.setVisibleRowCount(12);
        productList.setCellRenderer(new ProductListCellRenderer());
        productList.addListSelectionListener(this::productSelected);
        JScrollPane productScroll = new JScrollPane(productList);
        productScroll.setMaximumSize(new Dimension(280, 220));
        productScroll.setAlignmentX(Component.CENTER_ALIGNMENT);
        sidebar.add(productScroll);
        sidebar.add(Ui.gap(14));

        sidebar.add(map.smoothingBox());
        sidebar.add(Ui.gap(8));
        sidebar.add(map.centerProbeBox("models.centerProbe"));
        sidebar.add(Ui.gap(14));

        note.setText(" ");
        sidebar.add(note);

        modelBox.addActionListener(e -> {
            if (updating) return;
            spec = Models.SPECS[modelBox.getSelectedIndex()];
            modelErrors.clear();
            rebuildRuns();
            rebuildProducts();
            rebuildFrames(0);
        });
        loadDateButton.addActionListener(e -> {
            LocalDate date = selectedDateFromCombos();
            if (date == null) return;
            selectedDate = date;
            recentRuns = false;
            rebuildRuns();
            rebuildFrames(playback.getFrame());
        });
        latestButton.addActionListener(e -> {
            selectedDate = LocalDate.now(ZoneOffset.UTC);
            recentRuns = true;
            syncDateCombos();
            rebuildRuns();
            rebuildFrames(playback.getFrame());
        });
        downloadButton.addActionListener(e -> {
            LocalDateTime run = currentRun();
            Models.Product product = currentProduct();
            if (run == null || product == null) return;
            try {
                String path = provider.downloadRun(spec, run, playback.getFrame() * spec.hourStep, product);
                note.setText("<html>Downloaded " + path + "</html>");
            } catch (Exception ex) {
                note.setText("<html>Download failed: " + ex.getMessage() + "</html>");
            }
        });
        runBox.addActionListener(e -> {
            if (updating) return;
            modelErrors.clear();
            rebuildFrames(playback.getFrame());
        });

        playback.setDelay(500);
        playback.setOnFrame(this::showModelFrame);
        playback.setReady(i -> modelCache.containsKey(keyForFrame(i)) || modelErrors.containsKey(keyForFrame(i)));
        playback.setOnPlay(() -> loader.moveTo(playback.getFrame()));

        rebuildRuns();
        rebuildProducts();
        rebuildFrames(0);
        Colormaps.addListener(this::onColormapsChanged);
    }

    private void onColormapsChanged() {
        modelCache.clear();
        modelErrors.clear();
        if (isShowing()) {
            showModelFrame(playback.getFrame());
            loadLoop();
        }
    }

    private void rebuildRuns() {
        updating = true;
        runs.clear();
        runBox.removeAllItems();

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC).withMinute(0).withSecond(0).withNano(0);
        if (recentRuns) {
            LocalDateTime latest = now.minusHours(spec.lagHours);
            while (latest.getHour() % spec.cycleStep != 0) latest = latest.minusHours(1);
            for (int k = 0; k < 8; k++) {
                LocalDateTime run = latest.minusHours((long) k * spec.cycleStep);
                runs.add(run);
                runBox.addItem(RUN_FMT.format(run));
            }
        } else {
            LocalDateTime limit = now.minusHours(spec.lagHours);
            for (int h = 0; h < 24; h += spec.cycleStep) {
                LocalDateTime run = selectedDate.atTime(h, 0);
                if (run.isAfter(limit)) break;
                runs.add(run);
                runBox.addItem(RUN_FMT.format(run));
            }
        }

        if (runs.isEmpty()) {
            note.setText("<html>No runs are available for this date and model.</html>");
            runBox.addItem("No runs");
        } else {
            runBox.setSelectedIndex(0);
        }
        updating = false;
    }

    private void rebuildProducts() {
        String keep = selectedProductName();
        updating = true;
        productModel.clear();
        for (String group : Models.GROUP_ORDER) {
            List<Models.Product> groupProducts = Models.GROUPS.get(group);
            if (groupProducts == null || groupProducts.isEmpty()) continue;
            productModel.addElement(group);
            for (Models.Product p : groupProducts) {
                if (Models.available(spec, p)) productModel.addElement(p.name);
            }
        }
        for (Map.Entry<String, List<Models.Product>> entry : Models.GROUPS.entrySet()) {
            if (Models.GROUP_ORDER.contains(entry.getKey()) || entry.getValue().isEmpty()) continue;
            productModel.addElement(entry.getKey());
            for (Models.Product p : entry.getValue()) {
                if (Models.available(spec, p)) productModel.addElement(p.name);
            }
        }
        if (keep != null && selectProductByName(keep));
        else selectFirstProduct();
        updating = false;
    }

    private String selectedProductName() {
        String sel = productList == null ? null : productList.getSelectedValue();
        return sel == null || Models.GROUPS.containsKey(sel) ? null : sel;
    }

    private boolean selectProductByName(String name) {
        for (int i = 0; i < productModel.getSize(); i++) {
            String item = productModel.elementAt(i);
            if (item != null && item.equals(name)) {
                productList.setSelectedIndex(i);
                return true;
            }
        }
        return false;
    }

    private void selectFirstProduct() {
        for (int i = 0; i < productModel.getSize(); i++) {
            String item = productModel.elementAt(i);
            if (item != null && !Models.GROUPS.containsKey(item)) {
                productList.setSelectedIndex(i);
                return;
            }
        }
        productList.clearSelection();
    }

    private void productSelected(ListSelectionEvent e) {
        if (updating) return;
        String sel = productList.getSelectedValue();
        if (sel == null) return;
        if (Models.GROUPS.containsKey(sel)) {
            int i = productList.getSelectedIndex() + 1;
            while (i < productModel.getSize() && Models.GROUPS.containsKey(productModel.elementAt(i))) i++;
            if (i < productModel.getSize()) productList.setSelectedIndex(i);
            return;
        }
        modelErrors.clear();
        showModelFrame(playback.getFrame());
        loadLoop();
    }

    private Models.Product currentProduct() {
        String name = selectedProductName();
        return name == null ? null : Models.find(name);
    }

    private void rebuildFrames(int keep) {
        LocalDateTime run = currentRun();
        if (run == null) {
            playback.setFrames(0, 0, i -> " ");
            map.clearOverlay();
            loader.stop();
            return;
        }
        int n = spec.maxHourFor(run) / spec.hourStep + 1;
        playback.setFrames(n, Math.min(keep, n - 1), this::frameLabel);
        showModelFrame(playback.getFrame());
        loadLoop();
    }

    private LocalDate selectedDateFromCombos() {
        try {
            return LocalDate.of((Integer) yearBox.getSelectedItem(), (Integer) monthBox.getSelectedItem(),
                    (Integer) dayBox.getSelectedItem());
        } catch (DateTimeException ex) {
            note.setText("<html>Invalid date: " + ex.getMessage() + "</html>");
            return null;
        }
    }

    private void syncDateCombos() {
        yearBox.setSelectedItem(selectedDate.getYear());
        monthBox.setSelectedItem(selectedDate.getMonthValue());
        dayBox.setSelectedItem(selectedDate.getDayOfMonth());
    }

    private String frameLabel(int i) {
        LocalDateTime run = currentRun();
        int hour = i * spec.hourStep;
        return String.format("F%02d  ·  %s", hour, run == null ? "" : VALID_FMT.format(run.plusHours(hour)));
    }

    private LocalDateTime currentRun() {
        int i = runBox.getSelectedIndex();
        return i >= 0 && i < runs.size() ? runs.get(i) : null;
    }

    private static String key(Models.Spec s, Models.Product p, LocalDateTime run, int hour) {
        return s.name + "|" + p.name + "|" + run + "|" + hour;
    }

    private String keyForFrame(int i) {
        Models.Product p = currentProduct();
        LocalDateTime run = currentRun();
        return p == null || run == null ? "" : key(spec, p, run, i * spec.hourStep);
    }

    private void showModelFrame(int i) {
        Models.Product pr = currentProduct();
        LocalDateTime run = currentRun();
        if (pr == null || run == null) return;
        int hour = i * spec.hourStep;
        hourValue.setText(String.format("F%02d  ·  valid %s", hour, VALID_FMT.format(run.plusHours(hour))));
        map.setCaption(String.format("%s · %s · %s F%02d", spec.name, pr.name, RUN_FMT.format(run), hour));

        String key = key(spec, pr, run, hour);
        BufferedImage img = modelCache.get(key);
        String error = modelErrors.get(key);
        note.setText(error == null ? " " : "<html>" + error + "</html>");
        if (img != null) {
            map.setOverlayImage(img, Models.WEST, Models.SOUTH, Models.EAST, Models.NORTH, 0.85f);
            map.setLegend(ModelColors.legend(pr.name));
        } else {
            map.clearOverlay();
        }
        showLoaded();
        loader.moveTo(i);
    }

    private void loadLoop() {
        Models.Product pr = currentProduct();
        LocalDateTime run = currentRun();
        loader.stop();
        if (pr == null || run == null || !isShowing()) return;
        Models.Spec s = spec;
        int n = playback.getFrameCount();
        for (int i = 0; i < n; i++) modelCache.get(key(s, pr, run, i * s.hourStep));
        loader.start(n, capacity, playback.getFrame(), i -> {
            String key = key(s, pr, run, i * s.hourStep);
            return modelCache.containsKey(key) || modelErrors.containsKey(key);
        }, i -> loadFrame(s, pr, run, i * s.hourStep));
        showLoaded();
    }

    private void loadFrame(Models.Spec s, Models.Product pr, LocalDateTime run, int hour) {
        String key = key(s, pr, run, hour);
        try {
            modelCache.put(key, provider.fetch(s, pr, run, hour, pct -> { }));
        } catch (InterruptedException ex) {
            return;
        } catch (Exception ex) {
            if (Thread.currentThread().isInterrupted()) return;
            modelErrors.put(key, ex.getMessage() == null ? ex.toString() : ex.getMessage());
        }
        SwingUtilities.invokeLater(() -> {
            if (key.equals(keyForFrame(playback.getFrame()))) showModelFrame(playback.getFrame());
            else showLoaded();
        });
    }

    private void showLoaded() {
        int n = playback.getFrameCount(), ready = 0;
        for (int i = 0; i < n; i++) if (modelCache.containsKey(keyForFrame(i))) ready++;
        playback.setProgress(ready * 100 / n);
    }

    private void buildSatellite() {
        map.setView(Double.parseDouble(SATELLITES[0][2]), Double.parseDouble(SATELLITES[0][3]), 4);
        map.setAttribution("Imagery: NOAA GOES-R ABI via AWS Open Data");

        sidebar.add(Ui.label("SATELLITE"));
        siteBox = new JComboBox<>(Arrays.stream(SatelliteProvider.SATS).map(s -> s.label).toArray(String[]::new));
        Ui.style(siteBox);
        sidebar.add(siteBox);
        sidebar.add(Ui.gap(14));

        sidebar.add(Ui.label("PRODUCT"));
        tileProductBox = new JComboBox<>(Arrays.stream(SatelliteProvider.BANDS).map(b -> b.label).toArray(String[]::new));
        Ui.style(tileProductBox);
        sidebar.add(tileProductBox);
        sidebar.add(Ui.gap(14));

        sidebar.add(Ui.label("PLAYBACK"));
        sidebar.add(playback);
        sidebar.add(Ui.gap(14));
        sidebar.add(map.centerProbeBox("satellite.centerProbe"));
        sidebar.add(Ui.gap(14));

        addRefreshButton();

        siteBox.addActionListener(e -> {
            String[] satView = SATELLITES[siteBox.getSelectedIndex()];
            map.setView(Double.parseDouble(satView[2]), Double.parseDouble(satView[3]), 4);
            refreshSatellite();
        });
        tileProductBox.addActionListener(e -> refreshSatellite());

        playback.setDelay(400);
        playback.setOnFrame(this::showSatFrame);
        playback.setReady(i -> {
            String key = satKeyOf(i);
            return key == null || satCache.containsKey(key) || satErrors.containsKey(key);
        });
        playback.setOnPlay(() -> { if (satLoader != null) satLoader.moveTo(playback.getFrame()); });

        refreshSatellite();
    }

    private SatelliteProvider.Band selectedSatBand() {
        String label = (String) tileProductBox.getSelectedItem();
        for (SatelliteProvider.Band b : SatelliteProvider.BANDS) if (b.label.equals(label)) return b;
        return SatelliteProvider.BANDS[0];
    }

    private String satKeyOf(int i) {
        List<SatelliteProvider.Scan> list = satScans;
        return i >= 0 && i < list.size() ? list.get(i).key : null;
    }

    private void refreshSatellite() {
        int gen = ++satGeneration;
        SatelliteProvider.Sat s = SatelliteProvider.SATS[siteBox.getSelectedIndex()];
        SatelliteProvider.Band b = selectedSatBand();
        lastRefresh = LocalDateTime.now(ZoneOffset.UTC);
        if (satLoader != null) satLoader.stop();
        note.setText("Looking for the latest scans...");

        Thread t = new Thread(() -> {
            try {
                List<SatelliteProvider.Scan> found = satProvider.latestScans(s, SAT_SECTOR, b);
                SwingUtilities.invokeLater(() -> { if (gen == satGeneration) adoptSatellite(s, b, found); });
            } catch (InterruptedException ex) {

            } catch (Exception ex) {
                String msg = ex.getMessage() == null ? ex.toString() : ex.getMessage();
                SwingUtilities.invokeLater(() -> {
                    if (gen == satGeneration) note.setText("<html>Could not list GOES files: " + msg + "</html>");
                });
            }
        }, "goes-list");
        t.setDaemon(true);
        t.start();
    }

    private void adoptSatellite(SatelliteProvider.Sat s, SatelliteProvider.Band b,
                                List<SatelliteProvider.Scan> found) {
        sat = s;
        satBand = b;
        satScans = found;
        satErrors.clear();
        note.setText(" ");
        int n = found.size();
        playback.setFrames(n, n - 1, i -> i < found.size() ? CLOCK.format(found.get(i).start) : "");
        showSatFrame(n - 1);

        long memory = Runtime.getRuntime().maxMemory();
        int threads = b.heavy ? (int) Math.max(1, Math.min(2, memory / 600_000_000L))
                : (int) Math.max(2, Math.min(4, memory / 300_000_000L));
        satLoader = new FrameLoader(threads);
        satLoader.start(n, n, playback.getFrame(),
                i -> satCache.containsKey(found.get(i).key) || satErrors.containsKey(found.get(i).key),
                i -> loadSatFrame(s, b, found.get(i)));
        showSatLoaded();
    }

    private void loadSatFrame(SatelliteProvider.Sat s, SatelliteProvider.Band b, SatelliteProvider.Scan scan) {
        try {
            satCache.put(scan.key, satProvider.fetch(s, b, scan));
        } catch (InterruptedException ex) {
            return;
        } catch (OutOfMemoryError ex) {
            satErrors.put(scan.key, "Out of memory. Start Java with a larger -Xmx.");
        } catch (Exception ex) {
            if (Thread.currentThread().isInterrupted()) return;
            satErrors.put(scan.key, ex.getMessage() == null ? ex.toString() : ex.getMessage());
        }
        SwingUtilities.invokeLater(() -> {
            String shown = satKeyOf(playback.getFrame());
            if (scan.key.equals(shown)) showSatFrame(playback.getFrame());
            else showSatLoaded();
        });
    }

    private void showSatFrame(int i) {
        List<SatelliteProvider.Scan> list = satScans;
        if (i < 0 || i >= list.size()) return;
        SatelliteProvider.Scan scan = list.get(i);
        map.setCaption(sat.label + " \u00B7 " + satBand.label + " \u00B7 " + CLOCK.format(scan.start));

        BufferedImage img = satCache.get(scan.key);
        String error = satErrors.get(scan.key);
        if (error != null) note.setText("<html>" + error + "</html>");
        if (img instanceof GoesImage) {
            GoesImage g = (GoesImage) img;
            map.setOverlayImage(g, g.west, g.south, g.east, g.north, 0.95f);
            map.setOverlayBand(satBand);
            map.setLegend(SatelliteColors.legend(satBand));
        } else {
            map.clearOverlay();
        }
        showSatLoaded();
        if (satLoader != null) satLoader.moveTo(i);
    }

    private void showSatLoaded() {
        List<SatelliteProvider.Scan> list = satScans;
        int n = list.size();
        if (n == 0) return;
        int ready = 0;
        for (SatelliteProvider.Scan s : list) if (satCache.containsKey(s.key)) ready++;
        playback.setProgress(ready * 100 / n);
    }

    private void addRefreshButton() {
        JButton refresh = Ui.button("Refresh frames");
        refresh.addActionListener(e -> refreshSatellite());
        sidebar.add(refresh);
        sidebar.add(Ui.gap(10));
        sidebar.add(note);
    }

    private static final class ProductListCellRenderer extends DefaultListCellRenderer {
        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                boolean isSelected, boolean cellHasFocus) {
            Component c = super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            if (value != null && Models.GROUPS.containsKey(value)) {
                c.setFont(Ui.FONT_BOLD);
                c.setForeground(Ui.NOTE);
            } else {
                c.setFont(Ui.FONT);
                c.setForeground(Ui.TEXT);
            }
            return c;
        }
    }
}
