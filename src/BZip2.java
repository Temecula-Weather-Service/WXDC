import java.io.IOException;
import java.util.Arrays;

public final class BZip2 {

    private byte[] in;
    private int pos, end;
    private long bits;
    private int bitCount;
    private byte[] outBuf;
    private int outLen;

    private static final byte[] IDENTITY = new byte[256];
    private static final int[] CRC = new int[256];

    static {
        for (int i = 0; i < 256; i++) IDENTITY[i] = (byte) i;
        for (int i = 0; i < 256; i++) {
            int c = i << 24;
            for (int j = 0; j < 8; j++) c = (c & 0x80000000) != 0 ? (c << 1) ^ 0x04c11db7 : c << 1;
            CRC[i] = c;
        }
    }

    private static final class Scratch {
        int[] tt = new int[1 << 16];
        byte[] outBuf = new byte[1 << 16];
        int outLen;
        final int[] limit = new int[6 * 22];
        final int[] base = new int[6 * 22];
        final int[] perm = new int[6 * 258];
        final int[] lengths = new int[258];
        final byte[] selector = new byte[32768];
        final int[] minLen = new int[6];
        final int[] maxLen = new int[6];
        final byte[] mtf = new byte[256];
        final int[] seq = new int[256];
        final int[] freq = new int[256];
        final int[] start = new int[256];
    }

    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    private BZip2() {}

    public static byte[] decompress(byte[] data, int off, int len) throws IOException {
        try {
            return new BZip2().run(data, off, len);
        } catch (IndexOutOfBoundsException e) {
            throw new IOException("Truncated bzip2 stream", e);
        }
    }

    private void ensureBits(int n) throws IOException {
        while (bitCount < n) {
            if (pos >= end) throw new IOException("Truncated bzip2 stream");
            bits = (bits << 8) | (in[pos++] & 0xFFL);
            bitCount += 8;
        }
    }

    private int read(int n) throws IOException {
        ensureBits(n);
        int v = (int) ((bits >>> (bitCount - n)) & ((1L << n) - 1));
        bitCount -= n;
        return (int) v;
    }

    private int peek(int n) throws IOException {
        ensureBits(n);
        return (int) ((bits >>> (bitCount - n)) & ((1L << n) - 1));
    }

    private byte[] run(byte[] data, int off, int len) throws IOException {
        in = data;
        pos = off;
        end = off + len;
        bits = 0;
        bitCount = 0;
        Scratch s = SCRATCH.get();
        outBuf = s.outBuf;
        outLen = 0;
        try {
            if (read(24) != 0x425a68) throw new IOException("Bad bzip2 header");
            int level = read(8);
            if (level < '1' || level > '9') throw new IOException("Bad bzip2 block size");
            while (true) {
                int hi = read(32), lo = read(32);
                long magic = ((hi & 0xFFFFFFFFL) << 16) | ((lo >>> 16) & 0xFFFFL);
                if (magic == 0x177245385090L) break;
                if (magic != 0x314159265359L) throw new IOException("Bad bzip2 block header");
                int crc = ((lo & 0xFFFF) << 16) | read(16);
                block(s, crc);
            }
        } finally {
            s.outBuf = outBuf;
            s.outLen = outLen;
        }
        return Arrays.copyOf(outBuf, outLen);
    }

    private int[] growTt(Scratch s, int[] tt, int need) {
        int[] bigger = Arrays.copyOf(tt, Math.max(tt.length << 1, need));
        s.tt = bigger;
        return bigger;
    }

    private void growOut(int need) {
        outBuf = Arrays.copyOf(outBuf, Math.max(outBuf.length << 1, need));
    }

