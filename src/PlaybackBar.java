import javax.swing.*;
import java.awt.*;
import java.awt.event.HierarchyEvent;
import java.awt.event.MouseEvent;
import java.util.function.IntConsumer;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;

public class PlaybackBar extends JPanel {

    private final JButton play = new JButton("Play");
    private final JButton speed = new JButton("1×");
    private static final double[] SPEEDS = {1, 2, 4, 0.5};
    private int speedIndex;
    private int baseDelay = 500;
    private final JSlider slider = new JSlider(0, 0, 0);
    private final JLabel time = new JLabel(" ");
    private final JProgressBar loaded = new JProgressBar(0, 100);
    private Timer timer;

    private IntFunction<String> labeler = i -> "Frame " + i;
    private IntConsumer onFrame = i -> {};
    private IntPredicate ready = i -> true;
    private Runnable onPlay = () -> {};
    private boolean adjusting;

    public PlaybackBar() {
        setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
        setOpaque(false);
        setAlignmentX(Component.LEFT_ALIGNMENT);
        setMaximumSize(new Dimension(280, 110));

        slider.setOpaque(false);
        slider.addChangeListener(e -> {
            if (adjusting) return;
            int v = slider.getValue();
            time.setText(labeler.apply(v));
            onFrame.accept(v);
        });

        play.setMargin(new Insets(2, 8, 2, 8));
        play.addActionListener(e -> {
            if (timer.isRunning()) pause(); else play();
        });

        speed.setMargin(new Insets(2, 6, 2, 6));
        speed.setToolTipText("Playback speed");
        speed.addActionListener(e -> {
            speedIndex = (speedIndex + 1) % SPEEDS.length;
            double s = SPEEDS[speedIndex];
            speed.setText((s == Math.rint(s) ? Integer.toString((int) s) : Double.toString(s)) + "×");
            applyDelay();
        });

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 4, 0));
        buttons.setOpaque(false);
        buttons.add(speed);
        buttons.add(play);

        JPanel row = new JPanel(new BorderLayout(6, 0));
        row.setOpaque(false);
        row.add(slider, BorderLayout.CENTER);
        row.add(buttons, BorderLayout.EAST);
        row.setAlignmentX(Component.LEFT_ALIGNMENT);
        row.setMaximumSize(new Dimension(280, 34));

        time.setForeground(Ui.TEXT);
        time.setFont(new Font("SansSerif", Font.BOLD, 12));
        time.setAlignmentX(Component.LEFT_ALIGNMENT);

        loaded.setStringPainted(true);
        loaded.setString("Loaded 0%");
        loaded.setAlignmentX(Component.LEFT_ALIGNMENT);
        loaded.setMaximumSize(new Dimension(280, 18));

        add(row);
        add(Box.createVerticalStrut(4));
        add(time);
        add(Box.createVerticalStrut(6));
        add(loaded);

        timer = new Timer(500, e -> {
            int n = slider.getMaximum() + 1;
            if (n <= 1) return;
            int next = (slider.getValue() + 1) % n;
            if (ready.test(next)) slider.setValue(next);
        });

        addHierarchyListener(e -> {
            if ((e.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && !isShowing()) pause();
        });
    }

    public void setOnFrame(IntConsumer c) { onFrame = c; }
    public void setReady(IntPredicate p) { ready = p; }
    public void setOnPlay(Runnable r) { onPlay = r; }
    public void setDelay(int ms) {
        baseDelay = ms;
        applyDelay();
    }

    private void applyDelay() {
        if (timer != null) {
            timer.setDelay(Math.max(30, (int) Math.round(baseDelay / SPEEDS[speedIndex])));
        }
    }

    public void setFrames(int count, int selected, IntFunction<String> labels) {
        pause();
        labeler = labels;
        adjusting = true;
        slider.setMaximum(Math.max(0, count - 1));
        slider.setValue(Math.max(0, Math.min(selected, count - 1)));
        adjusting = false;
        time.setText(labeler.apply(slider.getValue()));
    }

    public int getFrame() { return slider.getValue(); }
    public int getFrameCount() { return slider.getMaximum() + 1; }

    public void setProgress(int percent) {
        if (loaded.getValue() == percent) return;
        loaded.setValue(percent);
        loaded.setString("Loaded " + percent + "%");
    }

    public void play() {
        onPlay.run();
        timer.start();
        play.setText("Pause");
    }

    public void pause() {
        timer.stop();
        play.setText("Play");
    }
}
