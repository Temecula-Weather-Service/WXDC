import java.io.*;
import java.util.Arrays;
import java.util.zip.*;

final class Compression {
    private Compression() {}

    static final int MAX_OUTPUT = 1 << 29;

    static boolean isGzip(byte[] d) { return d.length > 2 && (d[0] & 255) == 0x1f && (d[1] & 255) == 0x8b; }
    static boolean isUnixZ(byte[] d) { return d.length > 3 && (d[0] & 255) == 0x1f && (d[1] & 255) == 0x9d; }
    static boolean isBzip2(byte[] d, int off) {
        return d.length > off + 10 && d[off] == 'B' && d[off + 1] == 'Z' && d[off + 2] == 'h'
                && d[off + 3] >= '1' && d[off + 3] <= '9';
    }
    static boolean isZlib(byte[] d, int off) {
        return d.length > off + 2 && d[off] == 0x78 && (((d[off] & 255) << 8) | (d[off + 1] & 255)) % 31 == 0;
    }

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[1 << 16];
        for (int n; (n = in.read(buf)) > 0; ) {
            if (out.size() + n > MAX_OUTPUT) throw new IOException("decompressed data too large");
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    static byte[] gunzip(byte[] d) throws IOException {
        return readAll(new GZIPInputStream(new ByteArrayInputStream(d)));
    }

    static byte[] inflateFrames(byte[] d, int off) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(1 << 26, Math.max(1 << 16, (d.length - off) * 2)));
        byte[] buf = new byte[1 << 16];
        while (isZlib(d, off)) {
            Inflater inf = new Inflater();
            try {
                inf.setInput(d, off, d.length - off);
                while (!inf.finished()) {
                    int n = inf.inflate(buf);
                    if (n == 0 && (inf.needsInput() || inf.needsDictionary())) throw new IOException("truncated zlib frame");
                    out.write(buf, 0, n);
                    if (out.size() > MAX_OUTPUT) throw new IOException("decompressed data too large");
                }
                off = d.length - inf.getRemaining();
            } catch (DataFormatException e) {
                throw new IOException("bad zlib frame", e);
            } finally {
                inf.end();
            }
        }
        out.write(d, off, d.length - off);
        return out.toByteArray();
    }

    static byte[] uncompressZ(byte[] d) throws IOException {
        int maxBits = d[2] & 0x1f;
        boolean block = (d[2] & 0x80) != 0;
        if (maxBits < 9 || maxBits > 16) throw new IOException("unsupported .Z code width " + maxBits);
        int[] prefix = new int[1 << maxBits];
        byte[] suffix = new byte[1 << maxBits], stack = new byte[1 << maxBits];
        byte[] out = new byte[Math.max(1 << 16, Math.min(1 << 27, d.length * 4))];
        int olen = 0;
        int bits = 9, next = block ? 257 : 256, prev = -1, first = 0;
        long pos = 24, groupStart = 24, end = (long) d.length * 8;
        while (true) {
            if (next > (1 << bits) - 1 && bits < maxBits) {

                pos = groupStart + ((pos - groupStart + bits * 8L - 1) / (bits * 8L)) * bits * 8L;
                groupStart = pos;
                bits++;
            }
            if (pos + bits > end) break;
            int code;
            int byteIdx = (int) (pos >> 3), bitOff = (int) (pos & 7);
            if (byteIdx + 4 <= d.length) {
                int lit = (d[byteIdx] & 0xFF) | ((d[byteIdx + 1] & 0xFF) << 8)
                        | ((d[byteIdx + 2] & 0xFF) << 16) | ((d[byteIdx + 3] & 0xFF) << 24);
                code = (lit >>> bitOff) & ((1 << bits) - 1);
                pos += bits;
            } else {
                code = 0;
                for (int i = 0; i < bits; i++, pos++)
                    code |= ((d[(int) (pos >> 3)] >> (pos & 7)) & 1) << i;
            }
            if (block && code == 256) {
                pos = groupStart + ((pos - groupStart + bits * 8L - 1) / (bits * 8L)) * bits * 8L;
                groupStart = pos;
                bits = 9; next = 257; prev = -1;
                continue;
            }
            if (prev < 0) {
                if (code > 255) throw new IOException("corrupt .Z data");
                if (olen == out.length) out = Arrays.copyOf(out, out.length << 1);
                out[olen++] = (byte) code;
                first = code; prev = code;
                continue;
            }
            int cur = code, sp = 0;
            if (code >= next) {
                if (code > next) throw new IOException("corrupt .Z data");
                stack[sp++] = (byte) first;
                cur = prev;
            }
            while (cur > 255) { stack[sp++] = suffix[cur]; cur = prefix[cur]; }
            first = cur;
            if (olen + sp + 1 > out.length) out = Arrays.copyOf(out, Math.max(out.length << 1, olen + sp + 1));
            out[olen++] = (byte) cur;
            for (int k = sp - 1; k >= 0; k--) out[olen++] = stack[k];
            if (next < (1 << maxBits)) { prefix[next] = prev; suffix[next] = (byte) first; next++; }
            prev = code;
            if (olen > MAX_OUTPUT) throw new IOException("decompressed data too large");
        }
        return Arrays.copyOf(out, olen);
    }

    static byte[] bunzip2(byte[] d, int off) throws IOException {
        return BZip2.decompress(d, off, d.length - off);
    }
}
