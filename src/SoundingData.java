import java.util.ArrayList;
import java.util.List;

public class SoundingData {

    public static class Level {
        public final double pressure;
        public final double height;
        public final double temperature;
        public final double dewpoint;
        public final double windDirection;
        public final double windSpeed;

        public Level(double pressure, double height, double temperature,
                     double dewpoint, double windDirection, double windSpeed) {
            this.pressure = pressure;
            this.height = height;
            this.temperature = temperature;
            this.dewpoint = dewpoint;
            this.windDirection = windDirection;
            this.windSpeed = windSpeed;
        }
    }

    public final List<Level> levels = new ArrayList<>();

    public String station;
    public String datetime;
    public double latitude = Double.NaN;

    public void addLevel(Level level) {
        levels.add(level);
    }
}
