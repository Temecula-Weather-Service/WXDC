import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;
import java.util.function.Predicate;
import java.util.regex.*;

public final class Level3Decoder {
    private Level3Decoder() {}

    private static final Pattern WMO = Pattern.compile(
            "((?:SD|NX|NO)US\\d\\d [A-Z0-9]{4} \\d{6})[^\\r\\n]*\\r\\r\\n(?:([A-Z0-9]{4,6}) *\\r\\r\\n)?");

    public interface Handler {
        void product(Level3Product p);
        void error(String name, Exception e);
    }

    public static void decodeFile(Path path, Handler h) throws IOException {
        walk(path.getFileName().toString(), Files.readAllBytes(path), h, 0);
    }

    public static List<Level3Product> decodeAll(String name, byte[] data) {
        return decodeAllMatching(name, data, null);
    }

    public static List<Level3Product> decodeAllMatching(String name, byte[] data,
                                                        Predicate<Level3Product> accept) {
        List<Level3Product> out = new ArrayList<>();
        walk(name, data, new Handler() {
            public void product(Level3Product p) { out.add(p); }
            public void error(String n, Exception e) {                      }
        }, 0, accept);
        return out;
    }

    public record Member(String name, byte[] bytes) {}

    public static List<Member> extractMatchingMembers(String tarName, byte[] tarData,
                                                       Predicate<Level3Product> accept) {
        List<Member> out = new ArrayList<>();
        try {
            byte[] d = tarData;
            if (Compression.isGzip(d)) d = Compression.gunzip(d);
            else if (Compression.isUnixZ(d)) d = Compression.uncompressZ(d);
            else if (Compression.isBzip2(d, 0)) d = Compression.bunzip2(d, 0);
            if (!isTar(d)) {
                Level3Product p = probe(tarName, d);
                if (p != null && accept.test(p)) out.add(new Member(tarName, tarData));
                return out;
            }
            for (int off = 0; off + 512 <= d.length && d[off] != 0;) {
                String name = new String(d, off, 100, StandardCharsets.US_ASCII).split("\0", 2)[0];
                String sz = new String(d, off + 124, 12, StandardCharsets.US_ASCII).replace('\0', ' ').trim();
                long size = sz.isEmpty() ? 0 : Long.parseLong(sz, 8);
                byte type = d[off + 156];
                off += 512;
                if (size < 0 || off + size > d.length) break;
                if ((type == '0' || type == 0) && size > 0) {
                    byte[] member = Arrays.copyOfRange(d, off, off + (int) size);
                    Level3Product p = probe(name, member);
                    if (p != null && accept.test(p)) out.add(new Member(name, member));
                }
                off += ((int) ((size + 511) / 512) * 512);
            }
        } catch (Exception ignored) {}
        return out;
    }

    private static void walk(String name, byte[] data, Handler h, int depth) {
        walk(name, data, h, depth, null);
    }

    private static void walk(String name, byte[] data, Handler h, int depth,
                             Predicate<Level3Product> accept) {
        try {
            if (depth < 4 && Compression.isGzip(data)) { walk(name, Compression.gunzip(data), h, depth + 1, accept); return; }
            if (depth < 4 && Compression.isUnixZ(data)) { walk(name, Compression.uncompressZ(data), h, depth + 1, accept); return; }
            if (depth < 4 && Compression.isBzip2(data, 0)) { walk(name, Compression.bunzip2(data, 0), h, depth + 1, accept); return; }
            if (isTar(data)) { walkTar(data, h, depth, accept); return; }
            if (accept != null) {
                Level3Product header = probe(name, data);
                if (header != null && !accept.test(header)) return;
            }
            h.product(decode(name, data));
        } catch (Exception e) {
            h.error(name, e);
        }
    }

    static boolean isTar(byte[] d) {
        return d.length >= 512 && new String(d, 257, 5, StandardCharsets.US_ASCII).equals("ustar");
    }

    private static void walkTar(byte[] d, Handler h, int depth) throws IOException {
        walkTar(d, h, depth, null);
    }

    private static void walkTar(byte[] d, Handler h, int depth,
                                Predicate<Level3Product> accept) throws IOException {
        for (int off = 0; off + 512 <= d.length && d[off] != 0; ) {
            String name = new String(d, off, 100, StandardCharsets.US_ASCII).split("\0", 2)[0];
            String sz = new String(d, off + 124, 12, StandardCharsets.US_ASCII).replace('\0', ' ').trim();
            long size = sz.isEmpty() ? 0 : Long.parseLong(sz, 8);
            byte type = d[off + 156];
            off += 512;
            if (size < 0 || off + size > d.length) throw new IOException("truncated tar at " + name);
            if ((type == '0' || type == 0) && size > 0)
                walk(name, Arrays.copyOfRange(d, off, off + (int) size), h, depth + 1, accept);
            off += (int) ((size + 511) / 512 * 512);
        }
    }

