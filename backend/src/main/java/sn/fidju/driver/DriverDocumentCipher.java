package sn.fidju.driver;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Chiffrement authentifié (AES-256-GCM) des données du dossier chauffeur avant leur écriture en base. Forme écrite :
 * un octet de version, un vecteur d'initialisation aléatoire de 12 octets, puis le chiffré et son étiquette de 16
 * octets. Le {@code context} (données authentifiées, non chiffrées) lie un chiffré à sa ligne : recopié sur une autre
 * pièce, il ne se déchiffre plus.
 */
@Component
@EnableConfigurationProperties(DriverDocumentProperties.class)
class DriverDocumentCipher {

    private static final Logger LOG = LoggerFactory.getLogger(DriverDocumentCipher.class);
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final byte VERSION = 1;
    private static final int IV_LENGTH = 12;
    private static final int TAG_BITS = 128;
    private static final int KEY_LENGTH = 32;
    private static final String MAC = "HmacSHA256";
    /** Sépare la clé d'empreinte, dérivée de la clé du dossier, de la clé de chiffrement. */
    private static final String FINGERPRINT_LABEL = "fidju.driver.documents.fingerprint.v1";

    private final SecretKeySpec key;
    private final SecureRandom random = new SecureRandom();

    DriverDocumentCipher(DriverDocumentProperties properties) {
        this.key = key(properties.encryptionKey());
        if (key == null) {
            LOG.warn("Aucune clé de chiffrement des pièces du dossier chauffeur"
                    + " (fidju.driver.documents.encryption-key) : aucune pièce ne peut être enregistrée.");
        }
    }

    /** Une clé présente mais invalide empêche le démarrage ; le message ne recopie jamais la valeur. */
    private static SecretKeySpec key(String encoded) {
        if (encoded == null || encoded.isBlank()) {
            return null;
        }
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(encoded.strip());
        } catch (IllegalArgumentException e) {
            bytes = new byte[0];
        }
        if (bytes.length != KEY_LENGTH) {
            throw new IllegalStateException(
                    "fidju.driver.documents.encryption-key doit être une clé de 32 octets en Base64.");
        }
        return new SecretKeySpec(bytes, "AES");
    }

    byte[] encrypt(byte[] clear, String context) {
        byte[] iv = new byte[IV_LENGTH];
        random.nextBytes(iv);
        try {
            byte[] sealed = cipher(Cipher.ENCRYPT_MODE, iv, context).doFinal(clear);
            return ByteBuffer.allocate(1 + IV_LENGTH + sealed.length)
                    .put(VERSION)
                    .put(iv)
                    .put(sealed)
                    .array();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Chiffrement impossible.", e);
        }
    }

    byte[] decrypt(byte[] stored, String context) {
        if (stored.length <= 1 + IV_LENGTH || stored[0] != VERSION) {
            throw new IllegalStateException("Donnée chiffrée de forme inconnue.");
        }
        byte[] iv = new byte[IV_LENGTH];
        System.arraycopy(stored, 1, iv, 0, IV_LENGTH);
        try {
            return cipher(Cipher.DECRYPT_MODE, iv, context)
                    .doFinal(stored, 1 + IV_LENGTH, stored.length - 1 - IV_LENGTH);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Donnée chiffrée illisible : clé différente ou contenu altéré.", e);
        }
    }

    /** Texte chiffré puis encodé en Base64, pour une colonne de texte. */
    String encryptText(String clear, String context) {
        return Base64.getEncoder().encodeToString(encrypt(clear.getBytes(StandardCharsets.UTF_8), context));
    }

    String decryptText(String stored, String context) {
        return new String(decrypt(Base64.getDecoder().decode(stored), context), StandardCharsets.UTF_8);
    }

    /**
     * Empreinte à clé secrète (HMAC-SHA-256, en hexadécimal) d'une donnée à comparer sans la conserver : sans la clé du
     * dossier, elle ne se calcule pas à partir de la donnée. La clé d'empreinte est dérivée de la clé de chiffrement.
     */
    String keyedHash(String clear) {
        byte[] derived = hmac(requireKey().getEncoded(), FINGERPRINT_LABEL);
        return HexFormat.of().formatHex(hmac(derived, clear));
    }

    private static byte[] hmac(byte[] secret, String text) {
        try {
            Mac mac = Mac.getInstance(MAC);
            mac.init(new SecretKeySpec(secret, MAC));
            return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Empreinte à clé non calculable.", e);
        }
    }

    private SecretKeySpec requireKey() {
        if (key == null) {
            throw new IllegalStateException("Clé de chiffrement des pièces du dossier chauffeur non configurée.");
        }
        return key;
    }

    private Cipher cipher(int mode, byte[] iv, String context) throws GeneralSecurityException {
        SecretKeySpec secret = requireKey();
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(mode, secret, new GCMParameterSpec(TAG_BITS, iv));
        cipher.updateAAD(context.getBytes(StandardCharsets.UTF_8));
        return cipher;
    }
}
