import java.util.ArrayList;
import java.util.List;

public class SoundingParams {

    private static final double RD = 287.04749097718457;
    private static final double RV = 461.52311572606084;
    private static final double CP = 1004.6662184201462;
    private static final double CPV = 1860.078011865639;
    private static final double CL = 4219.4;
    private static final double LV = 2500840.0;
    private static final double T0 = 273.16;
    private static final double ES0 = 6.112;
    private static final double EPS = 0.6219569100577033;
    private static final double KAPPA = 2.0 / 7.0;
    private static final double G = 9.80665;
    private static final double MS = 0.514444444;
    private static final double NA = Double.NaN;

    public static class Parcel {
        public double startP, startT, startTd;
        public double cape = 0, cin = 0, cape3 = 0;
        public double lclP = NA, lclH = NA, lfcP = NA, lfcH = NA, elP = NA, elH = NA;
        public double li = NA;

        public final List<double[]> trace = new ArrayList<>();
    }

    private final double[] tp, th, tt, ttd;
    private final double[] wh, wu, wv, wp;
    private final double sfcH, topP;

    public final Parcel sb, ml, mu;

    public double pw = NA, kIndex = NA, totalTotals = NA, showalter = NA, sweat = NA;
    public double lr03 = NA, lr36 = NA, lr75 = NA;
    public double frzH = NA, wbzH = NA, dcape = NA, meanMixr = NA, criticalAngle = NA;
    public double shear01 = NA, shear03 = NA, shear06 = NA, ebwd = NA;
    public double srh01 = NA, srh03 = NA, esrh = NA;
    public double effBase = NA, effTop = NA;
    public double[] rm, lm, meanWind;
    public final boolean southern;
    public double stpFixed = NA, stpEff = NA, scp = NA, ship = NA;
    public double ehi01 = NA, ehi03 = NA, brn = NA;

    public SoundingParams(SoundingData data) {
        List<double[]> thermo = new ArrayList<>();
        List<double[]> wind = new ArrayList<>();
        double ground = NA;

        for (SoundingData.Level l : data.levels) {
            if (fin(l.pressure) && fin(l.height) && fin(l.temperature) && fin(l.dewpoint)) {

                if (thermo.isEmpty()) {
                    ground = l.height;
                    thermo.add(new double[]{l.pressure, l.height, l.temperature, l.dewpoint});
                } else {
                    double[] last = thermo.get(thermo.size() - 1);
                    if (l.pressure < last[0] && l.height > last[1]) {
                        thermo.add(new double[]{l.pressure, l.height, l.temperature, l.dewpoint});
                    }
                }
            }
            if (fin(ground) && fin(l.pressure) && fin(l.height) && fin(l.windDirection)
                    && fin(l.windSpeed) && l.windSpeed >= 0) {
                if (!wind.isEmpty()) {
                    double[] last = wind.get(wind.size() - 1);
                    if (l.height - ground <= last[0] || l.pressure >= last[3]) continue;
                }
                double r = Math.toRadians(l.windDirection);
                wind.add(new double[]{l.height - ground,
                        -l.windSpeed * Math.sin(r), -l.windSpeed * Math.cos(r), l.pressure});
            }
        }
        if (thermo.size() < 3) {
            throw new IllegalArgumentException("Not enough temperature/dewpoint levels to analyse.");
        }

        int n = thermo.size();
        tp = new double[n]; th = new double[n]; tt = new double[n]; ttd = new double[n];
        sfcH = ground;
        for (int i = 0; i < n; i++) {
            double[] d = thermo.get(i);
            tp[i] = d[0]; th[i] = d[1] - ground; tt[i] = d[2]; ttd[i] = d[3];
        }
        topP = tp[n - 1];

        wh = new double[wind.size()]; wu = new double[wind.size()];
        wv = new double[wind.size()]; wp = new double[wind.size()];
        for (int i = 0; i < wind.size(); i++) {
            wh[i] = wind.get(i)[0]; wu[i] = wind.get(i)[1];
            wv[i] = wind.get(i)[2]; wp[i] = wind.get(i)[3];
        }
        southern = data.latitude < 0;

        sb = liftLevel(0);
        ml = mixedLayer();
        mu = mostUnstable();

        thermodynamics();
        kinematics();
        composites();
    }

