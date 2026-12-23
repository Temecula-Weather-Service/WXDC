import java.util.List;

public class RadarDataRecord {
    private byte[] hdf5Data;
    private double trueElevationAngle;
    private int elevationNumber;
    private double elevation;
    private double longitude;
    private double latitude;
    private DataTime dataTime;
    private String volumeCoveragePattern;

    static {
        Dynamicserialize.register("com.raytheon.uf.common.dataplugin.radar.response.RadarDataRecord",
                RadarDataRecord.class);
    }

    public byte[] getHdf5Data() { return hdf5Data; }
    public void setHdf5Data(byte[] v) { hdf5Data = v; }
    public double getTrueElevationAngle() { return trueElevationAngle; }
    public void setTrueElevationAngle(double v) { trueElevationAngle = v; }
    public int getElevationNumber() { return elevationNumber; }
    public void setElevationNumber(int v) { elevationNumber = v; }
    public double getElevation() { return elevation; }
    public void setElevation(double v) { elevation = v; }
    public double getLongitude() { return longitude; }
    public void setLongitude(double v) { longitude = v; }
    public double getLatitude() { return latitude; }
    public void setLatitude(double v) { latitude = v; }
    public DataTime getDataTime() { return dataTime; }
    public void setDataTime(DataTime v) { dataTime = v; }
    public String getVolumeCoveragePattern() { return volumeCoveragePattern; }
    public void setVolumeCoveragePattern(String v) { volumeCoveragePattern = v; }

    @Override
    public String toString() {
        return "RadarDataRecord(" + (dataTime == null ? "?" : dataTime.getRefTime())
                + ", elev=" + elevation + "/" + trueElevationAngle
                + ", lat=" + latitude + ", lon=" + longitude
                + ", hdf5=" + (hdf5Data == null ? 0 : hdf5Data.length) + " bytes)";
    }

    public static long[] times(List<RadarDataRecord> records) {
        if (records == null) return new long[0];
        long[] out = new long[records.size()];
        for (int i = 0; i < records.size(); i++) {
            DataTime t = records.get(i).getDataTime();
            out[i] = t == null || t.getRefTime() == null ? Long.MIN_VALUE : t.getRefTime().getTime();
        }
        return out;
    }

    public static RadarDataRecord nearest(long millis, List<RadarDataRecord> records) {
        if (records == null) return null;
        RadarDataRecord best = null;
        long bestDiff = Long.MAX_VALUE;
        for (RadarDataRecord r : records) {
            DataTime t = r.getDataTime();
            long rt = t == null || t.getRefTime() == null ? Long.MIN_VALUE : t.getRefTime().getTime();
            long diff = Math.abs(rt - millis);
            if (diff < bestDiff) {
                bestDiff = diff;
                best = r;
            }
        }
        return bestDiff == Long.MAX_VALUE ? null : best;
    }
}
