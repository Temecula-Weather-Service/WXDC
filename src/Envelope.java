public class Envelope {
    private double minx;
    private double miny;
    private double maxx;
    private double maxy;

    static { Dynamicserialize.register("org.locationtech.jts.geometry.Envelope", Envelope.class); }

    public Envelope() {}
    public Envelope(double minx, double miny, double maxx, double maxy) {
        this.minx = minx; this.miny = miny; this.maxx = maxx; this.maxy = maxy;
    }

    public double getMinx() { return minx; }
    public void setMinx(double v) { minx = v; }
    public double getMiny() { return miny; }
    public void setMiny(double v) { miny = v; }
    public double getMaxx() { return maxx; }
    public void setMaxx(double v) { maxx = v; }
    public double getMaxy() { return maxy; }
    public void setMaxy(double v) { maxy = v; }
}
