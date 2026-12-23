import javax.swing.*;
import javax.swing.plaf.ColorUIResource;
import javax.swing.plaf.metal.DefaultMetalTheme;
import javax.swing.plaf.metal.MetalLookAndFeel;
import java.awt.*;
import java.awt.GraphicsEnvironment;

public final class Ui {

    public static boolean DARK_MODE = false;

    public static Color BG;
    public static Color PANEL;
    public static Color TEXT;
    public static Color NOTE;
    public static Color BORDER;

    public static Font FONT;
    public static Font FONT_BOLD;
    public static Font FONT_SMALL;
    public static Font FONT_VALUE;
    public static final Font TITLE_FONT = new Font("SansSerif", Font.PLAIN, 13);

    interface Themed {
        void applyTheme();
    }

    static {
        updateColors();
        updateFonts();
        updateThemeKeys();
    }

    private Ui() {}
    public static void setDarkMode(boolean dark) {
        DARK_MODE = dark;

        updateColors();
        updateFonts();
        installLookAndFeel();
        updateThemeKeys();

        SettingsStore.saveBoolean("appearance.darkMode", dark);
    }

    private static ColorUIResource color(Color c) {
        return new ColorUIResource(c);
    }

    private static void updateColors() {
        if (DARK_MODE) {

            BG = new Color(15, 15, 15);
            PANEL = new Color(30, 30, 30);
            TEXT = new Color(224, 224, 224);
            NOTE = new Color(138, 138, 138);
            BORDER = new Color(58, 58, 58);
        } else {

            BG = new Color(244, 244, 244);
            PANEL = new Color(225, 225, 225);
            TEXT = new Color(26, 26, 26);
            NOTE = new Color(90, 90, 90);
            BORDER = new Color(176, 176, 176);
        }
    }

    private static final class Palette extends DefaultMetalTheme {
        @Override public String getName() { return "WXDC"; }
        @Override protected ColorUIResource getPrimary1() { return color(new Color(80, 140, 220)); }
        @Override protected ColorUIResource getPrimary2() { return color(BORDER); }
        @Override protected ColorUIResource getPrimary3() { return color(BORDER); }
        @Override protected ColorUIResource getSecondary1() { return color(BORDER); }
        @Override protected ColorUIResource getSecondary2() { return color(BORDER); }
        @Override protected ColorUIResource getSecondary3() { return color(PANEL); }
        @Override protected ColorUIResource getBlack() { return color(TEXT); }
        @Override protected ColorUIResource getWhite() { return color(DARK_MODE ? PANEL : Color.WHITE); }
    }

    private static void installLookAndFeel() {
        try {
            MetalLookAndFeel.setCurrentTheme(new Palette());
            UIManager.setLookAndFeel(new MetalLookAndFeel());
        } catch (UnsupportedLookAndFeelException e) {
            e.printStackTrace();
        }
    }

    private static void updateFonts() {
        String[] candidates = {"Arial", "SansSerif"};
        Font base = null;
        for (String name : candidates) {
            Font f = new Font(name, Font.PLAIN, 12);
            if (f.getFamily().equals(name) || GraphicsEnvironment.getLocalGraphicsEnvironment()
                    .getAvailableFontFamilyNames().length > 0) {
                base = f;
                break;
            }
        }
        if (base == null) base = new Font("SansSerif", Font.PLAIN, 12);
        FONT = base;
        FONT_BOLD = base.deriveFont(Font.BOLD);
        FONT_SMALL = base.deriveFont(Font.PLAIN, 11f);
        FONT_VALUE = base.deriveFont(Font.BOLD, 13f);
    }

