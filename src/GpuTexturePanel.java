import com.jogamp.common.nio.Buffers;
import com.jogamp.opengl.*;
import com.jogamp.opengl.awt.GLJPanel;

import java.awt.RenderingHints;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.lang.ref.ReferenceQueue;
import java.lang.ref.WeakReference;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

final class GpuTexturePanel extends GLJPanel implements GLEventListener {

    interface Scene {
        void paint(Frame f);
    }

    private static final long TEXTURE_BUDGET = 512L << 20;

    private volatile Scene scene;
    private final Frame frame = new Frame();

    private Prog images, radarProg, lineProg;
    private boolean radarFailed;
    private int unitQuad;
    private int white;
    private int maxTexture = 4096;
    private float maxLine = 1f;
    private boolean failedOnce;

    private final ReferenceQueue<Object> dead = new ReferenceQueue<>();
    private final LinkedHashMap<Key, Res> cache = new LinkedHashMap<>(256, 0.75f, true);
    private long cacheBytes;
    private final IdentityHashMap<float[], int[]> lineBuffers = new IdentityHashMap<>();

    private ByteBuffer stripBytes;
    private int[] stripPixels;

    GpuTexturePanel() {
        super(capabilities());
        setOpaque(true);
        addGLEventListener(this);
    }

    private static GLCapabilities capabilities() {
        GLCapabilities caps = new GLCapabilities(GLProfile.get(GLProfile.GL2ES2));
        caps.setAlphaBits(8);
        caps.setSampleBuffers(true);
        caps.setNumSamples(4);
        return caps;
    }

    void setScene(Scene s) {
        scene = s;
        repaint();
    }

    private static final String QUAD_VERTEX = "#version 120\n"
            + "attribute vec2 aPos;\n"
            + "uniform vec4 uRect;\n"
            + "uniform vec2 uView;\n"
            + "uniform vec4 uUV;\n"
            + "varying vec2 vUV;\n"
            + "void main() {\n"
            + "  vec2 p = uRect.xy + aPos * uRect.zw;\n"
            + "  gl_Position = vec4(p.x / uView.x * 2.0 - 1.0, 1.0 - p.y / uView.y * 2.0, 0.0, 1.0);\n"
            + "  vUV = mix(uUV.xy, uUV.zw, aPos);\n"
            + "}\n";

    private static final String IMAGE_FRAGMENT = "#version 120\n"
            + "uniform sampler2D uTex;\n"
            + "uniform float uOpacity;\n"
            + "uniform vec4 uTint;\n"
            + "varying vec2 vUV;\n"
            + "void main() {\n"
            + "  vec4 c = texture2D(uTex, vUV).SWIZZLE;\n"
            + "  gl_FragColor = vec4(c.rgb * uTint.rgb, c.a * uTint.a * uOpacity);\n"
            + "}\n";

    private static final String LINE_VERTEX = "#version 120\n"
            + "attribute vec2 aPos;\n"
            + "uniform vec2 uCenter;\n"
            + "uniform float uScale;\n"
            + "uniform vec2 uView;\n"
            + "void main() {\n"
            + "  vec2 p = (aPos - uCenter) * uScale + uView * 0.5;\n"
            + "  gl_Position = vec4(p.x / uView.x * 2.0 - 1.0, 1.0 - p.y / uView.y * 2.0, 0.0, 1.0);\n"
            + "}\n";

    private static final String LINE_FRAGMENT = "#version 120\n"
            + "uniform vec4 uColor;\n"
            + "void main() { gl_FragColor = uColor; }\n";

