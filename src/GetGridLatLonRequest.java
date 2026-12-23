public class GetGridLatLonRequest {
    private Envelope envelope;
    private String crsWkt;
    private int nx;
    private int ny;

    static { Dynamicserialize.register("com.raytheon.uf.common.dataaccess.request.GetGridLatLonRequest", GetGridLatLonRequest.class); }

    public Envelope getEnvelope() { return envelope; }
    public void setEnvelope(Envelope v) { envelope = v; }
    public String getCrsWkt() { return crsWkt; }
    public void setCrsWkt(String v) { crsWkt = v; }
    public int getNx() { return nx; }
    public void setNx(int v) { nx = v; }
    public int getNy() { return ny; }
    public void setNy(int v) { ny = v; }
}
