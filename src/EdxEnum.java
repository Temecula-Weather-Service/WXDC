public class EdxEnum {
    private final String fqcn;
    private final String value;

    public EdxEnum(String fqcn, String value) {
        this.fqcn = fqcn;
        this.value = value;
    }

    public String getValue() { return value; }

    @Override
    public String toString() {
        return fqcn + "." + value;
    }
}
