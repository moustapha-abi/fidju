package sn.fidju.keycloak.ticket;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Clés publiques de vérification des tickets (ES256, courbe P-256). Fermé par défaut : une liste vide, ou
 * une seule entrée invalide, donne un jeu vide qui n'accepte aucun ticket. Le {@code kid} d'une clé est
 * son empreinte RFC 7638 (SHA-256), calculée ici et jamais lue dans la configuration.
 */
public final class TicketKeys {

    private static final TicketKeys EMPTY = new TicketKeys(Map.of());

    private final Map<String, ECPublicKey> byKid;

    private TicketKeys(Map<String, ECPublicKey> byKid) {
        this.byKid = byKid;
    }

    /**
     * @param spkiBase64 chaque entrée : clé publique X.509 SubjectPublicKeyInfo (DER) en Base64 standard
     * @return le jeu de clés ; vide si la liste est vide ou si une entrée est invalide (pas de demi-mesure)
     */
    public static TicketKeys parse(List<String> spkiBase64) {
        if (spkiBase64 == null || spkiBase64.isEmpty()) {
            return EMPTY;
        }
        Map<String, ECPublicKey> keys = new LinkedHashMap<>();
        for (String entry : spkiBase64) {
            Optional<ECPublicKey> key = parseOne(entry);
            if (key.isEmpty()) {
                return EMPTY;
            }
            keys.put(thumbprint(key.get()), key.get());
        }
        return new TicketKeys(Map.copyOf(keys));
    }

    public boolean isEmpty() {
        return byKid.isEmpty();
    }

    public Optional<ECPublicKey> find(String kid) {
        return Optional.ofNullable(byKid.get(kid));
    }

    private static Optional<ECPublicKey> parseOne(String entry) {
        if (entry == null || entry.isBlank()) {
            return Optional.empty();
        }
        try {
            byte[] der = Base64.getDecoder().decode(entry.strip());
            var key = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(der));
            if (key instanceof ECPublicKey ec && isP256(ec.getParams())) {
                return Optional.of(ec);
            }
            return Optional.empty();
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private static boolean isP256(ECParameterSpec params) throws Exception {
        AlgorithmParameters ap = AlgorithmParameters.getInstance("EC");
        ap.init(new ECGenParameterSpec("secp256r1"));
        ECParameterSpec p256 = ap.getParameterSpec(ECParameterSpec.class);
        return p256.getCurve().equals(params.getCurve())
                && p256.getGenerator().equals(params.getGenerator())
                && p256.getOrder().equals(params.getOrder())
                && p256.getCofactor() == params.getCofactor();
    }

    /** Empreinte RFC 7638 d'une clé EC P-256 : SHA-256 de {"crv","kty","x","y"} (ordre alphabétique), Base64url sans bourrage. */
    public static String thumbprint(ECPublicKey key) {
        Base64.Encoder b64 = Base64.getUrlEncoder().withoutPadding();
        String json = "{\"crv\":\"P-256\",\"kty\":\"EC\",\"x\":\"" + b64.encodeToString(fixed32(key.getW().getAffineX())) + "\",\"y\":\""
                + b64.encodeToString(fixed32(key.getW().getAffineY())) + "\"}";
        try {
            return b64.encodeToString(MessageDigest.getInstance("SHA-256").digest(json.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] fixed32(BigInteger n) {
        byte[] raw = n.toByteArray();
        byte[] out = new byte[32];
        int len = Math.min(raw.length, 32);
        System.arraycopy(raw, raw.length - len, out, 32 - len, len);
        return out;
    }
}
