package sn.fidju.driver;

import java.awt.Graphics2D;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.awt.image.DataBuffer;
import java.awt.image.SampleModel;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/**
 * Ré-encodage des images JPEG et PNG avant leur chiffrement (issue #33, constat C17 ; registre T4) : seuls les pixels
 * sont gardés. EXIF (dont la position GPS), XMP, commentaires et octets ajoutés autour de l'image disparaissent.
 * L'orientation EXIF d'un JPEG est d'abord appliquée aux pixels, pour que la pièce reste à l'endroit.
 *
 * <p>La mémoire d'un décodage est bornée avant celui-ci, d'après l'en-tête : dimensions, puis octets des pixels décodés
 * (profondeur et nombre de canaux annoncés), copie de la rotation comprise. {@link DriverDocumentImageGate} n'en laisse
 * passer qu'un à la fois.
 *
 * <p>Les flux d'images restent en mémoire : les classes {@code MemoryCache...} évitent le cache disque de
 * {@code ImageIO}, qui écrirait la pièce en clair.
 */
final class DriverDocumentImages {

    private static final float JPEG_QUALITY = 0.92f;
    private static final byte[] EXIF_HEADER = {'E', 'x', 'i', 'f', 0, 0};
    private static final int ORIENTATION_TAG = 0x0112;

    private DriverDocumentImages() {}

    /** Fichier que {@link #sanitize} décodera : début d'un JPEG ou d'un PNG. */
    static boolean isImage(byte[] content) {
        return startsWith(content, 0xFF, 0xD8, 0xFF) || startsWith(content, 0x89, 'P', 'N', 'G');
    }

    private static boolean startsWith(byte[] content, int... signature) {
        if (content.length < signature.length) {
            return false;
        }
        for (int i = 0; i < signature.length; i++) {
            if ((content[i] & 0xFF) != signature[i]) {
                return false;
            }
        }
        return true;
    }

    /**
     * Contenu à conserver : l'image ré-encodée, ou le fichier reçu pour un autre format (PDF).
     *
     * @param maxPixels plafond de largeur × hauteur, contrôlé sur l'en-tête avant le décodage
     * @param maxMemory budget en octets des pixels décodés, rotation comprise, contrôlé de même
     * @throws DriverException {@code DOCUMENT_FILE_INVALID} si l'image est illisible ou dépasse le plafond ou le budget
     */
    static byte[] sanitize(String contentType, byte[] content, long maxPixels, long maxMemory) {
        return switch (contentType) {
            case "image/jpeg" -> reencode("jpeg", content, maxPixels, maxMemory, orientation(content));
            case "image/png" -> reencode("png", content, maxPixels, maxMemory, 1);
            default -> content;
        };
    }

