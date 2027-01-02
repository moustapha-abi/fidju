package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

/** Chiffrement des pièces du dossier chauffeur. Clés factices de test. */
class DriverDocumentCipherTests {

    private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);
    private static final byte[] CLEAR = "contenu-en-clair-de-la-piece".getBytes(StandardCharsets.UTF_8);

    private static DriverDocumentProperties properties(String key, DataSize maxFileSize, long maxImagePixels) {
        return new DriverDocumentProperties(
                key, maxFileSize, maxImagePixels, DataSize.ofMegabytes(96), Duration.ofSeconds(10));
    }

    private static DriverDocumentCipher cipher(String key) {
        return new DriverDocumentCipher(properties(key, DataSize.ofMegabytes(1), 1));
    }

    @Test
    void encryptsWithoutKeepingTheClearTextAndDecryptsBack() {
        byte[] sealed = cipher(KEY).encrypt(CLEAR, "piece-1");

        assertThat(new String(sealed, StandardCharsets.ISO_8859_1)).doesNotContain("contenu-en-clair");
        assertThat(cipher(KEY).decrypt(sealed, "piece-1")).isEqualTo(CLEAR);
        assertThat(cipher(KEY).encrypt(CLEAR, "piece-1")).isNotEqualTo(sealed);
    }

    @Test
    void twoEncryptionsOfTheSameClearTextUseDifferentNonces() {
        DriverDocumentCipher cipher = cipher(KEY);

        byte[] first = cipher.encrypt(CLEAR, "piece-1");
        byte[] second = cipher.encrypt(CLEAR, "piece-1");

        // Forme écrite : un octet de version, puis le vecteur d'initialisation de 12 octets.
        assertThat(Arrays.copyOfRange(first, 1, 13)).isNotEqualTo(Arrays.copyOfRange(second, 1, 13));
    }

    @Test
    void refusesAnAlteredContentAnotherContextOrAnotherKey() {
        byte[] sealed = cipher(KEY).encrypt(CLEAR, "piece-1");
        byte[] altered = sealed.clone();
        altered[altered.length - 1] ^= 1;
        byte[] otherKey = new byte[32];
        otherKey[0] = 1;

        assertThatThrownBy(() -> cipher(KEY).decrypt(altered, "piece-1")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> cipher(KEY).decrypt(sealed, "piece-2")).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> cipher(Base64.getEncoder().encodeToString(otherKey)).decrypt(sealed, "piece-1"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aKeyedHashIsStableAndDependsOnTheKey() throws NoSuchAlgorithmException {
        byte[] otherKey = new byte[32];
        otherKey[0] = 1;
        String clear = "NUMERO-FICTIF-7788";

        String hash = cipher(KEY).keyedHash(clear);

        assertThat(hash).hasSize(64).isEqualTo(cipher(KEY).keyedHash(clear));
        assertThat(cipher(Base64.getEncoder().encodeToString(otherKey)).keyedHash(clear)).isNotEqualTo(hash);
        assertThat(hash).isNotEqualTo(HexFormat.of()
                .formatHex(MessageDigest.getInstance("SHA-256").digest(clear.getBytes(StandardCharsets.UTF_8))));
        assertThatThrownBy(() -> cipher("").keyedHash(clear)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void withoutKeyNothingIsEncrypted() {
        assertThatThrownBy(() -> cipher("").encrypt(CLEAR, "piece-1"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("non configurée");
    }

    @Test
    void anInvalidKeyStopsTheStartupWithoutBeingQuoted() {
        String shortKey = Base64.getEncoder().encodeToString(new byte[16]);

        assertThatThrownBy(() -> cipher(shortKey))
                .isInstanceOf(IllegalStateException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain(shortKey));
        assertThatThrownBy(() -> cipher("pas du base64 !")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void theKeyIsNeverInTheTextOfThePropertiesAndTheSizeIsBounded() {
        assertThat(properties(KEY, DataSize.ofMegabytes(1), 1).toString()).doesNotContain(KEY);
        assertThatThrownBy(() -> properties(KEY, DataSize.ofMegabytes(11), 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> properties(KEY, DataSize.ofBytes(0), 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> properties(KEY, DataSize.ofMegabytes(1), 0))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
