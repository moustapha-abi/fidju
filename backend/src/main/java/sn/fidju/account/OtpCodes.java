package sn.fidju.account;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Objects;

/**
 * Génération et empreinte du code SMS de connexion.
 *
 * <p><b>Génération</b> : chiffres tirés uniformément par {@link SecureRandom}, zéros de tête compris (« 004217 »).
 *
 * <p><b>Empreinte</b> : SHA-256 de l'étiquette {@value #DOMAIN}, d'un sel aléatoire de 16 octets propre à la demande
 * et des chiffres du code. Seuls le sel et l'empreinte sont stockés ; la comparaison se fait en temps constant
 * ({@link MessageDigest#isEqual}).
 *
 * <p><b>Pourquoi pas plus</b> (bcrypt, Argon2, HMAC à clé secrète) : un code de 6 chiffres n'a qu'un million de
 * valeurs. Quel que soit le hachage, une personne qui lirait la table retrouverait le code d'une demande en essayant
 * toutes les valeurs ; un hachage lent ne ferait que ralentir cette recherche de quelques secondes. Le code est
 * protégé par sa courte vie (5 minutes), son usage unique et la limite d'essais par numéro (ADR 0031), pas par son
 * empreinte. Le sel empêche seulement de reconnaître deux demandes portant le même code et de préparer une table
 * de correspondance. Un HMAC à clé secrète protégerait aussi contre la lecture de la table, mais demanderait un
 * secret de production (variable d'environnement, rotation) : non retenu dans cette partie, à décider avec l'agent
 * {@code conformite}.
 */
final class OtpCodes {

    static final int SALT_BYTES = 16;
    static final int HASH_BYTES = 32;
    static final String DOMAIN = "fidju-otp-v1";

    private static final byte[] DOMAIN_BYTES = DOMAIN.getBytes(StandardCharsets.US_ASCII);

    private final SecureRandom random;

    OtpCodes(SecureRandom random) {
        this.random = Objects.requireNonNull(random, "random");
    }

    /** Nouveau code de {@code length} chiffres (de 4 à 8). */
    String newCode(int length) {
        if (length < OtpProperties.MIN_CODE_LENGTH || length > OtpProperties.MAX_CODE_LENGTH) {
            throw new IllegalArgumentException("Longueur de code hors de 4 à 8 : " + length);
        }
        char[] digits = new char[length];
        for (int i = 0; i < length; i++) {
            digits[i] = (char) ('0' + random.nextInt(10));
        }
        return new String(digits);
    }

    /** Nouveau sel aléatoire de {@value #SALT_BYTES} octets. */
    byte[] newSalt() {
        byte[] salt = new byte[SALT_BYTES];
        random.nextBytes(salt);
        return salt;
    }

    /** Empreinte SHA-256 de l'étiquette, du sel et du code. */
    static byte[] hash(byte[] salt, String code) {
        Objects.requireNonNull(salt, "salt");
        Objects.requireNonNull(code, "code");
        MessageDigest sha256 = sha256();
        sha256.update(DOMAIN_BYTES);
        sha256.update(salt);
        sha256.update(code.getBytes(StandardCharsets.US_ASCII));
        return sha256.digest();
    }

    /** Vrai si {@code candidate} a l'empreinte attendue ; comparaison en temps constant. */
    static boolean matches(byte[] salt, byte[] expectedHash, String candidate) {
        return MessageDigest.isEqual(expectedHash, hash(salt, candidate));
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            // SHA-256 est exigé de toute plateforme Java.
            throw new IllegalStateException("SHA-256 indisponible", e);
        }
    }
}
