import java.awt.Color;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class Warnings {

    private Warnings() {}

    private static final Map<Category, Color> COLORS = new java.util.EnumMap<>(Category.class);
    private static volatile float outlineWidth = SettingsStore.getInt("warning.outlineWidth", 3);
    private static volatile Color outlineColor = parseColor(SettingsStore.getString("warning.outlineColor", "32,32,32,255"));

    static {
        COLORS.put(Category.SEVERE_THUNDERSTORM, new Color(255, 0, 0));
        COLORS.put(Category.SEVERE_THUNDERSTORM_WATCH, new Color(255, 0, 0, 200));
        COLORS.put(Category.TORNADO, new Color(255, 0, 255));
        COLORS.put(Category.TORNADO_WATCH, new Color(255, 0, 255, 200));
        COLORS.put(Category.FLOOD, new Color(0, 205, 0));
        COLORS.put(Category.FLOOD_WATCH, new Color(0, 205, 0, 200));
        COLORS.put(Category.SPECIAL_MARINE, new Color(255, 140, 0));
        COLORS.put(Category.SPECIAL, new Color(0, 251, 255));
        for (Warnings.Category category : Warnings.Category.values()) {
            String saved = SettingsStore.getString("warning." + category.name(), null);
            if (saved != null) {
                Color c = parseColor(saved);
                if (c != null) COLORS.put(category, c);
            }
        }
    }

    static float outlineWidth() { return Math.max(1f, Math.min(8f, outlineWidth)); }

    static void setOutlineWidth(float width) {
        outlineWidth = Math.max(1f, Math.min(8f, width));
        SettingsStore.saveInt("warning.outlineWidth", Math.round(outlineWidth));
    }

    static Color outlineColor() { return outlineColor == null ? new Color(32, 32, 32) : outlineColor; }

    static void setOutlineColor(Color color) {
        if (color == null) return;
        outlineColor = color;
        SettingsStore.saveString("warning.outlineColor", colorToString(color));
    }

    static Color color(Category category) {
        return COLORS.getOrDefault(category, new Color(0, 251, 255));
    }

    static void setColor(Category category, Color color) {
        COLORS.put(category, color);
        SettingsStore.saveString("warning." + category.name(), colorToString(color));
    }

    static java.util.Collection<Color> colors() {
        return COLORS.values();
    }

    enum Category {
        SEVERE_THUNDERSTORM(true), SEVERE_THUNDERSTORM_WATCH(false),
        TORNADO(true), TORNADO_WATCH(false),
        FLOOD(true), FLOOD_WATCH(false),
        SPECIAL_MARINE(true),
        SPECIAL(true);

        final boolean warning;

        Category(boolean warning) { this.warning = warning; }

        Color stroke() {
            return color(this);
        }
    }

    static final class Alert {
        final Category category;
        final String event, headline, instruction;
        final String productId;
        String description;
        List<String> details;
        final List<double[]> rings;
        final Instant onset;
        final Instant ends;

        Alert(Category category, String event, String headline, String description, String instruction,
              List<String> details, List<double[]> rings, Instant onset, Instant ends, String productId) {
            this.category = category;
            this.event = event;
            this.headline = headline;
            this.description = description;
            this.instruction = instruction;
            this.details = details;
            this.rings = rings;
            this.onset = onset;
            this.ends = ends;
            this.productId = productId;
        }

        boolean activeAt(Instant t) {
            return (onset == null || !t.isBefore(onset)) && (ends == null || t.isBefore(ends));
        }

        String tooltip(Instant at) {
            StringBuilder b = new StringBuilder(event);
            List<String> ds = details;
            if (ds != null) for (String d : ds) b.append('\n').append(d);
            if (ends != null) {
                Instant ref = at != null ? at : Instant.now();
                b.append('\n').append("Expires: ").append(span(Duration.between(ref, ends).toMinutes()));
            }
            return b.toString();
        }

        private static String span(long mins) {
            if (mins <= 0) return "< 1 Minute";
            long h = mins / 60, m = mins % 60;
            if (h == 0) return m == 1 ? "1 Minute" : m + " Minutes";
            String s = h == 1 ? "1 Hour" : h + " Hours";
            if (m > 0) s += " " + (m == 1 ? "1 Minute" : m + " Minutes");
            return s;
        }
    }

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15)).followRedirects(HttpClient.Redirect.NORMAL).build();

    static List<Alert> fetch() throws IOException, InterruptedException {
        return fetch(null, null);
    }

    static List<Alert> fetch(Instant from, Instant to) throws IOException, InterruptedException {
        List<Alert> out = fetchNws(from, to);
        if (out.isEmpty() && from != null && to != null
                && to.isBefore(Instant.now().minus(1, java.time.temporal.ChronoUnit.DAYS))) {
            try {
                out = fetchIem(from, to);
            } catch (IOException ignored) {

            }
        }
        return out;
    }

    private static List<Alert> fetchNws(Instant from, Instant to) throws IOException, InterruptedException {

        String url = from != null && to != null
                ? "https://api.weather.gov/alerts?start=" + stamp(from) + "&end=" + stamp(to)
                        + "&status=actual&message_type=alert,update"
                : "https://api.weather.gov/alerts/active?status=actual&message_type=alert,update";
        List<Alert> out = new ArrayList<>();
        for (int page = 0; page < 20 && url != null; page++) {
            String json = get(url);
            out.addAll(parse(json));
            url = nextPage(json);
        }
        return out;
    }

    private static String nextPage(String json) {
        Object root = new Json(json).value();
        if (!(root instanceof Map)) return null;
        Object pagination = ((Map<?, ?>) root).get("pagination");
        return pagination instanceof Map ? string(((Map<?, ?>) pagination).get("next")) : null;
    }

    private static String get(String url) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(60))
                .header("User-Agent", "WXDC/1.0 (contact: wxdc weather radar)")
                .header("Accept", "application/geo+json")
                .GET().build();
        HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() != 200) {
            throw new IOException("alerts request returned HTTP " + response.statusCode());
        }
        return response.body();
    }

    private static List<Alert> fetchIem(Instant from, Instant to) throws IOException, InterruptedException {
        Map<String, Alert> byProduct = new LinkedHashMap<>();

        long spanSeconds = Math.max(60, to.getEpochSecond() - from.getEpochSecond());
        long stepSeconds = Math.max(600, Math.min(900, spanSeconds / 48));

        for (long t = from.getEpochSecond(); ; t += stepSeconds) {
            Instant at = Instant.ofEpochSecond(Math.min(t, to.getEpochSecond()));
            String json = get("https://mesonet.agron.iastate.edu/geojson/sbw.geojson?ts=" + stamp(at));
            for (Alert a : parseSbw(json)) {

                if ((a.ends == null || !a.ends.isBefore(from)) && (a.onset == null || !a.onset.isAfter(to)))
                    byProduct.putIfAbsent(a.productId != null ? a.productId
                            : a.headline + "|" + a.onset + "|" + a.ends + "|" + a.rings.size(), a);
            }
            if (t >= to.getEpochSecond()) break;
        }
        return new ArrayList<>(byProduct.values());
    }

    private static List<Alert> parseSbw(String json) {
        Object root = new Json(json).value();
        List<Alert> out = new ArrayList<>();
        if (!(root instanceof Map)) return out;
        Object features = ((Map<?, ?>) root).get("features");
        if (!(features instanceof List)) return out;
        for (Object f : (List<?>) features) {
            if (!(f instanceof Map)) continue;
            Map<?, ?> feature = (Map<?, ?>) f;
            Object properties = feature.get("properties");
            if (!(properties instanceof Map)) continue;
            Map<?, ?> props = (Map<?, ?>) properties;

            String ps = string(props.get("ps"));
            Category category = categoryOf(ps);
            if (category == null) category = categoryOfPhenomena(string(props.get("phenomena")), string(props.get("significance")));
            if (category == null) continue;

            Object geometry = feature.get("geometry");
            List<double[]> rings = new ArrayList<>();
            if (geometry instanceof Map) {
                Map<?, ?> g = (Map<?, ?>) geometry;
                String type = string(g.get("type"));
                Object coordinates = g.get("coordinates");
                if ("Polygon".equals(type)) {
                    addRings(coordinates, rings);
                } else if ("MultiPolygon".equals(type) && coordinates instanceof List) {
                    for (Object polygon : (List<?>) coordinates) addRings(polygon, rings);
                }
            }
            if (rings.isEmpty()) continue;

            String productId = string(props.get("product_id"));

            Instant onset = instant(props.get("polygon_begin"));
            if (onset == null) onset = instant(props.get("issue"));

            Instant ends = instant(props.get("expire"));
            if (ends == null) ends = instant(props.get("polygon_end"));

            String event = ps != null ? ps : category.name();
            Alert alert = new Alert(category, event, event, null, null,
                    sbwDetails(props), rings, onset, ends, productId);
            out.add(alert);
        }
        return out;
    }

    private static Category categoryOfPhenomena(String phenomena, String significance) {
        if (phenomena == null) return null;
        boolean watch = "A".equals(significance);
        switch (phenomena) {
            case "TO": return watch ? Category.TORNADO_WATCH : Category.TORNADO;
            case "SV": return watch ? Category.SEVERE_THUNDERSTORM_WATCH : Category.SEVERE_THUNDERSTORM;
            case "FF": case "FA": return watch ? Category.FLOOD_WATCH : Category.FLOOD;
            case "MA": return Category.SPECIAL_MARINE;
            default: return null;
        }
    }

    private static List<String> sbwDetails(Map<?, ?> props) {
        List<String> out = new ArrayList<>();
        String hail = number(string(props.get("hailtag")));
        if (hail == null) hail = number(string(props.get("max_hailtag")));
        if (hail != null) out.add("Hail: " + hail + "IN");
        String tor = string(props.get("tornadotag"));
        if (tor == null || tor.isEmpty()) tor = string(props.get("max_tornadotag"));
        if (tor != null && !tor.isEmpty())
            out.add("Tornado: " + ("OBSERVED".equalsIgnoreCase(tor) ? "Observed"
                    : "RADAR INDICATED".equalsIgnoreCase(tor) ? "Possible" : tor));
        String wind = number(string(props.get("windtag")));
        if (wind == null) wind = number(string(props.get("max_windtag")));
        if (wind != null) out.add("Wind: " + wind + "MPH");
        String spout = string(props.get("waterspouttag"));
        if (spout != null && !spout.isEmpty())
            out.add("Waterspout: " + ("OBSERVED".equalsIgnoreCase(spout) ? "Observed" : "Possible"));
        return out;
    }

    private static Category categoryOf(String event) {
        if (event == null) return null;
        if (event.contains("Tornado")) {
            return event.contains("Watch") ? Category.TORNADO_WATCH : Category.TORNADO;
        }
        if (event.contains("Severe Thunderstorm")) {
            return event.contains("Watch") ? Category.SEVERE_THUNDERSTORM_WATCH : Category.SEVERE_THUNDERSTORM;
        }
        if (event.contains("Flood")) {
            return event.contains("Watch") ? Category.FLOOD_WATCH : Category.FLOOD;
        }
        if (event.contains("Special Marine")) return Category.SPECIAL_MARINE;
        if (event.equals("Special Weather Statement")) return Category.SPECIAL;
        return null;
    }

    static List<Alert> parse(String json) {
        Object root = new Json(json).value();
        List<Alert> out = new ArrayList<>();
        if (!(root instanceof Map)) return out;
        Object features = ((Map<?, ?>) root).get("features");
        if (!(features instanceof List)) return out;
        for (Object f : (List<?>) features) {
            if (!(f instanceof Map)) continue;
            Map<?, ?> feature = (Map<?, ?>) f;
            Object properties = feature.get("properties");
            String event = properties instanceof Map ? string(((Map<?, ?>) properties).get("event")) : null;
            Category category = categoryOf(event);
            if (category == null) continue;
            Object geometry = feature.get("geometry");
            List<double[]> rings = new ArrayList<>();
            if (geometry instanceof Map) {
                Map<?, ?> g = (Map<?, ?>) geometry;
                String type = string(g.get("type"));
                Object coordinates = g.get("coordinates");
                if ("Polygon".equals(type)) {
                    addRings(coordinates, rings);
                } else if ("MultiPolygon".equals(type) && coordinates instanceof List) {
                    for (Object polygon : (List<?>) coordinates) addRings(polygon, rings);
                }
            }
            if (!rings.isEmpty()) {
                Map<?, ?> props = properties instanceof Map ? (Map<?, ?>) properties : null;
                Instant onset = props == null ? null : instant(props.get("onset"));
                if (onset == null && props != null) onset = instant(props.get("effective"));
                Instant ends = props == null ? null : instant(props.get("ends"));
                if (ends == null && props != null) ends = instant(props.get("expires"));
                Map<?, ?> params = props != null && props.get("parameters") instanceof Map
                        ? (Map<?, ?>) props.get("parameters") : null;
                out.add(new Alert(category, event,
                        props == null ? null : string(props.get("headline")),
                        props == null ? null : string(props.get("description")),
                        props == null ? null : string(props.get("instruction")),
                        details(params), rings, onset, ends, null));
            }
        }
        return out;
    }

    private static String string(Object o) {
        return o instanceof String ? (String) o : null;
    }

    private static String param(Map<?, ?> params, String key) {
        if (params == null) return null;
        Object v = params.get(key);
        if (v instanceof List) {
            List<?> l = (List<?>) v;
            return l.isEmpty() || l.get(0) == null ? null : l.get(0).toString();
        }
        return v == null ? null : v.toString();
    }

    private static String number(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (Character.isDigit(c) || c == '.' || c == '-') i++;
            else break;
        }
        return i > 0 ? s.substring(0, i) : null;
    }

    private static String windText(String raw) {
        String n = number(raw);
        if (n == null) return null;
        String unit = raw.trim().substring(n.length()).trim().replace(" ", "");
        return unit.isEmpty() ? n + "MPH" : n + unit;
    }

    private static List<String> details(Map<?, ?> params) {
        List<String> out = new ArrayList<>();
        String hail = param(params, "hailSize");
        if (hail == null) hail = param(params, "maxHailSize");
        String h = number(hail);
        if (h != null) out.add("Hail: " + h + "IN");
        String tor = param(params, "tornadoDetection");
        if (tor != null) {
            out.add("Tornado: " + ("OBSERVED".equalsIgnoreCase(tor) ? "Observed"
                    : "RADAR INDICATED".equalsIgnoreCase(tor) ? "Possible" : tor));
        }
        String wind = param(params, "windGust");
        if (wind == null) wind = param(params, "maxWindGust");
        String w = windText(wind);
        if (w != null) out.add("Wind: " + w);
        String spout = param(params, "waterspoutDetection");
        if (spout != null) {
            out.add("Waterspout: " + ("OBSERVED".equalsIgnoreCase(spout) ? "Observed" : "Possible"));
        }
        String cause = param(params, "floodCause");
        if (cause != null) out.add("Cause: " + cause);
        return out;
    }

    private static final java.util.regex.Pattern HAIL_NUMERIC_1 =
            java.util.regex.Pattern.compile("(?is)\\bHAIL\\b[^.\\n]{0,80}?(\\d+(?:\\.\\d+)?)\\s*INCH");
    private static final java.util.regex.Pattern HAIL_NUMERIC_2 =
            java.util.regex.Pattern.compile("(?is)(\\d+(?:\\.\\d+)?)\\s*INCH(?:ES)?[^.\\n]{0,40}?\\bHAIL\\b");
    private static final java.util.regex.Pattern HAIL_VERBAL_1 =
            java.util.regex.Pattern.compile("(?is)\\b(PENNY|NICKEL|DIME|QUARTER|HALF DOLLAR|GOLF BALL|PING[- ]PONG|MARBLE|MOTH BALL|PEA|HEN EGG|TENNIS BALL|BASEBALL|SOFTBALL)(?: SIZE)?[^.\\n]{0,40}?\\bHAIL\\b");
    private static final java.util.regex.Pattern HAIL_VERBAL_2 =
            java.util.regex.Pattern.compile("(?is)\\bHAIL\\b[^.\\n]{0,40}?\\b(PENNY|NICKEL|DIME|QUARTER|HALF DOLLAR|GOLF BALL|PING[- ]PONG|MARBLE|MOTH BALL|PEA|HEN EGG|TENNIS BALL|BASEBALL|SOFTBALL)\\b");
    private static final java.util.regex.Pattern WIND_NUMERIC =
            java.util.regex.Pattern.compile("(?is)\\b(?:WINDS?|GUSTS?)\\b[^.\\n]{0,50}?(\\d+)\\s*MPH");

    private static double verbalHailSize(String word) {
        switch (word.toUpperCase(java.util.Locale.ROOT).replace('-', ' ')) {
            case "PEA": return 0.25;
            case "MARBLE": case "MOTH BALL": return 0.50;
            case "DIME": case "PENNY": return 0.75;
            case "NICKEL": return 0.88;
            case "QUARTER": return 1.00;
            case "HALF DOLLAR": return 1.25;
            case "PING PONG": return 1.50;
            case "GOLF BALL": return 1.75;
            case "HEN EGG": return 2.00;
            case "TENNIS BALL": return 2.50;
            case "BASEBALL": return 2.75;
            case "SOFTBALL": return 4.50;
            default: return -1;
        }
    }

    static void enrichDetails(Alert alert, String text) {
        if (text == null || text.isEmpty()) return;
        String clean = text.replace("\u0001", "").replace("\u0003", "").trim();
        if (alert.description == null) alert.description = clean;

        List<String> out = new ArrayList<>();
        if (alert.details != null) out.addAll(alert.details);

        Double hail = null;
        java.util.regex.Matcher m = HAIL_NUMERIC_1.matcher(clean);
        if (m.find()) hail = Double.parseDouble(m.group(1));
        if (hail == null) {
            m = HAIL_NUMERIC_2.matcher(clean);
            if (m.find()) hail = Double.parseDouble(m.group(1));
        }
        if (hail == null) {
            m = HAIL_VERBAL_1.matcher(clean);
            if (m.find()) hail = verbalHailSize(m.group(1));
        }
        if (hail == null) {
            m = HAIL_VERBAL_2.matcher(clean);
            if (m.find()) hail = verbalHailSize(m.group(1));
        }
        if (hail != null && hail > 0) {
            String line = String.format(java.util.Locale.ROOT, "Hail: %.2fIN", hail);
            if (!out.contains(line)) out.add(line);
        }

        m = WIND_NUMERIC.matcher(clean);
        if (m.find()) {
            String line = "Wind: " + m.group(1) + "MPH";
            if (!out.contains(line)) out.add(line);
        }

        alert.details = out;
    }

    static String fetchText(Alert alert) {
        if (alert == null || alert.productId == null) return null;
        try {
            String[] parts = alert.productId.split("-");
            if (parts.length < 4) return null;
            String pil = parts[3];
            String stamp = parts[0];
            java.time.LocalDateTime issued = java.time.LocalDateTime.parse(stamp,
                    java.time.format.DateTimeFormatter.ofPattern("yyyyMMddHHmm"));
            Instant t = issued.toInstant(java.time.ZoneOffset.UTC);
            java.time.format.DateTimeFormatter window =
                    java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm'Z'").withZone(java.time.ZoneOffset.UTC);
            String url = "https://mesonet.agron.iastate.edu/cgi-bin/afos/retrieve.py?pil=" + pil
                    + "&fmt=text&limit=10&order=asc"
                    + "&sdate=" + window.format(t.minusSeconds(30 * 60))
                    + "&edate=" + window.format(t.plusSeconds(30 * 60));
            String body = get(url);

            String best = null;
            int bestScore = -1;
            for (String chunk : body.split("\u0001")) {
                String clean = chunk.replace("\u0003", "").trim();
                if (clean.isEmpty() || !clean.contains(pil)) continue;
                int score = 0;
                if (clean.contains(parts[1])) score += 2;
                if (clean.contains(stamp.substring(6))) score += 2;
                if (score > bestScore) {
                    bestScore = score;
                    best = clean;
                }
            }
            return best;
        } catch (Exception ignored) {
            return null;
        }
    }

    static void enrich(Alert alert) {
        if (alert == null || alert.productId == null || alert.description != null) return;
        enrichDetails(alert, fetchText(alert));
    }

    private static Instant instant(Object o) {
        if (!(o instanceof String)) return null;
        try {
            return Instant.parse((String) o);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String stamp(Instant t) {
        return java.time.format.DateTimeFormatter.ISO_INSTANT.format(t.truncatedTo(java.time.temporal.ChronoUnit.SECONDS));
    }

    private static String colorToString(Color c) {
        return c.getRed() + "," + c.getGreen() + "," + c.getBlue() + "," + c.getAlpha();
    }

    private static Color parseColor(String s) {
        try {
            String[] parts = s.split(",");
            if (parts.length != 4) return null;
            return new Color(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]),
                    Integer.parseInt(parts[2]), Integer.parseInt(parts[3]));
        } catch (Exception e) {
            return null;
        }
    }

    private static void addRings(Object coordinates, List<double[]> rings) {
        if (!(coordinates instanceof List)) return;
        for (Object ring : (List<?>) coordinates) {
            if (!(ring instanceof List)) continue;
            List<?> points = (List<?>) ring;
            double[] flat = new double[points.size() * 2];
            int m = 0;
            for (Object point : points) {
                if (!(point instanceof List)) continue;
                List<?> pair = (List<?>) point;
                if (pair.size() < 2 || !(pair.get(0) instanceof Number) || !(pair.get(1) instanceof Number)) continue;
                flat[m++] = ((Number) pair.get(0)).doubleValue();
                flat[m++] = ((Number) pair.get(1)).doubleValue();
            }
            if (m >= 6) rings.add(m == flat.length ? flat : java.util.Arrays.copyOf(flat, m));
        }
    }

    private static final class Json {
        private final String s;
        private int p;

        Json(String s) { this.s = s; }

        Object value() {
            skip();
            if (p >= s.length()) return null;
            char c = s.charAt(p);
            if (c == '{') return object();
            if (c == '[') return array();
            if (c == '"') return string();
            if (c == 't' || c == 'f') return bool();
            if (c == 'n') { p += 4; return null; }
            return number();
        }

        private Map<String, Object> object() {
            Map<String, Object> map = new LinkedHashMap<>();
            p++;
            skip();
            if (p < s.length() && s.charAt(p) == '}') { p++; return map; }
            while (p < s.length()) {
                skip();
                String key = string();
                skip();
                if (p < s.length() && s.charAt(p) == ':') p++;
                map.put(key, value());
                skip();
                if (p < s.length() && s.charAt(p) == ',') { p++; continue; }
                if (p < s.length() && s.charAt(p) == '}') p++;
                return map;
            }
            return map;
        }

        private List<Object> array() {
            List<Object> list = new ArrayList<>();
            p++;
            skip();
            if (p < s.length() && s.charAt(p) == ']') { p++; return list; }
            while (p < s.length()) {
                list.add(value());
                skip();
                if (p < s.length() && s.charAt(p) == ',') { p++; continue; }
                if (p < s.length() && s.charAt(p) == ']') p++;
                return list;
            }
            return list;
        }

        private String string() {
            StringBuilder b = new StringBuilder();
            p++;
            while (p < s.length()) {
                char c = s.charAt(p++);
                if (c == '"') break;
                if (c == '\\' && p < s.length()) {
                    char e = s.charAt(p++);
                    switch (e) {
                        case 'n': b.append('\n'); break;
                        case 'r': b.append('\r'); break;
                        case 't': b.append('\t'); break;
                        case 'b': b.append('\b'); break;
                        case 'f': b.append('\f'); break;
                        case 'u':
                            if (p + 4 <= s.length()) {
                                b.append((char) Integer.parseInt(s.substring(p, p + 4), 16));
                                p += 4;
                            }
                            break;
                        default: b.append(e);
                    }
                } else {
                    b.append(c);
                }
            }
            return b.toString();
        }

        private Boolean bool() {
            boolean trueValue = s.regionMatches(p, "true", 0, 4);
            p += trueValue ? 4 : 5;
            return trueValue;
        }

        private Double number() {
            int from = p;
            while (p < s.length()) {
                char c = s.charAt(p);
                if ((c >= '0' && c <= '9') || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') p++;
                else break;
            }
            try {
                return Double.parseDouble(s.substring(from, p));
            } catch (NumberFormatException e) {
                return 0.0;
            }
        }

        private void skip() {
            while (p < s.length()) {
                char c = s.charAt(p);
                if (c == ' ' || c == '\n' || c == '\r' || c == '\t') p++;
                else break;
            }
        }
    }
}
