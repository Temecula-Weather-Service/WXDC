import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;

final class MainFrame extends JFrame implements Ui.Themed {

    private static final String TITLE = "Weather Data Control";

    private final JPanel center = new JPanel(new BorderLayout());

    MainFrame() {
        super(TITLE);
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        setSize(1280, 820);
        setMinimumSize(new Dimension(1050, 650));
        setLocationRelativeTo(null);
        setIconImage(((ImageIcon) titleIcon()).getImage());
        setLayout(new BorderLayout());
        add(center, BorderLayout.CENTER);
        applyTheme();
    }

    void setMenuBar(JMenuBar bar) {
        setJMenuBar(bar);
        bar.setFont(Ui.TITLE_FONT);
    }

    void setContent(Component component) {
        center.add(component, BorderLayout.CENTER);
    }

    @Override
    public void applyTheme() {
        center.setBackground(Ui.BG);
    }

    private static Icon titleIcon() {
        BufferedImage image = new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(0x2F6FEB));
        g.fillRoundRect(0, 0, 32, 32, 8, 8);
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.drawOval(8, 7, 16, 16);
        g.drawLine(16, 15, 16, 23);
        g.drawLine(16, 19, 21, 22);
        g.drawLine(16, 19, 11, 22);
        g.dispose();
        return new ImageIcon(image);
    }
}
