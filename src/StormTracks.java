import java.time.Instant;
import java.util.*;

final class StormTracks {

    static final class Cell {
        final String id;
        final double lat, lon;
        List<double[]> past = List.of();
        List<double[]> forecast = List.of();
        List<double[]> pastMarks = List.of();
        List<double[]> forecastMarks = List.of();
        boolean mesocyclone;
        double hailSizeIn = Double.NaN;
        int hailPoh = -999, hailPosh = -999;

        Cell(String id, double lat, double lon) { this.id = id; this.lat = lat; this.lon = lon; }

        String classification() {
            if (mesocyclone && !Double.isNaN(hailSizeIn)) return "Mesocyclone · Hail";
            if (mesocyclone) return "Mesocyclone";
            if (!Double.isNaN(hailSizeIn)) return "Hail";
            return "General";
        }
    }

    static final class Hail {
        final double lat, lon, sizeIn;
        final int poh, posh;

        Hail(double lat, double lon, int poh, int posh, double sizeIn) {
            this.lat = lat; this.lon = lon; this.poh = poh; this.posh = posh; this.sizeIn = sizeIn;
        }
    }

    final double latitude, longitude;
    final Instant time;
    final List<Cell> cells;

    private StormTracks(double latitude, double longitude, Instant time, List<Cell> cells) {
        this.latitude = latitude; this.longitude = longitude; this.time = time; this.cells = cells;
    }

    static StormTracks from(Level3Product p) {
        List<Cell> cells = new ArrayList<>();
        Cell current = null;
        for (Map<String, Object> sym : p.symbols) {
            Object code = sym.get("packet");
            if (!(code instanceof Number)) continue;
            switch (((Number) code).intValue()) {
                case 15 -> {
                    if (sym.get("cells") instanceof List<?> list) {
                        for (Object o : list) {
                            if (!(o instanceof Map<?, ?> c)) continue;
                            double[] ll = latLon(p.latitude, p.longitude, num(c.get("x")), num(c.get("y")));
                            current = new Cell(String.valueOf(c.get("id")), ll[0], ll[1]);
                            cells.add(current);
                        }
                    }
                }
                case 23 -> { if (current != null) fill(current, sym, p, true); }
                case 24 -> { if (current != null) fill(current, sym, p, false); }
                default -> { }
            }
        }
        return new StormTracks(p.latitude, p.longitude, p.volumeTime, cells);
    }

    private static void fill(Cell cell, Map<String, Object> sym, Level3Product p, boolean past) {
        List<double[]> line = List.of(), marks = new ArrayList<>();
        if (sym.get("packets") instanceof List<?> list) {
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> n)) continue;
                int code = n.get("packet") instanceof Number num ? num.intValue() : -1;
                if (code == 6 && n.get("points") instanceof List<?> pts) {
                    line = convert(p, pts);
                } else if (code == 2 && n.get("x") instanceof Number) {
                    marks.add(latLon(p.latitude, p.longitude, num(n.get("x")), num(n.get("y"))));
                }
            }
        }
        if (past) { cell.past = line; cell.pastMarks = marks; }
        else { cell.forecast = line; cell.forecastMarks = marks; }
    }

    private static List<double[]> convert(Level3Product p, List<?> pts) {
        List<double[]> out = new ArrayList<>(pts.size());
        for (Object o : pts) {
            if (o instanceof double[] d && d.length >= 2) out.add(latLon(p.latitude, p.longitude, d[0], d[1]));
        }
        return out;
    }

    static List<double[]> mesoPoints(Level3Product p) {
        List<double[]> out = new ArrayList<>();
        for (Map<String, Object> sym : p.symbols) {
            if (!(sym.get("packet") instanceof Number code) || code.intValue() != 20) continue;
            if (!(sym.get("features") instanceof List<?> list)) continue;
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> f)) continue;
                int kind = f.get("kind") instanceof Number n ? n.intValue() : -1;
                if (kind == 1 || kind == 3 || kind >= 9 && kind <= 11)
                    out.add(latLon(p.latitude, p.longitude, num(f.get("x")), num(f.get("y"))));
            }
        }
        return out;
    }

    static List<Hail> hailEntries(Level3Product p) {
        List<Hail> out = new ArrayList<>();
        for (Map<String, Object> sym : p.symbols) {
            if (!(sym.get("packet") instanceof Number code) || code.intValue() != 19) continue;
            if (!(sym.get("hail") instanceof List<?> list)) continue;
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> h)) continue;
                double[] ll = latLon(p.latitude, p.longitude, num(h.get("x")), num(h.get("y")));
                int poh = h.get("poh") instanceof Number n ? n.intValue() : -999;
                int posh = h.get("posh") instanceof Number n ? n.intValue() : -999;
                double raw = num(h.get("maxSize"));
                out.add(new Hail(ll[0], ll[1], poh, posh, raw > 4 ? raw / 100.0 : raw));
            }
        }
        return out;
    }

    static List<double[]> tvsPoints(Level3Product p) {
        List<double[]> out = new ArrayList<>();
        for (Map<String, Object> sym : p.symbols) {
            if (!(sym.get("packet") instanceof Number code) || code.intValue() != 20) continue;
            if (!(sym.get("features") instanceof List<?> list)) continue;
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> f)) continue;
                out.add(latLon(p.latitude, p.longitude, num(f.get("x")), num(f.get("y"))));
            }
        }
        return out;
    }

    void associate(List<double[]> meso, List<Hail> hail) {
        for (Cell cell : cells) {
            for (double[] m : meso) {
                if (distanceKm(cell.lat, cell.lon, m[0], m[1]) <= 20) { cell.mesocyclone = true; break; }
            }
            Hail best = null;
            double bestDist = 20;
            for (Hail h : hail) {
                double d = distanceKm(cell.lat, cell.lon, h.lat, h.lon);
                if (d < bestDist) { bestDist = d; best = h; }
            }
            if (best != null && (best.poh > 0 || best.posh > 0 || best.sizeIn > 0)) {
                cell.hailSizeIn = best.sizeIn; cell.hailPoh = best.poh; cell.hailPosh = best.posh;
            }
        }
    }

    static double distanceKm(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1), dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 6371.0 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    static double[] bearingRange(double lat1, double lon1, double lat2, double lon2) {
        double dLon = Math.toRadians(lon2 - lon1);
        double y = Math.sin(dLon) * Math.cos(Math.toRadians(lat2));
        double x = Math.cos(Math.toRadians(lat1)) * Math.sin(Math.toRadians(lat2))
                - Math.sin(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.cos(dLon);
        double bearing = (Math.toDegrees(Math.atan2(y, x)) + 360) % 360;
        return new double[]{bearing, distanceKm(lat1, lon1, lat2, lon2)};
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
}
