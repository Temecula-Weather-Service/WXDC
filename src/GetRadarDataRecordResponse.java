import java.util.List;

public class GetRadarDataRecordResponse {
    private List<RadarDataRecord> data;

    static {
        Dynamicserialize.register("com.raytheon.uf.common.dataplugin.radar.response.GetRadarDataRecordResponse",
                GetRadarDataRecordResponse.class);
    }

    public List<RadarDataRecord> getData() { return data; }
    public void setData(List<RadarDataRecord> v) { data = v; }
}
