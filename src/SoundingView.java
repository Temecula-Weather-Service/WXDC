import javax.swing.*;
import java.awt.*;

public class SoundingView extends JPanel {

    private final SoundingPanel plot = new SoundingPanel();
    private final JTextArea results = new JTextArea("No sounding loaded");
    private final JLabel status = new JLabel("Ready", SwingConstants.CENTER);
    private final CardLayout cards = new CardLayout();
    private final JPanel center = new JPanel(cards);

    public SoundingView() {
        super(new BorderLayout(12, 0));
        setBackground(Ui.BG);

        plot.setPreferredSize(new Dimension(570, 570));

        results.setEditable(false);
        results.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        results.setForeground(Ui.TEXT);
        results.setBackground(Ui.PANEL);
        results.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        JScrollPane scroll = new JScrollPane(results);
        scroll.setBorder(null);

        center.setBackground(Ui.BG);
        center.add(plot, "skewt");
        center.add(scroll, "report");

        add(Ui.scrollable(buildSidebar()), BorderLayout.WEST);
        add(center, BorderLayout.CENTER);
        add(buildViewButtons(), BorderLayout.EAST);
    }

    private JPanel buildViewButtons() {
        JPanel side = new JPanel();
        side.setLayout(new BoxLayout(side, BoxLayout.Y_AXIS));
        side.setBackground(Ui.BG);
        side.setPreferredSize(new Dimension(110, 0));
        side.setBorder(BorderFactory.createEmptyBorder(20, 0, 20, 0));

        JToggleButton skewT = new JToggleButton("Skew-T", true);
        JToggleButton report = new JToggleButton("Full Report");
        ButtonGroup group = new ButtonGroup();
        for (JToggleButton b : new JToggleButton[]{skewT, report}) {
            group.add(b);
            b.setMaximumSize(new Dimension(110, 40));
            b.setAlignmentX(Component.CENTER_ALIGNMENT);
            side.add(b);
            side.add(Box.createVerticalStrut(8));
        }
        skewT.addActionListener(e -> cards.show(center, "skewt"));
        report.addActionListener(e -> {
            cards.show(center, "report");
            results.setCaretPosition(0);
        });
        return side;
    }