    private static void updateThemeKeys() {

        Color control = PANEL;
        Color text = TEXT;
        Color background = BG;
        Color border = BORDER;

        UIManager.put("control", color(control));
        UIManager.put("info", color(control));
        UIManager.put("nimbusBase", color(control));
        UIManager.put("nimbusLightBackground", color(control));

        UIManager.put("text", color(control));
        UIManager.put("window", color(background));
        UIManager.put("windowText", color(text));

        UIManager.put("controlTextColor", color(text));
        UIManager.put("textText", color(text));
        UIManager.put("Label.foreground", color(text));
        UIManager.put("Panel.background", color(background));

        UIManager.put("Button.background", color(control));
        UIManager.put("Button.foreground", color(text));
        UIManager.put("Button.select", color(border));
        UIManager.put("Button.disabledText", color(NOTE));

        UIManager.put("ComboBox.squareButton", Boolean.FALSE);
        UIManager.put("ComboBox.padding", new javax.swing.plaf.InsetsUIResource(0, 0, 0, 0));
        UIManager.put("ComboBox.disabledBackground", color(background));
        UIManager.put("ComboBox.disabledForeground", color(NOTE));
        UIManager.put("CheckBoxMenuItem.background", color(control));
        UIManager.put("CheckBoxMenuItem.foreground", color(text));
        UIManager.put("CheckBoxMenuItem.selectionBackground", color(border));
        UIManager.put("CheckBoxMenuItem.selectionForeground", color(text));
        UIManager.put("OptionPane.background", color(background));
        UIManager.put("OptionPane.messageForeground", color(text));

        UIManager.put("ToggleButton.background", color(control));
        UIManager.put("ToggleButton.foreground", color(text));
        UIManager.put("ToggleButton.select", color(border));

        UIManager.put("TabbedPane.background", color(background));
        UIManager.put("TabbedPane.foreground", color(text));
        UIManager.put("TabbedPane.selected", color(control));
        UIManager.put("TabbedPane.selectedForeground", color(text));
        UIManager.put("TabbedPane.contentAreaColor", color(background));
        UIManager.put("TabbedPane.highlight", color(border));
        UIManager.put("TabbedPane.light", color(control));
        UIManager.put("TabbedPane.shadow", color(border));
        UIManager.put("TabbedPane.darkShadow", color(border));
        UIManager.put("TabbedPane.focus", color(border));

        UIManager.put("TextField.background", color(control));
        UIManager.put("TextField.foreground", color(text));
        UIManager.put("TextField.caretForeground", color(text));
        UIManager.put("TextField.selectionBackground", color(border));
        UIManager.put("TextField.selectionForeground", color(text));

        UIManager.put("TextArea.background", color(control));
        UIManager.put("TextArea.foreground", color(text));
        UIManager.put("TextArea.caretForeground", color(text));

        UIManager.put("PasswordField.background", color(control));
        UIManager.put("PasswordField.foreground", color(text));

        UIManager.put("ComboBox.background", color(control));
        UIManager.put("ComboBox.foreground", color(text));
        UIManager.put("ComboBox.selectionBackground", color(border));
        UIManager.put("ComboBox.selectionForeground", color(text));

        UIManager.put("List.background", color(control));
        UIManager.put("List.foreground", color(text));
        UIManager.put("List.selectionBackground", color(border));
        UIManager.put("List.selectionForeground", color(text));

        UIManager.put("Table.background", color(control));
        UIManager.put("Table.foreground", color(text));
        UIManager.put("Table.selectionBackground", color(border));
        UIManager.put("Table.selectionForeground", color(text));
        UIManager.put("Table.gridColor", color(BORDER));
        UIManager.put("TableHeader.background", color(background));
        UIManager.put("TableHeader.foreground", color(text));

        UIManager.put("ScrollPane.background", color(background));
        UIManager.put("Viewport.background", color(background));
        UIManager.put("ScrollBar.background", color(background));
        UIManager.put("ScrollBar.thumb", color(border));
        UIManager.put("ScrollBar.track", color(background));

        UIManager.put("MenuBar.background", color(control));
        UIManager.put("MenuBar.foreground", color(text));
        UIManager.put("Menu.background", color(control));
        UIManager.put("Menu.foreground", color(text));
        UIManager.put("Menu.selectionBackground", color(border));
        UIManager.put("Menu.selectionForeground", color(text));
        UIManager.put("MenuItem.background", color(control));
        UIManager.put("MenuItem.foreground", color(text));
        UIManager.put("MenuItem.selectionBackground", color(border));
        UIManager.put("MenuItem.selectionForeground", color(text));
        UIManager.put("MenuItem.disabledText", color(NOTE));
        UIManager.put("PopupMenu.background", color(control));
        UIManager.put("PopupMenu.foreground", color(text));
        UIManager.put("PopupMenu.selectionBackground", color(border));
        UIManager.put("PopupMenu.selectionForeground", color(text));

        UIManager.put("TabbedPane.background", color(background));
        UIManager.put("TabbedPane.foreground", color(text));
        UIManager.put("TabbedPane.selectedForeground", color(text));
        UIManager.put("TabbedPane.selected", color(control));

        UIManager.put("CheckBox.background", color(background));
        UIManager.put("CheckBox.foreground", color(text));
        UIManager.put("RadioButton.background", color(background));
        UIManager.put("RadioButton.foreground", color(text));

        UIManager.put("Slider.background", color(background));
        UIManager.put("Slider.foreground", color(text));
        UIManager.put("Slider.track", color(border));
        UIManager.put("Slider.trackWidth", Integer.valueOf(4));
        UIManager.put("Slider.trackHeight", Integer.valueOf(4));
        UIManager.put("Slider.majorTickLength", Integer.valueOf(6));
        UIManager.put("Slider.thumbWidth", Integer.valueOf(12));
        UIManager.put("Slider.thumbHeight", Integer.valueOf(12));
        UIManager.put("Slider.focusInsets", new javax.swing.plaf.InsetsUIResource(0, 0, 0, 0));

        UIManager.put("ToolTip.background", color(control));
        UIManager.put("ToolTip.foreground", color(text));

        UIManager.put("Separator.background", color(border));
        UIManager.put("Separator.foreground", color(border));
    }