    private Parcel liftLevel(int i) {
        int n = tp.length - i;
        double[] p = new double[n], t = new double[n], td = new double[n];
        System.arraycopy(tp, i, p, 0, n);
        System.arraycopy(tt, i, t, 0, n);
        System.arraycopy(ttd, i, td, 0, n);
        return analyse(p, t, td);
    }

    private double layerTheta(double p) {
        double[] v = new double[tp.length];
        for (int i = 0; i < tp.length; i++) v[i] = theta(tt[i], tp[i]);
        return interp(p, v);
    }

    private double layerMixr(double p) {
        double[] v = new double[tp.length];
        for (int i = 0; i < tp.length; i++) v[i] = mixr(ttd[i], tp[i]);
        return interp(p, v);
    }

    private Parcel mixedLayer() {
        double p0 = tp[0], top = Math.max(topP, p0 - 100);
        List<Double> layer = new ArrayList<>();
        for (double p : tp) if (p >= top) layer.add(p);
        if (layer.get(layer.size() - 1) > top) layer.add(top);

        double sumTheta = 0, sumW = 0;
        for (int i = 1; i < layer.size(); i++) {
            double a = layer.get(i - 1), b = layer.get(i);
            sumTheta += 0.5 * (layerTheta(a) + layerTheta(b)) * (a - b);
            sumW += 0.5 * (layerMixr(a) + layerMixr(b)) * (a - b);
        }
        double depth = p0 - layer.get(layer.size() - 1);
        double w = sumW / depth;
        meanMixr = w;
        double t = (sumTheta / depth) * Math.pow(p0 / 1000.0, KAPPA) - 273.15;
        double td = dewFromE(p0 * (w / 1000.0) / (EPS + w / 1000.0));

        List<double[]> prof = new ArrayList<>();
        prof.add(new double[]{p0, t, td});
        for (int i = 0; i < tp.length; i++) {
            if (tp[i] < p0 - 100) prof.add(new double[]{tp[i], tt[i], ttd[i]});
        }
        double[] pp = new double[prof.size()], ta = new double[prof.size()], da = new double[prof.size()];
        for (int i = 0; i < pp.length; i++) {
            pp[i] = prof.get(i)[0]; ta[i] = prof.get(i)[1]; da[i] = prof.get(i)[2];
        }
        return analyse(pp, ta, da);
    }

    private Parcel mostUnstable() {
        double bound = tp[0] - 300;
        int top = 0;
        for (int i = 1; i < tp.length; i++) {
            if (Math.abs(tp[i] - bound) < Math.abs(tp[top] - bound)) top = i;
        }
        int best = 0;
        for (int i = 1; i <= top; i++) {
            if (thetaE(tp[i], tt[i], ttd[i]) > thetaE(tp[best], tt[best], ttd[best])) best = i;
        }
        return liftLevel(best);
    }

