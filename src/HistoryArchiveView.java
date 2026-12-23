import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.stream.Collectors;

public class HistoryArchiveView extends JPanel {

    private static final int PAGE_SIZE = 50;
    private static final int YEAR_PROBE_YEARS = 30;
    private static final int[][] PROBE_DATES = {{1, 15}, {6, 15}, {9, 15}};

    private static final String[] MONTH_NAMES = {
            "January", "February", "March", "April", "May", "June",
            "July", "August", "September", "October", "November", "December"
    };

    private final JComboBox<String> levelCombo;
    private final CardLayout cardLayout = new CardLayout();
    private final JPanel cardPanel = new JPanel(cardLayout);

    private final DefaultListModel<String> stationModel = new DefaultListModel<>();
    private final DefaultListModel<String> yearModel = new DefaultListModel<>();
    private final DefaultListModel<String> monthModel = new DefaultListModel<>();
    private final DefaultListModel<String> dayModel = new DefaultListModel<>();
    private final DefaultListModel<String> fileModel = new DefaultListModel<>();

    private final JList<String> stationList = new JList<>(stationModel);
    private final JList<String> yearList = new JList<>(yearModel);
    private final JList<String> monthList = new JList<>(monthModel);
    private final JList<String> dayList = new JList<>(dayModel);
    private final JList<String> fileList = new JList<>(fileModel);

    private final JButton backButton = new JButton("Back to parent directory");
    private final JLabel pathLabel = new JLabel("Select a radar station", SwingConstants.CENTER);
    private final JLabel statusLabel = new JLabel(" ", SwingConstants.CENTER);
    private final JLabel pageLabel = new JLabel(" ", SwingConstants.CENTER);

    private String bucket;
    private String selectedStation;
    private String selectedYear;
    private String selectedMonth;
    private String selectedDay;
    private int filePage;
    private List<String> allFiles;
    private final ExecutorService pool = Executors.newFixedThreadPool(8);
    private String currentCard = "STATIONS";