    private static final String RADAR_FRAGMENT = "#version 120\n"
            + "uniform sampler2D uPolar;\n"
            + "uniform sampler2D uIndex;\n"
            + "uniform sampler2D uRadial;\n"
            + "uniform sampler2D uLevelVal;\n"
            + "uniform sampler2D uLevelCol;\n"
            + "uniform sampler2D uRamp;\n"
            + "uniform vec2 uPolarSize;\n"
            + "uniform float uRadials;\n"
            + "uniform float uLevelRows;\n"
            + "uniform float uLevelCount;\n"
            + "uniform vec2 uView;\n"
            + "uniform float uScale;\n"
            + "uniform vec2 uOffset;\n"
            + "uniform float uRadarY;\n"
            + "uniform float uSin0;\n"
            + "uniform float uCos0;\n"
            + "uniform float uElevation;\n"
            + "uniform float uFirstGate;\n"
            + "uniform float uGateSpacing;\n"
            + "uniform float uMaxRange;\n"
            + "uniform float uBlend;\n"
            + "uniform float uJump;\n"
            + "uniform float uVMin;\n"
            + "uniform float uVRange;\n"
            + "uniform float uOpacity;\n"
            + "const float PI = 3.14159265358979;\n"
            + "const float EARTH = 6371000.0;\n"
            + "const float EFFECTIVE = 8494666.6666667;\n"
            + "const vec3 FOLDED = vec3(0.4784314, 0.1803922, 0.6039216);\n"
            + "\n"
            + "float dec16(vec2 t) { return floor(t.x * 255.0 + 0.5) + 256.0 * floor(t.y * 255.0 + 0.5); }\n"
            + "float diffA(float a, float b) { return mod(a - b + 540.0, 360.0) - 180.0; }\n"
            + "\n"
            + "vec4 radialTexel(float r, float k) {\n"
            + "  return texture2D(uRadial, vec2((k + 0.5) / 3.0, (r + 0.5) / uRadials));\n"
            + "}\n"
            + "float radialAz(float r) { return dec16(radialTexel(r, 0.0).rg) / 180.0; }\n"
            + "float radialWidth(float r) { return dec16(radialTexel(r, 0.0).ba) / 180.0; }\n"
            + "float radialPrev(float r) { return dec16(radialTexel(r, 1.0).rg); }\n"
            + "float radialNext(float r) { return dec16(radialTexel(r, 1.0).ba); }\n"
            + "float radialLen(float r) { return dec16(radialTexel(r, 2.0).rg); }\n"
            + "\n"
            + "vec2 levelUV(float idx) {\n"
            + "  return vec2((mod(idx, 256.0) + 0.5) / 256.0, (floor(idx / 256.0) + 0.5) / uLevelRows);\n"
            + "}\n"
            + "\n"
            + "// level code of a gate, or -1 when the radial does not reach it\n"
            + "float levelAt(float r, float gate) {\n"
            + "  if (gate < 0.0 || gate >= radialLen(r)) return -1.0;\n"
            + "  vec4 t = texture2D(uPolar, vec2((gate + 0.5) / uPolarSize.x, (r + 0.5) / uPolarSize.y));\n"
            + "  float idx = dec16(t.rg);\n"
            + "  return idx < uLevelCount ? idx : -1.0;\n"
            + "}\n"
            + "\n"
            + "// 0 no data, 1 a value (in val), 2 range folded\n"
            + "float valueAt(float r, float gate, out float val) {\n"
            + "  val = 0.0;\n"
            + "  float idx = levelAt(r, gate);\n"
            + "  if (idx < 0.0) return 0.0;\n"
            + "  vec4 t = texture2D(uLevelVal, levelUV(idx));\n"
            + "  float flag = floor(t.b * 255.0 + 0.5);\n"
            + "  if (flag > 1.5) return 2.0;\n"
            + "  if (flag > 0.5) return 0.0;\n"
            + "  val = uVMin + dec16(t.rg) / 65535.0 * uVRange;\n"
            + "  return 1.0;\n"
            + "}\n"
            + "\n"
            + "vec4 rampColor(float val) {\n"
            + "  float u = clamp((val - uVMin) / uVRange, 0.0, 1.0);\n"
            + "  return texture2D(uRamp, vec2((floor(u * 4095.0 + 0.5) + 0.5) / 4096.0, 0.5));\n"
            + "}\n"
            + "\n"
            + "// Bilinear in range and azimuth over the four gates around the point; see RadarRenderer.smoothed.\n"
            + "vec4 blended(float r, float az, float position) {\n"
            + "  float azR = radialAz(r);\n"
            + "  float off = diffA(az, azR);\n"
            + "  float r2 = off < 0.0 ? radialPrev(r) : radialNext(r);\n"
            + "  float apart = diffA(radialAz(r2), azR);\n"
            + "  float across = 0.0;\n"
            + "  if (off * apart > 0.0 && abs(apart) <= (radialWidth(r) + radialWidth(r2)) * 0.75) across = min(1.0, off / apart);\n"
            + "  float low = floor(position);\n"
            + "  float along = position - low;\n"
            + "  float ownValue;\n"
            + "  float ownState = valueAt(r, along < 0.5 ? low : low + 1.0, ownValue);\n"
            + "  if (ownState > 1.5) return vec4(FOLDED, 1.0);\n"
            + "  float sum = 0.0;\n"
            + "  float weight = 0.0;\n"
            + "  float lo = 1.0e30;\n"
            + "  float hi = -1.0e30;\n"
            + "  for (int corner = 0; corner < 4; corner++) {\n"
            + "    bool otherRadial = corner >= 2;\n"
            + "    bool nextGate = (corner == 1 || corner == 3);\n"
            + "    float share = (otherRadial ? across : 1.0 - across) * (nextGate ? along : 1.0 - along);\n"
            + "    if (share <= 0.0) continue;\n"
            + "    float cornerValue;\n"
            + "    float state = valueAt(otherRadial ? r2 : r, nextGate ? low + 1.0 : low, cornerValue);\n"
            + "    if (state < 0.5 || state > 1.5) continue;\n"
            + "    sum += cornerValue * share;\n"
            + "    weight += share;\n"
            + "    lo = min(lo, cornerValue);\n"
            + "    hi = max(hi, cornerValue);\n"
            + "  }\n"
            + "  if (hi - lo > uJump) return ownState > 0.5 ? rampColor(ownValue) : vec4(0.0);\n"
            + "  return weight < 0.5 ? vec4(0.0) : rampColor(sum / weight);\n"
            + "}\n"
            + "\n"
            + "void main() {\n"
            + "  float px = gl_FragCoord.x - uView.x * 0.5;\n"
            + "  float py = uView.y * 0.5 - gl_FragCoord.y;\n"
            + "  float dl = radians((px / uScale + uOffset.x) * 360.0);\n"
            + "  float my = uRadarY + py / uScale + uOffset.y;\n"
            + "  float t = PI * (1.0 - 2.0 * my);\n"
            + "  float lat = atan((exp(t) - exp(-t)) * 0.5);\n"
            + "  float sl = sin(lat);\n"
            + "  float cl = cos(lat);\n"
            + "  float east = sin(dl) * cl;\n"
            + "  float north = uCos0 * sl - uSin0 * cl * cos(dl);\n"
            + "  float planar = length(vec2(east, north));\n"
            + "  if (planar < 1.0e-9) discard;\n"
            + "  float ground = EARTH * atan(planar, uSin0 * sl + uCos0 * cl * cos(dl));\n"
            + "  if (ground > uMaxRange) discard;\n"
            + "  float az = degrees(atan(east, north));\n"
            + "  if (az < 0.0) az += 360.0;\n"
            + "  float bin = mod(floor(az * 10.0), 3600.0);\n"
            + "  float r = dec16(texture2D(uIndex, vec2((bin + 0.5) / 3600.0, 0.5)).rg);\n"
            + "  if (r > 65534.5) discard;\n"
            + "  float angle = ground / EFFECTIVE;\n"
            + "  float slant = EFFECTIVE * sin(angle) / cos(uElevation + angle);\n"
            + "  float position = (slant - uFirstGate) / uGateSpacing;\n"
            + "  vec4 c;\n"
            + "  if (uBlend > 0.5) {\n"
            + "    c = blended(r, az, position);\n"
            + "  } else {\n"
            + "    float idx = levelAt(r, floor(position + 0.5));\n"
            + "    if (idx < 0.0) discard;\n"
            + "    c = texture2D(uLevelCol, levelUV(idx));\n"
            + "  }\n"
            + "  if (c.a <= 0.0) discard;\n"
            + "  gl_FragColor = vec4(c.rgb, c.a * uOpacity);\n"
            + "}\n";

