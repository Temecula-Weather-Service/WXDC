import java.awt.image.BufferedImage;

final class GoesImage extends BufferedImage {

    final double west, south, east, north;

    GoesImage(int w, int h, double west, double south, double east, double north) {
        super(w, h, BufferedImage.TYPE_INT_ARGB);
        this.west = west; this.south = south; this.east = east; this.north = north;
    }
}
