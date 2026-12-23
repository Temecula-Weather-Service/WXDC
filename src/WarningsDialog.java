import javax.swing.*;
import java.awt.*;

final class WarningsDialog extends JDialog {

    WarningsDialog(Window owner, Runnable refresh) {
        super(owner, "Warning Settings", ModalityType.MODELESS);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setLayout(new BorderLayout());

        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(Ui.PANEL);
        header.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        JLabel title = new JLabel("Warning Settings");
        title.setFont(new Font("SansSerif", Font.BOLD, 18));
        title.setForeground(Ui.TEXT);
        JButton close = new JButton("X");
        close.setPreferredSize(new Dimension(32, 28));
        close.addActionListener(e -> dispose());
        header.add(title, BorderLayout.CENTER);
        header.add(close, BorderLayout.EAST);
        add(header, BorderLayout.NORTH);

        JPanel rows = new JPanel();
        rows.setLayout(new BoxLayout(rows, BoxLayout.Y_AXIS));
        rows.setBackground(Ui.BG);
        rows.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));

        for (Warnings.Category category : Warnings.Category.values()) {
            JPanel row = new JPanel(new BorderLayout(8, 0));
            row.setBackground(Ui.BG);
            JLabel label = new JLabel(category.name().replace('_', ' '));
            label.setForeground(Ui.TEXT);

            JButton pick = new JButton();
            pick.setPreferredSize(new Dimension(44, 24));
            pick.setBackground(Warnings.color(category));
            pick.setFocusable(false);
            pick.addActionListener(e -> {
                Color chosen = JColorChooser.showDialog(this, "Warning color",
                        Warnings.color(category));
                if (chosen != null) {
                    Warnings.setColor(category, chosen);
                    pick.setBackground(chosen);
                    refresh.run();
                }
            });

            JButton reset = new JButton("Default");
            reset.addActionListener(e -> {
                Color dflt = defaultColor(category);
                Warnings.setColor(category, dflt);
                pick.setBackground(dflt);
                refresh.run();
            });

            JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
            buttons.setBackground(Ui.BG);
            buttons.add(pick);
            buttons.add(reset);

            row.add(label, BorderLayout.CENTER);
            row.add(buttons, BorderLayout.EAST);
            rows.add(row);
            rows.add(Box.createVerticalStrut(4));
        }

        JPanel widthPanel = new JPanel(new BorderLayout(8, 0));
        widthPanel.setBackground(Ui.BG);
        widthPanel.setBorder(BorderFactory.createEmptyBorder(8, 12, 10, 12));
        JPanel outlineColorRow = new JPanel(new BorderLayout(8, 0));
        outlineColorRow.setOpaque(false);
        JLabel outlineColorLabel = new JLabel("Warning outline color");
        outlineColorLabel.setForeground(Ui.TEXT);
        JButton outlineColorPick = new JButton("Choose...");
        outlineColorPick.setBackground(Warnings.outlineColor());
        outlineColorPick.addActionListener(e -> {
            Color chosen = JColorChooser.showDialog(this, "Warning outline color", Warnings.outlineColor());
            if (chosen != null) {
                Warnings.setOutlineColor(chosen);
                outlineColorPick.setBackground(chosen);
                refresh.run();
            }
        });
        outlineColorRow.add(outlineColorLabel, BorderLayout.CENTER);
        outlineColorRow.add(outlineColorPick, BorderLayout.EAST);

        JLabel widthLabel = new JLabel("Warning outline thickness");
        widthLabel.setForeground(Ui.TEXT);
        JSlider widthSlider = new JSlider(1, 8, Math.round(Warnings.outlineWidth()));
        widthSlider.setOpaque(false);
        widthSlider.setMajorTickSpacing(1);
        widthSlider.setPaintTicks(true);
        widthSlider.setPaintLabels(true);
        widthSlider.addChangeListener(e -> {
            Warnings.setOutlineWidth(widthSlider.getValue());
            refresh.run();
        });
        JPanel widthBody = new JPanel(new BorderLayout(4, 2));
        widthBody.setOpaque(false);
        JPanel widthControls = new JPanel();
        widthControls.setOpaque(false);
        widthControls.setLayout(new BoxLayout(widthControls, BoxLayout.Y_AXIS));
        widthControls.add(outlineColorRow);
        widthControls.add(Box.createVerticalStrut(6));
        widthControls.add(widthLabel);
        widthControls.add(widthSlider);
        widthBody.add(widthControls, BorderLayout.CENTER);
        widthPanel.add(widthBody, BorderLayout.CENTER);

        JScrollPane scroll = new JScrollPane(rows);
        scroll.setBorder(BorderFactory.createEmptyBorder(0, 0, 8, 0));
        add(scroll, BorderLayout.CENTER);
        add(widthPanel, BorderLayout.SOUTH);

        setSize(440, 430);
        setLocationRelativeTo(owner);
        setVisible(true);
    }

    private static Color defaultColor(Warnings.Category category) {
        return switch (category) {
            case SEVERE_THUNDERSTORM -> new Color(255, 0, 0);
            case SEVERE_THUNDERSTORM_WATCH -> new Color(255, 0, 0, 200);
            case TORNADO -> new Color(255, 0, 255);
            case TORNADO_WATCH -> new Color(255, 0, 255, 200);
            case FLOOD -> new Color(0, 205, 0);
            case FLOOD_WATCH -> new Color(0, 205, 0, 200);
            case SPECIAL_MARINE -> new Color(255, 140, 0);
            case SPECIAL -> new Color(0, 251, 255);
        };
    }
}