    public static void refresh(JFrame frame) {
        SwingUtilities.updateComponentTreeUI(frame);
        updateThemeKeys();
        applyTheme(frame);
        frame.repaint();
    }

    public static void applyTheme(Component component) {

        if (component instanceof Themed themed) themed.applyTheme();

        if (component instanceof JMenuBar bar) {
            bar.setBackground(PANEL);
            bar.setForeground(TEXT);
            bar.setOpaque(true);
            bar.setFont(TITLE_FONT);
        }

        if (component instanceof JMenu menu) {
            menu.setBackground(PANEL);
            menu.setForeground(TEXT);
            menu.setOpaque(true);
            menu.setFont(TITLE_FONT);
            menu.setAlignmentX(Component.LEFT_ALIGNMENT);
        }

        if (component instanceof JMenuItem item && !(component instanceof JMenu)) {
            item.setBackground(PANEL);
            item.setForeground(TEXT);
            item.setOpaque(true);
            item.setFont(FONT);
            item.setAlignmentX(Component.LEFT_ALIGNMENT);
            item.setHorizontalAlignment(SwingConstants.LEADING);
            item.setHorizontalTextPosition(SwingConstants.LEADING);
        }

        if (component instanceof JPopupMenu popup) {
            popup.setBackground(PANEL);
            popup.setForeground(TEXT);
            popup.setFont(FONT);
        }

        if (component instanceof JList list) {
            list.setBackground(PANEL);
            list.setForeground(TEXT);
        }

        if (component instanceof JScrollPane scroll) {
            scroll.getViewport().setBackground(BG);
        }

        if (component instanceof JPanel) {
            component.setBackground(BG);
            component.setForeground(TEXT);
        }

        if (component instanceof JLabel) {
            component.setForeground(TEXT);
        }

        if (component instanceof JButton) {
            component.setBackground(PANEL);
            component.setForeground(TEXT);
        }

        if (component instanceof JTextField) {
            component.setBackground(PANEL);
            component.setForeground(TEXT);
            ((JTextField) component).setCaretColor(TEXT);
        }

        if (component instanceof JTextArea) {
            component.setBackground(PANEL);
            component.setForeground(TEXT);
            ((JTextArea) component).setCaretColor(TEXT);
        }

        if (component instanceof JComboBox) {
            component.setBackground(PANEL);
            component.setForeground(TEXT);
            if (Boolean.TRUE.equals(((JComboBox<?>) component).getClientProperty("wxdc.centerCombo"))) {
                centerCombo((JComboBox<?>) component);
            }
        }

        if (component instanceof JCheckBox) {
            component.setBackground(BG);
            component.setForeground(TEXT);
        }

        if (component instanceof JRadioButton) {
            component.setBackground(BG);
            component.setForeground(TEXT);
        }

        if (component instanceof JTabbedPane) {
            component.setBackground(BG);
            component.setForeground(TEXT);
        }

        if (component instanceof JTable) {
            component.setBackground(PANEL);
            component.setForeground(TEXT);
            ((JTable) component).setGridColor(BORDER);
        }

        if (component instanceof Container) {
            for (Component child :
                    ((Container) component).getComponents()) {
                applyTheme(child);
            }
        }
    }

