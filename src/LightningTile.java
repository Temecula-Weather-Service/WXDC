import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;

final class LightningTile {
    final Instant day;
    final double lon;
    final double lat;
    final int count;

    LightningTile(Instant day, double lon, double lat, int count) {
        this.day = day; this.lon = lon; this.lat = lat; this.count = count;
    }

    static LightningTile parse(String line) {
        String[] p = line.split(",", -1);
        if (p.length < 4) return null;
        try {
            LocalDate d = LocalDate.parse(p[0], java.time.format.DateTimeFormatter.BASIC_ISO_DATE);
            Instant day = d.atStartOfDay(ZoneOffset.UTC).toInstant();
            double lon = Double.parseDouble(p[1]);
            double lat = Double.parseDouble(p[2]);
            int count = Integer.parseInt(p[3]);
            return new LightningTile(day, lon, lat, count);
        } catch (Exception ignored) {
            return null;
        }
    }

    double distanceKm(double latDeg, double lonDeg) {
        double dLat = Math.toRadians(latDeg - lat), dLon = Math.toRadians(lonDeg - lon);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat)) * Math.cos(Math.toRadians(latDeg))
                * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 6371.0 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
    }

    static List<LightningTile> loadForDate(byte[] csv, Instant targetDay) throws Exception {
        List<LightningTile> out = new ArrayList<>();
        byte[] data = csv;
        if (data.length > 2 && data[0] == 0x1f && data[1] == (byte) 0x8b) {
            data = Compression.gunzip(csv);
        }
        String text = new String(data, java.nio.charset.StandardCharsets.US_ASCII);
        for (String line : text.split("\n")) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            LightningTile t = parse(line);
            if (t != null && t.day.equals(targetDay)) out.add(t);
        }
        return out;
    }
}
