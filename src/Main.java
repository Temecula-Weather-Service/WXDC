import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;

public class Main {

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {

            boolean darkMode = SettingsStore.getBoolean(
                    "appearance.darkMode", false
            );

            Ui.setDarkMode(darkMode);

            createWindow();
        });
    }

    private static void createWindow() {
        MainFrame frame = new MainFrame();

        JTabbedPane tabs = new JTabbedPane();
        tabs.setOpaque(true);

        RadarView radar = new RadarView();
        ProductView models = new ProductView(ProductView.Mode.MODELS);
        SatelliteView satellite = new SatelliteView();

        tabs.addTab("Sounding", new SoundingView());
        tabs.addTab("Models", models);
        tabs.addTab("Radar", radar);
        tabs.addTab("History Archive", new HistoryArchiveView());
        tabs.addTab("Satellite", satellite);
        tabs.addTab("Logger", new LoggerView());
        tabs.addTab("Settings", new SettingsView(frame));

        frame.setMenuBar(menuBar(frame, tabs, radar, models, satellite));
        frame.setContent(tabs);

        Ui.refresh(frame);

        frame.setVisible(true);

    }

    private static JMenuBar menuBar(JFrame frame, JTabbedPane tabs, RadarView radar,
                                   ProductView models, SatelliteView satellite) {
        JMenuBar bar = new JMenuBar();

        JMenu file = new JMenu("File");
        JMenuItem open = new JMenuItem("Open...");
        open.addActionListener(e -> {
            radar.openLocalFile();
            tabs.setSelectedIndex(2);
        });
        JMenu save = new JMenu("Save Image");
        JMenuItem entire = new JMenuItem("Entire Window");
        entire.addActionListener(e -> saveImage(frame, tabs, radar, models, satellite, true));
        JMenuItem radarOnly = new JMenuItem("Radar Only");
        radarOnly.addActionListener(e -> saveImage(frame, tabs, radar, models, satellite, false));
        save.add(entire);
        save.add(radarOnly);
        JMenuItem exit = new JMenuItem("Exit");
        exit.addActionListener(e -> System.exit(0));
        file.add(open);
        file.add(save);
        file.addSeparator();
        file.add(exit);
        bar.add(file);

        JMenu view = new JMenu("View");
        JMenuItem zoomIn = new JMenuItem("Zoom In");
        zoomIn.addActionListener(e -> {
            MapPanel map = activeMap(tabs, radar, models, satellite);
            if (map != null) map.zoomIn();
        });
        JMenuItem zoomOut = new JMenuItem("Zoom Out");
        zoomOut.addActionListener(e -> {
            MapPanel map = activeMap(tabs, radar, models, satellite);
            if (map != null) map.zoomOut();
        });
        JMenuItem zoomNone = new JMenuItem("Zoom None");
        zoomNone.addActionListener(e -> {
            MapPanel map = activeMap(tabs, radar, models, satellite);
            if (map != null) map.zoomReset();
        });
        JCheckBoxMenuItem smoothing = new JCheckBoxMenuItem("Smoothing");
        Runnable refreshSmoothing = () -> {
            MapPanel map = activeMap(tabs, radar, models, satellite);
            smoothing.setEnabled(map != null);
            smoothing.setSelected(map != null && map.isSmoothing());
        };
        smoothing.addActionListener(e -> {
            MapPanel map = activeMap(tabs, radar, models, satellite);
            if (map != null) map.setSmoothing(smoothing.isSelected());
        });
        tabs.addChangeListener(e -> refreshSmoothing.run());
        refreshSmoothing.run();

        JMenuItem warnings = new JMenuItem("Warning Settings...");
        warnings.addActionListener(e -> new WarningsDialog(frame, () -> {
            MapPanel map = activeMap(tabs, radar, models, satellite);
            if (map != null) map.refreshWarnings();
        }));
        JMenuItem dealias = new JMenuItem("Dealias Settings...");
        dealias.addActionListener(e -> new DealiasingDialog(frame, radar));
        JMenuItem colormaps = new JMenuItem("Colormap Settings...");
        colormaps.addActionListener(e -> new ColormapDialog(frame));
        view.add(zoomIn);
        view.add(zoomOut);
        view.add(zoomNone);
        view.add(smoothing);
        view.addSeparator();
        view.add(warnings);
        view.add(dealias);
        view.add(colormaps);
        view.addSeparator();
        bar.add(view);

        JMenu help = new JMenu("Help");
        JMenuItem helpManual = new JMenuItem("Help...");
        helpManual.addActionListener(e -> JOptionPane.showMessageDialog(frame,
                "WXDC\n\n"
                        + "Open: load a local radar file.\n"
                        + "Save Image: capture the whole window or the radar map.\n"
                        + "View: zoom, smoothing, warning colors, dealiasing and colormaps.\n"
                        + "Use the tabs for Models, Radar and Satellite data.",
                "WXDC Help", JOptionPane.INFORMATION_MESSAGE));
        JMenuItem about = new JMenuItem("About...");
        about.addActionListener(e -> JOptionPane.showMessageDialog(frame,
                "WXDC\nWeather Data Control\n\n"
                        + "Radar, model and satellite data from public sources.\n"
                        + "Custom colormaps are stored under ~/.wxdc/colormaps.",
                "About WXDC", JOptionPane.INFORMATION_MESSAGE));
        help.add(helpManual);
        help.add(about);
        bar.add(help);

        return bar;
    }

    private static MapPanel activeMap(JTabbedPane tabs, RadarView radar,
                                     ProductView models, SatelliteView satellite) {
        return switch (tabs.getSelectedIndex()) {
            case 1 -> models.map();
            case 2 -> radar.map();
            case 4 -> satellite.map();
            default -> null;
        };
    }

    private static void saveImage(JFrame frame, JTabbedPane tabs, RadarView radar,
                                 ProductView models, SatelliteView satellite, boolean entireWindow) {
        MapPanel map = activeMap(tabs, radar, models, satellite);
        if (!entireWindow && map == null) {
            JOptionPane.showMessageDialog(frame, "Open a map tab before saving the radar image.",
                    "Save Image", JOptionPane.INFORMATION_MESSAGE);
            return;
        }

        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(entireWindow ? "Save entire window" : "Save radar image");
        chooser.setFileFilter(new FileNameExtensionFilter("PNG image (*.png)", "png"));
        chooser.setSelectedFile(new File(entireWindow ? "wxdc-window.png" : "wxdc-radar.png"));
        if (chooser.showSaveDialog(frame) != JFileChooser.APPROVE_OPTION) return;

        Component target = entireWindow ? frame : map;
        try {
            SwingUtilities.invokeAndWait(target::repaint);
            Thread.sleep(150);
            Rectangle bounds = entireWindow ? new Rectangle(frame.getLocationOnScreen())
                    : new Rectangle(map.getLocationOnScreen());
            if (entireWindow) {
                bounds.width = frame.getWidth();
                bounds.height = frame.getHeight();
            } else {
                bounds.width = map.getWidth();
                bounds.height = map.getHeight();
            }
            BufferedImage image = new Robot().createScreenCapture(bounds);
            if (ImageIO.write(image, "png", chooser.getSelectedFile())) {
                JOptionPane.showMessageDialog(frame, "Image saved to:\n" + chooser.getSelectedFile(),
                        "Save Image", JOptionPane.INFORMATION_MESSAGE);
            } else {
                JOptionPane.showMessageDialog(frame, "Could not write the image file.",
                        "Save Image", JOptionPane.ERROR_MESSAGE);
            }
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(frame, "Could not save the image:\n" + ex.getMessage(),
                    "Save Image", JOptionPane.ERROR_MESSAGE);
        }
    }

}
