import java.util.Arrays;
import java.util.stream.IntStream;

final class NormalizedRotation {

    private NormalizedRotation() {}

    private static final double KT_TO_MS = 0.514444;

    static double referenceShear(double rangeM) {
        double km = rangeM / 1000.0;
        if (km <= 100.0) return 0.006;
        if (km >= 200.0) return 0.003;
        return 0.006 - (km - 100.0) / 100.0 * 0.003;
    }

    static double physicalShear(double nrot, double rangeM) {
        return nrot * referenceShear(rangeM);
    }

    static RadarSweep from(RadarSweep velocity) {
        if (velocity == null || velocity.levels == null || velocity.kind != RadarSweep.Kind.VELOCITY) {
            return velocity;
        }
        int n = velocity.azimuth.length;
        int maxGates = velocity.maxGates();

        RadarSweep out = new RadarSweep();
        out.kind = RadarSweep.Kind.NROT;
        out.site = velocity.site;
        out.latitude = velocity.latitude;
        out.longitude = velocity.longitude;
        out.elevation = velocity.elevation;
        out.time = velocity.time;
        out.firstGate = velocity.firstGate;
        out.gateSpacing = velocity.gateSpacing;
        out.nyquist = Double.NaN;
        out.azimuth = velocity.azimuth.clone();
        out.width = velocity.width.clone();
        out.levels = new char[n][maxGates];

        float[] lut = new float[256];
        Arrays.fill(lut, Float.NaN);
        for (int i = 1; i < 256; i++) lut[i] = (float) (-5.0 + (i - 1) * (10.0 / 254.0));
        out.lut = lut;

        double period = periodOf(velocity);
        if (!(period > 0) || n == 0 || maxGates == 0) return out;

        Integer[] orderObj = new Integer[n];
        for (int i = 0; i < n; i++) orderObj[i] = i;
        Arrays.sort(orderObj, (a, b) -> Float.compare(velocity.azimuth[a], velocity.azimuth[b]));
        int[] order = new int[n];
        int[] posInSorted = new int[n];
        for (int i = 0; i < n; i++) { order[i] = orderObj[i]; posInSorted[order[i]] = i; }

        double medianStep = medianAzimuthStep(velocity.azimuth, order);

        float[][] filtered = new float[n][];
        for (int r = 0; r < n; r++) {
            filtered[r] = new float[velocity.levels[r].length];
            Arrays.fill(filtered[r], Float.NaN);
        }
        IntStream.range(0, n).parallel().forEach(r -> {
            int k = posInSorted[r];
            for (int g = 0; g < velocity.levels[r].length; g++) {
                float centre = velocityMs(velocity, r, g);
                if (!Float.isFinite(centre)) continue;
                double[] vals = new double[9];
                int cnt = 0;
                for (int dr = -1; dr <= 1; dr++) {
                    int rr = neighbourRadial(order, k + dr, n);
                    if (rr < 0) continue;
                    if (dr != 0 && Math.abs(azDiff(velocity.azimuth[rr], velocity.azimuth[r])) > (1 + 0.6) * medianStep) continue;
                    for (int dg = -1; dg <= 1; dg++) {
                        int gg = g + dg;
                        if (gg < 0 || gg >= velocity.levels[rr].length) continue;
                        float v = velocityMs(velocity, rr, gg);
                        if (!Float.isFinite(v)) continue;
                        vals[cnt++] = unwrap(v, centre, period);
                    }
                }
                if (cnt >= 3) {
                    Arrays.sort(vals, 0, cnt);
                    filtered[r][g] = (float) vals[cnt / 2];
                } else {
                    filtered[r][g] = centre;
                }
            }
        });

        IntStream.range(0, n).parallel().forEach(r -> {
            int k = posInSorted[r];
            char[] row = out.levels[r];
            for (int g = 0; g < filtered[r].length; g++) {
                float centre = filtered[r][g];
                if (!Float.isFinite(centre)) continue;
                double rangeM = velocity.firstGate + g * velocity.gateSpacing;
                double sxx = 0, sxy = 0, sx = 0, syy = 0, sy = 0, sxv = 0, syv = 0, sv = 0;
                int cnt = 0;
                for (int dr = -2; dr <= 2; dr++) {
                    int rr = neighbourRadial(order, k + dr, n);
                    if (rr < 0) continue;
                    double dAzDeg = azDiff(velocity.azimuth[rr], velocity.azimuth[r]);
                    if (Math.abs(dAzDeg) > (Math.abs(dr) + 0.6) * medianStep) continue;
                    double x = Math.toRadians(dAzDeg) * rangeM;
                    for (int dg = -2; dg <= 2; dg++) {
                        int gg = g + dg;
                        if (gg < 0 || gg >= filtered[rr].length) continue;
                        float v = filtered[rr][gg];
                        if (!Float.isFinite(v)) continue;
                        double y = dg * velocity.gateSpacing;
                        double vv = unwrap(v, centre, period);
                        sxx += x * x; sxy += x * y; sx += x;
                        syy += y * y; sy += y;
                        sxv += x * vv; syv += y * vv; sv += vv;
                        cnt++;
                    }
                }
                if (cnt < 6) continue;
                double shear = planeSlopeX(cnt, sx, sy, sxx, sxy, syy, sv, sxv, syv);
                if (!Double.isFinite(shear)) continue;
                double nrot = shear / referenceShear(rangeM);
                if (!Double.isFinite(nrot)) continue;
                double clamped = Math.max(-5.0, Math.min(5.0, nrot));
                int code = 1 + (int) Math.round((clamped + 5.0) / 10.0 * 254.0);
                row[g] = (char) Math.max(1, Math.min(255, code));
            }
        });
        return out;
    }

