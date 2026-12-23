public class DataTime {
    private EdxDate refTime;
    private int fcstTime;
    private EdxTimeRange validPeriod;
    private EdxEnumSet utilityFlags;
    private double levelValue;
    private Object levelType;

    static { Dynamicserialize.register("com.raytheon.uf.common.time.DataTime", DataTime.class); }

    public EdxDate getRefTime() { return refTime; }
    public void setRefTime(EdxDate v) { refTime = v; }
    public int getFcstTime() { return fcstTime; }
    public void setFcstTime(int v) { fcstTime = v; }
    public EdxTimeRange getValidPeriod() { return validPeriod; }
    public void setValidPeriod(EdxTimeRange v) { validPeriod = v; }
    public EdxEnumSet getUtilityFlags() { return utilityFlags; }
    public void setUtilityFlags(EdxEnumSet v) { utilityFlags = v; }
    public double getLevelValue() { return levelValue; }
    public void setLevelValue(double v) { levelValue = v; }
    public Object getLevelType() { return levelType; }
    public void setLevelType(Object v) { levelType = v; }

    public long refTimeMillis() {
        return refTime == null ? Long.MIN_VALUE : refTime.getTime();
    }

    @Override
    public String toString() {
        return "DataTime(" + refTime + ", fcst=" + fcstTime + ", flags=" + utilityFlags + ")";
    }
}
