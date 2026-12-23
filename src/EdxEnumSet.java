import java.util.ArrayList;
import java.util.List;

public class EdxEnumSet {
    public final String enumClass;
    public final List<String> values;

    public EdxEnumSet(String enumClass, List<String> values) {
        this.enumClass = enumClass;
        this.values = values == null ? new ArrayList<>() : new ArrayList<>(values);
    }

    public boolean contains(String name) {
        return values.contains(name);
    }

    @Override
    public String toString() {
        return "EnumSet(" + enumClass + " " + values + ")";
    }
}
