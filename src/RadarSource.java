import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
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
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class RadarSource {

    static final String LEVEL2 = "https://unidata-nexrad-level2.s3.amazonaws.com/";
    static final String LEVEL3 = "https://unidata-nexrad-level3.s3.amazonaws.com/";
    static final String MRMS = "https://noaa-mrms-pds.s3.amazonaws.com/";
    private static final Pattern MRMS_NAME = Pattern.compile("_(\\d{8})-(\\d{6})\\.grib2\\.gz$");
    private static final DateTimeFormatter MRMS_DAY = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter MRMS_STAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    static final String NCEI_LEVEL3 = "https://storage.googleapis.com/gcp-public-data-nexrad-l3/";

    static final class Scan {
        final String url;
        final Instant time;
        Scan(String url, Instant time) { this.url = url; this.time = time; }
    }

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
    private static final Pattern KEY = Pattern.compile("<Key>([^<]+)</Key>");
    private static final Pattern TOKEN = Pattern.compile("<NextContinuationToken>([^<]+)</NextContinuationToken>");
    private static final DateTimeFormatter L2_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");
    private static final DateTimeFormatter L3_STAMP = DateTimeFormatter.ofPattern("yyyy_MM_dd_HH_mm_ss");
    private static final DateTimeFormatter DAY_PATH = DateTimeFormatter.ofPattern("yyyy/MM/dd/");
    private static final DateTimeFormatter DAY_FILE = DateTimeFormatter.ofPattern("yyyy_MM_dd");
    private static final Map<String, Pattern> L2_PATTERNS = new ConcurrentHashMap<>();

    private RadarSource() {}

    static List<Scan> level2(String site, int count, Instant until) throws IOException, InterruptedException {
        if (until == null) until = Instant.now();
        Pattern name = L2_PATTERNS.computeIfAbsent(site,
                s -> Pattern.compile(s + "(\\d{8}_\\d{6})(_V0\\d(\\.gz)?|\\.gz)?$"));
        LocalDate center = until.atZone(ZoneOffset.UTC).toLocalDate();
        List<LocalDate> days = new ArrayList<>();
        for (int back = -3; back <= 3; back++) days.add(center.plusDays(back));
        List<Scan> scans = inParallel(days, day -> {
            List<Scan> found = new ArrayList<>();
            String prefix = day.format(DAY_PATH) + site + "/";
            for (String key : list(LEVEL2, prefix)) {
                Matcher m = name.matcher(key);
                if (m.find()) {
                    Instant t = LocalDateTime.parse(m.group(1), L2_STAMP).toInstant(ZoneOffset.UTC);
                    found.add(new Scan(LEVEL2 + key, t));
                }
            }
            return found;
        });
        return nearest(scans, count, until);
    }

    static List<Scan> level2(String site, int count) throws IOException, InterruptedException {
        return level2(site, count, null);
    }

    static List<Scan> level3(String site, String[] products, int count, Instant until) throws IOException, InterruptedException {
        if (until == null) until = Instant.now();
        String shortSite = site.substring(1);
        LocalDate center = until.atZone(ZoneOffset.UTC).toLocalDate();
        for (String product : products) {
            String stem = shortSite + "_" + product + "_";
            List<LocalDate> days = new ArrayList<>();
            for (int back = -3; back <= 3; back++) days.add(center.plusDays(back));
            List<Scan> scans = inParallel(days, day -> {
                List<Scan> found = new ArrayList<>();
                String prefix = stem + day.format(DAY_FILE);
                for (String key : list(LEVEL3, prefix)) {
                    try {
                        Instant t = LocalDateTime.parse(key.substring(stem.length()), L3_STAMP).toInstant(ZoneOffset.UTC);
                        found.add(new Scan(LEVEL3 + key, t));
                    } catch (RuntimeException ignored) {
                    }
                }
                return found;
            });
            if (!scans.isEmpty()) return nearest(scans, count, until);
        }

        return level3Ncei(site, until);
    }

    static List<Scan> level3Ncei(String site, Instant until) throws IOException, InterruptedException {
        if (until == null) until = Instant.now();
        final Instant target = until;
        LocalDate center = until.atZone(ZoneOffset.UTC).toLocalDate();
        List<LocalDate> days = new ArrayList<>();
        for (int back = -1; back <= 1; back++) days.add(center.plusDays(back));
        List<Scan> scans = inParallel(days, day -> {
            List<Scan> found = new ArrayList<>();
            String prefix = day.format(DAY_PATH) + site + "/";
            for (String key : list(NCEI_LEVEL3, prefix)) {
                if (key.endsWith(".tar.Z") || key.endsWith(".tar.gz") || key.endsWith(".tar"))
                    found.add(new Scan(NCEI_LEVEL3 + key, day.atStartOfDay().toInstant(ZoneOffset.UTC)));
            }
            return found;
        });
        scans.sort(Comparator.comparingLong(s -> Math.abs(s.time.toEpochMilli() - target.toEpochMilli())));
        return scans;
    }

    static boolean isNceiTar(String url) {
        return url.contains("NXL3_") || url.endsWith(".tar.Z") || url.endsWith(".tar.gz") || url.endsWith(".tar");
    }

    static List<Scan> mrmsRecent(int count, Instant until, long stepMinutes)
            throws IOException, InterruptedException {
        if (until == null) until = Instant.now();
        final Instant limit = until.plusSeconds(120);
        LocalDate today = until.atZone(ZoneOffset.UTC).toLocalDate();
        java.util.concurrent.CompletableFuture<List<Scan>> f0 =
                java.util.concurrent.CompletableFuture.supplyAsync(() -> mrmsDay(today, limit));
        java.util.concurrent.CompletableFuture<List<Scan>> f1 =
                java.util.concurrent.CompletableFuture.supplyAsync(() -> mrmsDay(today.minusDays(1), limit));
        List<Scan> all = new ArrayList<>();
        try {
            all.addAll(f0.get());
            all.addAll(f1.get());
        } catch (java.util.concurrent.ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException) throw (IOException) cause;
            if (cause instanceof InterruptedException) throw (InterruptedException) cause;
            throw new IOException(cause == null ? "MRMS listing failed" : cause.toString(), cause);
        }
        all.sort(Comparator.comparing(s -> s.time));
        List<Scan> picked = new ArrayList<>();
        Instant last = null;
        for (int i = all.size() - 1; i >= 0 && picked.size() < count; i--) {
            Scan s = all.get(i);
            if (last == null || Duration.between(s.time, last).toMinutes() >= stepMinutes - 1) {
                picked.add(s);
                last = s.time;
            }
        }
        Collections.reverse(picked);
        return picked;
    }

    private static List<Scan> mrmsDay(LocalDate day, Instant limit) {
        String prefix = "CONUS/MergedReflectivityQCComposite_00.50/" + day.format(MRMS_DAY) + "/";
        List<Scan> out = new ArrayList<>();
        try {
            for (String key : list(MRMS, prefix)) {
                Matcher m = MRMS_NAME.matcher(key);
                if (!m.find()) continue;
                Instant t = LocalDateTime.parse(m.group(1) + m.group(2), MRMS_STAMP)
                        .toInstant(ZoneOffset.UTC);
                if (!t.isAfter(limit)) out.add(new Scan(MRMS + key, t));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException ignored) {

        }
        return out;
    }

    private interface DayWork {
        List<Scan> get(LocalDate day) throws Exception;
    }

    private static List<Scan> inParallel(List<LocalDate> days, DayWork work)
            throws IOException, InterruptedException {
        List<java.util.concurrent.CompletableFuture<List<Scan>>> futures = new ArrayList<>();
        for (LocalDate day : days) {
            futures.add(java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                try {
                    return work.get(day);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new java.util.concurrent.CompletionException(e);
                } catch (Exception e) {
                    throw new java.util.concurrent.CompletionException(e);
                }
            }));
        }
        List<Scan> out = new ArrayList<>();
        for (java.util.concurrent.CompletableFuture<List<Scan>> f : futures) {
            try {
                out.addAll(f.get());
            } catch (java.util.concurrent.ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof IOException) throw (IOException) cause;
                if (cause instanceof InterruptedException) throw (InterruptedException) cause;
                throw new IOException(cause == null ? "listing failed" : cause.toString(), cause);
            }
        }
        return out;
    }

    private static List<Scan> nearest(List<Scan> scans, int count, Instant until) {
        scans.sort(Comparator.comparingLong(s -> Math.abs(s.time.toEpochMilli() - until.toEpochMilli())));
        List<Scan> picked = new ArrayList<>(scans.subList(0, Math.min(count, scans.size())));
        picked.sort(Comparator.comparing(s -> s.time));
        return picked;
    }

    static List<Scan> level3(String site, String[] products, int count) throws IOException, InterruptedException {
        return level3(site, products, count, null);
    }

    private static List<Scan> newest(List<Scan> scans, int count) {
        scans.sort(Comparator.comparing(s -> s.time));
        return new ArrayList<>(scans.subList(Math.max(0, scans.size() - count), scans.size()));
    }

    static List<String> list(String bucket, String prefix) throws IOException, InterruptedException {
        List<String> keys = new ArrayList<>();
        String token = null;
        String encodedPrefix = URLEncoder.encode(prefix, StandardCharsets.UTF_8);
        do {
            String url = bucket + "?list-type=2&prefix=" + encodedPrefix
                    + (token == null ? "" : "&continuation-token=" + URLEncoder.encode(token, StandardCharsets.UTF_8));
            String xml = new String(get(url), StandardCharsets.UTF_8);
            Matcher m = KEY.matcher(xml);
            while (m.find()) keys.add(m.group(1));
            Matcher t = TOKEN.matcher(xml);
            token = t.find() ? t.group(1) : null;
        } while (token != null);
        return keys;
    }

    private static final Path CACHE = Path.of(System.getProperty("user.home"), ".wxdc", "cache", "radar");

    static byte[] get(String url) throws IOException, InterruptedException {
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
                .timeout(Duration.ofSeconds(90))
                .header("User-Agent", "WXDC/1.0")
                .GET().build();
        HttpResponse<byte[]> response = HTTP.send(request, HttpResponse.BodyHandlers.ofByteArray());
        if (response.statusCode() != 200) throw new IOException("Radar server returned HTTP " + response.statusCode());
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
