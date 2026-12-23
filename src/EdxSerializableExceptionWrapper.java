import java.util.ArrayList;
import java.util.List;

public class EdxSerializableExceptionWrapper {
    private List<EdxStackTraceElement> stackTrace = new ArrayList<>();
    private String message;
    private String exceptionClass;
    private EdxSerializableExceptionWrapper wrapper;

    static {
        Dynamicserialize.register("com.raytheon.uf.common.serialization.SerializableExceptionWrapper",
                EdxSerializableExceptionWrapper.class);
    }

    public List<EdxStackTraceElement> getStackTrace() { return stackTrace; }
    public void setStackTrace(List<EdxStackTraceElement> v) { stackTrace = v == null ? new ArrayList<>() : v; }
    public String getMessage() { return message; }
    public void setMessage(String v) { message = v; }
    public String getExceptionClass() { return exceptionClass; }
    public void setExceptionClass(String v) { exceptionClass = v; }
    public EdxSerializableExceptionWrapper getWrapper() { return wrapper; }
    public void setWrapper(EdxSerializableExceptionWrapper v) { wrapper = v; }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append(exceptionClass == null ? "Exception" : exceptionClass).append(" exception thrown: ")
                .append(message == null ? "" : message).append('\n');
        if (stackTrace != null) {
            for (EdxStackTraceElement e : stackTrace) sb.append("\tat ").append(e).append('\n');
        }
        if (wrapper != null) sb.append("Caused by: ").append(wrapper);
        return sb.toString();
    }
}
