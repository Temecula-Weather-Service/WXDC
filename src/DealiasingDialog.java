import javax.swing.*;
import java.awt.*;

final class DealiasingDialog extends JDialog {

    DealiasingDialog(Window owner, RadarView radar) {
        super(owner, "Dealiasing", ModalityType.MODELESS);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setLayout(new BorderLayout());

        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(Ui.PANEL);
        header.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));
        JLabel title = new JLabel("Dealiasing");
        title.setFont(new Font("SansSerif", Font.BOLD, 18));
        title.setForeground(Ui.TEXT);
        JButton close = new JButton("X");
        close.setPreferredSize(new Dimension(32, 28));
        close.addActionListener(e -> dispose());
        header.add(title, BorderLayout.CENTER);
        header.add(close, BorderLayout.EAST);
        add(header, BorderLayout.NORTH);

        JPanel body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        body.setBackground(Ui.BG);
        body.setBorder(BorderFactory.createEmptyBorder(10, 12, 10, 12));

        JCheckBox dealias = new JCheckBox("Dealias velocity (median unwrap per radial)",
                radar.isDealiasing());
        dealias.setForeground(Ui.TEXT);
        dealias.setBackground(Ui.BG);
        dealias.setAlignmentX(Component.LEFT_ALIGNMENT);

        JLabel note = new JLabel("<html>Velocity is unwrapped around the median of each radial, "
                + "preserving folded gates. This fixes single-fold velocity; it is not a full "
                + "dual-polarization dealiaser.</html>");
        note.setForeground(Ui.NOTE);
        note.setBackground(Ui.BG);
        note.setAlignmentX(Component.LEFT_ALIGNMENT);

        body.add(dealias);
        body.add(Box.createVerticalStrut(8));
        body.add(note);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        buttons.setBackground(Ui.BG);
        JButton apply = new JButton("Apply and reload");
        apply.addActionListener(e -> {
            radar.setDealiasing(dealias.isSelected());
            radar.reloadView();
            dispose();
        });
        JButton close2 = new JButton("Close");
        close2.addActionListener(e -> dispose());
        buttons.add(apply);
        buttons.add(close2);
        body.add(Box.createVerticalStrut(10));
        body.add(buttons);

        add(body, BorderLayout.CENTER);
        setSize(560, 280);
        setLocationRelativeTo(owner);
        setVisible(true);
    }
}