    private Parcel analyse(double[] p, double[] t, double[] td) {
        Parcel out = new Parcel();
        double p0 = p[0], t0k = t[0] + 273.15;
        out.startP = p0; out.startT = t[0]; out.startTd = td[0];

        double[] lcl = lclPoint(p0, t[0], td[0]);
        double lclP = lcl[0], lclT = lcl[1];
        out.lclP = lclP;
        out.lclH = lclP >= topP ? hAt(lclP) : NA;

        List<Double> levels = new ArrayList<>();
        for (double v : p) if (v >= lclP) levels.add(v);
        levels.add(lclP);
        for (double v : p) if (v < lclP) levels.add(v);
        int n = levels.size();
        int lclIndex = 0;
        while (levels.get(lclIndex) != lclP) lclIndex++;

        double[] pp = new double[n], env = new double[n], envTd = new double[n], par = new double[n];
        for (int i = 0, k = 0; i < n; i++) {
            pp[i] = levels.get(i);
            if (i == lclIndex) {
                env[i] = linear(lclP, p, t);
                envTd[i] = linear(lclP, p, td);
            } else {
                env[i] = t[k]; envTd[i] = td[k]; k++;
            }
        }

        double base = t0k * Math.pow(lclP / p0, KAPPA);
        double moistT = base, moistP = lclP;
        for (int i = 0; i < n; i++) {
            if (i < lclIndex) {
                par[i] = t0k * Math.pow(pp[i] / p0, KAPPA);
            } else if (i == lclIndex) {
                par[i] = lclT + 273.15;
            } else {
                moistT = moist(moistT, moistP, pp[i]);
                moistP = pp[i];
                par[i] = moistT;
            }
        }

        out.li = pp[n - 1] <= 500 && p0 >= 500
                ? linear(500, pp, env) - (linear(500, pp, par) - 273.15) : NA;

        double w0 = mixr(td[0], p0);
        double[] ev = new double[n], pv = new double[n];
        for (int i = 0; i < n; i++) {
            ev[i] = tv(env[i], mixr(envTd[i], pp[i]));
            pv[i] = tv(par[i] - 273.15, pp[i] > lclP ? w0 : mixr(par[i] - 273.15, pp[i]));
        }

        double lfcP = NA;
        double[] lclForLfc = lclPoint(p0, pv[0] - 273.15, envTd[0]);
        List<Double> up = crossings(pp, pv, ev, close(pv[0], ev[0]) ? 1 : 0, +1);
        if (up.isEmpty()) {
            for (int i = 0; i < n; i++) {
                if (pp[i] < lclForLfc[0] && pv[i] > ev[i] && !close(pv[i], ev[i])) {
                    lfcP = lclForLfc[0];
                    break;
                }
            }
        } else {
            for (double x : up) {
                if (x < lclForLfc[0]) { lfcP = x; break; }
            }
            if (!fin(lfcP)) {
                List<Double> down = crossings(pp, pv, ev, 1, -1);
                boolean elBelowLcl = !down.isEmpty()
                        && down.stream().mapToDouble(v -> v).min().getAsDouble() > lclForLfc[0];
                if (!elBelowLcl) lfcP = lclForLfc[0];
            }
        }

        double elP = NA;
        if (pv[n - 1] <= ev[n - 1]) {
            List<Double> down = crossings(pp, pv, ev, 1, -1);
            double[] lclForEl = lclPoint(p0, ev[0] - 273.15, envTd[0]);
            if (!down.isEmpty() && down.get(down.size() - 1) < lclForEl[0]) {
                elP = down.get(down.size() - 1);
            }
        }

        for (double q = p0; q >= topP; q -= 2) out.trace.add(new double[]{q, 0});
        double mt = base, mp = lclP;
        for (double[] point : out.trace) {
            double q = point[0];
            if (q >= lclP) {
                point[1] = t0k * Math.pow(q / p0, KAPPA) - 273.15;
            } else {
                mt = moist(mt, mp, q);
                mp = q;
                point[1] = mt - 273.15;
            }
        }

        if (!fin(lfcP)) return out;

        double[] y = new double[n];
        for (int i = 0; i < n; i++) y[i] = pv[i] - ev[i];
        List<double[]> pts = new ArrayList<>();
        for (int i = 0; i < n; i++) pts.add(new double[]{pp[i], y[i]});
        for (double x : crossings(pp, y, new double[n], 1, 0)) pts.add(new double[]{x, 0});
        pts.sort((a, b) -> Double.compare(b[0], a[0]));
        for (int i = pts.size() - 1; i > 0; i--) {
            if (pts.get(i - 1)[0] - pts.get(i)[0] <= 1e-6) pts.remove(i);
        }

        double top = fin(elP) ? elP : pp[n - 1];
        double h3 = pAt(Math.min(3000, th[th.length - 1]));
        out.cape = area(pts, lfcP, top);
        out.cape3 = Math.max(0, area(pts, lfcP, Math.max(top, h3)));
        out.cin = Math.min(0, area(pts, p0 + 1, lfcP));
        out.lfcP = lfcP; out.lfcH = hAt(lfcP);
        if (fin(elP)) { out.elP = elP; out.elH = hAt(elP); }
        return out;
    }

    private static double area(List<double[]> pts, double from, double to) {
        double sum = 0;
        double[] prev = null;
        for (double[] q : pts) {
            if ((q[0] <= from || close(q[0], from)) && (q[0] >= to || close(q[0], to))) {
                if (prev != null) sum += 0.5 * (q[1] + prev[1]) * Math.log(prev[0] / q[0]);
                prev = q;
            }
        }
        return RD * sum;
    }

