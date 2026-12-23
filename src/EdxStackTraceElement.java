public class EdxStackTraceElement {
    private String className;
    private String methodName;
    private String fileName;
    private int lineNumber;
    private String moduleName;
    private String moduleVersion;
    private boolean nativeMethod;

    static { Dynamicserialize.register("java.lang.StackTraceElement", EdxStackTraceElement.class); }

    public String getClassName() { return className; }
    public void setClassName(String v) { className = v; }
    public String getMethodName() { return methodName; }
    public void setMethodName(String v) { methodName = v; }
    public String getFileName() { return fileName; }
    public void setFileName(String v) { fileName = v; }
    public int getLineNumber() { return lineNumber; }
    public void setLineNumber(int v) { lineNumber = v; }
    public String getModuleName() { return moduleName; }
    public void setModuleName(String v) { moduleName = v; }
    public String getModuleVersion() { return moduleVersion; }
    public void setModuleVersion(String v) { moduleVersion = v; }
    public boolean isNativeMethod() { return nativeMethod; }
    public void setNativeMethod(boolean v) { nativeMethod = v; }
    public void setIsNativeMethod(boolean v) { nativeMethod = v; }

    @Override
    public String toString() {
        String s = (className == null ? "" : className) + "."
                + (methodName == null ? "" : methodName);
        if (fileName != null) s += "(" + fileName;
        if (lineNumber >= 0) s += ":" + lineNumber;
        if (fileName != null) s += ")";
        return s;
    }
}
