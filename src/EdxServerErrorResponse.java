public class EdxServerErrorResponse {
    private Object exception;

    static {
        Dynamicserialize.register("com.raytheon.uf.common.serialization.comm.response.ServerErrorResponse",
                EdxServerErrorResponse.class);
    }

    public Object getException() { return exception; }
    public void setException(Object v) { exception = v; }

    public String message() {
        if (exception == null) return "unknown EDEX server error";
        String s = String.valueOf(exception);
        if (exception instanceof EdxSerializableExceptionWrapper) return ((EdxSerializableExceptionWrapper) exception).toString();
        return s;
    }
}