    private static List<Double> crossings(double[] p, double[] a, double[] b, int from, int direction) {
        List<Double> out = new ArrayList<>();
        for (int i = from; i + 1 < p.length; i++) {
            double d0 = a[i] - b[i], d1 = a[i + 1] - b[i + 1];
            double s0 = Math.signum(d0), s1 = Math.signum(d1);
            if (s0 == s1 || (direction != 0 && s1 != direction)) continue;
            double x0 = Math.log(p[i]), x1 = Math.log(p[i + 1]);
            double x = Math.exp((d1 * x0 - d0 * x1) / (d1 - d0));
            if (out.isEmpty() || out.get(out.size() - 1) != x) out.add(x);
        }
        return out;
    }

    private static boolean close(double a, double b) {
        return Math.abs(a - b) <= 1e-8 + 1e-5 * Math.abs(b);
    }

    private static double[] lclPoint(double p, double t, double td) {
        double tk = t + 273.15, tdk = td + 273.15;
        double w = mixr(td, p) / 1000.0, q = w / (1 + w);
        double cp = CP + q * (CPV - CP);
        double r = (1 - q) * RD + q * RV;
        double ratio = cp / r;
        double diff = CL - CPV;
        double a = ratio + diff / RV;
        double b = -(LV + diff * T0) / (RV * tk);
        double c = b / a;
        double rh = Math.min(1, es(tdk - 273.15) / es(tk - 273.15));
        double arg = Math.pow(rh, 1 / a) * c * Math.exp(c);

        double x = Math.min(c, -1.000001);
        for (int i = 0; i < 100; i++) {
            double e = Math.exp(x);
            double step = (x * e - arg) / (e * (x + 1));
            x -= step;
            if (Math.abs(step) < 1e-12) break;
        }
        double tl = c / x * tk;
        return new double[]{Math.min(p, p * Math.pow(tl / tk, ratio)), Math.min(t, tl - 273.15)};
    }

    private static double moist(double tk, double p1, double p2) {
        int steps = Math.max(1, (int) Math.ceil(Math.abs(p2 - p1) / 5.0));
        double h = (p2 - p1) / steps, p = p1;
        for (int i = 0; i < steps; i++) {
            double k1 = slope(tk, p);
            double k2 = slope(tk + h * k1 / 2, p + h / 2);
            double k3 = slope(tk + h * k2 / 2, p + h / 2);
            double k4 = slope(tk + h * k3, p + h);
            tk += h * (k1 + 2 * k2 + 2 * k3 + k4) / 6;
            p += h;
        }
        return tk;
    }

    private static double slope(double tk, double p) {
        double r = mixr(tk - 273.15, p) / 1000.0;
        return (RD * tk + LV * r) / (p * (CP + LV * LV * r * EPS / (RD * tk * tk)));
    }

    private void thermodynamics() {

        double water = 0;
        for (int i = 1; i < tp.length; i++) {
            water += 0.5 * (mixr(ttd[i - 1], tp[i - 1]) + mixr(ttd[i], tp[i])) / 1000.0
                    * (tp[i - 1] - tp[i]) * 100.0;
        }
        pw = water / G;

        if (has(850) && has(500) && has(700)) {
            double t850 = linear(850, tp, tt), td850 = linear(850, tp, ttd);
            double t700 = linear(700, tp, tt), td700 = linear(700, tp, ttd);
            double t500 = linear(500, tp, tt);
            kIndex = t850 - t500 + td850 - (t700 - td700);
            totalTotals = t850 + td850 - 2 * t500;
            double[] l = lclPoint(850, t850, td850);
            double dryAtLcl = (t850 + 273.15) * Math.pow(l[0] / 850.0, KAPPA);
            double parcel500 = l[0] > 500 ? moist(dryAtLcl, l[0], 500)
                    : (t850 + 273.15) * Math.pow(500.0 / 850.0, KAPPA);
            showalter = t500 - (parcel500 - 273.15);

            if (wp.length > 1 && wp[0] >= 850 && wp[wp.length - 1] <= 500) {
                double[] w850 = windAtP(850, false), w500 = windAtP(500, false);
                double d8 = dir(w850), d5 = dir(w500), f8 = mag(w850), f5 = mag(w500);
                double turn = 0;
                if (d8 >= 130 && d8 <= 250 && d5 >= 210 && d5 <= 310 && d5 > d8
                        && f8 >= 15 && f5 >= 15) {
                    turn = 125 * (Math.sin(Math.toRadians(d5 - d8)) + 0.2);
                }
                sweat = 12 * Math.max(0, td850) + 20 * Math.max(0, totalTotals - 49)
                        + 2 * f8 + f5 + turn;
            }
            lr75 = (tAt(700) - tAt(500)) / ((hAt(500) - hAt(700)) / 1000.0);
        }

        double top = th[th.length - 1];
        if (top >= 3000) lr03 = (tt[0] - tAt(pAt(3000))) / 3.0;
        if (top >= 6000) lr36 = (tAt(pAt(3000)) - tAt(pAt(6000))) / 3.0;

        for (double h = 0; h <= top; h += 10) {
            double p = pAt(h);
            if (!fin(frzH) && tAt(p) <= 0) frzH = h;
            if (!fin(wbzH) && wetBulb(p, tAt(p), tdAt(p)) <= 0) wbzH = h;
            if (fin(frzH) && fin(wbzH)) break;
        }

        dcape = downdraft();
    }