    public static JLabel label(String text) {
        JLabel l = new JLabel(text, SwingConstants.CENTER);
        l.setForeground(TEXT);
        l.setFont(FONT_SMALL.deriveFont(Font.BOLD));
        l.setAlignmentX(Component.CENTER_ALIGNMENT);
        return l;
    }

    public static JLabel value(String text) {
        JLabel l = new JLabel(text, SwingConstants.CENTER);
        l.setForeground(TEXT);
        l.setFont(FONT_VALUE);
        l.setAlignmentX(Component.CENTER_ALIGNMENT);
        return l;
    }

    public static JLabel note(String text) {
        JLabel l = new JLabel(text, SwingConstants.CENTER);
        l.setForeground(NOTE);
        l.setFont(FONT_SMALL);
        l.setAlignmentX(Component.CENTER_ALIGNMENT);
        return l;
    }

    public static void style(JComponent c) {
        c.setMaximumSize(new Dimension(280, 36));
        c.setAlignmentX(Component.CENTER_ALIGNMENT);
        c.setFont(FONT);
    }

    public static void centerCombo(JComboBox<?> combo) {
        combo.putClientProperty("wxdc.centerCombo", Boolean.TRUE);
        DefaultListCellRenderer renderer = new DefaultListCellRenderer();
        renderer.setHorizontalAlignment(SwingConstants.CENTER);
        combo.setRenderer(renderer);
    }

    public static JPanel sidebar() {
        JPanel p = new JPanel() {

            @Override public Dimension getPreferredSize() {
                Dimension d = super.getPreferredSize();
                return new Dimension(252, d.height);
            }
        };
        p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS));
        p.setBackground(BG);
        p.setBorder(BorderFactory.createEmptyBorder(20, 6, 20, 6));
        return p;
    }

    public static JScrollPane scrollable(JPanel sidebar) {
        JScrollPane scroll = new JScrollPane(sidebar);
        scroll.setBorder(BorderFactory.createEmptyBorder(0, 0, 0, 0));
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.setVerticalScrollBarPolicy(ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED);
        scroll.getVerticalScrollBar().setPreferredSize(new Dimension(12, 0));
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        scroll.setWheelScrollingEnabled(true);
        return scroll;
    }

    public static JButton button(String text) {
        JButton b = new JButton(text);
        b.setMaximumSize(new Dimension(280, 30));
        b.setAlignmentX(Component.CENTER_ALIGNMENT);
        b.setBackground(PANEL);
        b.setForeground(TEXT);
        return b;
    }

    public static Component gap(int px) {
        return Box.createVerticalStrut(px);
    }
}
