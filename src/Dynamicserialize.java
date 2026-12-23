import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class Dynamicserialize {
    public static final byte VOID = 1;
    public static final byte STOP = 0;
    public static final byte BOOL = 2;
    public static final byte BYTE = 3;
    public static final byte I16 = 6;
    public static final byte I32 = 8;
    public static final byte I64 = 10;
    public static final byte DOUBLE = 4;
    public static final byte FLOAT32 = 64;
    public static final byte STRING = 11;
    public static final byte LIST = 15;
    public static final byte SET = 14;
    public static final byte MAP = 13;
    public static final byte STRUCT = 12;

    static final String MESSAGE_NAME = "dynamicSerialize";
    private static final String ENUM_SET_FQCN = "java.util.EnumSet";
    private static final String REGULAR_ENUM_SET_FQCN = "java.util.RegularEnumSet";

    private static final Map<String, Class<?>> FQCN_TO_CLASS = new HashMap<>();
    private static final Map<Class<?>, String> CLASS_TO_FQCN = new HashMap<>();
    private static final Set<String> warnedUnknown = new HashSet<>();

    static {
        registerAll();
    }

    public static void register(String fqcn, Class<?> c) {
        FQCN_TO_CLASS.put(fqcn, c);
        CLASS_TO_FQCN.put(c, fqcn);
    }

    public static void registerAll() {
        register("com.raytheon.uf.common.dataplugin.radar.request.GetRadarDataRecordRequest",
                GetRadarDataRecordRequest.class);
        register("com.raytheon.uf.common.dataplugin.radar.response.GetRadarDataRecordResponse",
                GetRadarDataRecordResponse.class);
        register("com.raytheon.uf.common.dataplugin.radar.response.RadarDataRecord",
                RadarDataRecord.class);
        register("com.raytheon.uf.common.time.TimeRange", EdxTimeRange.class);
        register("com.raytheon.uf.common.time.DataTime", DataTime.class);
        register("java.util.Date", EdxDate.class);
        register("com.raytheon.uf.common.dataaccess.request.GetGridLatLonRequest",
                GetGridLatLonRequest.class);
        register("com.raytheon.uf.common.dataaccess.response.GetGridLatLonResponse",
                GetGridLatLonResponse.class);
        register("org.locationtech.jts.geometry.Envelope", Envelope.class);
        register("com.raytheon.uf.common.serialization.comm.response.ServerErrorResponse",
                EdxServerErrorResponse.class);
        register("com.raytheon.uf.common.serialization.SerializableExceptionWrapper",
                EdxSerializableExceptionWrapper.class);
        register("java.lang.StackTraceElement", EdxStackTraceElement.class);
    }

    public static Class<?> forFqcn(String fqcn) {
        return FQCN_TO_CLASS.get(fqcn);
    }

    public static String fqcnOf(Class<?> c) {
        return CLASS_TO_FQCN.get(c);
    }

    public static byte[] serialize(Object obj) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bos);
        out.writeInt(VERSION_1 | VOID);
        writeString(out, MESSAGE_NAME);
        out.writeInt(0);
        writeStruct(out, obj);
        out.flush();
        return bos.toByteArray();
    }

    public static Object deserialize(byte[] bytes) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
        int first = in.readInt();
        if (first < 0) {
            if ((first & 0xFFFF0000) != VERSION_1) throw new IOException("Unknown Thrift version " + first);
            readString(in);
        } else {
            in.readFully(new byte[first]);
            in.readByte();
        }
        in.readInt();
        String fqcn = readClassName(in);
        return readStructPayload(in, fqcn);
    }

    static void writeString(DataOutputStream out, String s) throws IOException {
        byte[] b = s.getBytes("UTF-8");
        out.writeInt(b.length);
        out.write(b);
    }

    static String readString(DataInputStream in) throws IOException {
        int len = in.readInt();
        if (len < 0) throw new IOException("Invalid string length " + len);
        byte[] b = new byte[len];
        in.readFully(b);
        return new String(b, "UTF-8");
    }

    private static final int VERSION_1 = 0x80010000;

    static String readClassName(DataInputStream in) throws IOException {
        return readString(in).replace('_', '.');
    }

    static void writeStruct(DataOutputStream out, Object obj) throws IOException {
        if (obj == null) return;
        if (obj instanceof EdxEnumSet) {
            writeString(out, ENUM_SET_FQCN);
            writeEnumSetBody(out, (EdxEnumSet) obj);
            return;
        }
        String fqcn = fqcnOf(obj.getClass());
        if (fqcn == null) fqcn = obj.getClass().getName();
        writeString(out, fqcn);

        if (obj instanceof EdxDate d) {
            out.writeLong(d.getTime());
            return;
        }
        if (obj instanceof EdxTimeRange r) {
            out.writeLong(r.startMillis());
            out.writeLong(r.endMillis());
            return;
        }
        if (obj instanceof Envelope e) {
            out.writeDouble(e.getMinx());
            out.writeDouble(e.getMaxx());
            out.writeDouble(e.getMiny());
            out.writeDouble(e.getMaxy());
            return;
        }
        List<Method> getters = collectGetters(obj.getClass());
        int fid = 1;
        for (Method m : getters) {
            String name = getterFieldName(m);
            Object val;
            try {
                val = m.invoke(obj);
            } catch (Exception e) {
                continue;
            }
            if (val == null) continue;
            byte type = lookupType(val);
            writeFieldBegin(out, name, type, fid);
            writeValue(out, type, val);
            fid++;
        }
        out.write(STOP);
    }

    static void writeEnumSetBody(DataOutputStream out, EdxEnumSet set) throws IOException {
        out.writeInt(set.values.size());
        writeString(out, set.enumClass);
        for (String v : set.values) writeString(out, v);
    }

    static void writeFieldBegin(DataOutputStream out, String name, byte type, int id) throws IOException {
        out.write(type);
        writeString(out, name);
        out.writeShort(id);
    }

    static void writeValue(DataOutputStream out, int type, Object val) throws IOException {
        switch (type) {
            case BOOL: out.write(val instanceof Boolean && (Boolean) val ? 1 : 0); break;
            case BYTE: out.write(((Number) val).byteValue()); break;
            case I16: out.writeShort(((Number) val).shortValue()); break;
            case I32: out.writeInt(((Number) val).intValue()); break;
            case I64: out.writeLong(((Number) val).longValue()); break;
            case DOUBLE: out.writeDouble((Double) val); break;
            case FLOAT32: out.writeInt(Float.floatToIntBits((Float) val)); break;
            case STRING: writeString(out, (String) val); break;
            case LIST: writeList(out, val); break;
            case SET: writeSet(out, (Set<?>) val); break;
            case MAP: writeMap(out, (Map<?, ?>) val); break;
            case STRUCT: writeStruct(out, val); break;
            default: throw new IOException("Unsupported type " + type);
        }
    }

    static void writeList(DataOutputStream out, Object val) throws IOException {
        if (val instanceof byte[]) {
            byte[] a = (byte[]) val;
            out.write(BYTE);
            out.writeInt(a.length);
            out.write(a);
            return;
        }
        if (val instanceof double[]) {
            double[] a = (double[]) val;
            out.write(DOUBLE);
            out.writeInt(a.length);
            for (double v : a) out.writeDouble(v);
            return;
        }
        if (val instanceof float[]) {
            float[] a = (float[]) val;
            out.write(FLOAT32);
            out.writeInt(a.length);
            for (float v : a) out.writeInt(Float.floatToIntBits(v));
            return;
        }
        if (val instanceof int[]) {
            int[] a = (int[]) val;
            out.write(I32);
            out.writeInt(a.length);
            for (int v : a) out.writeInt(v);
            return;
        }
        if (val instanceof long[]) {
            long[] a = (long[]) val;
            out.write(I64);
            out.writeInt(a.length);
            for (long v : a) out.writeLong(v);
            return;
        }
        if (val instanceof short[]) {
            short[] a = (short[]) val;
            out.write(I16);
            out.writeInt(a.length);
            for (short v : a) out.writeShort(v);
            return;
        }
        if (val instanceof boolean[]) {
            boolean[] a = (boolean[]) val;
            out.write(BOOL);
            out.writeInt(a.length);
            for (boolean v : a) out.write(v ? 1 : 0);
            return;
        }
        List<?> list = (List<?>) val;
        if (list.isEmpty()) {
            out.write(STRUCT);
            out.writeInt(0);
            return;
        }
        byte elem = lookupType(list.get(0));
        out.write(elem);
        out.writeInt(list.size());
        for (Object o : list) writeValue(out, elem, o);
    }

    static void writeSet(DataOutputStream out, Set<?> set) throws IOException {
        out.write(VOID);
        out.writeInt(set.size());
        for (Object o : set) writeValue(out, STRUCT, o);
    }

    static void writeMap(DataOutputStream out, Map<?, ?> map) throws IOException {
        out.write(VOID);
        out.write(VOID);
        out.writeInt(map.size());
        for (Map.Entry<?, ?> e : map.entrySet()) {
            writeValue(out, STRUCT, e.getKey());
            writeValue(out, STRUCT, e.getValue());
        }
    }

    static byte lookupType(Object val) {
        if (val instanceof byte[]) return LIST;
        if (val instanceof double[]) return LIST;
        if (val instanceof float[]) return LIST;
        if (val instanceof int[]) return LIST;
        if (val instanceof long[]) return LIST;
        if (val instanceof short[]) return LIST;
        if (val instanceof boolean[]) return LIST;
        if (val instanceof Boolean) return BOOL;
        if (val instanceof Byte) return BYTE;
        if (val instanceof Short) return I16;
        if (val instanceof Integer) return I32;
        if (val instanceof Long) return I64;
        if (val instanceof Float) return FLOAT32;
        if (val instanceof Double) return DOUBLE;
        if (val instanceof String) return STRING;
        if (val instanceof List) return LIST;
        if (val instanceof Set) return SET;
        if (val instanceof Map) return MAP;
        return STRUCT;
    }

    static List<Method> collectGetters(Class<?> c) {
        List<Method> result = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Class<?> cl = c; cl != null && cl != Object.class; cl = cl.getSuperclass()) {
            for (Method m : cl.getDeclaredMethods()) {
                if (m.isSynthetic() || m.isBridge()) continue;
                if (m.getParameterCount() != 0) continue;
                if (m.getReturnType() == void.class) continue;
                if (!m.getName().startsWith("get")) continue;
                if (m.getName().equals("getClass")) continue;
                if (m.getReturnType() == Class.class) continue;
                String field = getterFieldName(m);
                if (seen.contains(field)) continue;
                seen.add(field);
                result.add(m);
            }
        }
        java.util.Collections.reverse(result);
        return result;
    }

    static String getterFieldName(Method m) {
        String n = m.getName().substring(3);
        if (n.isEmpty()) return n;
        return Character.toLowerCase(n.charAt(0)) + n.substring(1);
    }

    static Object readStructPayload(DataInputStream in, String fqcn) throws IOException {
        if (fqcn.equals(ENUM_SET_FQCN) || fqcn.equals(REGULAR_ENUM_SET_FQCN)) return readEnumSet(in);
        if (fqcn.contains("$")) return new EdxEnum(fqcn, readEnumValue(in));

        switch (fqcn) {
            case "java.util.Date":
                return new EdxDate(in.readLong());
            case "java.sql.Timestamp":
                return new EdxDate(in.readLong());
            case "com.raytheon.uf.common.time.TimeRange":
                return new EdxTimeRange(new EdxDate(in.readLong()), new EdxDate(in.readLong()));
            case "org.locationtech.jts.geometry.Envelope": {
                double minx = in.readDouble(), maxx = in.readDouble(), miny = in.readDouble(), maxy = in.readDouble();
                return new Envelope(minx, miny, maxx, maxy);
            }
            case "java.lang.StackTraceElement": {
                EdxStackTraceElement e = new EdxStackTraceElement();
                e.setClassName(readString(in));
                e.setMethodName(readString(in));
                e.setFileName(readString(in));
                e.setLineNumber(in.readInt());
                return e;
            }
        }
        Class<?> c = FQCN_TO_CLASS.get(fqcn);
        if (c == null) {
            warnUnknown(fqcn);
            skipStructPayload(in);
            return null;
        }
        Object obj = newInstance(c);
        while (true) {
            int type = in.readByte() & 0xFF;
            if (type == STOP) break;
            String fieldName = readString(in);
            in.readShort();
            Object val = readValue(in, type);
            if (type != VOID) setField(c, obj, fieldName, val);
        }
        return obj;
    }

    static Object readValue(DataInputStream in, int type) throws IOException {
        switch (type) {
            case VOID: return null;
            case BOOL: return in.readByte() != 0;
            case BYTE: return in.readByte();
            case I16: return (short) in.readShort();
            case I32: return in.readInt();
            case I64: return in.readLong();
            case DOUBLE: return in.readDouble();
            case FLOAT32: return Float.intBitsToFloat(in.readInt());
            case STRING: return readString(in);
            case LIST: return readList(in);
            case SET: return readSet(in);
            case MAP: return readMap(in);
            case STRUCT: return readStructPayload(in, readClassName(in));
            default: throw new IOException("Unsupported type " + type);
        }
    }

    static String readEnumValue(DataInputStream in) throws IOException {
        int type = in.readByte() & 0xFF;
        if (type == STOP) return null;
        String name = readString(in);
        in.readShort();
        String value = null;
        if (type == STRING && name.equals("__enumValue__")) value = readString(in);
        else skipValue(in, type);
        while (true) {
            int t = in.readByte() & 0xFF;
            if (t == STOP) break;
            String n = readString(in);
            in.readShort();
            skipValue(in, t);
        }
        return value;
    }

    static EdxEnumSet readEnumSet(DataInputStream in) throws IOException {
        int size = in.readInt();
        String enumClass = readString(in);
        List<String> values = new ArrayList<>(size);
        for (int i = 0; i < size; i++) values.add(readString(in));
        return new EdxEnumSet(enumClass, values);
    }

    static Object readList(DataInputStream in) throws IOException {
        int elem = in.readByte() & 0xFF;
        int size = in.readInt();
        switch (elem) {
            case BYTE: {
                byte[] a = new byte[size];
                for (int i = 0; i < size; i++) a[i] = in.readByte();
                return a;
            }
            case I16: {
                short[] a = new short[size];
                for (int i = 0; i < size; i++) a[i] = in.readShort();
                return a;
            }
            case I32: {
                int[] a = new int[size];
                for (int i = 0; i < size; i++) a[i] = in.readInt();
                return a;
            }
            case I64: {
                long[] a = new long[size];
                for (int i = 0; i < size; i++) a[i] = in.readLong();
                return a;
            }
            case DOUBLE: {
                double[] a = new double[size];
                for (int i = 0; i < size; i++) a[i] = in.readDouble();
                return a;
            }
            case FLOAT32: {
                float[] a = new float[size];
                for (int i = 0; i < size; i++) a[i] = Float.intBitsToFloat(in.readInt());
                return a;
            }
            case BOOL: {
                boolean[] a = new boolean[size];
                for (int i = 0; i < size; i++) a[i] = in.readByte() != 0;
                return a;
            }
            default: {
                List<Object> result = new ArrayList<>(size);
                for (int i = 0; i < size; i++) result.add(readValue(in, elem));
                return result;
            }
        }
    }

    static Set<?> readSet(DataInputStream in) throws IOException {
        in.readByte();
        int size = in.readInt();
        Set<Object> result = new LinkedHashSet<>();
        for (int i = 0; i < size; i++) result.add(readValue(in, STRUCT));
        return result;
    }

    static Map<?, ?> readMap(DataInputStream in) throws IOException {
        in.readByte();
        in.readByte();
        int size = in.readInt();
        Map<Object, Object> result = new LinkedHashMap<>();
        for (int i = 0; i < size; i++) {
            result.put(readValue(in, STRUCT), readValue(in, STRUCT));
        }
        return result;
    }

    static void skipStructPayload(DataInputStream in) throws IOException {
        while (true) {
            int type = in.readByte() & 0xFF;
            if (type == STOP) break;
            readString(in);
            in.readShort();
            skipValue(in, type);
        }
    }

    static void skipStruct(DataInputStream in) throws IOException {
        readStructPayload(in, readClassName(in));
    }

    static void skipValue(DataInputStream in, int type) throws IOException {
        switch (type) {
            case VOID: break;
            case BOOL: in.readByte(); break;
            case BYTE: in.readByte(); break;
            case I16: in.readShort(); break;
            case I32: in.readInt(); break;
            case I64: in.readLong(); break;
            case DOUBLE: in.readDouble(); break;
            case FLOAT32: in.readInt(); break;
            case STRING: readString(in); break;
            case STRUCT: skipStruct(in); break;
            case LIST: {
                int elem = in.readByte() & 0xFF;
                int size = in.readInt();
                for (int i = 0; i < size; i++) skipValue(in, elem);
                break;
            }
            case SET: {
                in.readByte();
                int size = in.readInt();
                for (int i = 0; i < size; i++) skipValue(in, STRUCT);
                break;
            }
            case MAP: {
                in.readByte();
                in.readByte();
                int size = in.readInt();
                for (int i = 0; i < 2 * size; i++) skipValue(in, STRUCT);
                break;
            }
            default: throw new IOException("Unsupported skip type " + type);
        }
    }

    static boolean setField(Class<?> c, Object obj, String fieldName, Object val) {
        String setter = "set" + Character.toUpperCase(fieldName.charAt(0)) + fieldName.substring(1);
        Method m = findSetter(c, setter, val == null ? Object.class : val.getClass());
        if (m == null) return false;
        Class<?> param = m.getParameterTypes()[0];
        Object arg = coerce(val, param);
        if (arg == null && val != null) return false;
        try {
            m.invoke(obj, arg);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static Method findSetter(Class<?> c, String name, Class<?> valType) {
        Method best = null;
        for (Method m : c.getMethods()) {
            if (m.getParameterCount() != 1 || !m.getName().equals(name)) continue;
            Class<?> p = m.getParameterTypes()[0];
            if (p.isAssignableFrom(valType) || (p.isPrimitive() && wrapper(p).isAssignableFrom(valType))) {
                if (best == null || isMoreSpecific(p, best.getParameterTypes()[0])) best = m;
            }
        }
        return best;
    }

    static boolean isMoreSpecific(Class<?> a, Class<?> b) {
        if (a.equals(b)) return false;
        if (b.isPrimitive()) return true;
        if (a.isPrimitive()) return false;
        return b.isAssignableFrom(a);
    }

    static Class<?> wrapper(Class<?> p) {
        if (p == boolean.class) return Boolean.class;
        if (p == byte.class) return Byte.class;
        if (p == short.class) return Short.class;
        if (p == int.class) return Integer.class;
        if (p == long.class) return Long.class;
        if (p == float.class) return Float.class;
        if (p == double.class) return Double.class;
        if (p == char.class) return Character.class;
        return Object.class;
    }

    static Object coerce(Object val, Class<?> param) {
        if (val == null) return null;
        if (param.isInstance(val)) return val;
        if (param == Object.class) return val;
        if (param.isArray()) {
            if (param == byte[].class && val instanceof List) return toBytes((List<?>) val);
            if (param == double[].class && val instanceof List) return toDoubles((List<?>) val);
            if (param == float[].class && val instanceof List) return toFloats((List<?>) val);
            if (param == int[].class && val instanceof List) return toInts((List<?>) val);
            if (param == long[].class && val instanceof List) return toLongs((List<?>) val);
            if (param == short[].class && val instanceof List) return toShorts((List<?>) val);
            if (param == boolean[].class && val instanceof List) return toBooleans((List<?>) val);
            if (val.getClass().isArray() && param.getComponentType().isAssignableFrom(val.getClass().getComponentType())) return val;
        }
        if (param.isEnum() && val instanceof EdxEnum) return null;
        return val;
    }

    static byte[] toBytes(List<?> list) {
        byte[] a = new byte[list.size()];
        for (int i = 0; i < a.length; i++) a[i] = ((Number) list.get(i)).byteValue();
        return a;
    }

    static double[] toDoubles(List<?> list) {
        double[] a = new double[list.size()];
        for (int i = 0; i < a.length; i++) a[i] = ((Number) list.get(i)).doubleValue();
        return a;
    }

    static float[] toFloats(List<?> list) {
        float[] a = new float[list.size()];
        for (int i = 0; i < a.length; i++) a[i] = ((Number) list.get(i)).floatValue();
        return a;
    }

    static int[] toInts(List<?> list) {
        int[] a = new int[list.size()];
        for (int i = 0; i < a.length; i++) a[i] = ((Number) list.get(i)).intValue();
        return a;
    }

    static long[] toLongs(List<?> list) {
        long[] a = new long[list.size()];
        for (int i = 0; i < a.length; i++) a[i] = ((Number) list.get(i)).longValue();
        return a;
    }

    static short[] toShorts(List<?> list) {
        short[] a = new short[list.size()];
        for (int i = 0; i < a.length; i++) a[i] = ((Number) list.get(i)).shortValue();
        return a;
    }

    static boolean[] toBooleans(List<?> list) {
        boolean[] a = new boolean[list.size()];
        for (int i = 0; i < a.length; i++) a[i] = (Boolean) list.get(i);
        return a;
    }

    private static Object newInstance(Class<?> c) throws IOException {
        try {
            Constructor<?> ctor = c.getDeclaredConstructor();
            ctor.setAccessible(true);
            return ctor.newInstance();
        } catch (Exception e) {
            throw new IOException("Cannot instantiate " + c.getName() + ": " + e, e);
        }
    }

    private static void warnUnknown(String fqcn) {
        if (warnedUnknown.add(fqcn)) {
            System.err.println("[dynamicserialize] warning: unknown EDEX class " + fqcn + " (skipped)");
        }
    }
}
