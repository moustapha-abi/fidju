package sn.fidju.account;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;

/**
 * Clés de signature du ticket du passager pour les tests : <b>générées en mémoire à chaque appel</b>, jamais lues d'un
 * fichier et jamais écrites dans le dépôt, même factices.
 */
final class PassengerTicketTestKeys {

    static final String ISSUER = "https://coeur.test.invalid";
    static final String AUDIENCE = "fidju-flux-passager-test";

    private PassengerTicketTestKeys() {}

    /** Paire EC P-256 neuve. */
    static KeyPair newPair() {
        return pair("secp256r1");
    }

    static KeyPair pair(String curve) {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
            generator.initialize(new ECGenParameterSpec(curve));
            return generator.generateKeyPair();
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Clé privée au format du réglage : PKCS#8, Base64 standard. */
    static String encodedPrivateKey(KeyPair pair) {
        return Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded());
    }

    static String rsaEncodedPrivateKey() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return Base64.getEncoder().encodeToString(generator.generateKeyPair().getPrivate().getEncoded());
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