    static Level3Product probe(String name, byte[] data) {
        try {
            Level3Product p = new Level3Product();
            p.source = name;
            byte[] d = data;
            int bodyStart = readWmo(p, d);
            if (Compression.isZlib(d, bodyStart)) {
                d = Compression.inflateFrames(d, bodyStart);
                readWmo(p, d);
            }
            if (p.wmoHeader.startsWith("NOUS")) {
                p.code = 75;
                return p;
            }
            int start = findMessage(d);
            if (start < 0) {

                if (name != null && name.length() >= 3 && (p.awipsId == null || p.awipsId.isEmpty())) {
                    String head = name.substring(0, 3).toUpperCase(Locale.ROOT);
                    if (head.matches("N[A-Z0-9][A-Z0-9]")) {
                        p.awipsId = head;
                        return p;
                    }
                }
                return null;
            }
            ByteBuffer b = ByteBuffer.wrap(d, start, d.length - start).slice();
            p.code = b.getShort();
            int date = u16(b);
            p.messageTime = time(date, b.getInt());
            b.getInt();
            p.sourceId = b.getShort();
            b.getShort();
            b.getShort();
            if (p.code == 2) return p;
            b.getShort();
            p.latitude = b.getInt() / 1000.0;
            p.longitude = b.getInt() / 1000.0;
            p.heightFeet = b.getShort();
            b.getShort();
            p.operationalMode = b.getShort();
            p.vcp = b.getShort();
            p.sequenceNumber = b.getShort();
            p.volumeNumber = b.getShort();
            int volDay = u16(b);
            p.volumeTime = time(volDay, b.getInt());
            int genDay = u16(b);
            p.productTime = time(genDay, b.getInt());
            p.dependent[0] = b.getShort();
            p.dependent[1] = b.getShort();
            p.elevationNumber = b.getShort();
            p.dependent[2] = b.getShort();
            if (p.elevationNumber > 0) p.elevationAngle = p.dependent[2] / 10.0;

            if ((p.awipsId == null || p.awipsId.isEmpty()) && name != null && name.length() >= 3) {
                String head = name.substring(0, 3).toUpperCase(Locale.ROOT);
                if (head.matches("N[A-Z0-9][A-Z0-9]")) p.awipsId = head;
            }
            return p;
        } catch (Exception e) {
            return null;
        }
    }

    public static Level3Product decode(String name, byte[] data) throws IOException {
        Level3Product p = new Level3Product();
        p.source = name;
        int bodyStart = readWmo(p, data);
        if (Compression.isZlib(data, bodyStart)) {
            data = Compression.inflateFrames(data, bodyStart);
            readWmo(p, data);
        }
        if (p.wmoHeader.startsWith("NOUS")) {
            p.code = 75;
            p.textPages.add(new String(data, StandardCharsets.US_ASCII));
            return p;
        }
        int start = findMessage(data);
        if (start < 0) throw new IOException("no Level III message found (is this a Level II file?)");
        ByteBuffer b = ByteBuffer.wrap(data, start, data.length - start).slice();
        try {
            readMessage(p, b);
        } catch (RuntimeException e) {
            throw new IOException("corrupt or truncated product (code " + p.code + "): " + e, e);
        }
        return p;
    }

    private static int readWmo(Level3Product p, byte[] d) {
        String head = new String(d, 0, Math.min(d.length, 80), StandardCharsets.ISO_8859_1);
        Matcher m = WMO.matcher(head);
        if (!m.find()) return 0;
        p.wmoHeader = m.group(1);
        if (m.group(2) != null) p.awipsId = m.group(2);
        return m.end();
    }

    private static int findMessage(byte[] d) {
        ByteBuffer b = ByteBuffer.wrap(d);
        for (int i = 0; i < 300 && i + 36 <= d.length; i++) {
            int code = b.getShort(i), date = b.getShort(i + 2) & 0xffff;
            int time = b.getInt(i + 4), len = b.getInt(i + 8);
            if (code < 0 || code > 299 || (date != 0 && (date < 7000 || date > 40000)) || time < 0 || time > 86400
                    || len < 18 || b.getShort(i + 18) != -1) continue;
            if (code == 2 || (i + 120 <= d.length && b.getShort(i + 30) == code)) return i;
        }
        return -1;
    }

    private static Instant time(int day, int seconds) {
        return Instant.ofEpochSecond((day - 1L) * 86400 + seconds);
    }

    private static int u16(ByteBuffer b) { return b.getShort() & 0xffff; }

