import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.DoubleConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

public class GribProvider implements Models.Provider {

    private static final float KNOTS = 1.943844f;
    private static final Pattern MB_LEVEL = Pattern.compile("\\d+ mb");
    private static final Pattern ACC_SPAN = Pattern.compile("(\\d+)-(\\d+) (hour|day) acc");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15)).followRedirects(HttpClient.Redirect.NORMAL).build();

    private static final Path CACHE = Path.of(System.getProperty("user.home"), ".wxdc", "grib");

    private static final ExecutorService FETCH = Executors.newFixedThreadPool(
            Math.max(2, Math.min(8, Runtime.getRuntime().availableProcessors() * 2)), r -> {
                Thread t = new Thread(r, "grib-fetch");
                t.setDaemon(true);
                return t;
            });
    private final Map<String, List<Entry>> indexes = new ConcurrentHashMap<>();

    static final class Entry {
        long start, end = -1;
        int sub;
        String name, level, time;
    }

    @Override
    public BufferedImage fetch(Models.Spec spec, Models.Product product, LocalDateTime run, int hour,
                               DoubleConsumer progress) throws Exception {
        progress.accept(5);

        String model = spec.name;
        for (String url : urls(model, fileFor(model, "surface"), run, hour)) {
            ensureCached(url);
        }
        if (model.equals("RRFS")) {
            for (String url : urls(model, fileFor(model, "500 mb"), run, hour)) {
                ensureCached(url);
            }
        }
        Request q = new Request(spec.name, run, hour, progress);
        Field a, contours = null;

        switch (product.name) {
            case "Composite Reflectivity": a = q.get("REFC", "entire atmosphere"); break;
            case "1 h Precipitation": a = q.hourlyPrecip().scale(1 / 25.4f, 0); break;
            case "3 h Precipitation": a = q.precipAccum(hour - 3, hour).scale(1 / 25.4f, 0); break;
            case "6 h Precipitation": a = q.precipAccum(hour - 6, hour).scale(1 / 25.4f, 0); break;
            case "Total Precipitable Water": a = q.get("PWAT", "entire atmosphere").scale(1 / 25.4f, 0); break;
            case "2 m Temperature": a = q.get("TMP", "2 m above ground").scale(1.8f, -459.67f); break;
            case "2 m Dewpoint": a = q.get("DPT", "2 m above ground").scale(1.8f, -459.67f); break;
            case "10 m Wind Gust": a = q.get("GUST", "surface").scale(KNOTS, 0); break;
            case "MSLP":
                String name;
                if (spec.name.equals("HRRR")) name = "MSLMA";
                else if (spec.name.equals("GFS") || spec.name.startsWith("NAM")) name = "PRMSL";
                else name = "MSLET";
                a = q.get(name, "mean sea level").scale(0.01f, 0);
                contours = a;
                break;
            case "SBCAPE": a = q.get("CAPE", "surface"); break;
            case "MLCAPE": a = q.get("CAPE", "90-0 mb above ground"); break;
            case "MUCAPE": a = q.get("CAPE", "255-0 mb above ground"); break;
            case "SBCIN": a = q.get("CIN", "surface"); break;
            case "0-1 km SRH": a = q.get("HLCY", "1000-0 m above ground"); break;
            case "0-3 km SRH": a = q.get("HLCY", "3000-0 m above ground"); break;
            case "Effective SRH":
                if (!spec.name.equals("RRFS")) throw new IOException("Effective SRH is only in RRFS output");
                a = q.get("EFHL", "surface");
                break;
            case "0-6 km Bulk Shear": a = q.shear(); break;
            case "Significant Tornado Parameter": a = q.tornado(); break;
            case "Supercell Composite": a = q.supercell(); break;
            case "Updraft Helicity 2-5 km": a = q.get("MXUPHL", "5000-2000 m above ground"); break;
            case "500 mb Heights / Wind":
                a = q.wind("500 mb");
                contours = q.get("HGT", "500 mb");
                break;
            case "700 mb Temperature": a = q.get("TMP", "700 mb").scale(1, -273.15f); break;
            case "850 mb Temperature": a = q.get("TMP", "850 mb").scale(1, -273.15f); break;
            case "12 h Precipitation": a = q.precipAccum(hour - 12, hour).scale(1 / 25.4f, 0); break;
            case "24 h Precipitation": a = q.precipAccum(hour - 24, hour).scale(1 / 25.4f, 0); break;
            case "48 h Precipitation": a = q.precipAccum(hour - 48, hour).scale(1 / 25.4f, 0); break;
            case "10 m Wind": a = q.wind("10 m above ground"); break;
            case "500 mb Wind": a = q.wind("500 mb"); break;
            case "2 m Relative Humidity": a = q.get("RH", "2 m above ground"); break;
            case "700 mb Relative Humidity": a = q.get("RH", "700 mb"); break;
            case "850 mb Relative Humidity": a = q.get("RH", "850 mb"); break;
            case "500 mb Relative Humidity": a = q.get("RH", "500 mb"); break;
            case "Total Cloud Cover": a = q.get("TCDC", "entire atmosphere"); break;
            case "Surface Pressure": a = q.get("PRES", "surface").scale(0.01f, 0); break;
            default: a = null; break;
        }

        if (a == null) a = genericField(q, product.name);
        if (a == null) throw new IOException("No GRIB field is set up for " + product.name);

        progress.accept(85);
        q.resolveGrid();
        double interval = product.name.equals("MSLP") ? 4 : 60;
        BufferedImage img = ModelImage.of(q.grid, product.name, a.values(q.grid),
                contours == null ? null : contours.values(q.grid), interval);
        progress.accept(100);
        return img;
    }

    private interface Field {
        float at(int i);

        default Field scale(float m, float b) { return i -> at(i) * m + b; }

        default float[] values(Grib2 grid) {
            int n = grid.nx * grid.ny;
            float[] v = new float[n];
            if (n > (1 << 18)) {
                IntStream.range(0, n).parallel().forEach(i -> v[i] = at(i));
            } else {
                for (int i = 0; i < n; i++) v[i] = at(i);
            }
            return v;
        }
    }

    private static final class AsyncField implements Field {
        final CompletableFuture<float[]> future;
        volatile float[] resolved;

        AsyncField(CompletableFuture<float[]> future) { this.future = future; }

        @Override public float at(int i) {
            float[] v = resolved;
            if (v == null) {
                v = future.join();
                resolved = v;
            }
            return v[i];
        }
    }

    private static String fileFor(String model, String level) {
        return model.equals("RRFS") && MB_LEVEL.matcher(level).matches() ? "prslev" : "2dfld";
    }

    private final class Request {
        final String model;
        final LocalDateTime run;
        final int hour;
        final DoubleConsumer progress;
        int done;
        Grib2 grid;
        final List<AsyncField> pending = new ArrayList<>();

        Request(String model, LocalDateTime run, int hour, DoubleConsumer progress) {
            this.model = model; this.run = run; this.hour = hour; this.progress = progress;
        }

        void resolveGrid() throws Exception {
            for (AsyncField f : pending) {
                try {
                    f.resolved = f.future.get();
                } catch (ExecutionException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof Exception) throw (Exception) cause;
                    throw e;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }

        Field get(String name, String level) throws Exception {
            return load(hour, name, level, -1);
        }

        private Field load(int fh, String name, String level, int accumulationStart) {
            CompletableFuture<float[]> future = CompletableFuture.supplyAsync(() -> {
                try {
                    return loadDecoded(fh, name, level, accumulationStart);
                } catch (Exception e) {
                    throw new CompletionException(e);
                }
            }, FETCH);
            AsyncField field = new AsyncField(future);
            synchronized (pending) { pending.add(field); }
            return field;
        }

        private float[] loadDecoded(int fh, String name, String level, int accumulationStart) throws Exception {

            String file = fileFor(model, level);
            Exception failure = null;
            for (String url : urls(model, file, run, fh)) {
                try {
                    String prefix = level + " (";
                    for (Entry e : index(url)) {
                        if (!e.name.equals(name) || !(e.level.equals(level) || e.level.startsWith(prefix))) continue;
                        if (accumulationStart >= 0) {
                            int[] span = span(e.time);
                            if (span == null || span[0] != accumulationStart || span[1] != fh) continue;
                        }
                        Grib2 decoded = Grib2.decode(bytes(url, e.start, e.end), e.sub);
                        synchronized (this) {
                            if (grid == null) grid = decoded.geometry();
                            else if (decoded.nx != grid.nx || decoded.ny != grid.ny) {
                                throw new IOException(model + " fields are on different grids");
                            }
                            progress.accept(Math.min(80, 15 + 20 * ++done));
                        }
                        return decoded.values;
                    }
                    throw new IOException(model + " F" + fh + " has no " + name + " at " + level);
                } catch (IOException ex) {
                    failure = ex;
                }
            }
            throw failure;
        }

        Field hourlyPrecip() throws Exception {
            return precipAccum(hour - 1, hour);
        }

        Field precipAccum(int start, int end) throws Exception {
            if (end <= 0) throw new IOException("There is no precipitation total at F00");
            if (start < 0) throw new IOException("Precipitation accumulation is not available before F" + end);
            float[] exact = loadSpanOrNull(end, start);
            if (exact != null) return i -> exact[i];
            int[] bases = {0, 6, 12, 24, 48, 72, 96, 120,
                    start - start % 6, start - start % 12, start - start % 24};
            for (int base : bases) {
                if (base < 0 || base >= start) continue;
                float[] endTotal = loadSpanOrNull(end, base);
                if (endTotal == null) continue;
                float[] startTotal = loadSpanOrNull(start, base);
                if (startTotal == null) continue;
                return i -> Math.max(0, endTotal[i] - startTotal[i]);
            }
            throw new IOException(model + " F" + end + " has no APCP accumulation covering F" + start + "-" + end);
        }

        private float[] loadSpanOrNull(int fh, int accumulationStart) {
            try {
                return loadDecoded(fh, "APCP", "surface", accumulationStart);
            } catch (Exception ex) {
                return null;
            }
        }

        Field wind(String level) throws Exception {
            Field u = get("UGRD", level), v = get("VGRD", level);
            return i -> mag(u.at(i), v.at(i)) * KNOTS;
        }

        Field shear() throws Exception {
            if (!model.equals("NAM 32km") && !model.equals("GFS")) {
                Field u = get("VUCSH", "0-6000 m above ground"), v = get("VVCSH", "0-6000 m above ground");
                return i -> mag(u.at(i), v.at(i)) * KNOTS;
            }
            Field u1 = get("UGRD", "500 mb"), v1 = get("VGRD", "500 mb");
            Field u0 = get("UGRD", "10 m above ground"), v0 = get("VGRD", "10 m above ground");
            return i -> mag(u1.at(i) - u0.at(i), v1.at(i) - v0.at(i)) * KNOTS;
        }

        Field tornado() throws Exception {
            if (model.equals("GFS")) throw new IOException("GFS has no 0-1 km helicity, so no STP");
            Field cape = get("CAPE", "surface"), cin = get("CIN", "surface");
            Field t = get("TMP", "2 m above ground"), td = get("DPT", "2 m above ground");
            Field srh = get("HLCY", "1000-0 m above ground"), shear = shear();
            return i -> {
                double s = shear.at(i) / KNOTS, lcl = 125 * (t.at(i) - td.at(i));
                double shearTerm = s < 12.5 ? 0 : Math.min(s, 30) / 20;
                return (float) (cape.at(i) / 1500 * clamp((2000 - lcl) / 1000)
                        * Math.max(0, srh.at(i)) / 150 * shearTerm * clamp((200 + cin.at(i)) / 150));
            };
        }

        Field supercell() throws Exception {
            String capeLevel = model.equals("NAM 12km") ? "180-0 mb above ground" : "255-0 mb above ground";
            Field cape = get("CAPE", capeLevel);
            Field srh = get("HLCY", "3000-0 m above ground"), shear = shear();
            return i -> {
                double s = shear.at(i) / KNOTS;
                double shearTerm = s < 10 ? 0 : Math.min(1, s / 20);
                return (float) (cape.at(i) / 1000 * Math.max(0, srh.at(i)) / 50 * shearTerm);
            };
        }
    }

        private static Field genericField(Request q, String name) throws Exception {
            return switch (name) {
                case "2 m Temperature" -> q.get("TMP", "2 m above ground").scale(1.8f, -459.67f);
                case "2 m Dewpoint" -> q.get("DPT", "2 m above ground").scale(1.8f, -459.67f);
                case "700 mb Temperature" -> q.get("TMP", "700 mb").scale(1, -273.15f);
                case "850 mb Temperature" -> q.get("TMP", "850 mb").scale(1, -273.15f);
                case "MSLP" -> {
                    String levelName;
                    if (q.model.equals("HRRR")) levelName = "MSLMA";
                    else if (q.model.equals("GFS") || q.model.startsWith("NAM")) levelName = "PRMSL";
                    else levelName = "MSLET";
                    yield q.get(levelName, "mean sea level").scale(0.01f, 0);
                }
                case "10 m Wind Gust" -> q.get("GUST", "surface").scale(KNOTS, 0);
                case "Total Precipitable Water" -> q.get("PWAT", "entire atmosphere").scale(1 / 25.4f, 0);
                default -> null;
            };
        }

    private static double clamp(double v) { return Math.max(0, Math.min(1, v)); }

    private static float mag(float a, float b) { return (float) Math.sqrt(a * a + b * b); }

    static String[] urls(String model, String file, LocalDateTime run, int hour) {
        String day = DAY.format(run);
        String z = String.format("%02d", run.getHour());
        switch (model) {
            case "HRRR":
                return new String[]{String.format("https://noaa-hrrr-bdp-pds.s3.amazonaws.com/hrrr.%s/conus/hrrr.t%sz.wrfsfcf%02d.grib2",
                        day, z, hour)};
            case "GFS":
                return new String[]{String.format("https://noaa-gfs-bdp-pds.s3.amazonaws.com/gfs.%s/%s/atmos/gfs.t%sz.pgrb2.0p25.f%03d",
                        day, z, z, hour)};
            case "NAM 12km":
                return new String[]{String.format("https://noaa-nam-pds.s3.amazonaws.com/nam.%s/nam.t%sz.awphys%02d.tm00.grib2",
                        day, z, hour)};
            case "NAM 32km":
                return new String[]{String.format("https://noaa-nam-pds.s3.amazonaws.com/nam.%s/nam.t%sz.awip32%02d.tm00.grib2",
                        day, z, hour)};
            default:
                String path = String.format("rrfs.%s/%s/rrfs.t%sz.%s.3km.f%03d.conus.grib2", day, z, z, file, hour);
                return new String[]{"https://noaa-rrfs-ops-pds.s3.amazonaws.com/" + path,
                        "https://nomads.ncep.noaa.gov/pub/data/nccf/com/rrfs/prod/" + path};
        }
    }

    private static Path cacheFile(String url) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(url.getBytes(StandardCharsets.UTF_8));
            StringBuilder name = new StringBuilder();
            for (byte b : hash) name.append(String.format("%02x", b));
            return CACHE.resolve(name + ".grib2");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public String downloadRun(Models.Spec spec, LocalDateTime run, int hour, Models.Product product) throws Exception {
        boolean pressureLevels = product.name.equals("500 mb Heights / Wind")
                || product.name.equals("700 mb Temperature") || product.name.equals("850 mb Temperature");
        String url = urls(spec.name, fileFor(spec.name, pressureLevels ? "500 mb" : "surface"), run, hour)[0];
        Path target = cacheFile(url);
        if (Files.exists(target)) return target.toString();
        Files.createDirectories(target.getParent());
        Path temp = target.resolveSibling(target.getFileName() + ".tmp");
        Files.write(temp, bytes(url, 0, -1));
        try {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
        return target.toString();
    }

    private static void ensureCached(String url) throws IOException, InterruptedException {
        Path cached = cacheFile(url);
        if (Files.exists(cached)) return;
        Files.createDirectories(cached.getParent());
        Path temp = cached.resolveSibling(cached.getFileName() + ".tmp");
        Files.write(temp, bytes(url, 0, -1));
        try {
            Files.move(temp, cached, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(temp, cached, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private final Map<String, Object> indexLocks = new ConcurrentHashMap<>();

    private List<Entry> index(String url) throws IOException, InterruptedException {
        List<Entry> list = indexes.get(url);
        if (list != null) return list;
        synchronized (indexLocks.computeIfAbsent(url, k -> new Object())) {
            list = indexes.get(url);
            if (list == null) {
                list = parseIndex(new String(bytes(url + ".idx", 0, -1), StandardCharsets.US_ASCII));
                indexes.put(url, list);
            }
            return list;
        }
    }

    static List<Entry> parseIndex(String text) {
        List<Entry> list = new ArrayList<>();
        int n = text.length(), from = 0;
        String[] p = new String[6];
        while (from < n) {
            int nl = text.indexOf('\n', from);
            int to = nl < 0 ? n : nl;
            int lo = from, hi = to;
            while (lo < hi && text.charAt(lo) <= ' ') lo++;
            while (hi > lo && text.charAt(hi - 1) <= ' ') hi--;
            int fields = 0, start = lo;
            for (int i = lo; i <= hi && fields < 6; i++) {
                if (i == hi || text.charAt(i) == ':') {
                    p[fields++] = text.substring(start, i);
                    start = i + 1;
                }
            }
            if (fields >= 6 && !p[1].isEmpty()) {
                Entry e = new Entry();
                int dot = p[0].indexOf('.');
                e.sub = dot < 0 ? 0 : Integer.parseInt(p[0].substring(dot + 1)) - 1;
                e.start = Long.parseLong(p[1]);
                e.name = p[3];
                e.level = p[4];
                e.time = p[5];
                list.add(e);
            }
            from = nl < 0 ? n : nl + 1;
        }
        boolean sorted = true;
        for (int i = 1; i < list.size(); i++) {
            if (list.get(i).start < list.get(i - 1).start) { sorted = false; break; }
        }
        if (sorted) {
            long greater = -1;
            for (int i = list.size() - 1; i >= 0; i--) {
                Entry e = list.get(i);
                if (greater > e.start) e.end = greater - 1;
                if (greater < 0 || e.start < greater) greater = e.start;
            }
        } else {
            for (int i = 0; i < list.size(); i++) {
                for (int k = i + 1; k < list.size(); k++) {
                    if (list.get(k).start > list.get(i).start) {
                        list.get(i).end = list.get(k).start - 1;
                        break;
                    }
                }
            }
        }
        return list;
    }

    static int[] span(String time) {
        Matcher m = ACC_SPAN.matcher(time);
        if (!m.find()) return null;
        int unit = m.group(3).equals("day") ? 24 : 1;
        return new int[]{Integer.parseInt(m.group(1)) * unit, Integer.parseInt(m.group(2)) * unit};
    }

    private static byte[] bytes(String url, long start, long end) throws IOException, InterruptedException {
        Path cached = cacheFile(url);
        if (Files.exists(cached)) {
            try {
                long length = Files.size(cached);
                if (start <= 0 && (end < 0 || end >= length - 1)) return Files.readAllBytes(cached);
                long from = Math.max(0, start);
                long to = end < 0 ? length - 1 : Math.min(length - 1, end);
                if (from > to) return new byte[0];
                try (RandomAccessFile raf = new RandomAccessFile(cached.toFile(), "r")) {
                    raf.seek(from);
                    byte[] data = new byte[(int) (to - from + 1)];
                    raf.readFully(data);
                    return data;
                }
            } catch (IOException e) {

            }
        }

        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(90)).header("User-Agent", "WXDC/1.0");
        boolean ranged = start > 0 || end >= 0;
        if (ranged) request.header("Range", "bytes=" + start + "-" + (end < 0 ? "" : end));
        for (int attempt = 1; ; attempt++) {
            if (url.contains("nomads.ncep.noaa.gov")) pace();
            try {
                HttpResponse<byte[]> response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
                int status = response.statusCode();
                if (status == (ranged ? 206 : 200)) return response.body();
                if (status == 404 || status == 403) throw new NotPosted();
                throw new IOException("Model server returned HTTP " + status);
            } catch (NotPosted e) {
                throw e;
            } catch (IOException e) {
                if (attempt >= 3) throw e;
                Thread.sleep(500L * attempt);
            }
        }
    }

    private static final class NotPosted extends IOException {
        NotPosted() { super("Not posted yet. Try an earlier run or hour."); }
    }

    private static long nextNomads;

    private static void pace() throws InterruptedException {
        long wait;
        synchronized (GribProvider.class) {
            long now = System.currentTimeMillis(), slot = Math.max(now, nextNomads);
            nextNomads = slot + 600;
            wait = slot - now;
        }
        Thread.sleep(wait);
    }
}
