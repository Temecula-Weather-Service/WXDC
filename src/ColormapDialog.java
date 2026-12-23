import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;

final class ColormapDialog extends JDialog {

    private final JPanel content = new JPanel();
    private final java.util.Map<String, Row> rows = new java.util.LinkedHashMap<>();

    ColormapDialog(Window owner) {
        super(owner, "Colormaps", ModalityType.APPLICATION_MODAL);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setLayout(new BorderLayout());

        JPanel header = new JPanel(new BorderLayout(8, 0));
        header.setBackground(Ui.PANEL);
        header.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));

        JLabel title = new JLabel("Colormaps");
        title.setFont(new Font("SansSerif", Font.BOLD, 18));
        title.setForeground(Ui.TEXT);

        JButton close = new JButton("X");
        close.setPreferredSize(new Dimension(32, 28));
        close.addActionListener(e -> dispose());

        header.add(title, BorderLayout.CENTER);
        header.add(close, BorderLayout.EAST);
        add(header, BorderLayout.NORTH);

        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.setBackground(Ui.BG);
        content.setBorder(BorderFactory.createEmptyBorder(8, 12, 12, 12));

        addSection(Colormaps.Domain.RADAR, "Radar", Colormaps.radarProducts(), this::radarUnits);
        addSection(Colormaps.Domain.MODELS, "Models", Colormaps.modelProducts(), this::modelUnits);
        addSection(Colormaps.Domain.SATELLITE, "Satellite", Colormaps.satelliteBands(), this::satelliteUnits);

        JScrollPane scroll = new JScrollPane(content);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        scroll.setBorder(BorderFactory.createEmptyBorder(0, 0, 8, 0));
        add(scroll, BorderLayout.CENTER);

        setSize(720, 660);
        setLocationRelativeTo(owner);
        setVisible(true);
    }

    private void addSection(Colormaps.Domain domain, String title, java.util.List<String> products,
                            java.util.function.Function<String, String> units) {
        JPanel section = new JPanel();
        section.setLayout(new BoxLayout(section, BoxLayout.Y_AXIS));
        section.setBackground(Ui.PANEL);
        section.setBorder(BorderFactory.createEmptyBorder(10, 0, 4, 0));

        JLabel heading = new JLabel(title);
        heading.setFont(new Font("SansSerif", Font.BOLD, 15));
        heading.setForeground(Ui.TEXT);
        heading.setAlignmentX(Component.LEFT_ALIGNMENT);
        section.add(heading);
        section.add(Box.createVerticalStrut(4));

        for (String product : products) {
            Row row = new Row(domain, product, units.apply(product));
            rows.put(domain.name() + "|" + product, row);
            section.add(row);
            section.add(Box.createVerticalStrut(2));
        }
        content.add(section);
        content.add(Box.createVerticalStrut(8));
    }

    private final class Row extends JPanel {
        final Colormaps.Domain domain;
        final String product;
        final String units;
        final JButton toggle = new JButton();
        final JButton defaultButton = new JButton("Default");
        final JButton uploadButton = new JButton("Upload colormap");
        final JLabel state = new JLabel(" ");
        final JPanel details = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 2));
        final JPanel panel = new JPanel(new BorderLayout());

        Row(Colormaps.Domain domain, String product, String units) {
            this.domain = domain;
            this.product = product;
            this.units = units;

            toggle.setFont(Ui.FONT);
            toggle.setHorizontalAlignment(SwingConstants.LEFT);
            toggle.setAlignmentX(Component.LEFT_ALIGNMENT);
            toggle.addActionListener(e -> {
                boolean show = !details.isVisible();
                details.setVisible(show);
                toggle.setText(product + (show ? "  \u25BE" : "  \u25B8"));
                panel.revalidate();
                panel.repaint();
            });

            details.setOpaque(false);
            details.add(defaultButton);
            details.add(uploadButton);
            details.add(state);

            panel.setOpaque(false);
            panel.add(toggle, BorderLayout.NORTH);
            panel.add(details, BorderLayout.SOUTH);
            details.setVisible(false);
            toggle.setText(product + "  \u25B8");
            add(panel);

            defaultButton.addActionListener(e -> {
                try {
                    Colormaps.clearOverride(domain, product);
                } catch (Exception ex) {
                    JOptionPane.showMessageDialog(ColormapDialog.this,
                            "Could not remove the colormap:\n" + ex.getMessage(),
                            "Colormap", JOptionPane.ERROR_MESSAGE);
                }
                refresh();
            });

            uploadButton.addActionListener(e -> upload());
            refresh();
        }

        private void upload() {
            JFileChooser chooser = new JFileChooser();
            chooser.setDialogTitle("Upload " + domain.name().toLowerCase() + " colormap for " + product);
            chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
            chooser.setMultiSelectionEnabled(false);
            chooser.setFileFilter(new FileNameExtensionFilter("Colormap files (*.pal)", "pal"));
            chooser.setAcceptAllFileFilterUsed(false);
            if (chooser.showOpenDialog(ColormapDialog.this) != JFileChooser.APPROVE_OPTION) return;

            File file = chooser.getSelectedFile();
            try {
                Colormaps.setOverride(domain, product, file.toPath(), units);
                refresh();
            } catch (Exception ex) {
                JOptionPane.showMessageDialog(ColormapDialog.this,
                        "Could not load that colormap:\n" + ex.getMessage(), "Colormap", JOptionPane.ERROR_MESSAGE);
            }
        }

        private void refresh() {
            boolean custom = switch (domain) {
                case RADAR -> Colormaps.radarScale(product) != null;
                case MODELS -> Colormaps.modelScale(product) != null;
                case SATELLITE -> Colormaps.satelliteScale(product) != null;
            };
            state.setText(custom ? "Custom" : "Default");
            defaultButton.setEnabled(custom);
            uploadButton.setEnabled(true);
        }
    }

    private String radarUnits(String product) {
        try {
            RadarSweep sweep = new RadarSweep();
            sweep.kind = RadarSweep.Kind.valueOf(product);
            return sweep.units();
        } catch (IllegalArgumentException ex) {
            return "";
        }
    }

    private String modelUnits(String product) {
        Models.Product p = Models.find(product);
        return p == null ? "" : p.units;
    }

    private String satelliteUnits(String product) {
        for (SatelliteProvider.Band b : SatelliteProvider.BANDS) {
            if (b.code.equals(product)) return switch (b.kind) {
                case VISIBLE -> "reflectance";
                default -> "\u00B0C";
            };
        }
        return "";
    }
}
