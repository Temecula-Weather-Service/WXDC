public class GetRadarDataRecordRequest {
    private EdxTimeRange timeRange;
    private int productCode;
    private String radarId;
    private double primaryElevationAngle;

    static {
        Dynamicserialize.register("com.raytheon.uf.common.dataplugin.radar.request.GetRadarDataRecordRequest",
                GetRadarDataRecordRequest.class);
    }

    public EdxTimeRange getTimeRange() { return timeRange; }
    public void setTimeRange(EdxTimeRange v) { timeRange = v; }
    public int getProductCode() { return productCode; }
    public void setProductCode(int v) { productCode = v; }
    public String getRadarId() { return radarId; }
    public void setRadarId(String v) { radarId = v; }
    public double getPrimaryElevationAngle() { return primaryElevationAngle; }
    public void setPrimaryElevationAngle(double v) { primaryElevationAngle = v; }
}
