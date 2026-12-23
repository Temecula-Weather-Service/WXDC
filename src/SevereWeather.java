import java.time.Instant;
import java.util.*;

final class SevereWeather {

    static final class Tvs {
        final double lat, lon;
        final int strength;
        Tvs(double lat, double lon, int strength) { this.lat = lat; this.lon = lon; this.strength = strength; }
    }

    static final class Meso {
        final double lat, lon;
        final int kind;
        final int attr;
        Meso(double lat, double lon, int kind, int attr) {
            this.lat = lat; this.lon = lon; this.kind = kind; this.attr = attr;
        }
    }

    static final class Hail {
        final double lat, lon;
        final double sizeIn;
        final int poh, posh;
        Hail(double lat, double lon, double sizeIn, int poh, int posh) {
            this.lat = lat; this.lon = lon; this.sizeIn = sizeIn; this.poh = poh; this.posh = posh;
        }
    }

    final Instant time;
    final List<Tvs> tvs;
    final List<Meso> meso;
    final List<Hail> hail;

    SevereWeather(Instant time, List<Tvs> tvs, List<Meso> meso, List<Hail> hail) {
        this.time = time; this.tvs = tvs; this.meso = meso; this.hail = hail;
    }

    static SevereWeather from(Level3Product p) {
        List<Tvs> tvs = new ArrayList<>();
        List<Meso> meso = new ArrayList<>();
        List<Hail> hail = new ArrayList<>();
        for (Map<String, Object> sym : p.symbols) {
            if (!(sym.get("packet") instanceof Number code)) continue;
            int c = code.intValue();
            if (c == 20) {
                if (!(sym.get("features") instanceof List<?> list)) continue;
                for (Object o : list) {
                    if (!(o instanceof Map<?, ?> f)) continue;
                    int kind = f.get("kind") instanceof Number k ? k.intValue() : -1;
                    int attr = f.get("attribute") instanceof Number a ? a.intValue() : 0;

                    double eastKm = num(f.get("x"));
                    double northKm = num(f.get("y"));
                    double[] ll = latLon(p.latitude, p.longitude, eastKm, northKm);
                    if (!validLatLon(ll[0], ll[1])) continue;
                    if (p.code == 61) {
                        int strength = f.get("attribute") instanceof Number a ? a.intValue() : 1;
                        tvs.add(new Tvs(ll[0], ll[1], strength));
                    } else if (p.code == 141) {

                        meso.add(new Meso(ll[0], ll[1], kind, attr));
                    }
                }
            } else if (c == 19) {
                if (!(sym.get("hail") instanceof List<?> list)) continue;
                for (Object o : list) {
                    if (!(o instanceof Map<?, ?> h)) continue;
                    double[] ll = latLon(p.latitude, p.longitude,
                            num(h.get("x")), num(h.get("y")));
                    if (!validLatLon(ll[0], ll[1])) continue;
                    int poh = h.get("poh") instanceof Number n ? n.intValue() : -999;
                    int posh = h.get("posh") instanceof Number n ? n.intValue() : -999;
                    double raw = num(h.get("maxSize"));
                    double size = raw > 4 ? raw / 100.0 : raw;
                    if (size > 0) hail.add(new Hail(ll[0], ll[1], size, poh, posh));
                }
            }
        }
        return new SevereWeather(p.volumeTime, tvs, meso, hail);
    }

    static void log(Level3Product p, SevereWeather sw) {
        System.out.println("[WXDC severe] " + p.source + " code=" + p.code + " awips=" + p.awipsId
                + " radar=" + String.format(Locale.ROOT, "%.3f,%.3f", p.latitude, p.longitude)
                + " tvs=" + sw.tvs.size() + " hail=" + sw.hail.size()
                + " time=" + p.volumeTime);
        for (int i = 0; i < Math.min(2, sw.tvs.size()); i++) {
            Tvs t = sw.tvs.get(i);
            System.out.println("[WXDC severe point] tvs[" + i + "] lat="
                    + String.format(Locale.ROOT, "%.5f", t.lat) + " lon="
                    + String.format(Locale.ROOT, "%.5f", t.lon) + " strength=" + t.strength);
        }
    }

    private static boolean validLatLon(double lat, double lon) {
        return Double.isFinite(lat) && Double.isFinite(lon)
                && lat >= -90 && lat <= 90 && lon >= -180 && lon <= 180;
    }

    private static double num(Object o) { return o instanceof Number n ? n.doubleValue() : 0; }

    static double[] latLon(double latDeg, double lonDeg, double eastKm, double northKm) {
        double dist = Math.hypot(eastKm, northKm) / 6371.0;
        double bearing = Math.atan2(eastKm, northKm);
        double lat0 = Math.toRadians(latDeg), lon0 = Math.toRadians(lonDeg);
        double sinLat = Math.sin(lat0) * Math.cos(dist) + Math.cos(lat0) * Math.sin(dist) * Math.cos(bearing);
        double lat = Math.asin(Math.max(-1, Math.min(1, sinLat)));
        double lon = lon0 + Math.atan2(Math.sin(bearing) * Math.sin(dist) * Math.cos(lat0),
                Math.cos(dist) - Math.sin(lat0) * Math.sin(lat));
        return new double[]{Math.toDegrees(lat), Math.toDegrees(lon)};
    }

    static double distanceKm(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1), dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 6371.0 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }
}
