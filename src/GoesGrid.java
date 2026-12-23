import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.stream.IntStream;

final class GoesGrid {

    final int nx, ny;
    final double x0, y0, dx, dy;
    final double scale, offset;
    final int fill;
    final short[] raw;

    private final double H, req, rpol, lon0, e2, ratio, rp2;

    GoesGrid(int nx, int ny, double x0, double y0, double dx, double dy, double scale, double offset,
             int fill, short[] raw, double perspectiveHeight, double semiMajor, double semiMinor,
             double lon0Degrees) {
        this.nx = nx; this.ny = ny; this.x0 = x0; this.y0 = y0; this.dx = dx; this.dy = dy;
        this.scale = scale; this.offset = offset; this.fill = fill; this.raw = raw;
        this.H = perspectiveHeight + semiMajor;
        this.req = semiMajor; this.rpol = semiMinor;
        this.lon0 = Math.toRadians(lon0Degrees);
        this.e2 = (req * req - rpol * rpol) / (req * req);
        this.ratio = req * req / (rpol * rpol);
        this.rp2 = rpol * rpol / (req * req);
    }

    double[] scanAngle(double latDeg, double lonDeg) {
        double phiC = Math.atan(rp2 * Math.tan(Math.toRadians(latDeg)));
        double cp = Math.cos(phiC), sp = Math.sin(phiC);
        double rc = rpol / Math.sqrt(1 - e2 * cp * cp);
        double ld = Math.toRadians(lonDeg) - lon0;
        return angles(rc, cp, sp, Math.cos(ld), Math.sin(ld));
    }

    private double[] angles(double rc, double cp, double sp, double cosL, double sinL) {
        double sx = H - rc * cp * cosL, sy = -rc * cp * sinL, sz = rc * sp;
        if (H * (H - sx) < sy * sy + ratio * sz * sz) return null;
        return new double[]{Math.asin(-sy / Math.sqrt(sx * sx + sy * sy + sz * sz)), Math.atan(sz / sx)};
    }

    private boolean scanAngles(double rc, double cp, double sp, double cosL, double sinL, double[] out) {
        double sx = H - rc * cp * cosL, sy = -rc * cp * sinL, sz = rc * sp;
        if (H * (H - sx) < sy * sy + ratio * sz * sz) return false;
        out[0] = Math.asin(-sy / Math.sqrt(sx * sx + sy * sy + sz * sz));
        out[1] = Math.atan(sz / sx);
        return true;
    }