    private void block(Scratch s, int storedCrc) throws IOException {
        read(1);
        int origPtr = read(24);

        boolean[] inUse = new boolean[256];
        int used16 = read(16);
        for (int i = 0; i < 16; i++) if ((used16 & (0x8000 >>> i)) != 0)
            for (int j = 0; j < 16; j++) if (read(1) == 1) inUse[i * 16 + j] = true;
        int alpha = 0;
        for (int i = 0; i < 256; i++) if (inUse[i]) s.seq[alpha++] = i;
        alpha += 2;

        int groups = read(3);
        int selectors = read(15);
        if (groups < 2 || groups > 6 || selectors < 1 || selectors > s.selector.length)
            throw new IOException("Bad bzip2 selector table");
        byte[] order = new byte[groups];
        for (int i = 0; i < groups; i++) order[i] = (byte) i;
        for (int i = 0; i < selectors; i++) {
            int j = 0;
            while (read(1) == 1) {
                if (++j >= groups) throw new IOException("Bad bzip2 selector");
            }
            byte t = order[j];
            System.arraycopy(order, 0, order, 1, j);
            order[0] = t;
            s.selector[i] = t;
        }

        int[] limit = s.limit, base = s.base, perm = s.perm, lengths = s.lengths;
        for (int g = 0; g < groups; g++) {
            int cur = read(5);
            for (int sym = 0; sym < alpha; sym++) {
                while (read(1) == 1) cur += read(1) == 0 ? 1 : -1;
                if (cur < 1 || cur > 20) throw new IOException("Bad bzip2 code length");
                lengths[sym] = cur;
            }
            int code = 0, idx = 0, mn = 32, mx = 0;
            for (int len = 1; len <= 20; len++) {
                base[g * 22 + len] = idx - code;
                for (int sym = 0; sym < alpha; sym++) if (lengths[sym] == len) {
                    perm[g * 258 + idx++] = sym;
                    code++;
                    if (len < mn) mn = len;
                    if (len > mx) mx = len;
                }
                limit[g * 22 + len] = code - 1;
                code <<= 1;
            }
            s.minLen[g] = mn;
            s.maxLen[g] = mx;
        }

        int[] seq = s.seq, freq = s.freq;
        Arrays.fill(freq, 0);
        byte[] mtf = s.mtf;
        System.arraycopy(IDENTITY, 0, mtf, 0, 256);
        int[] tt = s.tt;
        int n = 0, groupNo = -1, left = 0, g = 0;
        int run = 0, runBit = 1;
        int[] minLen = s.minLen, maxLen = s.maxLen;
        byte[] selector = s.selector;
        while (true) {
            if (left == 0) {
                g = selector[++groupNo];
                left = 50;
            }
            left--;
            int mx = maxLen[g];
            int peeked = peek(mx);
            int len = minLen[g];
            int code = peeked >>> (mx - len);
            while (code > limit[g * 22 + len]) {
                if (len >= mx) throw new IOException("Bad bzip2 Huffman code");
                len++;
                code = (code << 1) | ((peeked >>> (mx - len)) & 1);
            }
            bitCount -= len;
            int sym = perm[g * 258 + code + base[g * 22 + len]];
            if (sym <= 1) {
                run += runBit * (sym + 1);
                runBit <<= 1;
                continue;
            }            if (run > 0) {
                int b = seq[mtf[0] & 0xFF];
                freq[b] += run;
                if (n + run > tt.length) tt = growTt(s, tt, n + run);
                Arrays.fill(tt, n, n + run, b);
                n += run;
                run = 0;
                runBit = 1;
            }
            if (sym == alpha - 1) break;
            int j = sym - 1;
            byte v = mtf[j];
            if (j > 0) System.arraycopy(mtf, 0, mtf, 1, j);
            mtf[0] = v;
            int b = seq[v & 0xFF];
            freq[b]++;
            if (n >= tt.length) tt = growTt(s, tt, n + 1);
            tt[n++] = b;
        }

        int[] start = s.start;
        start[0] = 0;
        for (int i = 1; i < 256; i++) start[i] = start[i - 1] + freq[i - 1];
        for (int i = 0; i < n; i++) tt[start[tt[i] & 0xFF]++] |= i << 8;
        if (origPtr < 0 || origPtr >= n) throw new IOException("Bad bzip2 block pointer");

        byte[] buf = outBuf;
        int olen = outLen;
        int p = tt[origPtr] >>> 8;
        int last = -1, same = 0, crc = -1;
        for (int i = 0; i < n; i++) {
            p = tt[p];
            int b = p & 0xFF;
            p >>>= 8;
            if (same == 4) {
                same = 0;
                if (olen + b > buf.length) {
                    outBuf = Arrays.copyOf(buf, Math.max(buf.length << 1, olen + b));
                    buf = outBuf;
                }
                for (int k = 0; k < b; k++) {
                    buf[olen++] = (byte) last;
                    crc = (crc << 8) ^ CRC[((crc >>> 24) ^ last) & 0xFF];
                }
                continue;
            }
            same = b == last ? same + 1 : 1;
            last = b;
            if (olen == buf.length) {
                outBuf = Arrays.copyOf(buf, buf.length << 1);
                buf = outBuf;
            }
            buf[olen++] = (byte) b;
            crc = (crc << 8) ^ CRC[((crc >>> 24) ^ b) & 0xFF];
        }
        outBuf = buf;
        outLen = olen;
        s.tt = tt;
        if (((crc ^ -1) & 0xFFFFFFFFL) != (storedCrc & 0xFFFFFFFFL))
            throw new IOException("bzip2 block CRC mismatch");
    }
}
