import java.awt.image.BufferedImage;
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
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class SatelliteProvider {

    static final class Sat {
        final String label, bucket, tag;
        Sat(String label, String bucket, String tag) { this.label = label; this.bucket = bucket; this.tag = tag; }
    }

    static final class Band {
        final String label, code;
        final SatelliteColors.Kind kind;
        final boolean heavy;
        Band(String label, String code, SatelliteColors.Kind kind, boolean heavy) {
            this.label = label; this.code = code; this.kind = kind; this.heavy = heavy;
        }
    }

    static final class Scan {
        final String key;
        final LocalDateTime start;
        Scan(String key, LocalDateTime start) { this.key = key; this.start = start; }
    }

    static final class Sector {
        final String label, product;
        final int scanMinutes, frames, stepMinutes;
        final boolean allowsHeavy;
        Sector(String label, String product, int scanMinutes, int frames, int stepMinutes, boolean allowsHeavy) {
            this.label = label; this.product = product; this.scanMinutes = scanMinutes;
            this.frames = frames; this.stepMinutes = stepMinutes; this.allowsHeavy = allowsHeavy;
        }
    }

    static final Sector[] SECTORS = {
            new Sector("CONUS (faster)", "CMIPC", 5, 24, 10, true),
            new Sector("Full Disk (whole map)", "CMIPF", 10, 12, 10, false),
    };

    static final Sat[] SATS = {
            new Sat("GOES-East (GOES-19)", "noaa-goes19", "G19"),
            new Sat("GOES-West (GOES-18)", "noaa-goes18", "G18"),
    };

    static final Band[] BANDS = {
            new Band("Clean Infrared (Band 13)", "C13", SatelliteColors.Kind.INFRARED, false),
            new Band("Upper Water Vapor (Band 8)", "C08", SatelliteColors.Kind.WATER_VAPOR, false),
            new Band("Mid Water Vapor (Band 9)", "C09", SatelliteColors.Kind.WATER_VAPOR, false),
            new Band("Red Visible (Band 2, large files)", "C02", SatelliteColors.Kind.VISIBLE, true),
    };

    private static final int PICTURE_PIXELS = 3_000_000;
    private static final Pattern KEY = Pattern.compile("<Key>([^<]+)</Key>");
    private static final Map<String, Pattern> NAME_PATTERNS = new ConcurrentHashMap<>();
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15)).followRedirects(HttpClient.Redirect.NORMAL).build();

    List<Scan> latestScans(Sat sat, Sector sector, Band band) throws IOException, InterruptedException {
        int frames = sector.frames, stepMinutes = sector.stepMinutes;
        Pattern name = NAME_PATTERNS.computeIfAbsent(sector.product + "|" + band.code + "|" + sat.tag,
                k -> Pattern.compile("OR_ABI-L2-" + sector.product + "-M\\d" + band.code + "_" + sat.tag
                        + "_s(\\d{4})(\\d{3})(\\d{2})(\\d{2})(\\d{2})\\d_e"));
        int need = (frames - 1) * stepMinutes / sector.scanMinutes + 3;
        Set<String> seen = new LinkedHashSet<>();
        List<Scan> all = new ArrayList<>();
        LocalDateTime hour = LocalDateTime.now(ZoneOffset.UTC).withMinute(0).withSecond(0).withNano(0);

        for (int start = 0; start < 12 && all.size() < need; start += 4) {
            int end = Math.min(12, start + 4);
            List<java.util.concurrent.CompletableFuture<List<Scan>>> futures = new ArrayList<>();
            for (int back = start; back < end; back++) {
                final LocalDateTime h = hour.minusHours(back);
                futures.add(java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                    try {
                        return scansInHour(sat, sector, band, name, h);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new java.util.concurrent.CompletionException(e);
                    } catch (IOException e) {
                        throw new java.util.concurrent.CompletionException(e);
                    }
                }));
            }
            for (java.util.concurrent.CompletableFuture<List<Scan>> f : futures) {
                List<Scan> found;
                try {
                    found = f.get();
                } catch (java.util.concurrent.ExecutionException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof IOException) throw (IOException) cause;
                    if (cause instanceof InterruptedException) throw (InterruptedException) cause;
                    throw new IOException(cause == null ? "listing failed" : cause.toString(), cause);
                }
                for (Scan s : found) if (seen.add(s.key)) all.add(s);
            }
        }
        if (all.isEmpty()) throw new IOException("No " + band.label + " " + sector.label + " scans found for " + sat.label);
        all.sort((p, q) -> p.start.compareTo(q.start));

        List<Scan> picked = new ArrayList<>();
        Scan last = null;
        for (int i = all.size() - 1; i >= 0 && picked.size() < frames; i--) {
            Scan s = all.get(i);
            if (last == null || Duration.between(s.start, last.start).toMinutes() >= stepMinutes - 2) {
                picked.add(s);
                last = s;
            }
        }
        Collections.reverse(picked);
        return picked;
    }

    private static List<Scan> scansInHour(Sat sat, Sector sector, Band band, Pattern name, LocalDateTime h)
            throws IOException, InterruptedException {
        List<Scan> found = new ArrayList<>();
        String prefix = String.format("ABI-L2-" + sector.product + "/%d/%03d/%02d/", h.getYear(), h.getDayOfYear(), h.getHour());
        String xml = new String(get("https://" + sat.bucket + ".s3.amazonaws.com/?list-type=2&prefix=" + prefix),
                StandardCharsets.UTF_8);
        Matcher keys = KEY.matcher(xml);
        Matcher m = name.matcher("");
        while (keys.find()) {
            String key = keys.group(1);
            m.reset(key);
            if (!m.find()) continue;
            LocalDateTime t = LocalDateTime.of(Integer.parseInt(m.group(1)), 1, 1,
                            Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4)), Integer.parseInt(m.group(5)))
                    .plusDays(Integer.parseInt(m.group(2)) - 1);
            found.add(new Scan(key, t));
        }
        return found;
    }

    BufferedImage fetch(Sat sat, Band band, Scan scan) throws Exception {
        byte[] file = get("https://" + sat.bucket + ".s3.amazonaws.com/" + scan.key);
        GoesGrid grid = GoesReader.read(file);
        file = null;
        return grid.render(SatelliteColors.lut(band, grid.scale, grid.offset), PICTURE_PIXELS);
    }

    private static final Path CACHE = Path.of(System.getProperty("user.home"), ".wxdc", "cache", "satellite");

    private static byte[] get(String url) throws IOException, InterruptedException {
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
                .timeout(Duration.ofSeconds(180)).header("User-Agent", "WXDC/1.0").build();
        for (int attempt = 1; ; attempt++) {
            try {
                HttpResponse<byte[]> response = HTTP.send(request, HttpResponse.BodyHandlers.ofByteArray());
                int status = response.statusCode();
                if (status == 200) return response.body();
                if (status == 404 || status == 403) throw new NotFound();
                throw new IOException("GOES server returned HTTP " + status);
            } catch (NotFound e) {
                throw e;
            } catch (IOException e) {
                if (attempt >= 3) throw e;
                Thread.sleep(500L * attempt);
            }
        }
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

    private static final class NotFound extends IOException {
        NotFound() { super("That GOES file is not available (yet)."); }
    }
}
