package sn.fidju.keycloak.ticket;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Fabrique de tickets de test : clés jetables, en-têtes et revendications modifiables. */
final class Tickets {

    static final String ISSUER = "https://coeur.test.invalid";
    static final String AUDIENCE = "fidju-flux-passager-test";
    static final String SUBJECT = "0b7e2f6c-5a6e-4f2e-9c3a-1d2e3f4a5b6c";
    static final long NOW = 1_800_000_000L;

    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();

    private Tickets() {
    }

    static KeyPair newKey() {
        try {
            KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
            g.initialize(new ECGenParameterSpec("secp256r1"));
            return g.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static String spki(KeyPair pair) {
        return Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
    }

    static String kid(KeyPair pair) {
        return TicketKeys.thumbprint((ECPublicKey) pair.getPublic());
    }

    /** Revendications valides à NOW : valable 60 s, la plus longue durée admise. */
    static Map<String, Object> claims(String jti) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("iss", ISSUER);
        c.put("aud", AUDIENCE);
        c.put("sub", SUBJECT);
        c.put("iat", NOW);
        c.put("exp", NOW + 60);
        c.put("jti", jti);
        return c;
    }

    static Map<String, Object> header(KeyPair pair) {
        Map<String, Object> h = new LinkedHashMap<>();
        h.put("alg", "ES256");
        h.put("kid", kid(pair));
        return h;
    }

    static String json(Map<String, Object> map) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (var e : map.entrySet()) {
            if (!first) {
                sb.append(',');
            }
            first = false;
            sb.append('"').append(e.getKey()).append("\":").append(value(e.getValue()));
        }
        return sb.append('}').toString();
    }

    private static String value(Object v) {
        return v instanceof String s ? "\"" + s + "\"" : String.valueOf(v);
    }

    static String b64(String s) {
        return B64.encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    /** Ticket ES256 signé (format JWS : signature R||S de 64 octets). */
    static String sign(KeyPair signer, Map<String, Object> header, Map<String, Object> claims) {
        return signRaw(signer.getPrivate(), b64(json(header)) + "." + b64(json(claims)));
    }

    static String signRaw(PrivateKey key, String signingInput) {
        try {
            Signature s = Signature.getInstance("SHA256withECDSAinP1363Format");
            s.initSign(key);
            s.update(signingInput.getBytes(StandardCharsets.US_ASCII));
            return signingInput + "." + B64.encodeToString(s.sign());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Ticket nominal signé par {@code signer}, jti donné. */
    static String valid(KeyPair signer, String jti) {
        return sign(signer, header(signer), claims(jti));
    }

    static String hs256(byte[] secret, Map<String, Object> header, Map<String, Object> claims) {
        try {
            String input = b64(json(header)) + "." + b64(json(claims));
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return input + "." + B64.encodeToString(mac.doFinal(input.getBytes(StandardCharsets.US_ASCII)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
