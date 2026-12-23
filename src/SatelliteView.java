import javax.swing.*;
import java.awt.*;
import java.awt.event.HierarchyEvent;
import java.awt.image.BufferedImage;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

public class SatelliteView extends JPanel {

    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("MM/dd HH:mm'Z'");

    private final MapPanel map = new MapPanel();
    private final PlaybackBar playback = new PlaybackBar();
    private final JPanel sidebar = Ui.sidebar();
    private final JLabel note = Ui.note(" ");
    private final SatelliteProvider provider = new SatelliteProvider();
    private final JComboBox<String> satBox, sectorBox, bandBox;
    private boolean updating;

    private static final int FRAME_BYTES = 12_000_000;
    private final int capacity = (int) Math.max(24, Math.min(40, Runtime.getRuntime().maxMemory() / 3 / FRAME_BYTES));
    private final Map<String, BufferedImage> cache = Collections.synchronizedMap(
            new LinkedHashMap<String, BufferedImage>(64, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, BufferedImage> e) {
                    return size() > capacity;
                }
            });
    private final Map<String, String> errors = new ConcurrentHashMap<>();

    private FrameLoader loader;
    private List<SatelliteProvider.Scan> scans = new ArrayList<>();
    private SatelliteProvider.Sat sat = SatelliteProvider.SATS[0];
    private SatelliteProvider.Band band = SatelliteProvider.BANDS[0];
    private SatelliteProvider.Sector sector = SatelliteProvider.SECTORS[0];
    private int generation;
    private LocalDateTime lastRefresh = LocalDateTime.MIN;

    public SatelliteView() {
        super(new BorderLayout(12, 0));
        setBackground(Ui.BG);
        map.setBorder(BorderFactory.createLineBorder(new Color(40, 52, 68)));
        map.setView(30.0, -100.0, 3);
        map.setAttribution("Imagery: NOAA GOES-R ABI via AWS Open Data");
        add(Ui.scrollable(sidebar), BorderLayout.WEST);
        add(map, BorderLayout.CENTER);

        sidebar.add(Ui.label("SATELLITE"));
        satBox = new JComboBox<>(Arrays.stream(SatelliteProvider.SATS).map(s -> s.label).toArray(String[]::new));
        Ui.style(satBox);
        sidebar.add(satBox);
        sidebar.add(Ui.gap(14));

        sidebar.add(Ui.label("COVERAGE"));
        sectorBox = new JComboBox<>(Arrays.stream(SatelliteProvider.SECTORS).map(s -> s.label).toArray(String[]::new));
        Ui.style(sectorBox);
        sidebar.add(sectorBox);
        sidebar.add(Ui.gap(14));

        sidebar.add(Ui.label("BAND"));
        bandBox = new JComboBox<>();
        Ui.style(bandBox);
        sidebar.add(bandBox);
        sidebar.add(Ui.gap(14));
        rebuildBands();

        sidebar.add(Ui.label("PLAYBACK"));
        playback.setAlignmentX(Component.CENTER_ALIGNMENT);
        sidebar.add(playback);
        sidebar.add(Ui.gap(14));

        sidebar.add(map.centerProbeBox("satellite.centerProbe"));
        sidebar.add(Ui.gap(14));

        JButton refresh = Ui.button("Refresh scans");
        refresh.addActionListener(e -> refresh());
        sidebar.add(refresh);
        sidebar.add(Ui.gap(10));
        sidebar.add(note);
        sidebar.add(Box.createVerticalGlue());

        satBox.addActionListener(e -> { if (!updating) refresh(); });
        sectorBox.addActionListener(e -> {
            if (updating) return;
            rebuildBands();
            refresh();
        });
        bandBox.addActionListener(e -> { if (!updating) refresh(); });

        playback.setDelay(400);
        playback.setOnFrame(this::showFrame);
        playback.setReady(i -> {
            String key = keyOf(i);
            return key == null || cache.containsKey(key) || errors.containsKey(key);
        });
        playback.setOnPlay(() -> { if (loader != null) loader.moveTo(playback.getFrame()); });

        addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && isShowing()
                    && Duration.between(lastRefresh, LocalDateTime.now(ZoneOffset.UTC)).toMinutes() >= 5) {
                refresh();
            }
        });
        Colormaps.addListener(this::onColormapsChanged);
    }

    private void onColormapsChanged() {
        if (loader != null) loader.stop();
        cache.clear();
        errors.clear();
        refresh();
    }

    public MapPanel map() { return map; }

    private void rebuildBands() {
        SatelliteProvider.Sector s = SatelliteProvider.SECTORS[sectorBox.getSelectedIndex()];
        String keep = (String) bandBox.getSelectedItem();
        updating = true;
        bandBox.removeAllItems();
        for (SatelliteProvider.Band b : SatelliteProvider.BANDS) {
            if (!b.heavy || s.allowsHeavy) bandBox.addItem(b.label);
        }
        if (keep != null) bandBox.setSelectedItem(keep);
        if (bandBox.getSelectedIndex() < 0) bandBox.setSelectedIndex(0);
        updating = false;
    }

    private SatelliteProvider.Band selectedBand() {
        String label = (String) bandBox.getSelectedItem();
        for (SatelliteProvider.Band b : SatelliteProvider.BANDS) if (b.label.equals(label)) return b;
        return SatelliteProvider.BANDS[0];
    }

    private String keyOf(int i) {
        List<SatelliteProvider.Scan> list = scans;
        return i >= 0 && i < list.size() ? list.get(i).key : null;
    }

    private void refresh() {
        int gen = ++generation;
        SatelliteProvider.Sat s = SatelliteProvider.SATS[satBox.getSelectedIndex()];
        SatelliteProvider.Sector sec = SatelliteProvider.SECTORS[sectorBox.getSelectedIndex()];
        SatelliteProvider.Band b = selectedBand();
        lastRefresh = LocalDateTime.now(ZoneOffset.UTC);
        if (loader != null) loader.stop();
        note.setText("Looking for the latest scans...");

        Thread t = new Thread(() -> {
            try {
                List<SatelliteProvider.Scan> found = provider.latestScans(s, sec, b);
                SwingUtilities.invokeLater(() -> { if (gen == generation) adopt(s, sec, b, found); });
            } catch (InterruptedException ex) {

            } catch (Exception ex) {
                String msg = ex.getMessage() == null ? ex.toString() : ex.getMessage();
                SwingUtilities.invokeLater(() -> {
                    if (gen == generation) note.setText("<html>Could not list GOES files: " + msg + "</html>");
                });
            }
        }, "goes-list");
        t.setDaemon(true);
        t.start();
    }

    private void adopt(SatelliteProvider.Sat s, SatelliteProvider.Sector sec, SatelliteProvider.Band b,
                       List<SatelliteProvider.Scan> found) {
        sat = s;
        sector = sec;
        band = b;
        scans = found;
        errors.clear();
        note.setText(" ");
        int n = found.size();
        playback.setFrames(n, n - 1, i -> i < found.size() ? CLOCK.format(found.get(i).start) : "");
        showFrame(n - 1);

        long memory = Runtime.getRuntime().maxMemory();
        int threads = b.heavy ? (int) Math.max(1, Math.min(2, memory / 600_000_000L))
                : (int) Math.max(2, Math.min(4, memory / 300_000_000L));
        loader = new FrameLoader(threads);
        loader.start(n, n, playback.getFrame(),
                i -> cache.containsKey(found.get(i).key) || errors.containsKey(found.get(i).key),
                i -> loadFrame(s, b, found.get(i)));
        showLoaded();
    }

    private void loadFrame(SatelliteProvider.Sat s, SatelliteProvider.Band b, SatelliteProvider.Scan scan) {
        try {
            cache.put(scan.key, provider.fetch(s, b, scan));
        } catch (InterruptedException ex) {
            return;
        } catch (OutOfMemoryError ex) {
            errors.put(scan.key, "Out of memory. Start Java with a larger -Xmx.");
        } catch (Exception ex) {
            if (Thread.currentThread().isInterrupted()) return;
            errors.put(scan.key, ex.getMessage() == null ? ex.toString() : ex.getMessage());
        }
        SwingUtilities.invokeLater(() -> {
            String shown = keyOf(playback.getFrame());
            if (scan.key.equals(shown)) showFrame(playback.getFrame());
            else showLoaded();
        });
    }

    private void showFrame(int i) {
        List<SatelliteProvider.Scan> list = scans;
        if (i < 0 || i >= list.size()) return;
        SatelliteProvider.Scan scan = list.get(i);
        map.setCaption(sat.label + " \u00B7 " + band.label + " \u00B7 " + CLOCK.format(scan.start));

        BufferedImage img = cache.get(scan.key);
        String error = errors.get(scan.key);
        if (error != null) note.setText("<html>" + error + "</html>");
        if (img instanceof GoesImage) {
            GoesImage g = (GoesImage) img;
            map.setOverlayImage(g, g.west, g.south, g.east, g.north, 0.95f);
            map.setOverlayBand(band);
            map.setLegend(SatelliteColors.legend(band));
        } else {
            map.clearOverlay();
        }
        showLoaded();
        if (loader != null) loader.moveTo(i);
    }

    private void showLoaded() {
        List<SatelliteProvider.Scan> list = scans;
        int n = list.size();
        if (n == 0) return;
        int ready = 0;
        for (SatelliteProvider.Scan s : list) if (cache.containsKey(s.key)) ready++;
        playback.setProgress(ready * 100 / n);
    }
}
