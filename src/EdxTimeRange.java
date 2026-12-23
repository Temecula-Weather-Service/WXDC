import java.util.Arrays;

public class EdxTimeRange {
    private EdxDate start;
    private EdxDate end;

    static { Dynamicserialize.register("com.raytheon.uf.common.time.TimeRange", EdxTimeRange.class); }

    public EdxTimeRange() {}

    public EdxTimeRange(EdxDate start, EdxDate end) {
        this.start = start;
        this.end = end;
    }

    public EdxDate getStart() { return start; }
    public void setStart(EdxDate v) { start = v; }
    public EdxDate getEnd() { return end; }
    public void setEnd(EdxDate v) { end = v; }

    public boolean isValid() {
        return start != null && end != null && start.getTime() != end.getTime();
    }

    @Override
    public String toString() {
        return "TimeRange[" + start + ", " + end + "]";
    }

    public long startMillis() { return start == null ? Long.MIN_VALUE : start.getTime(); }
    public long endMillis() { return end == null ? Long.MIN_VALUE : end.getTime(); }
}
