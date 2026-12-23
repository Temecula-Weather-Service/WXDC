import java.io.IOException;
import java.time.Instant;
import ucar.ma2.Array;
import ucar.nc2.Attribute;
import ucar.nc2.NetcdfFile;
import ucar.nc2.Variable;

public final class EdxHdf5 {
    private static final double KT_TO_MS = 1.943844;

    private EdxHdf5() {}

    public static RadarSweep decode(byte[] hdf5, RadarSweep.Kind kind, double latitude, double longitude,
                                    double elevation, Instant time, String site) throws IOException {
        if (hdf5 == null || hdf5.length < 8) throw new IOException("Empty radar HDF5 payload");
        NetcdfFile file = ucar.nc2.NetcdfFiles.openInMemory("edex-radar", hdf5);
        try {
            Variable dataVar = file.findVariable("Data");
            if (dataVar == null) throw new IOException("Radar HDF5 has no Data dataset");
            Array data = dataVar.read();
            int[] shape = data.getShape();
            if (shape.length == 3 && shape[0] != 1) {
                throw new IOException("Radar Data has " + shape[0] + " elevations; expected a single elevation");
            }
            int radials, gates;
            if (shape.length == 2) {
                radials = shape[0];
                gates = shape[1];
            } else if (shape.length == 3) {
                radials = shape[1];
                gates = shape[2];
            } else {
                throw new IOException("Radar Data must be 2D (or 3D with one elevation), got "
                        + shape.length + "D " + java.util.Arrays.toString(shape));
            }
            int[] codes = readCodes(data);
            if (codes.length != radials * gates) {
                throw new IOException("Radar Data has " + codes.length + " codes, expected " + (radials * gates));
            }

            Variable anglesVar = file.findVariable("Angles");
            if (anglesVar == null) throw new IOException("Radar HDF5 has no Angles dataset (raster sweeps are not supported)");
            float[] edgeAz = toFloatArray(anglesVar.read());
            float[] azimuth = new float[radials];
            float[] width = new float[radials];
            if (edgeAz.length == radials + 1) {
                boolean closes = edgeAz[radials] >= edgeAz[0] + 359f
                        || Math.abs(edgeAz[radials] - edgeAz[radials - 1]) < 1e-3f;
                if (closes && edgeAz[radials] - edgeAz[0] >= 359f) {
                    for (int i = 0; i < radials; i++) azimuth[i] = edgeAz[i];
                    double step = (edgeAz[radials] - edgeAz[0]) / radials;
                    for (int i = 0; i < radials; i++) width[i] = (float) step;
                } else {
                    for (int i = 0; i < radials; i++) azimuth[i] = edgeAz[i];
                    float step = 1f;
                    if (radials > 1) {
                        double sum = 0;
                        for (int i = 1; i < radials; i++) sum += edgeAz[i] - edgeAz[i - 1];
                        step = (float) (sum / (radials - 1));
                    }
                    for (int i = 0; i < radials; i++) width[i] = step;
                }
            } else if (edgeAz.length == radials) {
                for (int i = 0; i < radials; i++) azimuth[i] = edgeAz[i];
                float step = 1f;
                if (radials > 1) {
                    double sum = 0;
                    for (int i = 1; i < radials; i++) sum += edgeAz[i] - edgeAz[i - 1];
                    step = (float) (sum / (radials - 1));
                }
                for (int i = 0; i < radials; i++) width[i] = step;
            } else {
                throw new IOException("Angles length " + edgeAz.length + " does not match " + radials + " radials");
            }

            int maxCode = 0;
            for (int c : codes) maxCode = Math.max(maxCode, c);

            double min = Double.NaN;
            double inc = Double.NaN;
            Variable thresholdsVar = file.findVariable("Thresholds");
            if (thresholdsVar != null) {
                int[] th = readInts(thresholdsVar.read());
                if (th.length >= 2) {
                    min = th[0] / 10.0;
                    inc = th[1] / 10.0;
                }
            }
            if (Double.isNaN(min) || Double.isNaN(inc) || inc == 0) {
                Double scale = attrDouble(dataVar, "scale_factor");
                Double offset = attrDouble(dataVar, "add_offset");
                if (scale != null && offset != null) {
                    min = offset;
                    inc = scale;
                }
            }
            if (Double.isNaN(min) || Double.isNaN(inc) || inc == 0) {
                throw new IOException("Radar HDF5 has no usable Thresholds/scale_factor (cannot convert codes)");
            }

            boolean velocity = kind == RadarSweep.Kind.VELOCITY || kind == RadarSweep.Kind.SPECTRUM_WIDTH;
            double toKnots = velocity ? KT_TO_MS : 1.0;
            int lutLen = Math.max(2, maxCode + 1);
            float[] lut = new float[lutLen];
            lut[0] = Float.NaN;
            for (int i = 1; i < lutLen; i++) lut[i] = (float) ((min + i * inc) * toKnots);

            double gateSpacing = defaultGateSpacing(kind);
            Double gs = attrDouble(dataVar, "gateSpacing", "gate_spacing", "gate_size", "rangeStep", "range_step", "rdaStep");
            if (gs != null && gs > 0) gateSpacing = gs;

            double maxAbsKnots = 0;
            for (int i = 0; i < lutLen; i++) maxAbsKnots = Math.max(maxAbsKnots, Math.abs(lut[i]));
            double nyquist = velocity ? maxAbsKnots / KT_TO_MS : Double.NaN;

            RadarSweep sweep = new RadarSweep();
            sweep.kind = kind;
            sweep.site = site == null ? "" : site;
            sweep.latitude = latitude;
            sweep.longitude = longitude;
            sweep.elevation = elevation;
            sweep.time = time;
            sweep.firstGate = 0;
            sweep.gateSpacing = gateSpacing;
            sweep.nyquist = nyquist;
            sweep.azimuth = azimuth;
            sweep.width = width;
            sweep.lut = lut;
            sweep.levels = new char[radials][];
            int idx = 0;
            for (int r = 0; r < radials; r++) {
                char[] row = new char[gates];
                for (int g = 0; g < gates; g++) row[g] = (char) codes[idx++];
                sweep.levels[r] = row;
            }
            return sweep;
        } finally {
            file.close();
        }
    }

