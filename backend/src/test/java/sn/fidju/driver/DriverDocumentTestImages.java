package sn.fidju.driver;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Transparency;
import java.awt.color.ColorSpace;
import java.awt.image.BufferedImage;
import java.awt.image.ColorModel;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;
import javax.imageio.ImageIO;

/** Images factices des tests : petites, avec ou sans métadonnées, ou aux dimensions annoncées démesurées. */
final class DriverDocumentTestImages {

    /** Texte placé dans le bloc EXIF, après les champs TIFF, à la place d'une vraie position. */
    static final String GPS_MARKER = "GPS-DOMICILE-FICTIF";

    private DriverDocumentTestImages() {}

    static byte[] jpeg(int width, int height) {
        return image("jpeg", width, height);
    }

    static byte[] png(int width, int height) {
        return image("png", width, height);
    }

    /**
     * JPEG portant un segment APP1 « Exif » : orientation donnée, pointeur vers un répertoire GPS et texte repère.
     */
    static byte[] jpegWithExif(int width, int height, int orientation) {
        byte[] marker = GPS_MARKER.getBytes(StandardCharsets.US_ASCII);
        ByteBuffer tiff = ByteBuffer.allocate(38 + marker.length);
        tiff.put((byte) 'M').put((byte) 'M').putShort((short) 42).putInt(8);
        tiff.putShort((short) 2);
        tiff.putShort((short) 0x0112).putShort((short) 3).putInt(1).putShort((short) orientation).putShort((short) 0);
        tiff.putShort((short) 0x8825).putShort((short) 4).putInt(1).putInt(38);
        tiff.putInt(0);
        tiff.put(marker);
        byte[] image = jpeg(width, height);
        ByteBuffer out = ByteBuffer.allocate(image.length + 10 + tiff.capacity());
        out.put(image, 0, 2);
        out.putShort((short) 0xFFE1).putShort((short) (8 + tiff.capacity()));
        out.put("Exif\0\0".getBytes(StandardCharsets.US_ASCII)).put(tiff.array());
        out.put(image, 2, image.length - 2);
        return out.array();
    }

    /** PNG de quelques dizaines d'octets dont l'en-tête annonce ces dimensions. */
    static byte[] pngAnnouncing(int width, int height) {
        return pngAnnouncing(width, height, 8, 2);
    }

    /** Comme {@link #pngAnnouncing(int, int)}, avec la profondeur et le type de couleur PNG annoncés. */
    static byte[] pngAnnouncing(int width, int height, int bitDepth, int colorType) {
        ByteBuffer header = ByteBuffer.allocate(17);
        header.put("IHDR".getBytes(StandardCharsets.US_ASCII)).putInt(width).putInt(height);
        header.put(new byte[] {(byte) bitDepth, (byte) colorType, 0, 0, 0});
        CRC32 crc = new CRC32();
        crc.update(header.array());
        ByteBuffer png = ByteBuffer.allocate(8 + 4 + 17 + 4 + 12);
        png.put(new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'});
        png.putInt(13).put(header.array()).putInt((int) crc.getValue());
        png.putInt(0).put("IDAT".getBytes(StandardCharsets.US_ASCII)).putInt(0x35AF061E);
        return png.array();
    }

    /** PNG RGBA de 16 bits par canal. */
    static byte[] png16(int width, int height) {
        ColorModel colors = new ComponentColorModel(
                ColorSpace.getInstance(ColorSpace.CS_sRGB),
                true,
                false,
                Transparency.TRANSLUCENT,
                DataBuffer.TYPE_USHORT);
        BufferedImage image =
                new BufferedImage(colors, colors.createCompatibleWritableRaster(width, height), false, null);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "png", bytes);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    private static byte[] image(String format, int width, int height) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.RED);
        graphics.fillRect(0, 0, width, height);
        graphics.dispose();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, format, bytes);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }
}