    private JPanel buildSidebar() {
        JPanel sidebar = Ui.sidebar();

        JLabel dateLabel = Ui.label("OBSERVATION DATE (UTC)");
        dateLabel.setMaximumSize(new Dimension(Integer.MAX_VALUE, dateLabel.getPreferredSize().height));
        sidebar.add(dateLabel);

        int curYear = java.time.Year.now().getValue();
        JComboBox<Integer> yearBox = new JComboBox<>();
        JComboBox<Integer> monthBox = new JComboBox<>();
        JComboBox<Integer> dayBox = new JComboBox<>();
        for (int y = 1948; y <= curYear; y++) yearBox.addItem(y);
        yearBox.setSelectedItem(2005);
        for (int m = 1; m <= 12; m++) monthBox.addItem(m);
        monthBox.setSelectedItem(2);
        for (int d = 1; d <= 31; d++) dayBox.addItem(d);
        dayBox.setSelectedItem(19);

        yearBox.setPreferredSize(new Dimension(72, 22));
        monthBox.setPreferredSize(new Dimension(52, 22));
        dayBox.setPreferredSize(new Dimension(52, 22));
        Ui.centerCombo(yearBox);
        Ui.centerCombo(monthBox);
        Ui.centerCombo(dayBox);

        Runnable fixDays = () -> {
            int y = (Integer) yearBox.getSelectedItem();
            int m = (Integer) monthBox.getSelectedItem();
            int sel = dayBox.getSelectedItem() == null ? 1 : (Integer) dayBox.getSelectedItem();
            int max = java.time.YearMonth.of(y, m).lengthOfMonth();
            dayBox.removeAllItems();
            for (int d = 1; d <= max; d++) dayBox.addItem(d);
            dayBox.setSelectedItem(Math.min(sel, max));
        };
        yearBox.addActionListener(e -> fixDays.run());
        monthBox.addActionListener(e -> fixDays.run());
        fixDays.run();

        JPanel datePanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 3, 0));
        datePanel.setOpaque(false);
        datePanel.setAlignmentX(Component.CENTER_ALIGNMENT);
        datePanel.setMaximumSize(new Dimension(Integer.MAX_VALUE, 24));
        datePanel.add(yearBox); datePanel.add(monthBox); datePanel.add(dayBox);
        sidebar.add(datePanel);
        sidebar.add(Ui.gap(18));

        JLabel timeLabel = Ui.label("SOUNDING TIME (UTC)");
        timeLabel.setMaximumSize(new Dimension(Integer.MAX_VALUE, timeLabel.getPreferredSize().height));
        sidebar.add(timeLabel);
        JComboBox<String> hour = new JComboBox<>(new String[]{
                "00:00", "03:00", "06:00", "09:00", "12:00", "15:00", "18:00", "21:00"});
        hour.setSelectedItem("00:00");
        Ui.style(hour);
        Ui.centerCombo(hour);
        sidebar.add(hour);
        sidebar.add(Ui.gap(18));

        JLabel stationLabel = Ui.label("WMO STATION ID");
        stationLabel.setMaximumSize(new Dimension(Integer.MAX_VALUE, stationLabel.getPreferredSize().height));
        sidebar.add(stationLabel);
        JTextField station = new JTextField("72293");
        Ui.style(station);
        station.setHorizontalAlignment(JTextField.CENTER);
        sidebar.add(station);
        sidebar.add(Ui.gap(25));

        JButton download = Ui.button("Download sounding");
        download.setHorizontalAlignment(SwingConstants.CENTER);
        sidebar.add(download);

        status.setAlignmentX(Component.CENTER_ALIGNMENT);
        sidebar.add(Ui.gap(20));
        status.setForeground(Ui.TEXT);
        status.setFont(new Font("SansSerif", Font.PLAIN, 12));
        sidebar.add(status);
        sidebar.add(Ui.gap(15));
        sidebar.add(Box.createVerticalGlue());

        download.addActionListener(e -> {
            String stationID = station.getText().trim();
            if (!stationID.matches("\\d{5}")) {
                JOptionPane.showMessageDialog(this, "Enter a valid five-digit WMO station ID.");
                return;
            }

            int y = (Integer) yearBox.getSelectedItem();
            int m = (Integer) monthBox.getSelectedItem();
            int d = Math.min((Integer) dayBox.getSelectedItem(),
                    java.time.YearMonth.of(y, m).lengthOfMonth());
            String datetime = String.format("%04d-%02d-%02d %s:00", y, m, d, hour.getSelectedItem());

            download.setEnabled(false);
            status.setForeground(Ui.DARK_MODE ? new Color(120, 180, 255) : Color.BLUE);
            status.setText("Downloading UWyo data...");

            new SwingWorker<SoundingData, Void>() {
                @Override
                protected SoundingData doInBackground() throws Exception {
                    return UWyoLoader.load(stationID, datetime);
                }

                @Override
                protected void done() {
                    download.setEnabled(true);
                    try {
                        SoundingData data = get();
                        SoundingParams params = new SoundingParams(data);

                        plot.setSounding(data, params);
                        results.setText(params.report(data));
                        results.setCaretPosition(0);

                        status.setForeground(Ui.DARK_MODE ? new Color(90, 210, 130) : new Color(0, 110, 40));
                        status.setText("Loaded " + data.levels.size() + " levels");
                    } catch (Exception ex) {
                        status.setForeground(Ui.DARK_MODE ? new Color(255, 115, 115) : new Color(180, 0, 0));
                        status.setText("Download failed");
                        plot.setSounding(null, null);
                        results.setText("No sounding loaded");

                        Throwable cause = ex.getCause();
                        String message = cause != null ? cause.getMessage() : ex.getMessage();
                        JOptionPane.showMessageDialog(SoundingView.this, message,
                                "WXDC Download Error", JOptionPane.ERROR_MESSAGE);
                    }
                }
            }.execute();
        });

        return sidebar;
    }
}
