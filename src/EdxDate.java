public class EdxDate {
    private long time;

    static { Dynamicserialize.register("java.util.Date", EdxDate.class); }

    public EdxDate() {}

    public EdxDate(long timeMillis) {
        this.time = timeMillis;
    }

    public long getTime() { return time; }
    public void setTime(long v) { time = v; }

    @Override
    public String toString() {
        return String.valueOf(time);
    }
}