    private static final class Prog {
        final int id;
        private final HashMap<String, Integer> locations = new HashMap<>();

        Prog(int id) { this.id = id; }

        int u(GL2ES2 gl, String name) {
            Integer loc = locations.get(name);
            if (loc == null) {
                loc = gl.glGetUniformLocation(id, name);
                locations.put(name, loc);
            }
            return loc;
        }
    }

    private static Prog program(GL2ES2 gl, String vertex, String fragment) {
        int vs = compile(gl, GL2ES2.GL_VERTEX_SHADER, vertex);
        int fs = compile(gl, GL2ES2.GL_FRAGMENT_SHADER, fragment);
        int id = gl.glCreateProgram();
        gl.glAttachShader(id, vs);
        gl.glAttachShader(id, fs);
        gl.glBindAttribLocation(id, 0, "aPos");
        gl.glLinkProgram(id);
        int[] status = new int[1];
        gl.glGetProgramiv(id, GL2ES2.GL_LINK_STATUS, status, 0);
        if (status[0] == GL.GL_FALSE) {
            String log = programLog(gl, id);
            gl.glDeleteProgram(id);
            throw new IllegalStateException("OpenGL shader link failed: " + log);
        }
        gl.glDeleteShader(vs);
        gl.glDeleteShader(fs);
        return new Prog(id);
    }

    private static int compile(GL2ES2 gl, int type, String source) {
        int shader = gl.glCreateShader(type);
        gl.glShaderSource(shader, 1, new String[]{source}, (int[]) null, 0);
        gl.glCompileShader(shader);
        int[] status = new int[1];
        gl.glGetShaderiv(shader, GL2ES2.GL_COMPILE_STATUS, status, 0);
        if (status[0] == GL.GL_FALSE) {
            String log = shaderLog(gl, shader);
            gl.glDeleteShader(shader);
            throw new IllegalStateException("OpenGL shader compile failed: " + log);
        }
        return shader;
    }

    private static String shaderLog(GL2ES2 gl, int shader) {
        int[] length = new int[1];
        gl.glGetShaderiv(shader, GL2ES2.GL_INFO_LOG_LENGTH, length, 0);
        byte[] bytes = new byte[Math.max(1, length[0])];
        gl.glGetShaderInfoLog(shader, bytes.length, null, 0, bytes, 0);
        return new String(bytes).trim();
    }