    private double downdraft() {
        if (!has(700) || !has(500)) return NA;
        List<Double> layer = new ArrayList<>();
        layer.add(700.0);
        for (double p : tp) if (p < 700 && p > 500) layer.add(p);
        layer.add(500.0);
        double source = 700, best = Double.MAX_VALUE;
        for (double p : layer) {
            double e = thetaE(p, tAt(p), tdAt(p));
            if (e < best) { best = e; source = p; }
        }
        double t = wetBulb(source, tAt(source), tdAt(source)) + 273.15;
        double from = source, total = 0, prevB = NA, prevP = NA;
        int start = 0;
        while (start + 1 < tp.length && tp[start + 1] >= source) start++;
        for (int i = start; i >= 0; i--) {
            t = moist(t, from, tp[i]);
            from = tp[i];
            double b = tv(tt[i], mixr(ttd[i], tp[i])) - tv(t - 273.15, mixr(t - 273.15, tp[i]));
            if (fin(prevB)) total += RD * 0.5 * (b + prevB) * Math.log(tp[i] / prevP);
            prevB = b; prevP = tp[i];
        }
        return total;
    }

    private static double wetBulb(double p, double t, double td) {
        double[] l = lclPoint(p, t, td);
        return moist(l[1] + 273.15, l[0], p) - 273.15;
    }

