import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;

public class SettingsView extends JPanel {

    private final JFrame frame;

    public SettingsView(JFrame frame) {
        this.frame = frame;

        setLayout(new BorderLayout());
        setBackground(Ui.BG);

        JPanel content = new JPanel();
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.setBackground(Ui.BG);
        content.setBorder(new EmptyBorder(25, 30, 25, 30));

        JLabel heading = new JLabel("Settings");
        heading.setFont(new Font("SansSerif", Font.BOLD, 24));
        heading.setForeground(Ui.TEXT);

        JLabel appearance = new JLabel("Appearance");
        appearance.setFont(new Font("SansSerif", Font.BOLD, 16));
        appearance.setForeground(Ui.TEXT);

        JLabel themeLabel = new JLabel("Application theme");
        themeLabel.setForeground(Ui.TEXT);

        JComboBox<String> themeSelector =
                new JComboBox<>(new String[]{
                        "Light",
                        "Dark"
                });

        themeSelector.setMaximumSize(new Dimension(250, 32));
        themeSelector.setAlignmentX(Component.LEFT_ALIGNMENT);

        themeSelector.setSelectedItem(
                Ui.DARK_MODE ? "Dark" : "Light"
        );

        themeSelector.addActionListener(e -> {
            String selected =
                    (String) themeSelector.getSelectedItem();

            Ui.setDarkMode("Dark".equals(selected));

            Ui.refresh(frame);
        });

        content.add(heading);
        content.add(Box.createVerticalStrut(30));
        content.add(appearance);
        content.add(Box.createVerticalStrut(15));
        content.add(themeLabel);
        content.add(Box.createVerticalStrut(8));
        content.add(themeSelector);

        add(content, BorderLayout.NORTH);
    }
}