    private static int[] readCodes(Array data) throws IOException {
        Object flat = data.get1DJavaArray(data.getDataType());
        if (flat instanceof byte[]) {
            byte[] b = (byte[]) flat;
            int[] codes = new int[b.length];
            for (int i = 0; i < b.length; i++) codes[i] = data.isUnsigned() ? (b[i] & 0xFF) : b[i];
            return codes;
        }
        if (flat instanceof short[]) {
            short[] b = (short[]) flat;
            int[] codes = new int[b.length];
            for (int i = 0; i < b.length; i++) codes[i] = b[i];
            return codes;
        }
        if (flat instanceof int[]) {
            int[] b = (int[]) flat;
            return b.clone();
        }
        if (flat instanceof long[]) {
            long[] b = (long[]) flat;
            int[] codes = new int[b.length];
            for (int i = 0; i < b.length; i++) codes[i] = (int) Math.max(Integer.MIN_VALUE, Math.min(Integer.MAX_VALUE, b[i]));
            return codes;
        }
        if (flat instanceof float[]) {
            float[] b = (float[]) flat;
            int[] codes = new int[b.length];
            for (int i = 0; i < b.length; i++) codes[i] = (int) Math.rint(b[i]);
            return codes;
        }
        if (flat instanceof double[]) {
            double[] b = (double[]) flat;
            int[] codes = new int[b.length];
            for (int i = 0; i < b.length; i++) codes[i] = (int) Math.rint(b[i]);
            return codes;
        }
        throw new IOException("Unsupported radar Data array type: " + flat.getClass().getName());
    }