    private static String programLog(GL2ES2 gl, int program) {
        int[] length = new int[1];
        gl.glGetProgramiv(program, GL2ES2.GL_INFO_LOG_LENGTH, length, 0);
        byte[] bytes = new byte[Math.max(1, length[0])];
        gl.glGetProgramInfoLog(program, bytes.length, null, 0, bytes, 0);
        return new String(bytes).trim();
    }

    @Override public void init(GLAutoDrawable drawable) {
        GL2ES2 gl = drawable.getGL().getGL2ES2();

        cache.clear();
        cacheBytes = 0;
        lineBuffers.clear();
        radarFailed = false;

        System.out.println("OpenGL " + gl.glGetString(GL.GL_VERSION) + " | " + gl.glGetString(GL.GL_RENDERER)
                + " | profile " + drawable.getGLProfile().getName());
        String swizzle = ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN ? "bgra" : "gbar";
        images = program(gl, QUAD_VERTEX, IMAGE_FRAGMENT.replace("SWIZZLE", swizzle));
        lineProg = program(gl, LINE_VERTEX, LINE_FRAGMENT);
        try {
            if (Boolean.getBoolean("wxdc.cpuRadar")) throw new IllegalStateException("forced by -Dwxdc.cpuRadar=true");
            radarProg = program(gl, QUAD_VERTEX, RADAR_FRAGMENT);
        } catch (RuntimeException e) {

            radarProg = null;
            radarFailed = true;
            System.err.println("GPU radar shader unavailable, using the CPU renderer: " + e.getMessage());
        }

        int[] id = new int[1];
        gl.glGenBuffers(1, id, 0);
        unitQuad = id[0];
        gl.glBindBuffer(GL.GL_ARRAY_BUFFER, unitQuad);
        FloatBuffer quad = Buffers.newDirectFloatBuffer(new float[]{0, 0, 1, 0, 0, 1, 1, 1});
        gl.glBufferData(GL.GL_ARRAY_BUFFER, 8L * Float.BYTES, quad, GL.GL_STATIC_DRAW);
        gl.glBindBuffer(GL.GL_ARRAY_BUFFER, 0);

        gl.glGenTextures(1, id, 0);
        white = id[0];
        gl.glBindTexture(GL.GL_TEXTURE_2D, white);
        setParameters(gl, GL.GL_NEAREST);
        gl.glPixelStorei(GL.GL_UNPACK_ALIGNMENT, 1);
        gl.glTexImage2D(GL.GL_TEXTURE_2D, 0, GL.GL_RGBA, 1, 1, 0, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE,
                Buffers.newDirectByteBuffer(new byte[]{-1, -1, -1, -1}));

        int[] value = new int[1];
        gl.glGetIntegerv(GL.GL_MAX_TEXTURE_SIZE, value, 0);
        maxTexture = Math.max(1024, value[0]);
        float[] range = new float[2];
        gl.glGetFloatv(GL.GL_ALIASED_LINE_WIDTH_RANGE, range, 0);
        maxLine = Math.max(1f, range[1]);
    }

    @Override public void display(GLAutoDrawable drawable) {
        GL2ES2 gl = drawable.getGL().getGL2ES2();
        int width = Math.max(1, getSurfaceWidth());
        int height = Math.max(1, getSurfaceHeight());
        gl.glViewport(0, 0, width, height);
        gl.glClearColor(0f, 0f, 0f, 1f);
        gl.glClear(GL.GL_COLOR_BUFFER_BIT);
        Scene s = scene;
        if (s == null || getWidth() <= 0) return;

        gl.glDisable(GL.GL_DEPTH_TEST);
        gl.glDisable(GL.GL_CULL_FACE);
        gl.glEnable(GL.GL_BLEND);
        gl.glBlendFuncSeparate(GL.GL_SRC_ALPHA, GL.GL_ONE_MINUS_SRC_ALPHA, GL.GL_ONE, GL.GL_ONE_MINUS_SRC_ALPHA);
        gl.glEnableVertexAttribArray(0);
        frame.begin(gl, width, height, width / (double) getWidth());
        try {
            s.paint(frame);
        } catch (RuntimeException | Error e) {
            if (!failedOnce) {
                failedOnce = true;
                e.printStackTrace();
            }
        } finally {
            frame.end();
            gl.glDisableVertexAttribArray(0);
            gl.glBindBuffer(GL.GL_ARRAY_BUFFER, 0);
            gl.glBindTexture(GL.GL_TEXTURE_2D, 0);
            gl.glUseProgram(0);
        }
    }

    @Override public void reshape(GLAutoDrawable drawable, int x, int y, int width, int height) { }