    private static double mercY(double lat) {
        double r = Math.toRadians(lat);
        return (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2;
    }

    double[] ground(double x, double y) {
        double sinX = Math.sin(x), cosX = Math.cos(x), sinY = Math.sin(y), cosY = Math.cos(y);
        double a = sinX * sinX + cosX * cosX * (cosY * cosY + ratio * sinY * sinY);
        double b = -2 * H * cosX * cosY, c = H * H - req * req;
        double disc = b * b - 4 * a * c;
        if (disc < 0) return null;
        double rs = (-b - Math.sqrt(disc)) / (2 * a);
        double sx = rs * cosX * cosY, sy = -rs * sinX, sz = rs * cosX * sinY;
        return new double[]{Math.toDegrees(Math.atan(ratio * sz / Math.sqrt((H - sx) * (H - sx) + sy * sy))),
                -Math.toDegrees(Math.atan(sy / (H - sx)))};
    }

    double[] extent() {
        int stride = Math.max(2, Math.min(nx, ny) / 100);
        double minLat = 90, maxLat = -90, minD = 180, maxD = -180;
        for (int r = 0; r < ny; r += stride) {
            for (int c = 0; c < nx; c += stride) {
                double[] g = ground(x0 + c * dx, y0 + r * dy);
                if (g == null) continue;
                minLat = Math.min(minLat, g[0]); maxLat = Math.max(maxLat, g[0]);
                minD = Math.min(minD, g[1]); maxD = Math.max(maxD, g[1]);
            }
        }
        if (minLat > maxLat) return new double[]{-180, -60, 180, 60};
        double lon0Deg = Math.toDegrees(lon0), margin = 1;
        return new double[]{Math.max(-180, lon0Deg + minD - margin), Math.max(-70, minLat - margin),
                Math.min(180, lon0Deg + maxD + margin), Math.min(70, maxLat + margin)};
    }

    GoesImage render(int[] lut, int maxPixels) {
        double[] box = extent();
        double west = box[0], south = box[1], east = box[2], north = box[3];
        double top = mercY(north), bottom = mercY(south);
        double aspect = (bottom - top) / ((east - west) / 360);
        int w = (int) Math.max(200, Math.min(8192, Math.sqrt(maxPixels / aspect)));
        int h = (int) Math.round(aspect * w);
        GoesImage img = new GoesImage(w, h, west, south, east, north);
        int[] pixels = ((DataBufferInt) img.getRaster().getDataBuffer()).getData();

        double[] cosL = new double[w], sinL = new double[w];
        for (int x = 0; x < w; x++) {
            double lon = west + (x + 0.5) / w * (east - west);
            double ld = Math.toRadians(lon) - lon0;
            cosL[x] = Math.cos(ld);
            sinL[x] = Math.sin(ld);
        }

        double[] rowCp = new double[h], rowSp = new double[h], rowRc = new double[h];
        for (int y = 0; y < h; y++) {
            double my = top + (y + 0.5) / h * (bottom - top);
            double lat = Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * my))));
            double phiC = Math.atan(rp2 * Math.tan(Math.toRadians(lat)));
            double cp = Math.cos(phiC), sp = Math.sin(phiC);
            rowCp[y] = cp;
            rowSp[y] = sp;
            rowRc[y] = rpol / Math.sqrt(1 - e2 * cp * cp);
        }

        final int STEP = 8;
        java.util.List<Integer> axList = new java.util.ArrayList<>();
        for (int x = 0; x < w; x += STEP) axList.add(x);
        if (axList.get(axList.size() - 1) != w - 1) axList.add(w - 1);
        java.util.List<Integer> ayList = new java.util.ArrayList<>();
        for (int y = 0; y < h; y += STEP) ayList.add(y);
        if (ayList.get(ayList.size() - 1) != h - 1) ayList.add(h - 1);
        int naX = axList.size(), naY = ayList.size();
        double[] aCol = new double[naX * naY], aRow = new double[naX * naY];
        java.util.Arrays.fill(aCol, Double.NaN);
        java.util.Arrays.fill(aRow, Double.NaN);
        {
            double[] ang = new double[2];
            for (int ay = 0; ay < naY; ay++) {
                int y = ayList.get(ay);
                for (int ax = 0; ax < naX; ax++) {
                    int x = axList.get(ax);
                    if (!scanAngles(rowRc[y], rowCp[y], rowSp[y], cosL[x], sinL[x], ang)) continue;
                    aCol[ay * naX + ax] = (ang[0] - x0) / dx;
                    aRow[ay * naX + ax] = (ang[1] - y0) / dy;
                }
            }
        }

        IntStream.range(0, naY - 1).parallel().forEach(ay -> {
            int py0 = ayList.get(ay), py1 = ayList.get(ay + 1);
            int yEnd = ay == naY - 2 ? py1 + 1 : py1;
            double[] ang = new double[2];
            for (int ax = 0; ax < naX - 1; ax++) {
                int xAx0 = axList.get(ax), xAx1 = axList.get(ax + 1);
                int xEnd = ax == naX - 2 ? xAx1 + 1 : xAx1;
                int i00 = ay * naX + ax, i10 = i00 + 1, i01 = i00 + naX, i11 = i01 + 1;
                double c00 = aCol[i00], c10 = aCol[i10], c01 = aCol[i01], c11 = aCol[i11];
                double r00 = aRow[i00], r10 = aRow[i10], r01 = aRow[i01], r11 = aRow[i11];
                boolean bilinear = Double.isFinite(c00) && Double.isFinite(c10)
                        && Double.isFinite(c01) && Double.isFinite(c11)
                        && c00 >= 0 && c00 <= nx - 1 && c10 >= 0 && c10 <= nx - 1
                        && c01 >= 0 && c01 <= nx - 1 && c11 >= 0 && c11 <= nx - 1
                        && r00 >= 0 && r00 <= ny - 1 && r10 >= 0 && r10 <= ny - 1
                        && r01 >= 0 && r01 <= ny - 1 && r11 >= 0 && r11 <= ny - 1
                        && Math.abs(c10 - c00) <= 200 && Math.abs(c11 - c01) <= 200
                        && Math.abs(c01 - c00) <= 200 && Math.abs(c11 - c10) <= 200
                        && Math.abs(r10 - r00) <= 200 && Math.abs(r11 - r01) <= 200
                        && Math.abs(r01 - r00) <= 200 && Math.abs(r11 - r10) <= 200
                        && xAx1 > xAx0 && py1 > py0;
                if (bilinear) {
                    int cxm = (xAx0 + xAx1) / 2, cym = (py0 + py1) / 2;
                    if (!scanAngles(rowRc[cym], rowCp[cym], rowSp[cym], cosL[cxm], sinL[cxm], ang)) {
                        bilinear = false;
                    } else {
                        double colC = (ang[0] - x0) / dx, rowC = (ang[1] - y0) / dy;
                        double fx = (cxm - xAx0) / (double) (xAx1 - xAx0);
                        double fy = (cym - py0) / (double) (py1 - py0);
                        double predCol = (c00 * (1 - fx) + c10 * fx) * (1 - fy) + (c01 * (1 - fx) + c11 * fx) * fy;
                        double predRow = (r00 * (1 - fx) + r10 * fx) * (1 - fy) + (r01 * (1 - fx) + r11 * fx) * fy;
                        if (Math.abs(predCol - colC) > 0.25 || Math.abs(predRow - rowC) > 0.25) bilinear = false;
                    }
                }
                if (bilinear) {
                    double spanX = xAx1 - xAx0, spanY = py1 - py0;
                    for (int y = py0; y < yEnd; y++) {
                        double fy = (y - py0) / spanY;
                        for (int x = xAx0; x < xEnd; x++) {
                            double fx = (x - xAx0) / spanX;
                            double col = (c00 * (1 - fx) + c10 * fx) * (1 - fy) + (c01 * (1 - fx) + c11 * fx) * fy;
                            double row = (r00 * (1 - fx) + r10 * fx) * (1 - fy) + (r01 * (1 - fx) + r11 * fx) * fy;
                            int r = (int) Math.round(row);
                            int c = (int) Math.round(col);
                            if (r < 0 || r >= ny || c < 0 || c >= nx) continue;
                            int code = raw[r * nx + c] & 0xFFFF;
                            if (code == fill) continue;
                            pixels[y * w + x] = lut[code];
                        }
                    }
                } else {
                    for (int y = py0; y < yEnd; y++) {
                        for (int x = xAx0; x < xEnd; x++) {
                            if (!scanAngles(rowRc[y], rowCp[y], rowSp[y], cosL[x], sinL[x], ang)) continue;
                            double col = (ang[0] - x0) / dx, row = (ang[1] - y0) / dy;
                            int r = (int) Math.round(row);
                            int c = (int) Math.round(col);
                            if (r < 0 || r >= ny || c < 0 || c >= nx) continue;
                            int code = raw[r * nx + c] & 0xFFFF;
                            if (code == fill) continue;
                            pixels[y * w + x] = lut[code];
                        }
                    }
                }
            }
        });
        return img;
    }

    private double lon0Degrees() { return Math.toDegrees(lon0); }
}
