package sn.fidju.account;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECFieldFp;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import java.util.regex.Pattern;
import javax.crypto.KeyAgreement;

/**
 * Signature du ticket que le cœur présente à Keycloak pour obtenir les jetons d'un passager (ADR 0077, option B ;
 * ADR 0086). Classe sans Spring : elle ne lit ni configuration ni horloge, l'heure lui est passée.
 *
 * <p>Format (contrat : {@code infra/keycloak/extension-ticket/README.md}) : JWS compact {@code en-tête.charge.signature},
 * trois segments Base64url sans bourrage.
 *
 * <ul>
 *   <li>en-tête : {@code alg} = {@code ES256}, {@code kid} = empreinte RFC 7638 (SHA-256) de la clé publique ;
 *   <li>charge : {@code iss}, {@code aud} (une seule chaîne), {@code sub} (identifiant Keycloak du compte, jamais le
 *       numéro), {@code iat}, {@code exp} ({@link #LIFETIME} après {@code iat}), {@code jti} (128 bits aléatoires,
 *       différent à chaque appel). Rien d'autre ;
 *   <li>signature : {@code R‖S} sur 64 octets (format JWS, pas DER), courbe P-256, SHA-256.
 * </ul>
 *
 * <p><b>La clé privée ne sort jamais de cette classe</b> : elle n'est ni lisible, ni dans {@link #toString()}, ni dans le
 * message d'une exception. La clé publique (pour le {@code kid}) est déduite de la clé privée.
 */
final class PassengerTicketSigner {

    /**
     * Durée de vie d'un ticket ({@code exp - iat}). Borne ferme de l'extension Keycloak (60 s), fixée dans le code et non
     * réglable (ADR 0086).
     */
    static final Duration LIFETIME = Duration.ofSeconds(60);

    /** Taille maximale d'un ticket acceptée par l'extension Keycloak. */
    private static final int MAX_TICKET_LENGTH = 2048;

    private static final Pattern PEM_ARMOR = Pattern.compile("-----(?:BEGIN|END) PRIVATE KEY-----");
    private static final Base64.Encoder B64URL = Base64.getUrlEncoder().withoutPadding();

    private final ECPrivateKey privateKey;
    private final String header;
    private final String issuer;
    private final String audience;
    private final SecureRandom random = new SecureRandom();

    private PassengerTicketSigner(ECPrivateKey privateKey, String kid, String issuer, String audience) {
        this.privateKey = privateKey;
        this.header = "{\"alg\":\"ES256\",\"kid\":\"" + kid + "\"}";
        this.issuer = issuer;
        this.audience = audience;
    }

    /**
     * @param encodedPrivateKey clé privée EC P-256 au format PKCS#8, en Base64 standard (DER) ; l'enveloppe PEM
     *     {@code -----BEGIN PRIVATE KEY-----} et les espaces ou retours à la ligne sont admis
     * @param issuer valeur de {@code iss}, égale au réglage {@code issuer} de l'extension
     * @param audience valeur de {@code aud}, égale au réglage {@code audience} de l'extension
     * @throws IllegalArgumentException clé illisible, qui n'est pas une clé EC de la courbe P-256, ou {@code issuer} ou
     *     {@code audience} vide ou si long que le ticket dépasserait la taille admise. Le message est un texte fixe : il ne
     *     reprend jamais la clé.
     */
    static PassengerTicketSigner create(String encodedPrivateKey, String issuer, String audience) {
        if (issuer == null || issuer.isBlank() || audience == null || audience.isBlank()) {
            throw new IllegalArgumentException("Émetteur ou audience du ticket vide.");
        }
        ECPrivateKey key = decode(encodedPrivateKey);
        PassengerTicketSigner signer = new PassengerTicketSigner(key, thumbprint(derivePublicKey(key)), issuer, audience);
        // Un ticket d'essai, de la taille d'un vrai, pour refuser dès le démarrage un émetteur ou une audience que
        // l'extension refuserait toujours (ticket trop long).
        if (signer.sign(new UUID(0, 0), Instant.EPOCH.plusSeconds(1)).length() > MAX_TICKET_LENGTH) {
            throw new IllegalArgumentException("Émetteur ou audience du ticket trop longs.");
        }
        return signer;
    }

    /**
     * Ticket neuf, valable {@link #LIFETIME} à partir de {@code issuedAt} (tronqué à la seconde).
     *
     * @param subject identifiant Keycloak du compte
     * @param issuedAt heure d'émission : celle de l'horloge du cœur
     */
    String sign(UUID subject, Instant issuedAt) {
        long iat = issuedAt.getEpochSecond();
        byte[] jtiBytes = new byte[16];
        random.nextBytes(jtiBytes);
        String claims = "{\"iss\":" + jsonString(issuer)
                + ",\"aud\":" + jsonString(audience)
                + ",\"sub\":\"" + subject + "\""
                + ",\"iat\":" + iat
                + ",\"exp\":" + (iat + LIFETIME.toSeconds())
                + ",\"jti\":\"" + B64URL.encodeToString(jtiBytes) + "\"}";
        String signingInput = B64URL.encodeToString(header.getBytes(StandardCharsets.UTF_8)) + "."
                + B64URL.encodeToString(claims.getBytes(StandardCharsets.UTF_8));
        try {
            Signature signature = Signature.getInstance("SHA256withECDSAinP1363Format");
            signature.initSign(privateKey);
            signature.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            return signingInput + "." + B64URL.encodeToString(signature.sign());
        } catch (java.security.GeneralSecurityException e) {
            // Aucun détail : le message d'une exception de signature pourrait toucher à la clé.
            throw new IllegalStateException("Signature du ticket impossible.");
        }
    }