    private static float velocityMs(RadarSweep s, int r, int g) {
        float v = s.value(r, g);
        if (!Float.isFinite(v) || v == RadarSweep.RANGE_FOLDED) return Float.NaN;
        return v * (float) KT_TO_MS;
    }

    private static double unwrap(double v, double centre, double period) {
        return v + period * Math.round((centre - v) / period);
    }

    private static int neighbourRadial(int[] order, int k, int n) {
        if (n == 0) return -1;
        int wrapped = ((k % n) + n) % n;
        return order[wrapped];
    }

    private static double azDiff(double a, double b) {
        double d = (a - b) % 360.0;
        if (d > 180) d -= 360;
        if (d < -180) d += 360;
        return d;
    }

    private static double medianAzimuthStep(float[] azimuth, int[] order) {
        int n = azimuth.length;
        if (n < 2) return 1.0;
        double[] steps = new double[n];
        for (int i = 0; i < n; i++) {
            double a = azimuth[order[i]];
            double b = azimuth[order[(i + 1) % n]];
            double d = azDiff(b, a);
            if (d < 0) d = -d;
            steps[i] = d;
        }
        Arrays.sort(steps);
        double m = steps[n / 2];
        return m > 0 ? m : 1.0;
    }

    private static double periodOf(RadarSweep s) {
        if (s.nyquist > 0 && Double.isFinite(s.nyquist)) return 2 * s.nyquist;
        double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY;
        int count = 0;
        if (s.lut != null) {
            for (float f : s.lut) {
                if (!Float.isFinite(f) || f == RadarSweep.RANGE_FOLDED) continue;
                double v = f * KT_TO_MS;
                min = Math.min(min, v);
                max = Math.max(max, v);
                count++;
            }
        }
        if (count < 2 || !(max > min)) return 0;
        return (max - min) + (max - min) / (count - 1);
    }

    private static double planeSlopeX(int cnt, double sx, double sy, double sxx, double sxy, double syy,
                                      double sv, double sxv, double syv) {

        double a11 = cnt, a12 = sx, a13 = sy;
        double a21 = sx, a22 = sxx, a23 = sxy;
        double a31 = sy, a32 = sxy, a33 = syy;
        double det = a11 * (a22 * a33 - a23 * a32) - a12 * (a21 * a33 - a23 * a31) + a13 * (a21 * a32 - a22 * a31);
        if (Math.abs(det) < 1e-30) return Double.NaN;

        double detB = a11 * (sxv * a33 - a23 * syv) - sv * (a21 * a33 - a23 * a31) + a13 * (a21 * syv - sxv * a31);
        return detB / det;
    }
}