    @Override public void dispose(GLAutoDrawable drawable) {
        GL2ES2 gl = drawable.getGL().getGL2ES2();
        for (Res r : cache.values()) free(gl, r);
        cache.clear();
        cacheBytes = 0;
        for (int[] b : lineBuffers.values()) gl.glDeleteBuffers(1, new int[]{b[0]}, 0);
        lineBuffers.clear();
        if (unitQuad != 0) gl.glDeleteBuffers(1, new int[]{unitQuad}, 0);
        if (white != 0) gl.glDeleteTextures(1, new int[]{white}, 0);
        if (images != null) gl.glDeleteProgram(images.id);
        if (lineProg != null) gl.glDeleteProgram(lineProg.id);
        if (radarProg != null) gl.glDeleteProgram(radarProg.id);
        unitQuad = 0;
        white = 0;
        images = lineProg = radarProg = null;
    }

    private static final class Key extends WeakReference<Object> {
        private final int hash;

        Key(Object o, ReferenceQueue<Object> queue) {
            super(o, queue);
            hash = System.identityHashCode(o);
        }

        @Override public int hashCode() { return hash; }

        @Override public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof Key)) return false;
            Object mine = get();
            return mine != null && mine == ((Key) other).get();
        }
    }

    private static class Res {
        final int[] textures;
        final long bytes;
        int filter = -1;

        Res(int[] textures, long bytes) {
            this.textures = textures;
            this.bytes = bytes;
        }
    }

    private static final class RadarRes extends Res {
        final RadarGpu data;
        final WxdcColors.Scale palette;

        RadarRes(int[] textures, RadarGpu data, WxdcColors.Scale palette) {
            super(textures, data.bytes());
            this.data = data;
            this.palette = palette;
        }
    }

    private Res find(Object owner) {
        return cache.get(new Key(owner, null));
    }

    private final IdentityHashMap<Object, Res> memo = new IdentityHashMap<>();

    private Res findMemo(Object owner) {
        Res r = memo.get(owner);
        if (r == null) {
            r = find(owner);
            if (r != null) memo.put(owner, r);
        }
        return r;
    }

    private void remember(GL2ES2 gl, Object owner, Res res) {
        memo.clear();
        cache.put(new Key(owner, dead), res);
        cacheBytes += res.bytes;
        trim(gl, res);
    }

    private void free(GL2ES2 gl, Res res) {
        gl.glDeleteTextures(res.textures.length, res.textures, 0);
        cacheBytes -= res.bytes;
    }

    private void trim(GL2ES2 gl, Res keep) {
        Key k;
        while ((k = (Key) dead.poll()) != null) {
            Res r = cache.remove(k);
            if (r != null) free(gl, r);
        }
        if (cacheBytes <= TEXTURE_BUDGET) return;
        Iterator<Map.Entry<Key, Res>> it = cache.entrySet().iterator();
        while (cacheBytes > TEXTURE_BUDGET && it.hasNext()) {
            Res r = it.next().getValue();
            if (r == keep) continue;
            it.remove();
            free(gl, r);
        }
    }

    private static void setParameters(GL2ES2 gl, int filter) {
        gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, filter);
        gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, filter);
        gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_S, GL.GL_CLAMP_TO_EDGE);
        gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_WRAP_T, GL.GL_CLAMP_TO_EDGE);
    }

    private Res uploadImage(GL2ES2 gl, BufferedImage image) {
        BufferedImage src = image;
        int w = src.getWidth(), h = src.getHeight();
        if (w > maxTexture || h > maxTexture) {
            double shrink = Math.min(maxTexture / (double) w, maxTexture / (double) h);
            w = Math.max(1, (int) (w * shrink));
            h = Math.max(1, (int) (h * shrink));
            BufferedImage smaller = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = smaller.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(image, 0, 0, w, h, null);
            g.dispose();
            src = smaller;
        }
        int[] id = new int[1];
        gl.glGenTextures(1, id, 0);
        gl.glBindTexture(GL.GL_TEXTURE_2D, id[0]);
        setParameters(gl, GL.GL_LINEAR);
        gl.glPixelStorei(GL.GL_UNPACK_ALIGNMENT, 1);
        gl.glTexImage2D(GL.GL_TEXTURE_2D, 0, GL.GL_RGBA, w, h, 0, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE, (Buffer) null);

        int rows = Math.max(1, Math.min(h, 1_000_000 / w));
        if (stripPixels == null || stripPixels.length < w * rows) {
            stripPixels = new int[w * rows];
            stripBytes = ByteBuffer.allocateDirect(w * rows * 4).order(ByteOrder.nativeOrder());
        }
        IntBuffer ints = stripBytes.asIntBuffer();
        for (int y = 0; y < h; y += rows) {
            int n = Math.min(rows, h - y);
            src.getRGB(0, y, w, n, stripPixels, 0, w);
            ints.clear();
            ints.put(stripPixels, 0, w * n);
            stripBytes.clear();
            gl.glTexSubImage2D(GL.GL_TEXTURE_2D, 0, 0, y, w, n, GL.GL_RGBA, GL.GL_UNSIGNED_BYTE, stripBytes);
        }
        if (stripPixels.length > 4_000_000) { stripPixels = null; stripBytes = null; }
        Res res = new Res(id, 4L * w * h);
        remember(gl, image, res);
        return res;
    }

    private int newTexture(GL2ES2 gl, int format, int w, int h, byte[] data) {
        int[] id = new int[1];
        gl.glGenTextures(1, id, 0);
        gl.glBindTexture(GL.GL_TEXTURE_2D, id[0]);
        setParameters(gl, GL.GL_NEAREST);
        gl.glPixelStorei(GL.GL_UNPACK_ALIGNMENT, 1);
        gl.glTexImage2D(GL.GL_TEXTURE_2D, 0, format, w, h, 0, format, GL.GL_UNSIGNED_BYTE,
                Buffers.newDirectByteBuffer(data));
        return id[0];
    }

    private RadarRes uploadRadar(GL2ES2 gl, RadarSweep sweep, WxdcColors.Scale palette) {
        RadarGpu d = RadarGpu.build(sweep, palette);
        int[] t = {
                newTexture(gl, GL.GL_RGBA, d.gates, d.radials, d.polar),
                newTexture(gl, GL.GL_RGBA, RadarGpu.INDEX_BINS, 1, d.index),
                newTexture(gl, GL.GL_RGBA, 3, d.radials, d.radial),
                newTexture(gl, GL.GL_RGBA, RadarGpu.LEVEL_WIDTH, d.levelRows, d.levelVal),
                newTexture(gl, GL.GL_RGBA, RadarGpu.LEVEL_WIDTH, d.levelRows, d.levelCol),
                newTexture(gl, GL.GL_RGBA, RadarGpu.RAMP_SIZE, 1, d.ramp)};
        RadarRes res = new RadarRes(t, d, palette);
        remember(gl, sweep, res);
        return res;
    }

    final class Frame {
        private GL2ES2 gl;
        private int width, height;
        private double dpi = 1;

        private int boundProg = -1, boundTex = -1, appliedViewW = -1, appliedViewH = -1;
        private float appliedTintR = -1, appliedTintG = -1, appliedTintB = -1;
        private float appliedLineWidth = -1;
        private int lineViewW = -1, lineViewH = -1;
        private float lineCx = Float.NaN, lineCy = Float.NaN, lineScale = Float.NaN;

        void begin(GL2ES2 gl, int width, int height, double dpi) {
            this.gl = gl;
            this.width = width;
            this.height = height;
            this.dpi = dpi;
            boundProg = -1;
            boundTex = -1;
            appliedViewW = -1;
            appliedViewH = -1;
            appliedTintR = appliedTintG = appliedTintB = -1;
            appliedLineWidth = -1;
            lineViewW = -1;
            lineViewH = -1;
            lineCx = lineCy = lineScale = Float.NaN;
            memo.clear();
            trim(gl, null);
        }

        void end() { gl = null; }

        double dpi() { return dpi; }

        boolean radarSupported() { return radarProg != null; }

        void image(BufferedImage img, double x, double y, double w, double h, float opacity, boolean linear) {
            imageDevice(img, x * dpi, y * dpi, (x + w) * dpi, (y + h) * dpi, 0, 0, 1, 1, opacity, linear);
        }

        void imageDevice(BufferedImage img, double x0, double y0, double x1, double y1,
                         double u0, double v0, double u1, double v1, float opacity, boolean linear) {
            if (x1 <= x0 || y1 <= y0) return;

            double cx0 = Math.max(x0, -1), cy0 = Math.max(y0, -1), cx1 = Math.min(x1, width + 1), cy1 = Math.min(y1, height + 1);
            if (cx1 <= cx0 || cy1 <= cy0) return;
            double du = (u1 - u0) / (x1 - x0), dv = (v1 - v0) / (y1 - y0);
            double nu0 = u0 + (cx0 - x0) * du, nu1 = u0 + (cx1 - x0) * du;
            double nv0 = v0 + (cy0 - y0) * dv, nv1 = v0 + (cy1 - y0) * dv;

            Res res = findMemo(img);
            if (res == null) res = uploadImage(gl, img);
            draw(res, cx0, cy0, cx1 - cx0, cy1 - cy0, nu0, nv0, nu1, nv1, opacity, linear, 1, 1, 1);
        }

        void sprite(Sprites.Sprite s, double x, double y) {
            double dx = Math.round((x + s.ox) * dpi), dy = Math.round((y + s.oy) * dpi);
            imageDevice(s.image, dx, dy, dx + s.image.getWidth(), dy + s.image.getHeight(), 0, 0, 1, 1, 1f, false);
        }

        private void draw(Res res, double x, double y, double w, double h, double u0, double v0, double u1, double v1,
                          float opacity, boolean linear, float r, float g, float b) {
            if (boundProg != images.id) {
                gl.glUseProgram(images.id);
                boundProg = images.id;
                gl.glActiveTexture(GL.GL_TEXTURE0);
                gl.glUniform1i(images.u(gl, "uTex"), 0);
            }
            int texture = res.textures[0];
            if (boundTex != texture) {
                gl.glBindTexture(GL.GL_TEXTURE_2D, texture);
                boundTex = texture;
            }
            int filter = linear ? GL.GL_LINEAR : GL.GL_NEAREST;
            if (res.filter != filter) {
                gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MIN_FILTER, filter);
                gl.glTexParameteri(GL.GL_TEXTURE_2D, GL.GL_TEXTURE_MAG_FILTER, filter);
                res.filter = filter;
            }
            if (appliedTintR != r || appliedTintG != g || appliedTintB != b) {
                gl.glUniform4f(images.u(gl, "uTint"), r, g, b, 1f);
                appliedTintR = r; appliedTintG = g; appliedTintB = b;
            }
            if (appliedViewW != width || appliedViewH != height) {
                gl.glUniform2f(images.u(gl, "uView"), width, height);
                appliedViewW = width; appliedViewH = height;
            }
            gl.glUniform1f(images.u(gl, "uOpacity"), opacity);
            gl.glUniform4f(images.u(gl, "uRect"), (float) x, (float) y, (float) w, (float) h);
            gl.glUniform4f(images.u(gl, "uUV"), (float) u0, (float) v0, (float) u1, (float) v1);
            quad();
        }

        private void quad() {
            gl.glBindBuffer(GL.GL_ARRAY_BUFFER, unitQuad);
            gl.glVertexAttribPointer(0, 2, GL.GL_FLOAT, false, 0, 0L);
            gl.glDrawArrays(GL.GL_TRIANGLE_STRIP, 0, 4);
        }

        void lines(float[] segments, int color, float width, double cx, double cy, double scale) {
            if (segments.length < 4) return;
            int[] buffer = lineBuffers.get(segments);
            if (buffer == null) {
                int[] id = new int[1];
                gl.glGenBuffers(1, id, 0);
                gl.glBindBuffer(GL.GL_ARRAY_BUFFER, id[0]);
                gl.glBufferData(GL.GL_ARRAY_BUFFER, (long) segments.length * Float.BYTES,
                        Buffers.newDirectFloatBuffer(segments), GL.GL_STATIC_DRAW);
                buffer = new int[]{id[0], segments.length / 2};
                lineBuffers.put(segments, buffer);
            }

            float device = width * (float) dpi;
            float alpha = (color >>> 24) / 255f;
            if (device < 1f) { alpha *= device; device = 1f; }
            float lineDevice = Math.min(device, maxLine);
            if (appliedLineWidth != lineDevice) {
                gl.glLineWidth(lineDevice);
                appliedLineWidth = lineDevice;
            }
            gl.glUseProgram(lineProg.id);
            boundProg = -1;
            if (lineViewW != this.width || lineViewH != this.height) {
                gl.glUniform2f(lineProg.u(gl, "uView"), this.width, this.height);
                lineViewW = this.width; lineViewH = this.height;
            }
            float fc = (float) cx, fy = (float) cy, fs = (float) (scale * dpi);
            if (lineCx != fc || lineCy != fy || lineScale != fs) {
                gl.glUniform2f(lineProg.u(gl, "uCenter"), fc, fy);
                gl.glUniform1f(lineProg.u(gl, "uScale"), fs);
                lineCx = fc; lineCy = fy; lineScale = fs;
            }
            gl.glUniform4f(lineProg.u(gl, "uColor"), ((color >> 16) & 255) / 255f, ((color >> 8) & 255) / 255f,
                    (color & 255) / 255f, alpha);
            gl.glBindBuffer(GL.GL_ARRAY_BUFFER, buffer[0]);
            gl.glVertexAttribPointer(0, 2, GL.GL_FLOAT, false, 0, 0L);
            gl.glDrawArrays(GL.GL_LINES, 0, buffer[1]);
        }

        boolean radar(RadarSweep s, double cx, double cy, double scale, boolean blend, float opacity) {
            return radar(s, cx, cy, scale, blend, opacity, Colormaps.radarScale(s.kind.name()));
        }

        boolean radar(RadarSweep s, double cx, double cy, double scale, boolean blend, float opacity,
                      WxdcColors.Scale palette) {
            if (radarProg == null) return false;
            try {
                return drawRadar(s, cx, cy, scale, blend, opacity, palette);
            } catch (RuntimeException e) {

                System.err.println("GPU radar failed, using the CPU renderer: " + e);
                radarProg = null;
                return false;
            }
        }

        private void checkError(String what) {
            int error = gl.glGetError();
            if (error != 0) throw new IllegalStateException(String.format("OpenGL error 0x%X while %s", error, what));
        }

        private boolean drawRadar(RadarSweep s, double cx, double cy, double scale, boolean blend, float opacity,
                                  WxdcColors.Scale palette) {
            while (gl.glGetError() != 0) { }
            Res found = findMemo(s);
            if (found instanceof RadarRes old && old.palette != palette) {
                free(gl, old);
                found = null;
            }
            boolean fresh = !(found instanceof RadarRes);
            RadarRes res = fresh ? uploadRadar(gl, s, palette) : (RadarRes) found;
            if (fresh) checkError("uploading the radar textures");
            RadarGpu d = res.data;

            double lat0 = Math.toRadians(s.latitude);
            double rx = (s.longitude + 180) / 360;
            double ry = (1 - Math.log(Math.tan(lat0) + 1 / Math.cos(lat0)) / Math.PI) / 2;
            double maxRange = s.firstGate + s.maxGates() * s.gateSpacing;
            double device = scale * dpi;

            double delta = maxRange / RadarRenderer.EARTH;
            double latN = Math.min(lat0 + delta, Math.toRadians(85)), latS = Math.max(lat0 - delta, Math.toRadians(-85));
            double sinRatio = Math.sin(Math.min(delta, Math.PI / 2)) / Math.max(1e-6, Math.cos(lat0));
            double dLon = sinRatio >= 1 ? Math.PI : Math.asin(sinRatio) * 1.03;
            double xr0 = rx - dLon / (2 * Math.PI), xr1 = rx + dLon / (2 * Math.PI);
            double yr0 = mercatorY(latN), yr1 = mercatorY(latS);
            double x0 = Math.max(0, (xr0 - cx) * device + width / 2.0), x1 = Math.min(width, (xr1 - cx) * device + width / 2.0);
            double y0 = Math.max(0, (yr0 - cy) * device + height / 2.0), y1 = Math.min(height, (yr1 - cy) * device + height / 2.0);
            x0 = Math.floor(x0) - 1; y0 = Math.floor(y0) - 1; x1 = Math.ceil(x1) + 1; y1 = Math.ceil(y1) + 1;
            if (x1 <= x0 || y1 <= y0) return true;

            gl.glUseProgram(radarProg.id);
            for (int i = 0; i < 6; i++) {
                gl.glActiveTexture(GL.GL_TEXTURE0 + i);
                gl.glBindTexture(GL.GL_TEXTURE_2D, res.textures[i]);
            }
            String[] names = {"uPolar", "uIndex", "uRadial", "uLevelVal", "uLevelCol", "uRamp"};
            for (int i = 0; i < 6; i++) gl.glUniform1i(radarProg.u(gl, names[i]), i);
            gl.glUniform2f(radarProg.u(gl, "uPolarSize"), d.gates, d.radials);
            gl.glUniform1f(radarProg.u(gl, "uRadials"), d.radials);
            gl.glUniform1f(radarProg.u(gl, "uLevelRows"), d.levelRows);
            gl.glUniform1f(radarProg.u(gl, "uLevelCount"), d.levelCount);
            gl.glUniform2f(radarProg.u(gl, "uView"), width, height);
            gl.glUniform1f(radarProg.u(gl, "uScale"), (float) device);
            gl.glUniform2f(radarProg.u(gl, "uOffset"), (float) (cx - rx), (float) (cy - ry));
            gl.glUniform1f(radarProg.u(gl, "uRadarY"), (float) ry);
            gl.glUniform1f(radarProg.u(gl, "uSin0"), (float) Math.sin(lat0));
            gl.glUniform1f(radarProg.u(gl, "uCos0"), (float) Math.cos(lat0));
            gl.glUniform1f(radarProg.u(gl, "uElevation"), (float) Math.toRadians(s.elevation));
            gl.glUniform1f(radarProg.u(gl, "uFirstGate"), (float) s.firstGate);
            gl.glUniform1f(radarProg.u(gl, "uGateSpacing"), (float) s.gateSpacing);
            gl.glUniform1f(radarProg.u(gl, "uMaxRange"), (float) maxRange);
            gl.glUniform1f(radarProg.u(gl, "uBlend"), blend && d.blendable ? 1f : 0f);
            gl.glUniform1f(radarProg.u(gl, "uJump"), d.jump);
            gl.glUniform1f(radarProg.u(gl, "uVMin"), d.vMin);
            gl.glUniform1f(radarProg.u(gl, "uVRange"), d.vRange);
            gl.glUniform1f(radarProg.u(gl, "uOpacity"), opacity);
            gl.glUniform4f(radarProg.u(gl, "uRect"), (float) x0, (float) y0, (float) (x1 - x0), (float) (y1 - y0));
            gl.glUniform2f(radarProg.u(gl, "uView"), width, height);
            gl.glUniform4f(radarProg.u(gl, "uUV"), 0, 0, 1, 1);
            quad();
            gl.glActiveTexture(GL.GL_TEXTURE0);
            boundProg = -1;
            boundTex = -1;
            checkError("drawing the radar");
            return true;
        }

        private double mercatorY(double lat) {
            return (1 - Math.log(Math.tan(lat) + 1 / Math.cos(lat)) / Math.PI) / 2;
        }
    }
}
