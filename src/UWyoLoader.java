import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class UWyoLoader {

    private static final HttpClient CLIENT =
            HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(20))
                    .build();

    private static final Pattern PRE_BLOCK = Pattern.compile("(?is)<pre[^>]*>(.*?)</pre>");
    private static final Pattern BR_TAG = Pattern.compile("(?i)<br\\s*/?>");
    private static final Pattern ANY_TAG = Pattern.compile("<[^>]+>");
    private static final Pattern LATITUDE = Pattern.compile(
            "(?i)latitude\\s*:?\\s*(?:<[^>]*>\\s*)*(-?\\d+(?:\\.\\d+)?)");
    private static final Pattern WORD = Pattern.compile("\\S+");

    public static SoundingData load(
            String station,
            String datetime
    ) throws Exception {

        String encodedDate = URLEncoder.encode(
                datetime, StandardCharsets.UTF_8
        );

        String url =
                "https://weather.uwyo.edu/wsgi/sounding" +
                        "?datetime=" + encodedDate +
                        "&id=" + URLEncoder.encode(
                        station, StandardCharsets.UTF_8
                ) +
                        "&src=FM35&type=TEXT%3ALIST";

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(40))
                .header("User-Agent", "WXDC/1.0")
                .GET()
                .build();

        HttpResponse<String> response = CLIENT.send(
                request,
                HttpResponse.BodyHandlers.ofString(
                        StandardCharsets.UTF_8
                )
        );

        if (response.statusCode() != 200) {
            throw new Exception(
                    "UWyo returned HTTP " + response.statusCode()
            );
        }

        return parse(response.body(), station, datetime);
    }

    static SoundingData parse(
            String html,
            String station,
            String datetime
    ) throws Exception {

        Matcher matcher = PRE_BLOCK.matcher(html);

        if (!matcher.find()) {
            throw new Exception(
                    "No sounding table found. The station or date " +
                            "may not have available data.\n" +
                            html.substring(0, Math.min(html.length(), 500))
            );
        }

        String table = ANY_TAG.matcher(BR_TAG.matcher(matcher.group(1)).replaceAll("\n"))
                .replaceAll(" ")
                .replace("&nbsp;", " ")
                .replace("&gt;", ">")
                .replace("&lt;", "<")
                .replace("&amp;", "&")
                .replace("\r", "");

        String[] lines = table.split("\n");

        SoundingData sounding = new SoundingData();
        sounding.station = station;
        sounding.datetime = datetime;

        Matcher lat = LATITUDE.matcher(html);
        if (lat.find()) {
            sounding.latitude = Double.parseDouble(lat.group(1));
        }

        List<String> names = new ArrayList<>();
        List<Integer> ends = new ArrayList<>();
        double toKnots = 1.0;
        boolean unitsChecked = false;

        for (String line : lines) {

            if (line.trim().isEmpty()) {
                continue;
            }

            if (names.isEmpty()) {
                String upper = line.toUpperCase();
                if (upper.contains("PRES") && upper.contains("HGHT")
                        && upper.contains("TEMP") && upper.contains("DWPT")) {
                    Matcher word = WORD.matcher(upper);
                    while (word.find()) {
                        names.add(word.group());
                        ends.add(word.end());
                    }
                }
                continue;
            }

            if (!unitsChecked && line.contains("hPa")) {
                unitsChecked = true;
                if (line.contains("m/s")) {
                    toKnots = 1.943844;
                }
                continue;
            }

            double pressure = column(line, names, ends, "PRES");
            if (!Double.isFinite(pressure) || pressure <= 0) {
                continue;
            }

            double speed = column(line, names, ends, "SKNT");
            if (!Double.isFinite(speed)) {
                speed = column(line, names, ends, "SPED") * toKnots;
            }

            sounding.addLevel(new SoundingData.Level(
                    pressure,
                    column(line, names, ends, "HGHT"),
                    column(line, names, ends, "TEMP"),
                    column(line, names, ends, "DWPT"),
                    column(line, names, ends, "DRCT"),
                    speed
            ));
        }

        if (names.isEmpty()) {
            throw new Exception(
                    "Could not find the PRES/HGHT/TEMP/DWPT table."
            );
        }

        if (sounding.levels.isEmpty()) {
            throw new Exception(
                    "The sounding table contained no usable observations."
            );
        }

        return sounding;
    }

    private static double column(
            String line, List<String> names, List<Integer> ends, String name
    ) {
        int i = names.indexOf(name);
        if (i < 0) {
            return Double.NaN;
        }
        int from = i == 0 ? 0 : Math.min(ends.get(i - 1), line.length());
        int to = Math.min(ends.get(i), line.length());
        try {
            double value = Double.parseDouble(line.substring(from, to).trim());
            return value <= -900 ? Double.NaN : value;
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }
}