    public HistoryArchiveView() {
        super(new BorderLayout(0, 6));
        setBackground(Ui.BG);

        JPanel topBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 6));
        topBar.setBackground(Ui.BG);
        JLabel levelLabel = new JLabel("Archive Level:");
        levelLabel.setForeground(Ui.TEXT);
        levelLabel.setFont(Ui.FONT);
        levelCombo = new JComboBox<>(new String[]{"Level II", "Level III"});
        levelCombo.setMaximumSize(new Dimension(150, 30));
        levelCombo.setFont(Ui.FONT);
        Ui.centerCombo(levelCombo);
        topBar.add(levelLabel);
        topBar.add(levelCombo);
        add(topBar, BorderLayout.NORTH);

        cardPanel.setBackground(Ui.BG);

        JPanel stationCard = buildListCard("Radar Stations", stationList);
        stationList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                String val = stationList.getSelectedValue();
                if (val != null) {
                    selectedStation = val.split(" - ")[0];
                    filePage = 0;
                    currentCard = "YEARS";
                    cardLayout.show(cardPanel, "YEARS");
                    updatePath();
                    loadYears();
                }
            }
        });
        cardPanel.add(stationCard, "STATIONS");

        JPanel yearCard = buildListCard("Years", yearList);
        yearList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                selectedYear = yearList.getSelectedValue();
                filePage = 0;
                currentCard = "MONTHS";
                cardLayout.show(cardPanel, "MONTHS");
                updatePath();
                loadMonths();
            }
        });
        cardPanel.add(yearCard, "YEARS");

        JPanel monthCard = buildListCard("Months", monthList);
        monthList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                selectedMonth = monthList.getSelectedValue();
                filePage = 0;
                currentCard = "DAYS";
                cardLayout.show(cardPanel, "DAYS");
                updatePath();
                loadDays();
            }
        });
        cardPanel.add(monthCard, "MONTHS");

        JPanel dayCard = buildListCard("Days", dayList);
        dayList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                selectedDay = dayList.getSelectedValue();
                filePage = 0;
                currentCard = "FILES";
                cardLayout.show(cardPanel, "FILES");
                updatePath();
                loadFiles();
            }
        });
        cardPanel.add(dayCard, "DAYS");

        JPanel fileCard = new JPanel(new BorderLayout(0, 6));
        fileCard.setBackground(Ui.BG);
        JLabel fileHeader = new JLabel("Radar Files", SwingConstants.CENTER);
        fileHeader.setForeground(Ui.TEXT);
        fileHeader.setFont(Ui.FONT_BOLD);
        fileCard.add(fileHeader, BorderLayout.NORTH);
        fileList.setFont(Ui.FONT);
        fileList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        fileList.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                String val = fileList.getSelectedValue();
                if (val != null) {
                    saveFile(val);
                }
            }
        });
        JScrollPane fileScroll = new JScrollPane(fileList);
        fileCard.add(fileScroll, BorderLayout.CENTER);

        JPanel pagPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 6, 4));
        pagPanel.setBackground(Ui.BG);
        JButton prevBtn = new JButton("Prev");
        prevBtn.setFont(Ui.FONT);
        prevBtn.addActionListener(ev -> {
            if (filePage > 0) {
                filePage--;
                showFilePage();
            }
        });
        JButton nextBtn = new JButton("Next");
        nextBtn.setFont(Ui.FONT);
        nextBtn.addActionListener(ev -> {
            if (allFiles != null && (filePage + 1) * PAGE_SIZE < allFiles.size()) {
                filePage++;
                showFilePage();
            }
        });
        pagPanel.add(prevBtn);
        pagPanel.add(pageLabel);
        pagPanel.add(nextBtn);
        fileCard.add(pagPanel, BorderLayout.SOUTH);

        cardPanel.add(fileCard, "FILES");

        add(cardPanel, BorderLayout.CENTER);

        JPanel bottomBar = new JPanel(new BorderLayout(6, 0));
        bottomBar.setBackground(Ui.BG);
        bottomBar.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));

        backButton.setFont(Ui.FONT);
        backButton.setEnabled(false);
        backButton.addActionListener(ev -> goBack());

        pathLabel.setFont(Ui.FONT_SMALL);
        pathLabel.setForeground(Ui.TEXT);

        statusLabel.setFont(Ui.FONT_SMALL);
        statusLabel.setForeground(Ui.NOTE);

        bottomBar.add(backButton, BorderLayout.WEST);
        bottomBar.add(pathLabel, BorderLayout.CENTER);
        bottomBar.add(statusLabel, BorderLayout.EAST);

        add(bottomBar, BorderLayout.SOUTH);

        levelCombo.addActionListener(ev -> {
            selectedLevel((String) levelCombo.getSelectedItem());
        });

        selectedLevel("Level II");
        cardLayout.show(cardPanel, "STATIONS");
        updatePath();
        loadStations();
    }

    private void selectedLevel(String label) {
        bucket = "Level III".equals(label) ? RadarSource.NCEI_LEVEL3 : RadarSource.LEVEL2;
        selectedStation = null;
        selectedYear = null;
        selectedMonth = null;
        selectedDay = null;
        allFiles = null;
        filePage = 0;
        currentCard = "STATIONS";
        cardLayout.show(cardPanel, "STATIONS");
        updatePath();
        loadStations();
    }

    private JPanel buildListCard(String title, JList<String> list) {
        JPanel card = new JPanel(new BorderLayout(0, 6));
        card.setBackground(Ui.BG);
        JLabel header = new JLabel(title, SwingConstants.CENTER);
        header.setForeground(Ui.TEXT);
        header.setFont(Ui.FONT_BOLD);
        card.add(header, BorderLayout.NORTH);
        list.setFont(Ui.FONT);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        card.add(new JScrollPane(list), BorderLayout.CENTER);
        return card;
    }

    private void loadStations() {
        stationModel.clear();
        yearModel.clear();
        monthModel.clear();
        dayModel.clear();
        fileModel.clear();
        allFiles = null;
        filePage = 0;

        List<String> stationLabels = new ArrayList<>();
        for (String[] site : Sites.ALL) {
            stationLabels.add(site[0] + " - " + site[1]);
        }
        stationLabels.sort(Comparator.comparing(s -> s.split(" - ")[1]));
        for (String label : stationLabels) {
            stationModel.addElement(label);
        }
        backButton.setEnabled(false);
        statusLabel.setText("Select a radar station");
    }

    private void loadYears() {
        yearModel.clear();
        monthModel.clear();
        dayModel.clear();
        fileModel.clear();
        allFiles = null;
        filePage = 0;

        statusLabel.setText("Probing years for " + selectedStation + "...");

        pool.submit(() -> {
            try {
                int currentYear = Year.now(ZoneOffset.UTC).getValue();
                List<String> availableYears = new ArrayList<>();
                List<Future<Boolean>> futures = new ArrayList<>();
                int index = 0;

                for (int y = currentYear; y > currentYear - YEAR_PROBE_YEARS && y >= 1994; y--) {
                    for (int[] pd : PROBE_DATES) {
                        int yy = y;
                        int m = pd[0];
                        int d = pd[1];
                        futures.add(pool.submit(() -> {
                            try {
                                String prefix = String.format(Locale.ROOT, "%04d/%02d/%02d/%s/", yy, m, d, selectedStation);
                                List<String> keys = RadarSource.list(bucket, prefix);
                                return !keys.isEmpty();
                            } catch (Exception ex) {
                                return false;
                            }
                        }));
                        index++;
                    }
                }

                for (int y = currentYear; y > currentYear - YEAR_PROBE_YEARS && y >= 1994; y--) {
                    boolean found = false;
                    for (int i = 0; i < PROBE_DATES.length && !found; i++) {
                        try {
                            if (futures.get((currentYear - y) * PROBE_DATES.length + i).get()) {
                                found = true;
                            }
                        } catch (Exception ignored) {
                        }
                    }
                    if (found) availableYears.add(String.valueOf(y));
                }

                SwingUtilities.invokeLater(() -> {
                    for (String y : availableYears) yearModel.addElement(y);
                    if (availableYears.isEmpty()) {
                        statusLabel.setText("No archive data found for " + selectedStation);
                    } else {
                        statusLabel.setText(availableYears.size() + " years available for " + selectedStation);
                    }
                    backButton.setEnabled(true);
                });
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() ->
                        statusLabel.setText("Error loading years: " + ex.getMessage()));
            }
        });
    }

    private void loadMonths() {
        monthModel.clear();
        dayModel.clear();
        fileModel.clear();
        allFiles = null;
        filePage = 0;

        for (String m : MONTH_NAMES) monthModel.addElement(m);
        backButton.setEnabled(true);
        statusLabel.setText(selectedStation + ", " + selectedYear);
    }

    private void loadDays() {
        dayModel.clear();
        fileModel.clear();
        allFiles = null;
        filePage = 0;

        int y = Integer.parseInt(selectedYear);
        int m = Arrays.asList(MONTH_NAMES).indexOf(selectedMonth) + 1;
        int maxDay = YearMonth.of(y, m).lengthOfMonth();
        for (int d = 1; d <= maxDay; d++) {
            dayModel.addElement(String.format(Locale.ROOT, "%02d", d));
        }
        backButton.setEnabled(true);
        statusLabel.setText(selectedStation + ", " + selectedYear + " " + selectedMonth);
    }

    private void loadFiles() {
        fileModel.clear();
        allFiles = null;
        filePage = 0;

        statusLabel.setText("Listing files...");

        pool.submit(() -> {
            try {
                int y = Integer.parseInt(selectedYear);
                int m = Arrays.asList(MONTH_NAMES).indexOf(selectedMonth) + 1;
                int d = Integer.parseInt(selectedDay);
                String prefix = String.format(Locale.ROOT, "%04d/%02d/%02d/%s/", y, m, d, selectedStation);

                List<String> keys = RadarSource.list(bucket, prefix);
                allFiles = keys.stream().sorted().collect(Collectors.toList());

                SwingUtilities.invokeLater(this::showFilePage);
                statusLabel.setText(allFiles.size() + " files found");
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() ->
                        statusLabel.setText("Error listing files: " + ex.getMessage()));
            }
        });
    }

    private void showFilePage() {
        fileModel.clear();
        if (allFiles == null || allFiles.isEmpty()) {
            statusLabel.setText("No files found");
            pageLabel.setText(" ");
            return;
        }
        int from = filePage * PAGE_SIZE;
        int to = Math.min(from + PAGE_SIZE, allFiles.size());
        for (int i = from; i < to; i++) {
            String key = allFiles.get(i);
            String name = key.substring(key.lastIndexOf('/') + 1);
            fileModel.addElement(name);
        }
        int totalPages = (allFiles.size() + PAGE_SIZE - 1) / PAGE_SIZE;
        pageLabel.setText("Page " + (filePage + 1) + " of " + totalPages);
    }

    private void goBack() {
        switch (currentCard) {
            case "YEARS":
                currentCard = "STATIONS";
                selectedStation = null;
                selectedYear = null;
                break;
            case "MONTHS":
                currentCard = "YEARS";
                selectedYear = null;
                break;
            case "DAYS":
                currentCard = "MONTHS";
                selectedMonth = null;
                break;
            case "FILES":
                currentCard = "DAYS";
                selectedDay = null;
                break;
        }
        cardLayout.show(cardPanel, currentCard);
        updatePath();
        backButton.setEnabled(!"STATIONS".equals(currentCard));
    }

    private void updatePath() {
        List<String> parts = new ArrayList<>();
        parts.add(bucket.equals(RadarSource.NCEI_LEVEL3) ? "Level III" : "Level II");
        if (selectedStation != null) parts.add(selectedStation);
        if (selectedYear != null) parts.add(selectedYear);
        if (selectedMonth != null) parts.add(selectedMonth);
        if (selectedDay != null) parts.add(selectedDay);
        pathLabel.setText(String.join(" > ", parts));
    }

    private void saveFile(String fileName) {
        String key = null;
        if (allFiles != null) {
            for (String k : allFiles) {
                if (k.endsWith("/" + fileName)) {
                    key = k;
                    break;
                }
            }
        }
        if (key == null) return;
        final String saveKey = key;

        statusLabel.setText("Preparing to save " + fileName + "...");

        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Save " + fileName);
        chooser.setSelectedFile(new File(fileName));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            statusLabel.setText("Save cancelled");
            return;
        }

        File out = chooser.getSelectedFile();

        pool.submit(() -> {
            try {
                String b = bucket;
                String fullUrl = b + saveKey;
                byte[] data = RadarSource.get(fullUrl);
                Files.write(out.toPath(), data);
                SwingUtilities.invokeLater(() ->
                        statusLabel.setText("Saved " + fileName + " (" + data.length + " bytes)"));
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() ->
                        statusLabel.setText("Save failed: " + ex.getMessage()));
            }
        });
    }
}