    private static void readMessage(Level3Product p, ByteBuffer b) throws IOException {
        p.code = b.getShort();
        int date = u16(b);
        p.messageTime = time(date, b.getInt());
        int length = b.getInt();
        p.sourceId = b.getShort();
        b.getShort();
        b.getShort();
        if (p.code == 2) {
            p.generalStatus = new byte[b.remaining()];
            b.get(p.generalStatus);
            return;
        }
        if (length > b.limit()) p.warnings.add("message says " + length + " bytes, file has " + b.limit());

        b.getShort();
        p.latitude = b.getInt() / 1000.0;
        p.longitude = b.getInt() / 1000.0;
        p.heightFeet = b.getShort();
        b.getShort();
        p.operationalMode = b.getShort();
        p.vcp = b.getShort();
        p.sequenceNumber = b.getShort();
        p.volumeNumber = b.getShort();
        int volDay = u16(b);
        p.volumeTime = time(volDay, b.getInt());
        int genDay = u16(b);
        p.productTime = time(genDay, b.getInt());
        p.dependent[0] = b.getShort();
        p.dependent[1] = b.getShort();
        p.elevationNumber = b.getShort();
        p.dependent[2] = b.getShort();
        for (int i = 0; i < 16; i++) p.thresholds[i] = u16(b);
        for (int i = 3; i < 10; i++) p.dependent[i] = b.getShort();
        p.version = b.get();
        b.get();
        long sym = b.getInt() & 0xffffffffL, graph = b.getInt() & 0xffffffffL, tab = b.getInt() & 0xffffffffL;
        if (p.elevationNumber > 0) p.elevationAngle = p.dependent[2] / 10.0;
        p.scale = LevelScale.forProduct(p.code, p.thresholds);

        int headLen = b.position();
        if (Compression.isBzip2(b.array(), b.arrayOffset() + headLen)) {
            byte[] body = Compression.bunzip2(b.array(), b.arrayOffset() + headLen);
            ByteBuffer all = ByteBuffer.allocate(headLen + body.length);
            ByteBuffer head = b.duplicate();
            head.position(0).limit(headLen);
            all.put(head).put(body).position(0);
            b = all.slice();
        }

        if (p.code == 62 || p.code == 73 || p.code == 75 || p.code == 82) {
            if (sym != 0) { b.position((int) sym * 2); readPages(p, b); }
            if (graph != 0) {
                b.position((int) (graph - 1) * 2);
                p.graphicPages.add(Packets.readAll(p, b, b.limit(), false, 0));
            }
        } else if (p.code == 74) {
            b.position((int) sym * 2);
            p.textPages.add(Packets.ascii(b, b.remaining()));
        } else {
            if (sym != 0) readSymbology(p, b, (int) sym * 2);
            if (graph != 0) readGraphic(p, b, (int) graph * 2);
            if (tab != 0) readTabular(p, b, (int) tab * 2);
        }
    }

    private static void expectBlock(ByteBuffer b, int id) throws IOException {
        if (b.getShort() != -1 || b.getShort() != id) throw new IOException("bad header for block " + id);
    }

    private static void readSymbology(Level3Product p, ByteBuffer b, int at) throws IOException {
        b.position(at);
        expectBlock(b, 1);
        b.getInt();
        int layers = u16(b);
        for (int i = 0; i < layers; i++) {
            b.getShort();
            int len = b.getInt();
            int end = b.position() + len;
            if (len < 0 || end > b.limit()) throw new IOException("symbology layer overruns file");
            p.symbols.addAll(Packets.readAll(p, b, end, true, i));
            b.position(end);
        }
    }

    private static void readGraphic(Level3Product p, ByteBuffer b, int at) throws IOException {
        b.position(at);
        expectBlock(b, 2);
        b.getInt();
        int pages = u16(b);
        for (int i = 0; i < pages; i++) {
            b.getShort();
            int len = u16(b);
            int end = b.position() + len;
            p.graphicPages.add(Packets.readAll(p, b, end, false, i));
            b.position(end);
        }
    }

    private static void readTabular(Level3Product p, ByteBuffer b, int at) throws IOException {
        b.position(at);
        expectBlock(b, 3);
        b.getInt();
        b.position(b.position() + 120);
        readPages(p, b);
    }

    private static void readPages(Level3Product p, ByteBuffer b) throws IOException {
        if (b.getShort() != -1) throw new IOException("bad tabular divider");
        int pages = b.getShort();
        for (int i = 0; i < pages; i++) {
            StringBuilder s = new StringBuilder();
            for (int n; (n = b.getShort()) != -1; ) s.append(Packets.ascii(b, n)).append('\n');
            p.textPages.add(s.toString());
        }
    }
}