    private static int[] readInts(Array arr) throws IOException {
        Object flat = arr.get1DJavaArray(arr.getDataType());
        if (flat instanceof short[]) {
            short[] b = (short[]) flat;
            int[] a = new int[b.length];
            for (int i = 0; i < b.length; i++) a[i] = b[i];
            return a;
        }
        if (flat instanceof int[]) return ((int[]) flat).clone();
        if (flat instanceof byte[]) {
            byte[] b = (byte[]) flat;
            int[] a = new int[b.length];
            for (int i = 0; i < b.length; i++) a[i] = arr.isUnsigned() ? (b[i] & 0xFF) : b[i];
            return a;
        }
        if (flat instanceof long[]) {
            long[] b = (long[]) flat;
            int[] a = new int[b.length];
            for (int i = 0; i < b.length; i++) a[i] = (int) b[i];
            return a;
        }
        if (flat instanceof float[]) {
            float[] b = (float[]) flat;
            int[] a = new int[b.length];
            for (int i = 0; i < b.length; i++) a[i] = (int) b[i];
            return a;
        }
        if (flat instanceof double[]) {
            double[] b = (double[]) flat;
            int[] a = new int[b.length];
            for (int i = 0; i < b.length; i++) a[i] = (int) b[i];
            return a;
        }
        throw new IOException("Unsupported array type: " + flat.getClass().getName());
    }

    private static float[] toFloatArray(Array arr) throws IOException {
        Object flat = arr.get1DJavaArray(arr.getDataType());
        if (flat instanceof float[]) return ((float[]) flat).clone();
        if (flat instanceof double[]) {
            double[] b = (double[]) flat;
            float[] a = new float[b.length];
            for (int i = 0; i < b.length; i++) a[i] = (float) b[i];
            return a;
        }
        if (flat instanceof int[]) {
            int[] b = (int[]) flat;
            float[] a = new float[b.length];
            for (int i = 0; i < b.length; i++) a[i] = b[i];
            return a;
        }
        if (flat instanceof short[]) {
            short[] b = (short[]) flat;
            float[] a = new float[b.length];
            for (int i = 0; i < b.length; i++) a[i] = b[i];
            return a;
        }
        if (flat instanceof byte[]) {
            byte[] b = (byte[]) flat;
            float[] a = new float[b.length];
            for (int i = 0; i < b.length; i++) a[i] = arr.isUnsigned() ? (b[i] & 0xFF) : b[i];
            return a;
        }
        throw new IOException("Unsupported Angles array type: " + flat.getClass().getName());
    }

    private static Double attrDouble(Variable v, String... names) {
        for (Attribute at : v.attributes()) {
            for (String n : names) {
                if (n.equals(at.getName())) {
                    ucar.ma2.Array values = at.getValues();
                    if (values.getSize() == 0) return null;
                    Object first = values.get1DJavaArray(values.getDataType());
                    Double number = firstNumber(first);
                    if (number != null) return number;
                }
            }
        }
        return null;
    }

    private static Double firstNumber(Object value) {
        if (value instanceof Number) return ((Number) value).doubleValue();
        if (value instanceof Object[]) {
            Object[] a = (Object[]) value;
            if (a.length > 0) return firstNumber(a[0]);
            return null;
        }
        if (value instanceof double[]) {
            double[] a = (double[]) value;
            return a.length > 0 ? (double) a[0] : null;
        }
        if (value instanceof int[]) {
            int[] a = (int[]) value;
            return a.length > 0 ? (double) a[0] : null;
        }
        if (value instanceof long[]) {
            long[] a = (long[]) value;
            return a.length > 0 ? (double) a[0] : null;
        }
        if (value instanceof short[]) {
            short[] a = (short[]) value;
            return a.length > 0 ? (double) a[0] : null;
        }
        if (value instanceof float[]) {
            float[] a = (float[]) value;
            return a.length > 0 ? (double) a[0] : null;
        }
        if (value instanceof byte[]) {
            byte[] a = (byte[]) value;
            return a.length > 0 ? (double) (a[0] & 0xFF) : null;
        }
        return null;
    }

    private static double defaultGateSpacing(RadarSweep.Kind kind) {
        switch (kind) {
            case VELOCITY:
            case SPECTRUM_WIDTH:
            case ZDR:
            case CC:
            case KDP:
            case PHI:
                return 250;
            default:
                return 1000;
        }
    }
}
