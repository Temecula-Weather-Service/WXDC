import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.filechooser.FileSystemView;
import java.awt.*;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutionException;

public final class LoggerView extends JPanel {
    private final CardLayout cards = new CardLayout();
    private final JPanel center = new JPanel(cards);
    private final JComboBox<DriveItem> driveBox = new JComboBox<>();
    private final JList<Path> fileList = new JList<>();
    private final JTextArea info = new JTextArea("Weather recording data renderer");
    private final JTextArea info1 = new JTextArea("Data in this format: elapsed_seconds,temperature_C,pressure_hPa,humidity_percent, newline repeated down.");
    private final JTextArea status = new JTextArea("Select a USB/SD drive, then choose a .txt, or choose local file to upload.");
    private final LoggerChartPanel chart = new LoggerChartPanel();
    private final JLabel chartTitle = Ui.label("No file selected");
    private final JTextField dateRecorded = new JTextField();
    private final JTextField timeRecordedUtc = new JTextField();
    private final JTextField locationLonLat = new JTextField();
    private boolean updatingDrives;
    private boolean loading;

    public LoggerView() {
        super(new BorderLayout());
        setBackground(Ui.BG);
        ZonedDateTime nowUtc = ZonedDateTime.now(ZoneOffset.UTC);
        dateRecorded.setText(nowUtc.format(DateTimeFormatter.ISO_LOCAL_DATE));
        timeRecordedUtc.setText(nowUtc.format(DateTimeFormatter.ofPattern("HH:mm:ss")));
        center.setBackground(Ui.BG);
        center.add(buildSelectionPanel(), "select");
        center.add(buildChartPanel(), "chart");
        add(center, BorderLayout.CENTER);

        fileList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        fileList.setVisibleRowCount(14);
        fileList.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                JLabel label = (JLabel) super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (value instanceof Path path) {
                    String name = path.getFileName() == null ? path.toString() : path.getFileName().toString();
                    try {
                        long bytes = Files.size(path);
                        label.setText(name + "  (" + formatBytes(bytes) + ")");
                    } catch (IOException e) {
                        label.setText(name);
                    }
                }
                label.setFont(new Font("SansSerif", Font.PLAIN, 13));
                return label;
            }
        });
        fileList.addListSelectionListener(e -> {
            if (e.getValueIsAdjusting()) return;
            Path path = fileList.getSelectedValue();
            if (path != null) loadFile(path);
        });
        fileList.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2) {
                    Path path = fileList.getSelectedValue();
                    if (path != null) loadFile(path);
                }
            }
        });
        driveBox.addActionListener(e -> {
            if (!updatingDrives) loadFilesForSelectedDrive();
        });

        Timer driveTimer = new Timer(4000, e -> {
            if (!driveBox.isPopupVisible()) refreshDrives(false);
        });
        driveTimer.setInitialDelay(2500);
        driveTimer.start();

        refreshDrives(false);
    }

    private JPanel buildSelectionPanel() {
        JPanel panel = new JPanel(new BorderLayout(12, 12));
        panel.setBackground(Ui.BG);
        panel.setBorder(BorderFactory.createEmptyBorder(16, 16, 16, 16));

        JPanel controls = new JPanel();
        controls.setLayout(new BoxLayout(controls, BoxLayout.Y_AXIS));
        controls.setBackground(Ui.BG);
        controls.add(Ui.label("USB / SD DRIVE"));
        controls.add(Box.createVerticalStrut(6));
        Ui.style(driveBox);
        controls.add(driveBox);
        controls.add(Box.createVerticalStrut(10));
        JButton refresh = Ui.button("Refresh drives");
        refresh.addActionListener(e -> refreshDrives(true));
        controls.add(refresh);
        controls.add(Box.createVerticalStrut(10));
        JButton upload = Ui.button("Upload local file");
        upload.addActionListener(e -> uploadLocalFile());
        controls.add(upload);
        controls.add(Box.createVerticalStrut(14));
        controls.add(Ui.label("DATE RECORDED"));
        controls.add(Box.createVerticalStrut(4));
        dateRecorded.setToolTipText("yyyy-MM-dd");
        Ui.style(dateRecorded);
        controls.add(dateRecorded);
        controls.add(Box.createVerticalStrut(10));
        controls.add(Ui.label("TIME RECORDED (UTC)"));
        controls.add(Box.createVerticalStrut(4));
        timeRecordedUtc.setToolTipText("HH:mm:ss");
        Ui.style(timeRecordedUtc);
        controls.add(timeRecordedUtc);
        controls.add(Box.createVerticalStrut(10));
        controls.add(Ui.label("LOCATION LON LAT"));
        controls.add(Box.createVerticalStrut(4));;
        Ui.style(locationLonLat);
        controls.add(locationLonLat);
        controls.add(Box.createVerticalStrut(18));
        controls.add(Ui.label("TXT FILES"));

        JPanel body = new JPanel(new BorderLayout(12, 12));
        body.setBackground(Ui.BG);
        body.add(controls, BorderLayout.NORTH);

        JScrollPane scroll = new JScrollPane(fileList);
        scroll.setBorder(BorderFactory.createLineBorder(Ui.BORDER));
        body.add(scroll, BorderLayout.CENTER);

        status.setEditable(false);
        status.setLineWrap(true);
        status.setWrapStyleWord(true);
        status.setRows(2);
        status.setFont(new Font("SansSerif", Font.PLAIN, 12));
        status.setForeground(Ui.NOTE);
        status.setBackground(Ui.BG);
        body.add(status, BorderLayout.SOUTH);

        panel.add(body, BorderLayout.CENTER);
        panel.add(buildInstructionsPanel(), BorderLayout.EAST);
        return panel;
    }

    private JPanel buildInstructionsPanel() {
        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBackground(Ui.BG);
        panel.setPreferredSize(new Dimension(410, 0));
        panel.setBorder(BorderFactory.createEmptyBorder(0, 4, 0, 0));
        panel.add(Ui.label("INSTRUCTIONS"));
        panel.add(Box.createVerticalStrut(8));

        JTextArea text = new JTextArea(
                "Data in this format:\n" +
                "elapsed_seconds,temperature_C,pressure_hPa,humidity_percent\n" +
                "0.0,19.90,979.89,66.14\n" +
                "2.0,19.81,979.92,66.42\n" +
                "4.0,19.72,979.91,66.61\n" +
                "6.0,19.64,979.88,66.51\n" +
                "...\n" +
                "newline repeated down");
        text.setEditable(false);
        text.setLineWrap(true);
        text.setWrapStyleWord(false);
        text.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        text.setForeground(Ui.TEXT);
        text.setBackground(Ui.PANEL);
        text.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Ui.BORDER),
                BorderFactory.createEmptyBorder(10, 10, 10, 10)));
        text.setPreferredSize(new Dimension(410, 190));
        panel.add(text);
        return panel;
    }

    private JPanel buildChartPanel() {
        JPanel panel = new JPanel(new BorderLayout(0, 8));
        panel.setBackground(Ui.BG);
        panel.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));

        JPanel top = new JPanel(new BorderLayout());
        top.setBackground(Ui.BG);
        chartTitle.setText("No file selected");
        top.add(chartTitle, BorderLayout.WEST);
        JButton close = Ui.button("X");
        close.setToolTipText("Close chart");
        close.setPreferredSize(new Dimension(38, 30));
        close.setMinimumSize(new Dimension(38, 30));
        close.setMaximumSize(new Dimension(38, 30));
        close.addActionListener(e -> closeChart());
        top.add(close, BorderLayout.EAST);

        panel.add(top, BorderLayout.NORTH);
        panel.add(chart, BorderLayout.CENTER);
        return panel;
    }

    private void closeChart() {
        chart.clearData();
        cards.show(center, "select");
        fileList.clearSelection();
        refreshDrives(false);
        loadFilesForSelectedDrive();
    }

    private void refreshDrives(boolean manual) {
        List<DriveItem> drives = discoverDrives();
        boolean same = driveBox.getItemCount() == drives.size();
        if (same) {
            for (int i = 0; i < drives.size(); i++) {
                if (!drives.get(i).root.equals(driveBox.getItemAt(i).root)) {
                    same = false;
                    break;
                }
            }
        }
        if (same && !manual) {
            if (driveBox.getSelectedItem() == null && driveBox.getItemCount() > 0) driveBox.setSelectedIndex(0);
            return;
        }

        DriveItem selected = (DriveItem) driveBox.getSelectedItem();
        updatingDrives = true;
        driveBox.removeAllItems();
        for (DriveItem drive : drives) driveBox.addItem(drive);
        int index = -1;
        if (selected != null) {
            for (int i = 0; i < driveBox.getItemCount(); i++) {
                if (driveBox.getItemAt(i).root.equals(selected.root)) {
                    index = i;
                    break;
                }
            }
        }
        if (index >= 0) driveBox.setSelectedIndex(index);
        else if (driveBox.getItemCount() > 0) driveBox.setSelectedIndex(0);
        updatingDrives = false;
        loadFilesForSelectedDrive();
        if (manual) status.setText(drives.isEmpty() ? "No drives found." : "Drives refreshed. Select a USB/SD drive.");
    }

    private List<DriveItem> discoverDrives() {
        FileSystemView views = FileSystemView.getFileSystemView();
        List<DriveItem> drives = new ArrayList<>();
        File[] roots = File.listRoots();
        if (roots == null) return drives;
        for (File rootFile : roots) {
            Path root = rootFile.toPath();
            try {
                if (!Files.isDirectory(root)) continue;
            } catch (RuntimeException e) {
                continue;
            }
            String display = "";
            try {
                display = views.getSystemDisplayName(rootFile).trim();
            } catch (RuntimeException e) {
                display = "";
            }
            if (display.isEmpty()) display = root.toString();
            String type = "";
            try {
                type = Files.getFileStore(root).type();
            } catch (Exception e) {
                type = "";
            }
            String label = display;
            if (!label.contains(root.toString())) label += " (" + root + ")";
            if (!type.isBlank()) label += " [" + type + "]";
            drives.add(new DriveItem(root, label, isLikelyRemovable(label, type)));
        }
        drives.sort(Comparator.comparing((DriveItem d) -> !d.likely).thenComparing(d -> d.label.toLowerCase(Locale.ROOT)));
        return drives;
    }

    private static boolean isLikelyRemovable(String label, String type) {
        String text = (label + " " + type).toLowerCase(Locale.ROOT);
        String upperType = type.toUpperCase(Locale.ROOT);
        return text.contains("usb") || text.contains("removable") || text.contains("card") || text.contains("sdhc")
                || text.contains("microsd") || upperType.contains("FAT") || upperType.contains("EXFAT");
    }

    private void loadFilesForSelectedDrive() {
        DriveItem drive = (DriveItem) driveBox.getSelectedItem();
        fileList.setListData(new Path[0]);
        if (drive == null) {
            status.setText("No drives found. Connect a USB/SD card and press Refresh drives.");
            return;
        }
        List<Path> files = new ArrayList<>();
        try (java.util.stream.Stream<Path> stream = Files.list(drive.root)) {
            stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName() != null && p.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".txt"))
                    .forEach(files::add);
        } catch (IOException | RuntimeException e) {
            status.setText("Could not read " + drive.root + ": " + message(e));
            return;
        }
        files.sort(Comparator.comparing(p -> p.getFileName().toString().toLowerCase(Locale.ROOT)));
        fileList.setListData(files.toArray(new Path[0]));
        if (files.isEmpty()) status.setText("No .txt files in the root of " + drive.root + ".");
        else status.setText(files.size() + " .txt file(s) in " + drive.root + ". Select one to chart it.");
    }

    private void uploadLocalFile() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Select .txt log file");
        chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
        chooser.setMultiSelectionEnabled(false);
        chooser.setFileFilter(new FileNameExtensionFilter("Text files (*.txt)", "txt"));
        chooser.setAcceptAllFileFilterUsed(false);
        chooser.setCurrentDirectory(new File(System.getProperty("user.home")));
        int result = chooser.showOpenDialog(this);
        if (result == JFileChooser.APPROVE_OPTION && chooser.getSelectedFile() != null) {
            loadFile(chooser.getSelectedFile().toPath());
        }
    }

    private String metadataSummary() {
        List<String> bits = new ArrayList<>();
        String date = dateRecorded.getText() == null ? "" : dateRecorded.getText().trim();
        String time = timeRecordedUtc.getText() == null ? "" : timeRecordedUtc.getText().trim();
        String location = locationLonLat.getText() == null ? "" : locationLonLat.getText().trim();
        if (!date.isEmpty()) bits.add("Date recorded: " + date);
        if (!time.isEmpty()) bits.add("Time recorded in UTC: " + time);
        if (!location.isEmpty()) bits.add("Location lon lat: " + location);
        return String.join(" | ", bits);
    }

    private void loadFile(Path path) {
        if (loading) return;
        loading = true;
        fileList.setEnabled(false);
        status.setText("Reading " + path.getFileName() + "...");
        new SwingWorker<LogData, Void>() {
            @Override
            protected LogData doInBackground() throws Exception {
                return parseLog(path);
            }

            @Override
            protected void done() {
                loading = false;
                fileList.setEnabled(true);
                try {
                    LogData data = get();
                    chart.setData(path.getFileName().toString(), data.elapsed, data.temperature, data.pressure, data.humidity);
                    String metadata = metadataSummary();
                    chartTitle.setText(metadata.isEmpty() ? path.toString() : path + "  |  " + metadata);
                    cards.show(center, "chart");
                    status.setText("Loaded " + data.elapsed.size() + " rows from " + path.getFileName() + ".");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    status.setText("Reading was interrupted.");
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause() == null ? e : e.getCause();
                    status.setText("Could not chart " + path.getFileName() + ": " + message(cause));
                    JOptionPane.showMessageDialog(LoggerView.this, message(cause), "Could not read log file", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
    }

    private static LogData parseLog(Path path) throws IOException {
        List<double[]> rows = new ArrayList<>();
        int cElapsed = 0, cTemperature = 1, cPressure = 2, cHumidity = 3;
        boolean first = true;
        try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                String text = line.trim();
                if (text.isEmpty() || text.startsWith("#")) continue;
                String delimiter = delimiterFor(text);
                if (first) {
                    first = false;
                    String[] probe = text.split(delimiter);
                    if (probe.length > 0 && !isNumber(probe[0])) {
                        int[] columns = columnIndices(probe);
                        if (columns != null) {
                            cElapsed = columns[0];
                            cTemperature = columns[1];
                            cPressure = columns[2];
                            cHumidity = columns[3];
                        }
                        continue;
                    }
                }
                String[] tokens = text.split(delimiter);
                int needed = Math.max(Math.max(cElapsed, cTemperature), Math.max(cPressure, cHumidity));
                if (tokens.length <= needed) continue;
                try {
                    double elapsed = parseFinite(tokens[cElapsed]);
                    double temperature = parseFinite(tokens[cTemperature]);
                    double pressure = parseFinite(tokens[cPressure]);
                    double humidity = parseFinite(tokens[cHumidity]);
                    rows.add(new double[]{elapsed, temperature, pressure, humidity});
                } catch (NumberFormatException e) {
                    continue;
                }
            }
        }
        if (rows.size() < 2) throw new IOException("Only " + rows.size() + " numeric row(s) found; expected elapsed_seconds,temperature_C,pressure_hPa,humidity_percent.");
        rows.sort(Comparator.comparingDouble(r -> r[0]));
        LogData data = new LogData();
        for (double[] row : rows) {
            data.elapsed.add(row[0]);
            data.temperature.add(row[1]);
            data.pressure.add(row[2]);
            data.humidity.add(row[3]);
        }
        return data;
    }

    private static String delimiterFor(String text) {
        if (text.contains("\t")) return "\\t";
        if (text.contains(";")) return ";";
        return ",";
    }

    private static boolean isNumber(String token) {
        try {
            Double.parseDouble(token.trim());
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static double parseFinite(String token) {
        double value = Double.parseDouble(token.trim());
        if (!Double.isFinite(value)) throw new NumberFormatException(token);
        return value;
    }

    private static int[] columnIndices(String[] tokens) {
        int elapsed = -1, temperature = -1, pressure = -1, humidity = -1;
        for (int i = 0; i < tokens.length; i++) {
            String name = tokens[i].trim().toLowerCase(Locale.ROOT).replace(' ', '_').replace("\"", "");
            if (elapsed < 0 && (name.equals("elapsed_seconds") || name.equals("elapsed") || name.equals("elapsed_s") || name.equals("time_s") || name.equals("seconds"))) elapsed = i;
            else if (temperature < 0 && (name.equals("temperature_c") || name.equals("temperature") || name.equals("temp_c") || name.equals("temp") || name.equals("temperaturec"))) temperature = i;
            else if (pressure < 0 && (name.equals("pressure_hpa") || name.equals("pressure") || name.equals("press_hpa") || name.equals("pressurehpa"))) pressure = i;
            else if (humidity < 0 && (name.equals("humidity_percent") || name.equals("humidity") || name.equals("humidity_pct") || name.equals("rh_percent") || name.equals("relative_humidity"))) humidity = i;
        }
        if (elapsed < 0 || temperature < 0 || pressure < 0 || humidity < 0) return null;
        return new int[]{elapsed, temperature, pressure, humidity};
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
    }

    private static String message(Throwable e) {
        String text = e.getMessage();
        return text == null || text.isBlank() ? e.getClass().getSimpleName() : text;
    }

    private static final class DriveItem {
        final Path root;
        final String label;
        final boolean likely;

        DriveItem(Path root, String label, boolean likely) {
            this.root = root;
            this.label = label;
            this.likely = likely;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private static final class LogData {
        final List<Double> elapsed = new ArrayList<>();
        final List<Double> temperature = new ArrayList<>();
        final List<Double> pressure = new ArrayList<>();
        final List<Double> humidity = new ArrayList<>();
    }
}
