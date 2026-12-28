package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;

/** Ré-encodage des images avant chiffrement (issue #33, C17). Images factices. */
class DriverDocumentImagesTests {

    private static final long MAX_PIXELS = 1_000;
    private static final long MAX_MEMORY = 1_000_000;

    private static String text(byte[] content) {
        return new String(content, StandardCharsets.ISO_8859_1);
    }

    private static BufferedImage read(byte[] content) throws IOException {
        return ImageIO.read(new ByteArrayInputStream(content));
    }

    private static void refuses(String contentType, byte[] content) {
        assertThatThrownBy(() -> DriverDocumentImages.sanitize(contentType, content, MAX_PIXELS, MAX_MEMORY))
                .isInstanceOfSatisfying(DriverException.class, e ->
                        assertThat(e.code()).isEqualTo(DriverErrorCode.DOCUMENT_FILE_INVALID));
    }

    private static void refusesWith(String contentType, byte[] content, long maxPixels, long maxMemory) {
        assertThatThrownBy(() -> DriverDocumentImages.sanitize(contentType, content, maxPixels, maxMemory))
                .isInstanceOfSatisfying(DriverException.class, e ->
                        assertThat(e.code()).isEqualTo(DriverErrorCode.DOCUMENT_FILE_INVALID));
    }

    @Test
    void theExifBlockAndItsPositionAreRemoved() throws IOException {
        byte[] received = DriverDocumentTestImages.jpegWithExif(16, 8, 1);
        assertThat(text(received)).contains("Exif", DriverDocumentTestImages.GPS_MARKER);

        byte[] kept = DriverDocumentImages.sanitize("image/jpeg", received, MAX_PIXELS, MAX_MEMORY);

        assertThat(text(kept)).doesNotContain("Exif", DriverDocumentTestImages.GPS_MARKER);
        assertThat(read(kept).getWidth()).isEqualTo(16);
        assertThat(read(kept).getHeight()).isEqualTo(8);
    }

    @Test
    void theExifOrientationIsAppliedToThePixels() throws IOException {
        byte[] kept = DriverDocumentImages.sanitize(
                "image/jpeg", DriverDocumentTestImages.jpegWithExif(16, 8, 6), MAX_PIXELS, MAX_MEMORY);

        assertThat(read(kept).getWidth()).isEqualTo(8);
        assertThat(read(kept).getHeight()).isEqualTo(16);
    }

    @Test
    void bytesAppendedAfterAnImageAreDropped() throws IOException {
        byte[] png = DriverDocumentTestImages.png(8, 8);
        byte[] tail = "<script>FICTIF</script>".getBytes(StandardCharsets.US_ASCII);
        byte[] polyglot = Arrays.copyOf(png, png.length + tail.length);
        System.arraycopy(tail, 0, polyglot, png.length, tail.length);

        byte[] kept = DriverDocumentImages.sanitize("image/png", polyglot, MAX_PIXELS, MAX_MEMORY);

        assertThat(text(kept)).doesNotContain("FICTIF");
        assertThat(read(kept).getWidth()).isEqualTo(8);
    }

    @Test
    void anOversizedOrUnreadableImageIsRefused() {
        refuses("image/png", DriverDocumentTestImages.pngAnnouncing(100_000, 100_000));
        refuses("image/png", DriverDocumentTestImages.png(100, 11));
        refuses("image/jpeg", new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1});
        refuses("image/png", new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0});
    }

    @Test
    void aRotatedImageExactlyAtTheMemoryBudgetIsProcessed() throws IOException {
        // 16 × 8 pixels : 3 octets décodés et 3 octets de copie redressée par pixel.
        byte[] received = DriverDocumentTestImages.jpegWithExif(16, 8, 6);

        byte[] kept = DriverDocumentImages.sanitize("image/jpeg", received, 128, 768);

        assertThat(read(kept).getWidth()).isEqualTo(8);
        assertThat(read(kept).getHeight()).isEqualTo(16);
        refusesWith("image/jpeg", received, 128, 767);
    }

    @Test
    void theMemoryBudgetCountsTheAnnouncedDepth() {
        // Sous le plafond de pixels par défaut (16 000 000), au-delà du budget par défaut : 8 octets par pixel.
        refusesWith(
                "image/png",
                DriverDocumentTestImages.pngAnnouncing(3_800, 3_800, 16, 6),
                16_000_000,
                96L * 1024 * 1024);
        byte[] small = DriverDocumentTestImages.png16(8, 8);
        assertThat(DriverDocumentImages.sanitize("image/png", small, 64, 512)).isNotEmpty();
        refusesWith("image/png", small, 64, 511);
    }

    @Test
    void onlyTheJpegAndPngSignaturesAreImages() {
        assertThat(DriverDocumentImages.isImage(DriverDocumentTestImages.jpeg(8, 8))).isTrue();
        assertThat(DriverDocumentImages.isImage(DriverDocumentTestImages.png(8, 8))).isTrue();
        assertThat(DriverDocumentImages.isImage("%PDF-1.7".getBytes(StandardCharsets.US_ASCII))).isFalse();
        assertThat(DriverDocumentImages.isImage(new byte[0])).isFalse();
    }

    @Test
    void aPdfIsKeptAsReceived() {
        byte[] pdf = "%PDF-1.7 test".getBytes(StandardCharsets.US_ASCII);

        assertThat(DriverDocumentImages.sanitize("application/pdf", pdf, MAX_PIXELS, MAX_MEMORY)).isSameAs(pdf);
    }
}