    /** Aucune donnée de la clé. */
    @Override
    public String toString() {
        return "PassengerTicketSigner[ES256]";
    }

    private static ECPrivateKey decode(String encoded) {
        if (encoded == null || encoded.isBlank()) {
            throw invalidKey();
        }
        try {
            String body = PEM_ARMOR.matcher(encoded).replaceAll("").replaceAll("\\s", "");
            byte[] der = Base64.getDecoder().decode(body);
            if (!(KeyFactory.getInstance("EC").generatePrivate(new PKCS8EncodedKeySpec(der)) instanceof ECPrivateKey key)
                    || !isP256(key.getParams())
                    || key.getS().signum() <= 0
                    || key.getS().compareTo(key.getParams().getOrder()) >= 0) {
                throw invalidKey();
            }
            return key;
        } catch (java.security.GeneralSecurityException | RuntimeException e) {
            // Ni message ni cause de l'exception d'origine : ils peuvent reprendre des octets de la clé.
            throw invalidKey();
        }
    }

    private static IllegalArgumentException invalidKey() {
        return new IllegalArgumentException(
                "Clé privée illisible : une clé EC de la courbe P-256 au format PKCS#8 en Base64 est attendue.");
    }

    private static ECParameterSpec p256() throws java.security.GeneralSecurityException {
        AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC");
        parameters.init(new ECGenParameterSpec("secp256r1"));
        return parameters.getParameterSpec(ECParameterSpec.class);
    }

    private static boolean isP256(ECParameterSpec candidate) throws java.security.GeneralSecurityException {
        ECParameterSpec p256 = p256();
        return p256.getCurve().equals(candidate.getCurve())
                && p256.getGenerator().equals(candidate.getGenerator())
                && p256.getOrder().equals(candidate.getOrder())
                && p256.getCofactor() == candidate.getCofactor();
    }

    /**
     * Clé publique correspondant à la clé privée, sans calcul de courbe maison : l'accord ECDH du JDK entre la clé privée
     * et le point générateur donne l'abscisse de d·G ; l'ordonnée est l'une des deux racines de la courbe, retenue en
     * vérifiant une signature d'essai. Une clé PKCS#8 de Java ne porte pas la clé publique ; celle d'OpenSSL la porte,
     * mais le JDK l'ignore : cette dérivation vaut pour les deux.
     */
    private static ECPublicKey derivePublicKey(ECPrivateKey key) {
        try {
            ECParameterSpec params = key.getParams();
            KeyFactory factory = KeyFactory.getInstance("EC");
            KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
            agreement.init(key);
            agreement.doPhase(factory.generatePublic(new ECPublicKeySpec(params.getGenerator(), params)), true);
            BigInteger x = new BigInteger(1, agreement.generateSecret());

            BigInteger p = ((ECFieldFp) params.getCurve().getField()).getP();
            BigInteger rhs = x.pow(3).add(params.getCurve().getA().multiply(x)).add(params.getCurve().getB()).mod(p);
            // p ≡ 3 (mod 4) pour P-256 : la racine carrée est rhs^((p+1)/4).
            BigInteger y = rhs.modPow(p.add(BigInteger.ONE).shiftRight(2), p);
            if (!y.multiply(y).mod(p).equals(rhs)) {
                throw new IllegalStateException();
            }

            byte[] probe = "probe".getBytes(StandardCharsets.US_ASCII);
            Signature signer = Signature.getInstance("SHA256withECDSA");
            signer.initSign(key);
            signer.update(probe);
            byte[] signature = signer.sign();
            for (BigInteger candidate : new BigInteger[] {y, p.subtract(y)}) {
                ECPublicKey publicKey = (ECPublicKey) factory.generatePublic(
                        new ECPublicKeySpec(new ECPoint(x, candidate), params));
                Signature verifier = Signature.getInstance("SHA256withECDSA");
                verifier.initVerify(publicKey);
                verifier.update(probe);
                if (verifier.verify(signature)) {
                    return publicKey;
                }
            }
            throw new IllegalStateException();
        } catch (java.security.GeneralSecurityException | RuntimeException e) {
            throw invalidKey();
        }
    }

    /**
     * Empreinte RFC 7638 d'une clé EC P-256 : SHA-256 de {@code {"crv":"P-256","kty":"EC","x":"…","y":"…"}} (membres dans
     * l'ordre alphabétique, coordonnées sur 32 octets), en Base64url sans bourrage. Même calcul que l'extension Keycloak
     * ({@code TicketKeys.thumbprint}).
     */
    static String thumbprint(ECPublicKey key) {
        String json = "{\"crv\":\"P-256\",\"kty\":\"EC\",\"x\":\"" + B64URL.encodeToString(fixed32(key.getW().getAffineX()))
                + "\",\"y\":\"" + B64URL.encodeToString(fixed32(key.getW().getAffineY())) + "\"}";
        try {
            return B64URL.encodeToString(MessageDigest.getInstance("SHA-256").digest(json.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] fixed32(BigInteger n) {
        byte[] raw = n.toByteArray();
        byte[] out = new byte[32];
        int length = Math.min(raw.length, 32);
        System.arraycopy(raw, raw.length - length, out, 32 - length, length);
        return out;
    }

    /** Chaîne JSON entre guillemets ({@code "} et {@code \} échappés, caractères de contrôle en {@code \}u00xx). */
    private static String jsonString(String value) {
        StringBuilder out = new StringBuilder(value.length() + 2).append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '"' || c == '\\') {
                out.append('\\').append(c);
            } else if (c < 0x20) {
                out.append(String.format("\\u%04x", (int) c));
            } else {
                out.append(c);
            }
        }
        return out.append('"').toString();
    }
}
