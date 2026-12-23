import java.util.Arrays;

public class GetGridLatLonResponse {
    private double[] lats;
    private double[] lons;
    private int nx;
    private int ny;

    static { Dynamicserialize.register("com.raytheon.uf.common.dataaccess.response.GetGridLatLonResponse", GetGridLatLonResponse.class); }

    public double[] getLats() { return lats; }
    public void setLats(double[] v) { lats = v; }
    public double[] getLons() { return lons; }
    public void setLons(double[] v) { lons = v; }
    public int getNx() { return nx; }
    public void setNx(int v) { nx = v; }
    public int getNy() { return ny; }
    public void setNy(int v) { ny = v; }

    @Override
    public String toString() {
        return "GetGridLatLonResponse(nx=" + nx + ", ny=" + ny + ", lats=" + (lats == null ? "null" : Arrays.toString(lats))
                + ", lons=" + (lons == null ? "null" : Arrays.toString(lons)) + ")";
    }
}
