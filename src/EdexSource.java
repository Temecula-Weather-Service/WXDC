import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class EdexSource {

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    private static final DateTimeFormatter CATALOG_DAY = DateTimeFormatter.ofPattern("yyyy/MM/dd");

    private static final Path CACHE = Path.of(System.getProperty("user.home"), ".wxdc", "cache", "edex");

    private static Boolean reachable = null;

    private static final int RADAR_CACHE_MAX = 64;
    private static final Map<String, byte[]> RADAR_CACHE = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) {
            return size() > RADAR_CACHE_MAX;
        }
    };

    private static synchronized void putRadar(String url, byte[] data) {
        RADAR_CACHE.put(url, data);
    }

    private static synchronized byte[] getRadarCached(String url) {
        return RADAR_CACHE.get(url);
    }

    private EdexSource() {}

    public static final class Scan {
        final String url;
        final Instant time;
        Scan(String url, Instant time) { this.url = url; this.time = time; }
    }

    public static String base() {
        return "https://" + EdexManager.getServer();
    }

    private static String catalog(String dataset) {
        return base() + "/thredds/catalog/" + dataset + "/catalog.xml";
    }

    public static String fileServer(String dataset) {
        return base() + "/thredds/fileServer/" + dataset;
    }

    private static final Pattern KEY = Pattern.compile("<Key>([^<]+)</Key>");

    private static void log(String msg) {
        System.out.println("[EDEX] " + msg);
    }

    public static synchronized boolean testConnection() {
        if (reachable != null) return reachable;
        try {
            EdxThriftClient client = EdxThriftClient.fromServerString(EdexManager.getServer());
            reachable = client.reachable();
            log("connection test to " + EdexManager.getServer() + " (thrift) -> " + (reachable ? "reachable" : "unreachable"));
        } catch (Exception e) {
            reachable = false;
            log("connection test to " + base() + " -> unreachable: " + e.getMessage());
        }
        return reachable;
    }

    public static synchronized void resetConnection() {
        reachable = null;
        log("connection cache reset");
    }

    public static List<Scan> level2(String site, String productCode, double elevation, int count, Instant until) {
        if (!testConnection()) {
            log("level2(" + site + "): server unreachable, falling back to built-in source");
            return List.of();
        }
        if (until == null) until = Instant.now();
        int productId = EdxRadar.productId(productCode);
        if (productId < 0) {
            log("level2(" + site + "/" + productCode + "): no EDEX raw moment for this product, falling back");
            return List.of();
        }
        int want = Math.max(1, Math.min(count, 24));
        long now = until.toEpochMilli();
        long step = Math.max(10L * 60_000L, (long) want * 5L * 60_000L);
        long window = step;
        long maxWindow = 6L * 3600_000L;
        List<RadarDataRecord> records = null;
        Exception lastError = null;
        while (window <= maxWindow) {
            try {
                records = EdxRadar.fetch(site, productId, elevation,
                        Instant.ofEpochMilli(now - window), until);
                if (records != null && records.size() >= want) break;
            } catch (Exception e) {
                lastError = e;
                records = null;
            }
            window = Math.min(maxWindow, window + step);
        }
        if (records == null || records.isEmpty()) {

            int alt = -1;
            if (productCode != null && productCode.length() > 1) {
                char suffix = productCode.charAt(1);
                if (suffix == 'B') alt = 94;
                else if (suffix == 'G') alt = 99;
            }
            if (alt > 0) {
                try {
                    records = EdxRadar.fetch(site, alt, elevation,
                            Instant.ofEpochMilli(now - maxWindow), until);
                    if (records != null && !records.isEmpty()) {
                        log("level2(" + site + "/" + productCode + "): using classic product " + alt);
                        productId = alt;
                    }
                } catch (Exception e) {
                    lastError = e;
                }
            }
        }
        if (records == null || records.isEmpty()) {
            log("level2(" + site + "/" + productCode + "): no EDEX records"
                    + (lastError != null ? " (" + lastError.getMessage() + ")" : ""));
            return List.of();
        }

        records = onePerTime(records, elevation);
        records.sort((a, b) -> Long.compare(recordTime(a), recordTime(b)));
        List<RadarDataRecord> selected = new ArrayList<>();
        for (int i = records.size() - 1; i >= 0 && selected.size() < want; i--) {
            selected.add(records.get(i));
        }
        Collections.reverse(selected);

        List<Scan> out = new ArrayList<>(selected.size());
        for (RadarDataRecord r : selected) {
            long t = recordTime(r);
            if (t == Long.MIN_VALUE) continue;
            byte[] data = r.getHdf5Data();
            if (data == null) continue;
            double lat = r.getLatitude();
            double lon = r.getLongitude();
            if (Double.isNaN(lat) || Double.isNaN(lon)) continue;
            String url = "edex://radar/" + site + "/" + productCode + "/" + elevation + "/" + t
                    + "/" + lat + "/" + lon;
            putRadar(url, data);
            out.add(new Scan(url, Instant.ofEpochMilli(t)));
        }
        log("level2(" + site + "/" + productCode + "): EDEX returned " + out.size()
                + " scans from " + records.size() + " records");
        return out;
    }

    private static List<RadarDataRecord> onePerTime(List<RadarDataRecord> records, double elevation) {
        Map<Long, RadarDataRecord> byTime = new LinkedHashMap<>();
        for (RadarDataRecord r : records) {
            long t = recordTime(r);
            if (t == Long.MIN_VALUE) continue;
            RadarDataRecord prev = byTime.get(t);
            if (prev == null || Math.abs(recordElevation(r) - elevation) < Math.abs(recordElevation(prev) - elevation)) {
                byTime.put(t, r);
            }
        }
        return new ArrayList<>(byTime.values());
    }

    private static double recordElevation(RadarDataRecord r) {
        if (r.getElevation() != 0 && !Double.isNaN(r.getElevation())) return r.getElevation();
        return r.getTrueElevationAngle();
    }

    private static long recordTime(RadarDataRecord r) {
        if (r.getDataTime() == null || r.getDataTime().getRefTime() == null) return Long.MIN_VALUE;
        return r.getDataTime().getRefTime().getTime();
    }

    private static byte[] fetchRadarScan(String url) throws IOException {
        String[] p = url.substring("edex://radar/".length()).split("/");
        if (p.length < 6) return null;
        String site = p[0];
        String productCode = p[1];
        double elevation = Double.parseDouble(p[2]);
        long time = Long.parseLong(p[3]);
        int productId = EdxRadar.productId(productCode);
        if (productId < 0) return null;
        long window = 10L * 60_000L;
        Exception last = null;
        while (window <= 60L * 60_000L) {
            try {
                List<RadarDataRecord> records = EdxRadar.fetch(site, productId, elevation,
                        Instant.ofEpochMilli(time - window), Instant.ofEpochMilli(time + window));
                RadarDataRecord r = RadarDataRecord.nearest(time, records);
                if (r != null && r.getHdf5Data() != null) return r.getHdf5Data();
            } catch (Exception e) {
                last = e;
            }
            window = Math.min(60L * 60_000L, window * 2);
        }
        throw new IOException("Unable to refetch EDEX radar scan: " + (last == null ? "not found" : last.getMessage()));
    }

    public static double[] edexRadarLocation(String url) {
        String[] p = url.substring("edex://radar/".length()).split("/");
        if (p.length < 6) return null;
        try {
            return new double[]{
                    Double.parseDouble(p[4]),
                    Double.parseDouble(p[5]),
                    Double.parseDouble(p[2]),
                    Long.parseLong(p[3])
            };
        } catch (Exception e) {
            return null;
        }
    }

    public static String edexRadarSite(String url) {
        String[] p = url.substring("edex://radar/".length()).split("/");
        return p.length > 0 ? p[0] : "";
    }

    private static Instant parseLevel2Time(String key, String site) {
        Pattern p = Pattern.compile(site + "(\\d{8}_\\d{6})");
        Matcher m = p.matcher(key);
        if (m.find()) {
            try {
                return LocalDateTime.parse(m.group(1), DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
                        .toInstant(ZoneOffset.UTC);
            } catch (Exception ignored) {}
        }
        return null;
    }

    public static List<Scan> level3(String site, String[] products, int count, Instant until) {

        return List.of();
    }

    public static List<String> modelUrls(String model, LocalDateTime run, int hour) {

        return List.of();
    }

    public static List<Scan> latestScans(String satTag, String sectorProduct, String bandCode, int frames) {

        return List.of();
    }

    public static byte[] get(String url) throws IOException, InterruptedException {
        if (url.startsWith("edex://radar/")) {
            byte[] cached = getRadarCached(url);
            if (cached != null) return cached;
            byte[] data = fetchRadarScan(url);
            if (data == null) throw new IOException("No EDEX radar record for " + url);
            putRadar(url, data);
            return data;
        }
        Path cached = CACHE.resolve(sha256(url) + ".bin");
        if (Files.isRegularFile(cached)) {
            try {
                return Files.readAllBytes(cached);
            } catch (IOException ignored) {
            }
        }
        byte[] data = download(url);
        try {
            Files.createDirectories(CACHE);
            Path temp = CACHE.resolve(sha256(url) + ".tmp");
            Files.write(temp, data);
            try {
                Files.move(temp, cached, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException ex) {
                Files.move(temp, cached, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ignored) {
        }
        return data;
    }

    private static byte[] download(String url) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(15))
                .header("User-Agent", "WXDC/1.0")
                .GET().build();
        HttpResponse<byte[]> response = HTTP.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) {
            log("download failed: " + url + " -> HTTP " + response.statusCode());
            throw new IOException("EDEX server returned HTTP " + response.statusCode());
        }
        log("download ok: " + url + " (" + response.body().length + " bytes)");
        return response.body();
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) hex.append(Character.forDigit((b >> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
            return hex.toString();
        } catch (Exception ex) {
            return String.valueOf(value.hashCode());
        }
    }
}