    private void kinematics() {
        shear01 = bulkShear(0, 1000);
        shear03 = bulkShear(0, 3000);
        shear06 = bulkShear(0, 6000);

        meanWind = meanWind(0, 6000);
        double[] low = meanWind(0, 500), high = meanWind(5500, 6000);
        if (meanWind != null && low != null && high != null) {
            double su = high[0] - low[0], sv = high[1] - low[1];
            double m = Math.hypot(su, sv);
            double d = 7.5 / MS;
            double ou = m > 0 ? d * sv / m : 0, ov = m > 0 ? -d * su / m : 0;
            rm = new double[]{meanWind[0] + ou, meanWind[1] + ov};
            lm = new double[]{meanWind[0] - ou, meanWind[1] - ov};
        }
        double[] storm = storm();
        srh01 = helicity(0, 1000, storm);
        srh03 = helicity(0, 3000, storm);

        if (storm != null && windAt(500) != null) {
            double[] w0 = {wu[0], wv[0]}, w500 = windAtP(windPressure(500), true);
            double su = w500[0] - w0[0], sv = w500[1] - w0[1];
            double iu = storm[0] - w0[0], iv = storm[1] - w0[1];
            double cos = (su * iu + sv * iv) / (Math.hypot(su, sv) * Math.hypot(iu, iv));
            criticalAngle = Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, cos))));
        }

        for (int i = 0; i < tp.length && tp[i] > tp[0] - 400; i++) {
            Parcel p = liftLevel(i);
            boolean ok = p.cape >= 100 && p.cin >= -250;
            if (ok) {
                if (!fin(effBase)) effBase = th[i];
                effTop = th[i];
            } else if (fin(effBase)) {
                break;
            }
        }
        if (fin(effBase)) {
            esrh = helicity(effBase, effTop, storm);
            if (fin(mu.elH)) {
                double depth = 0.5 * (mu.elH - effBase);
                if (depth > 0) ebwd = bulkShear(effBase, effBase + depth);
            }
        }
    }

    private double[] storm() {
        return southern ? lm : rm;
    }

    private double[] windAt(double h) {
        if (wh.length < 2 || !fin(h) || h < wh[0] - 1 || h > wh[wh.length - 1]) return null;
        int i = 1;
        while (i < wh.length - 1 && wh[i] < h) i++;
        double f = Math.max(0, (h - wh[i - 1]) / (wh[i] - wh[i - 1]));
        return new double[]{wu[i - 1] + f * (wu[i] - wu[i - 1]), wv[i - 1] + f * (wv[i] - wv[i - 1])};
    }

    private double windPressure(double h) {
        int i = 1;
        while (i < wh.length - 1 && wh[i] < h) i++;
        double f = Math.max(0, (h - wh[i - 1]) / (wh[i] - wh[i - 1]));
        return wp[i - 1] + f * (wp[i] - wp[i - 1]);
    }

    private double[] windAtP(double p, boolean logP) {
        int i = 1;
        while (i < wp.length - 1 && wp[i] > p) i++;
        double f = logP ? Math.log(wp[i - 1] / p) / Math.log(wp[i - 1] / wp[i])
                : (wp[i - 1] - p) / (wp[i - 1] - wp[i]);
        return new double[]{wu[i - 1] + f * (wu[i] - wu[i - 1]), wv[i - 1] + f * (wv[i] - wv[i - 1])};
    }

    private double bulkShear(double h1, double h2) {
        if (windAt(h1) == null || windAt(h2) == null) return NA;
        double[] a = windAtP(windPressure(h1), true), b = windAtP(windPressure(h2), true);
        return Math.hypot(b[0] - a[0], b[1] - a[1]);
    }

    private double[] meanWind(double h1, double h2) {
        if (windAt(h1) == null || windAt(h2) == null) return null;
        double bottom = windPressure(h1), top = windPressure(h2);
        List<Double> layer = new ArrayList<>();
        layer.add(bottom);
        for (double p : wp) if (p < bottom && p > top) layer.add(p);
        layer.add(top);
        double u = 0, v = 0;
        for (int i = 1; i < layer.size(); i++) {
            double a = layer.get(i - 1), b = layer.get(i);
            double[] wa = windAtP(a, true), wb = windAtP(b, true);
            u += 0.5 * (wa[0] + wb[0]) * (a - b);
            v += 0.5 * (wa[1] + wb[1]) * (a - b);
        }
        double norm = bottom - top;
        return new double[]{u / norm, v / norm};
    }

    private double helicity(double h1, double h2, double[] c) {
        double[] prev = windAt(h1);
        if (c == null || prev == null || windAt(h2) == null) return NA;
        double sum = 0;
        for (int i = 0; i < wh.length; i++) {
            if (wh[i] <= h1 || wh[i] >= h2) continue;
            double[] w = {wu[i], wv[i]};
            sum += cross(prev, w, c);
            prev = w;
        }
        sum += cross(prev, windAt(h2), c);
        return sum * MS * MS;
    }

    private static double cross(double[] a, double[] b, double[] c) {
        return (b[0] - c[0]) * (a[1] - c[1]) - (a[0] - c[0]) * (b[1] - c[1]);
    }

    private void composites() {

        double sign = southern ? -1 : 1;

        if (fin(srh01) && fin(shear06) && fin(sb.lclH)) {
            double s = shear06 * MS;
            double shearTerm = s < 12.5 ? 0 : Math.min(s, 30) / 20.0;
            stpFixed = (sb.cape / 1500) * clamp((2000 - sb.lclH) / 1000)
                    * (sign * srh01 / 150) * shearTerm;
        }

        if (rm != null && fin(ml.lclH)) {
            if (!fin(effBase) || effBase > 0) {
                stpEff = 0;
            } else if (fin(esrh) && fin(ebwd)) {
                double s = ebwd * MS;
                double shearTerm = s < 12.5 ? 0 : Math.min(s, 30) / 20.0;
                stpEff = (ml.cape / 1500) * clamp((2000 - ml.lclH) / 1000)
                        * (sign * esrh / 150) * shearTerm * clamp((200 + ml.cin) / 150);
            }
        }

        if (rm != null) {
            if (!fin(esrh) || !fin(ebwd)) {
                scp = 0;
            } else {
                double s = ebwd * MS;
                double shearTerm = s < 10 ? 0 : Math.min(1, s / 20);
                scp = (mu.cape / 1000) * (sign * esrh / 50) * shearTerm;
            }
        }

        if (fin(shear06) && fin(lr75) && has(500)) {
            double s = Math.max(7, Math.min(27, shear06 * MS));
            double w = Math.max(11, Math.min(13.6, mixr(mu.startTd, mu.startP)));
            double t500 = Math.min(-5.5, tAt(500));
            ship = mu.cape * w * lr75 * -t500 * s / 42_000_000.0;
            if (mu.cape < 1300) ship *= mu.cape / 1300;
            if (lr75 < 5.8) ship *= Math.max(0, lr75) / 5.8;
            if (fin(frzH) && frzH < 2400) ship *= frzH / 2400;
        }

        if (fin(srh01)) ehi01 = sb.cape * sign * srh01 / 160000;
        if (fin(srh03)) ehi03 = sb.cape * sign * srh03 / 160000;

        double[] deep = meanWind(0, 6000), shallow = meanWind(0, 500);
        if (deep != null && shallow != null) {
            double du = (deep[0] - shallow[0]) * MS, dv = (deep[1] - shallow[1]) * MS;
            double k = 0.5 * (du * du + dv * dv);
            if (k > 0) brn = ml.cape / k;
        }
    }

    private boolean has(double p) { return p <= tp[0] && p >= topP; }

    private double interp(double p, double[] y) {
        int n = tp.length;
        if (p >= tp[0]) return y[0];
        if (p <= tp[n - 1]) return y[n - 1];
        int lo = 0, hi = n - 1;
        while (hi - lo > 1) {
            int mid = (lo + hi) / 2;
            if (tp[mid] >= p) lo = mid; else hi = mid;
        }
        double f = Math.log(tp[lo] / p) / Math.log(tp[lo] / tp[hi]);
        return y[lo] + f * (y[hi] - y[lo]);
    }

    private double tAt(double p) { return interp(p, tt); }
    private double tdAt(double p) { return interp(p, ttd); }
    private double hAt(double p) { return interp(p, th); }

    private double pAt(double h) {
        int i = 1;
        while (i < th.length - 1 && th[i] < h) i++;
        double f = (h - th[i - 1]) / (th[i] - th[i - 1]);
        return tp[i - 1] * Math.pow(tp[i] / tp[i - 1], f);
    }

    public double surfaceElevation() { return sfcH; }

    private static double linear(double x, double[] p, double[] y) {
        int i = 1;
        while (i < p.length - 1 && p[i] > x) i++;
        double f = (p[i - 1] - x) / (p[i - 1] - p[i]);
        return y[i - 1] + f * (y[i] - y[i - 1]);
    }

    private static double es(double t) {
        double tk = t + 273.15;
        double latent = LV - (CL - CPV) * (tk - T0);
        return ES0 * Math.pow(T0 / tk, (CL - CPV) / RV) * Math.exp((LV / T0 - latent / tk) / RV);
    }

    private static double dewFromE(double e) {
        double l = Math.log(e / ES0);
        return 243.5 * l / (17.67 - l);
    }

    private static double mixr(double td, double p) {
        double e = Math.min(es(td), 0.5 * p);
        return 1000 * EPS * e / (p - e);
    }

    private static double tv(double t, double w) {
        double r = w / 1000.0;
        return (t + 273.15) * (r + EPS) / (EPS * (1 + r));
    }

    private static double theta(double t, double p) {
        return (t + 273.15) * Math.pow(1000.0 / p, KAPPA);
    }

    private static double thetaE(double p, double t, double td) {
        double tk = t + 273.15, tdk = Math.min(td, t) + 273.15;
        double tlcl = 1.0 / (1.0 / (tdk - 56) + Math.log(tk / tdk) / 800.0) + 56;
        double r = mixr(td, p) / 1000.0;
        double e = es(td);
        double thl = tk * Math.pow(1000 / (p - e), KAPPA) * Math.pow(tk / tlcl, 0.28 * r);
        return thl * Math.exp((3036 / tlcl - 1.78) * r * (1 + 0.448 * r));
    }

    private static double clamp(double v) { return Math.max(0, Math.min(1, v)); }
    private static boolean fin(double v) { return Double.isFinite(v); }
    public static double mag(double[] w) { return Math.hypot(w[0], w[1]); }

    public static double dir(double[] w) {
        return (Math.toDegrees(Math.atan2(-w[0], -w[1])) + 360) % 360;
    }

    public String report(SoundingData d) {
        StringBuilder s = new StringBuilder();
        s.append("Station ").append(d.station).append('\n');
        s.append(d.datetime).append(" UTC\n");
        s.append(String.format("Surface %.0f hPa, %.0f m MSL%n", tp[0], sfcH));
        s.append("Heights are AGL\n");

        head(s, "PARCELS");
        s.append(String.format("%-12s%8s%8s%8s%n", "", "SB", "ML", "MU"));
        row(s, "CAPE J/kg", sb.cape, ml.cape, mu.cape);
        row(s, "CIN J/kg", sb.cin, ml.cin, mu.cin);
        row(s, "3CAPE J/kg", sb.cape3, ml.cape3, mu.cape3);
        row(s, "LCL m", sb.lclH, ml.lclH, mu.lclH);
        row(s, "LCL hPa", sb.lclP, ml.lclP, mu.lclP);
        row(s, "LFC m", sb.lfcH, ml.lfcH, mu.lfcH);
        row(s, "EL m", sb.elH, ml.elH, mu.elH);
        row(s, "LI C", sb.li, ml.li, mu.li);

        head(s, "COMPOSITES");
        one(s, "STP (fixed layer)", stpFixed, "%.1f", "");
        one(s, "STP (effective)", stpEff, "%.1f", "");
        one(s, "SCP", scp, "%.1f", "");
        one(s, "SHIP", ship, "%.1f", "");
        one(s, "EHI 0-1 km", ehi01, "%.1f", "");
        one(s, "EHI 0-3 km", ehi03, "%.1f", "");
        one(s, "BRN", brn, "%.0f", "");

        head(s, "WIND SHEAR / HELICITY");
        one(s, "Shear 0-1 km", shear01, "%.0f", "kt");
        one(s, "Shear 0-3 km", shear03, "%.0f", "kt");
        one(s, "Shear 0-6 km", shear06, "%.0f", "kt");
        one(s, "Eff. bulk shear", ebwd, "%.0f", "kt");
        one(s, "SRH 0-1 km", srh01, "%.0f", "m2/s2");
        one(s, "SRH 0-3 km", srh03, "%.0f", "m2/s2");
        one(s, "Eff. SRH", esrh, "%.0f", "m2/s2");
        s.append(String.format("%-19s%s%n", "Eff. inflow",
                fin(effBase) ? String.format("%.0f-%.0f m", effBase, effTop) : "none"));
        motion(s, "Bunkers right", rm);
        motion(s, "Bunkers left", lm);
        motion(s, "Mean wind 0-6", meanWind);

        head(s, "THERMODYNAMICS");
        one(s, "Precip. water", pw, "%.1f", "mm");
        one(s, "Mean mixing ratio", meanMixr, "%.1f", "g/kg");
        one(s, "Lapse rate 0-3 km", lr03, "%.1f", "C/km");
        one(s, "Lapse rate 3-6 km", lr36, "%.1f", "C/km");
        one(s, "Lapse rate 700-500", lr75, "%.1f", "C/km");
        one(s, "Freezing level", frzH, "%.0f", "m");
        one(s, "Wet-bulb zero", wbzH, "%.0f", "m");
        one(s, "DCAPE", dcape, "%.0f", "J/kg");
        one(s, "K index", kIndex, "%.0f", "");
        one(s, "Total totals", totalTotals, "%.0f", "");
        one(s, "Showalter", showalter, "%.1f", "");
        one(s, "SWEAT", sweat, "%.0f", "");
        one(s, "Critical angle", criticalAngle, "%.0f", "deg");
        s.append("\n-- = not enough data\n");
        return s.toString();
    }

    private static void head(StringBuilder s, String title) {
        s.append('\n').append(title).append('\n');
    }

    private static String num(double v, String format) {
        return fin(v) ? String.format(format, v + 0.0) : "--";
    }

    private static void row(StringBuilder s, String name, double a, double b, double c) {
        s.append(String.format("%-12s%8s%8s%8s%n", name,
                num(a, "%.0f"), num(b, "%.0f"), num(c, "%.0f")));
    }

    private static void one(StringBuilder s, String name, double v, String f, String unit) {
        s.append(String.format("%-19s%s %s%n", name, num(v, f), fin(v) ? unit : ""));
    }

    private static void motion(StringBuilder s, String name, double[] w) {
        s.append(String.format("%-19s%s%n", name,
                w == null ? "--" : String.format("%03.0f/%.0f kt", dir(w), mag(w))));
    }
}
