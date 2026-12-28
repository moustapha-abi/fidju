package sn.fidju.keycloak.ticket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.Test;

class TicketKeysTest {

    // Clé d'exemple de la RFC 7515 (annexe A.3). L'empreinte attendue a été calculée à part avec openssl :
    // SHA-256 de {"crv":"P-256","kty":"EC","x":"...","y":"..."}, Base64url sans bourrage.
    private static final String RFC7515_SPKI =
            "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEf83OJ3D2xF1Bg8vub9tLe1gHMzV76e8Tus9uPHvRVEXH8UTNG72bfocs3+257rn0s2ldbqkLJK2KRiMohYjlrQ==";
    private static final String RFC7515_THUMBPRINT = "oKIywvGUpTVTyxMQ3bwIIeQUudfr_CkLMjCE19ECD-U";

    @Test
    void thumbprintMatchesIndependentComputation() throws Exception {
        TicketKeys keys = TicketKeys.parse(List.of(RFC7515_SPKI));
        assertFalse(keys.isEmpty());
        assertTrue(keys.find(RFC7515_THUMBPRINT).isPresent());
        assertEquals(RFC7515_THUMBPRINT, TicketKeys.thumbprint(keys.find(RFC7515_THUMBPRINT).get()));
    }

    @Test
    void emptyOrNullListIsClosed() {
        assertTrue(TicketKeys.parse(List.of()).isEmpty());
        assertTrue(TicketKeys.parse(null).isEmpty());
    }

    @Test
    void oneInvalidEntryClosesTheWholeSet() {
        String good = Tickets.spki(Tickets.newKey());
        assertFalse(TicketKeys.parse(List.of(good)).isEmpty());
        assertTrue(TicketKeys.parse(List.of(good, "not-a-key")).isEmpty());
        assertTrue(TicketKeys.parse(List.of(good, "")).isEmpty());
        assertTrue(TicketKeys.parse(List.of(good, "  ")).isEmpty());
        assertTrue(TicketKeys.parse(List.of("MFkw")).isEmpty());
    }

    @Test
    void twoKeysForRotation() {
        KeyPair a = Tickets.newKey();
        KeyPair b = Tickets.newKey();
        TicketKeys keys = TicketKeys.parse(List.of(Tickets.spki(a), Tickets.spki(b)));
        assertTrue(keys.find(Tickets.kid(a)).isPresent());
        assertTrue(keys.find(Tickets.kid(b)).isPresent());
        assertFalse(keys.find("autre").isPresent());
    }

    @Test
    void refusesNonP256AndNonEcKeys() throws Exception {
        KeyPairGenerator ec = KeyPairGenerator.getInstance("EC");
        ec.initialize(new ECGenParameterSpec("secp384r1"));
        String p384 = Base64.getEncoder().encodeToString(ec.generateKeyPair().getPublic().getEncoded());
        KeyPairGenerator rsa = KeyPairGenerator.getInstance("RSA");
        rsa.initialize(2048);
        String rsaKey = Base64.getEncoder().encodeToString(rsa.generateKeyPair().getPublic().getEncoded());
        assertTrue(TicketKeys.parse(List.of(p384)).isEmpty());
        assertTrue(TicketKeys.parse(List.of(rsaKey)).isEmpty());
    }

    @Test
    void thumbprintKeepsLeadingZeros() throws Exception {
        // Coordonnées de moins de 32 octets : l'empreinte doit les remplir à gauche (RFC 7518, 6.2.1.2).
        for (int i = 0; i < 300; i++) {
            ECPublicKey key = (ECPublicKey) Tickets.newKey().getPublic();
            TicketKeys keys = TicketKeys.parse(List.of(Base64.getEncoder().encodeToString(key.getEncoded())));
            assertTrue(keys.find(TicketKeys.thumbprint(key)).isPresent());
            assertEquals(43, TicketKeys.thumbprint(key).length());
        }
    }
}
