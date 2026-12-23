import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

public final class EdxRadar {

    // These are the product codes assigned by AWIPS Level2BaseRadar when it
    // decodes NEXRAD Level II ARCH/AR2V data. They are NOT the Level III
    // product codes (94/99) used for N0Q/N0U products.
    private static final int BASE_REFLECTIVITY = 300;
    private static final int BASE_VELOCITY = 301;

    private EdxRadar() {}

    public static int productId(String awipsCode) {
        if (awipsCode == null) return -1;
        String c = awipsCode.trim().toUpperCase(Locale.ROOT);
        if (c.length() < 3) return -1;
        // The public EDEX RadarRecord table stores Level II base moments as
        // 300 (reflectivity) and 301 (velocity). The other IDs commonly seen
        // in N0Q/N0U/N0W/etc. are Level III product codes and must not be sent
        // for a Level II GetRadarDataRecordRequest.
        return switch (c.charAt(2)) {
            case 'Q' -> BASE_REFLECTIVITY; // N0Q / Level II reflectivity
            case 'U' -> BASE_VELOCITY;     // N0U / Level II velocity
            default -> -1;                // Not emitted by AWIPS Level2BaseRadar
        };
    }

    public static double elevationForTilt(int tilt) {
        double[] angles = {0.5, 1.5, 2.4, 3.4};
        return angles[Math.max(0, Math.min(angles.length - 1, tilt))];
    }

    public static List<RadarDataRecord> fetch(String radarId, int productId, double elevation,
                                             Instant start, Instant end) throws IOException {
        EdxThriftClient client = EdxThriftClient.fromServerString(EdexManager.getServer());
        GetRadarDataRecordRequest request = new GetRadarDataRecordRequest();
        request.setTimeRange(new EdxTimeRange(new EdxDate(start.toEpochMilli()), new EdxDate(end.toEpochMilli())));
        request.setProductCode(productId);
        request.setRadarId(radarId);
        request.setPrimaryElevationAngle(elevation);
        Object response = client.send(request);
        if (!(response instanceof GetRadarDataRecordResponse)) {
            throw new IOException("Unexpected EDEX response type: " + response.getClass().getName());
        }
        List<RadarDataRecord> data = ((GetRadarDataRecordResponse) response).getData();
        int count = data == null ? 0 : data.size();
        System.out.println("[EDEX] Level II query site=" + radarId
                + " productCode=" + productId + " elevation=" + elevation
                + " start=" + start + " end=" + end + " records=" + count);
        return data == null ? List.of() : data;
    }

    public static RadarSweep decode(RadarDataRecord record, RadarSweep.Kind kind, String site) throws IOException {
        if (record == null) throw new IOException("No radar record");
        if (record.getHdf5Data() == null) throw new IOException("Radar record has no HDF5 data");
        DataTime time = record.getDataTime();
        Instant instant = Instant.EPOCH;
        if (time != null && time.getRefTime() != null) instant = Instant.ofEpochMilli(time.getRefTime().getTime());
        double elevation = record.getElevation();
        if (Double.isNaN(elevation) || elevation == 0) elevation = record.getTrueElevationAngle();
        return EdxHdf5.decode(record.getHdf5Data(), kind, record.getLatitude(), record.getLongitude(),
                elevation, instant, site);
    }

    public static RadarSweep decode(byte[] hdf5, RadarSweep.Kind kind, double latitude, double longitude,
                                    double elevation, Instant time, String site) throws IOException {
        return EdxHdf5.decode(hdf5, kind, latitude, longitude, elevation, time, site);
    }
}
