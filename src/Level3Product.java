import java.time.Instant;
import java.util.*;

public final class Level3Product {
    public String source;
    public String wmoHeader = "";
    public String awipsId = "";

    public int code;
    public int sourceId;
    public Instant messageTime, volumeTime, productTime;
    public double latitude, longitude;
    public int heightFeet, operationalMode, vcp, sequenceNumber, volumeNumber, elevationNumber;
    public int version;

    public double elevationAngle = Double.NaN;

    public int[] dependent = new int[10];

    public int[] thresholds = new int[16];
    public LevelScale scale;

    public final List<Grid> grids = new ArrayList<>();

    public final List<Map<String, Object>> symbols = new ArrayList<>();
    public final List<List<Map<String, Object>>> graphicPages = new ArrayList<>();
    public final List<String> textPages = new ArrayList<>();
    public byte[] generalStatus;
    public final List<String> warnings = new ArrayList<>();

    public static final class Grid {
        public String type;
        public int packet;
        public int layer;
        public char[][] levels;
        public double[] startAzimuth, deltaAzimuth;
        public int firstBin;
        public double rangeScale;
        public double iCenter, jCenter;
        public int startI, startJ, cellI, cellJ;
    }

    public String name() {
        return ProductNames.of(code);
    }

    public float[][] values(Grid g) {
        float[][] out = new float[g.levels.length][];
        for (int i = 0; i < out.length; i++) {
            out[i] = new float[g.levels[i].length];
            for (int j = 0; j < out[i].length; j++) out[i][j] = scale.value(g.levels[i][j]);
        }
        return out;
    }
}
