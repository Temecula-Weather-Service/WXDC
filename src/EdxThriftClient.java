import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;

public class EdxThriftClient {
    private final String host;
    private final int port;
    private final String baseUri;
    private final boolean https;
    private final int connectTimeoutMs;
    private final int readTimeoutMs;

    public EdxThriftClient(String host, int port, String baseUri) {
        this(host, port, baseUri, true, 5000, 30000);
    }

    public EdxThriftClient(String host, int port, String baseUri, boolean https,
                           int connectTimeoutMs, int readTimeoutMs) {
        this.host = host;
        this.port = port;
        this.baseUri = baseUri;
        this.https = https;
        this.connectTimeoutMs = connectTimeoutMs;
        this.readTimeoutMs = readTimeoutMs;
    }

    public static EdxThriftClient fromServerString(String server) {
        String s = server.trim();
        boolean explicitHttps = s.startsWith("https://");
        boolean explicitHttp = s.startsWith("http://");
        if (explicitHttps) s = s.substring(8);
        else if (explicitHttp) s = s.substring(7);
        String host = s;
        int port = -1;
        int slash = s.indexOf('/');
        if (slash >= 0) host = s.substring(0, slash);
        if (host.startsWith("[")) {
            int close = host.indexOf(']');
            if (close > 0) {
                String h = host.substring(1, close);
                host = h;
                if (host.length() < s.length()) {
                    String rest = s.substring(close + 1);
                    if (rest.startsWith(":")) port = Integer.parseInt(rest.substring(1).split("/")[0]);
                }
            }
        } else {
            int colon = host.indexOf(':');
            if (colon > 0) {
                port = Integer.parseInt(host.substring(colon + 1).split("/")[0]);
                host = host.substring(0, colon);
            }
        }
        if (port < 0) port = explicitHttps ? 443 : 9581;
        boolean https = explicitHttps;
        return new EdxThriftClient(host, port, "/services", https, 5000, 30000);
    }

    public Object send(Object request) throws IOException {
        byte[] payload;
        try {
            payload = Dynamicserialize.serialize(request);
        } catch (Exception e) {
            throw new IOException("Failed to serialize " + request.getClass().getSimpleName(), e);
        }
        byte[] bytes;
        try {
            bytes = post(payload);
        } catch (IOException e) {
            throw new IOException("EDEX request failed (" + request.getClass().getSimpleName() + "): " + e.getMessage(), e);
        }
        Object resp;
        try {
            resp = Dynamicserialize.deserialize(bytes);
        } catch (Exception e) {
            throw new IOException("Failed to deserialize EDEX response: " + e, e);
        }
        if (resp instanceof EdxServerErrorResponse) {
            throw new IOException("EDEX server error: " + ((EdxServerErrorResponse) resp).message());
        }
        if (resp == null) {
            throw new IOException("EDEX returned an empty response for " + request.getClass().getSimpleName());
        }
        if (hasException(resp)) {
            throw new IOException("EDEX server error: " + getExceptionString(resp));
        }
        return resp;
    }

    public Object sendRaw(Object request) throws IOException {
        byte[] payload;
        try {
            payload = Dynamicserialize.serialize(request);
        } catch (Exception e) {
            throw new IOException("Failed to serialize " + request.getClass().getSimpleName(), e);
        }
        byte[] bytes;
        try {
            bytes = post(payload);
        } catch (IOException e) {
            throw new IOException("EDEX request failed (" + request.getClass().getSimpleName() + "): " + e.getMessage(), e);
        }
        try {
            return Dynamicserialize.deserialize(bytes);
        } catch (Exception e) {
            throw new IOException("Failed to deserialize EDEX response: " + e, e);
        }
    }

    public boolean reachable() {
        try {
            EdxDate now = new EdxDate(System.currentTimeMillis());
            GetRadarDataRecordRequest req = new GetRadarDataRecordRequest();
            req.setTimeRange(new EdxTimeRange(new EdxDate(now.getTime() - 60_000L), now));
            req.setProductCode(94);
            req.setRadarId("KNKX");
            req.setPrimaryElevationAngle(0.5);
            return sendRaw(req) != null;
        } catch (Exception e) {
            System.err.println("[EDEX] reachability probe failed: " + e.getMessage());
            return false;
        }
    }

    private byte[] post(byte[] payload) throws IOException {
        String url = (https ? "https://" : "http://") + host + ":" + port + baseUri + "/thrift";
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) java.net.URI.create(url).toURL().openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/octet-stream");
            conn.setRequestProperty("Content-Length", String.valueOf(payload.length));
            try (OutputStream os = conn.getOutputStream()) {
                os.write(payload);
                os.flush();
            }
            int code = conn.getResponseCode();
            if (code != 200) {
                throw new IOException("HTTP " + code);
            }
            try (InputStream is = conn.getInputStream()) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf, 0, buf.length)) > 0) bos.write(buf, 0, n);
                return bos.toByteArray();
            }
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static boolean hasException(Object o) {
        try {
            java.lang.reflect.Method m = o.getClass().getMethod("getException");
            Object v = m.invoke(o);
            return v != null;
        } catch (Exception e) {
            return false;
        }
    }

    static String getExceptionString(Object o) {
        try {
            java.lang.reflect.Method m = o.getClass().getMethod("getException");
            Object v = m.invoke(o);
            if (v instanceof EdxServerErrorResponse) return ((EdxServerErrorResponse) v).message();
            return String.valueOf(v);
        } catch (Exception e) {
            return "?";
        }
    }
}
