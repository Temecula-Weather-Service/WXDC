import javax.swing.*;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;

public class EdexDialog extends JDialog {

    private final boolean startupPrompt;
    private boolean confirmed;

    public EdexDialog(Frame owner, boolean startupPrompt) {
        super(owner, startupPrompt ? "EDEX Server?" : "EDEX Settings", true);
        this.startupPrompt = startupPrompt;

        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setResizable(false);

        String server = EdexManager.getServer();
        boolean enabled = EdexManager.isEnabled();

        JPanel content = new JPanel();
        content.setLayout(new BoxLayout(content, BoxLayout.Y_AXIS));
        content.setBackground(Ui.BG);
        content.setBorder(BorderFactory.createEmptyBorder(20, 24, 20, 24));

        if (startupPrompt) {
            JLabel hint = new JLabel(
                    "<html>Connect to an EDEX server for radar, model and satellite data.<br>"
                    + "Enter the server below, then press OK to use EDEX, or Dismiss to keep "
                    + "using the built-in sources.</html>");
            hint.setForeground(Ui.TEXT);
            hint.setFont(Ui.FONT);
            hint.setAlignmentX(Component.LEFT_ALIGNMENT);
            content.add(hint);
            content.add(Box.createVerticalStrut(12));
        } else {
            JLabel serverLabel = new JLabel("EDEX server:");
            serverLabel.setForeground(Ui.TEXT);
            serverLabel.setFont(Ui.FONT);
            serverLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
            content.add(serverLabel);
            content.add(Box.createVerticalStrut(8));
        }

        JTextField serverField = new JTextField(server, 30);
        serverField.setMaximumSize(new Dimension(400, 32));
        serverField.setAlignmentX(Component.LEFT_ALIGNMENT);
        content.add(serverField);

        final JCheckBox useEdex;
        if (!startupPrompt) {
            content.add(Box.createVerticalStrut(14));
            useEdex = new JCheckBox("Use EDEX", enabled);
            useEdex.setBackground(Ui.BG);
            useEdex.setForeground(Ui.TEXT);
            useEdex.setFont(Ui.FONT);
            useEdex.setAlignmentX(Component.LEFT_ALIGNMENT);
            content.add(useEdex);

            content.add(Box.createVerticalStrut(10));

            JLabel statusLabel = new JLabel("");
            statusLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
            statusLabel.setFont(Ui.FONT);
            statusLabel.setVisible(false);
            content.add(statusLabel);

            content.add(Box.createVerticalStrut(6));

            JButton testBtn = new JButton("Test Connection");
            testBtn.setAlignmentX(Component.LEFT_ALIGNMENT);
            testBtn.addActionListener(e -> {
                testBtn.setEnabled(false);
                testBtn.setText("Testing...");
                SwingWorker<Boolean, Void> worker = new SwingWorker<Boolean, Void>() {
                    @Override protected Boolean doInBackground() {
                        EdexSource.resetConnection();
                        return EdexSource.testConnection();
                    }
                    @Override protected void done() {
                        try {
                            boolean ok = get();
                            statusLabel.setText(ok
                                    ? "<html><font color='#4CAF50'>Connected to EDEX server.</font></html>"
                                    : "<html><font color='#F44336'>Cannot reach EDEX server.</font></html>");
                            statusLabel.setVisible(true);
                        } catch (Exception ex) {
                            statusLabel.setText("<html><font color='#F44336'>Connection test failed.</font></html>");
                            statusLabel.setVisible(true);
                        }
                        testBtn.setEnabled(true);
                        testBtn.setText("Test Connection");
                    }
                };
                worker.execute();
            });
            content.add(testBtn);
        } else {
            useEdex = null;
        }

        content.add(Box.createVerticalStrut(16));

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);

        JButton ok = new JButton(startupPrompt ? "OK" : "OK");
        JButton cancel = new JButton(startupPrompt ? "Dismiss" : "Cancel");

        ok.addActionListener(e -> {
            EdexManager.setServer(serverField.getText());
            if (startupPrompt) {
                EdexManager.setEnabled(true);
            } else {
                EdexManager.setEnabled(useEdex.isSelected());
            }
            confirmed = true;
            dispose();
        });

        cancel.addActionListener(e -> {
            if (startupPrompt) {
                EdexManager.setEnabled(false);
            }
            confirmed = false;
            dispose();
        });

        buttons.add(ok);
        buttons.add(cancel);
        content.add(buttons);

        add(content);
        pack();
        setMinimumSize(getSize());
        setLocationRelativeTo(owner);
        setVisible(true);

        getRootPane().setDefaultButton(ok);

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                if (startupPrompt) {
                    EdexManager.setEnabled(false);
                }
                confirmed = false;
                dispose();
            }
        });
    }

    public boolean isConfirmed() {
        return confirmed;
    }
}
