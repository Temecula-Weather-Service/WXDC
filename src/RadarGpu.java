final class RadarGpu {

    static final int INDEX_BINS = RadarRenderer.BINS;
    static final int LEVEL_WIDTH = 256;
    static final int RAMP_SIZE = 4096;
    static final float AZIMUTH_SCALE = 180f;
    static final int NONE = 0xFFFF;

    private final RadarSweep sweep;
    final WxdcColors.Scale palette;
    final int gates, radials;
    final byte[] polar, index, radial, levelVal, levelCol, ramp;
    final int levelRows, levelCount;
    final float vMin, vRange;
    final float jump;
    final boolean blendable;

    private RadarGpu(RadarSweep s, WxdcColors.Scale palette) {
        sweep = s;
        this.palette = palette != null ? palette : WxdcColors.of(s.kind);
        radials = s.azimuth.length;
        gates = Math.max(1, s.maxGates());
        levelCount = s.lut.length;
        blendable = s.kind != RadarSweep.Kind.HYDROMETEOR;

        polar = new byte[gates * radials * 4];
        for (int r = 0; r < radials; r++) {
            char[] row = s.levels[r];
            int base = r * gates * 4;
            for (int g = 0; g < gates; g++) {
                polar[base + 4 * g + 3] = (byte) 255;
                if (g < row.length) {
                    polar[base + 4 * g] = (byte) (row[g] & 0xFF);
                    polar[base + 4 * g + 1] = (byte) (row[g] >> 8);
                }
            }
        }

        int[] lookup = RadarRenderer.azimuthIndexOf(s);
        index = new byte[INDEX_BINS * 4];
        for (int i = 0; i < INDEX_BINS; i++) {
            put16(index, i * 4, lookup[i] < 0 ? NONE : lookup[i]);
            index[i * 4 + 3] = (byte) 255;
        }

        int[][] around = RadarRenderer.neighbours(s);
        radial = new byte[radials * 3 * 4];
        for (int r = 0; r < radials; r++) {
            int o = r * 12;
            put16(radial, o, Math.round(s.azimuth[r] * AZIMUTH_SCALE));
            put16(radial, o + 2, Math.round(s.width[r] * AZIMUTH_SCALE));
            put16(radial, o + 4, around[0][r]);
            put16(radial, o + 6, around[1][r]);
            put16(radial, o + 8, s.levels[r].length);
        }

        float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
        for (float v : s.lut) {
            if (Float.isNaN(v) || v == RadarSweep.RANGE_FOLDED) continue;
            lo = Math.min(lo, v);
            hi = Math.max(hi, v);
        }
        if (lo > hi) { lo = 0; hi = 1; }
        vMin = lo;
        vRange = Math.max(hi - lo, 1e-3f);
        levelRows = (levelCount + LEVEL_WIDTH - 1) / LEVEL_WIDTH;
        levelVal = new byte[LEVEL_WIDTH * levelRows * 4];
        levelCol = new byte[LEVEL_WIDTH * levelRows * 4];
        for (int i = 0; i < levelCount; i++) {
            float v = s.lut[i];
            int o = i * 4;
            if (Float.isNaN(v)) {
                levelVal[o + 2] = 1;
            } else if (v == RadarSweep.RANGE_FOLDED) {
                levelVal[o + 2] = 2;
            } else {
                put16(levelVal, o, Math.round((v - vMin) / vRange * 65535f));
            }
            putArgb(levelCol, o, RadarRenderer.argb(s.kind, v, palette));
        }

        ramp = new byte[RAMP_SIZE * 4];
        for (int i = 0; i < RAMP_SIZE; i++) {
            putArgb(ramp, i * 4, RadarRenderer.argb(s.kind, vMin + vRange * i / (RAMP_SIZE - 1), palette));
        }

        double j = RadarRenderer.jumpLimit(s);
        jump = (float) Math.min(j, 1e30);
    }

    static RadarGpu build(RadarSweep s) { return new RadarGpu(s, null); }

    static RadarGpu build(RadarSweep s, WxdcColors.Scale palette) { return new RadarGpu(s, palette); }

    long bytes() {
        return polar.length + index.length + radial.length + levelVal.length + levelCol.length + ramp.length;
    }

    private static void put16(byte[] b, int at, int v) {
        b[at] = (byte) v;
        b[at + 1] = (byte) (v >> 8);
    }

    private static void putArgb(byte[] b, int at, int argb) {
        b[at] = (byte) (argb >> 16);
        b[at + 1] = (byte) (argb >> 8);
        b[at + 2] = (byte) argb;
        b[at + 3] = (byte) (argb >>> 24);
    }
}