    private static byte[] reencode(String format, byte[] content, long maxPixels, long maxMemory, int orientation) {
        ImageReader reader = ImageIO.getImageReadersByFormatName(format).next();
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(content))) {
            reader.setInput(input, true, true);
            long width = reader.getWidth(0);
            long height = reader.getHeight(0);
            if (width < 1 || height < 1) {
                throw unreadable();
            }
            if (width > maxPixels / height) {
                throw DriverDocumentRules.fileInvalid("Image aux dimensions trop grandes.");
            }
            ImageTypeSpecifier type = reader.getImageTypes(0).next();
            if (width * height > maxMemory / bytesPerPixel(type, orientation)) {
                throw DriverDocumentRules.fileInvalid(
                        "Image trop lourde à traiter : réduire ses dimensions ou sa profondeur de couleur.");
            }
            return write(format, upright(reader.read(0), orientation));
        } catch (IOException | RuntimeException e) {
            if (e instanceof DriverException refusal) {
                throw refusal;
            }
            // Fichier abîmé ou variante non prise en charge (JPEG en CMJN) : le message technique n'est pas repris.
            throw unreadable();
        } finally {
            reader.dispose();
        }
    }

    /**
     * Octets occupés par pixel pendant le traitement : l'image que {@code reader.read(0)} allouera (premier type
     * proposé par le lecteur) et, pour une orientation à appliquer, sa copie redressée.
     */
    private static long bytesPerPixel(ImageTypeSpecifier type, int orientation) {
        SampleModel model = type.getSampleModel();
        long decoded = (long) model.getNumDataElements() * DataBuffer.getDataTypeSize(model.getDataType()) / 8;
        if (orientation == 1) {
            return decoded;
        }
        return decoded + (type.getColorModel().getNumColorComponents() == 1 ? 1 : 3);
    }

    private static DriverException unreadable() {
        return DriverDocumentRules.fileInvalid("Image illisible : envoyer un fichier JPEG ou PNG valide.");
    }

    private static byte[] write(String format, BufferedImage image) throws IOException {
        ImageWriter writer = ImageIO.getImageWritersByFormatName(format).next();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (var output = new MemoryCacheImageOutputStream(bytes)) {
            writer.setOutput(output);
            ImageWriteParam parameters = writer.getDefaultWriteParam();
            if (format.equals("jpeg")) {
                parameters.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                parameters.setCompressionQuality(JPEG_QUALITY);
            }
            // Aucune métadonnée transmise à l'écriture : rien du fichier reçu n'est recopié.
            writer.write(null, new IIOImage(image, null, null), parameters);
        } finally {
            writer.dispose();
        }
        return bytes.toByteArray();
    }

    /** Image tournée ou retournée selon l'orientation EXIF (1 à 8) ; inchangée pour 1. */
    private static BufferedImage upright(BufferedImage source, int orientation) {
        if (orientation == 1) {
            return source;
        }
        int width = source.getWidth();
        int height = source.getHeight();
        AffineTransform transform =
                switch (orientation) {
                    case 2 -> new AffineTransform(-1, 0, 0, 1, width, 0);
                    case 3 -> new AffineTransform(-1, 0, 0, -1, width, height);
                    case 4 -> new AffineTransform(1, 0, 0, -1, 0, height);
                    case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);
                    case 6 -> new AffineTransform(0, 1, -1, 0, height, 0);
                    case 7 -> new AffineTransform(0, -1, -1, 0, height, width);
                    default -> new AffineTransform(0, -1, 1, 0, 0, width);
                };
        boolean quarterTurn = orientation >= 5;
        BufferedImage target = new BufferedImage(
                quarterTurn ? height : width,
                quarterTurn ? width : height,
                source.getColorModel().getNumColorComponents() == 1
                        ? BufferedImage.TYPE_BYTE_GRAY
                        : BufferedImage.TYPE_3BYTE_BGR);
        Graphics2D graphics = target.createGraphics();
        try {
            graphics.drawImage(source, transform, null);
        } finally {
            graphics.dispose();
        }
        return target;
    }

    /** Orientation EXIF d'un JPEG, de 1 à 8 ; 1 si elle est absente ou illisible. */
    private static int orientation(byte[] jpeg) {
        int at = 2;
        while (at + 4 <= jpeg.length && (jpeg[at] & 0xFF) == 0xFF) {
            int marker = jpeg[at + 1] & 0xFF;
            if (marker == 0xFF) {
                at++;
                continue;
            }
            // Début des données d'image ou fin du fichier : plus d'en-tête à lire.
            if (marker == 0xDA || marker == 0xD9) {
                break;
            }
            int length = ((jpeg[at + 2] & 0xFF) << 8) | (jpeg[at + 3] & 0xFF);
            int start = at + 4;
            int end = at + 2 + length;
            if (length < 2 || end > jpeg.length) {
                break;
            }
            if (marker == 0xE1
                    && end - start >= EXIF_HEADER.length
                    && Arrays.equals(jpeg, start, start + EXIF_HEADER.length, EXIF_HEADER, 0, EXIF_HEADER.length)) {
                return tiffOrientation(Arrays.copyOfRange(jpeg, start + EXIF_HEADER.length, end));
            }
            at = end;
        }
        return 1;
    }

    private static int tiffOrientation(byte[] tiff) {
        if (tiff.length < 8 || tiff[0] != tiff[1] || (tiff[0] != 'I' && tiff[0] != 'M')) {
            return 1;
        }
        boolean little = tiff[0] == 'I';
        long directory = number(tiff, 4, 4, little);
        if (directory < 8 || directory > tiff.length - 2) {
            return 1;
        }
        int entries = (int) number(tiff, (int) directory, 2, little);
        for (int i = 0; i < entries; i++) {
            int entry = (int) directory + 2 + 12 * i;
            if (entry + 12 > tiff.length) {
                break;
            }
            if (number(tiff, entry, 2, little) == ORIENTATION_TAG) {
                long value = number(tiff, entry + 8, 2, little);
                return value >= 1 && value <= 8 ? (int) value : 1;
            }
        }
        return 1;
    }

    private static long number(byte[] bytes, int at, int size, boolean little) {
        long value = 0;
        for (int i = 0; i < size; i++) {
            value = (value << 8) | (bytes[at + (little ? size - 1 - i : i)] & 0xFF);
        }
        return value;
    }
}
