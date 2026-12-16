package sn.fidju.keycloak.ticket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class TicketValidatorTest {

    private static final long NOW = Tickets.NOW;
    private static final long STARTED = NOW - 3600; // Keycloak démarré il y a une heure

    private final KeyPair key = Tickets.newKey();
    private final Set<String> used = ConcurrentHashMap.newKeySet();
    private final AtomicInteger consumeCalls = new AtomicInteger();
    private final AtomicLong lastTtl = new AtomicLong();

    private TicketValidator validator(TicketKeys keys) {
        return validator(keys, STARTED);
    }

    private TicketValidator validator(TicketKeys keys, long started) {
        return new TicketValidator(Tickets.ISSUER, Tickets.AUDIENCE, keys, started, (jti, ttl) -> {
            consumeCalls.incrementAndGet();
            lastTtl.set(ttl);
            return used.add(jti);
        });
    }

    private TicketValidator validator() {
        return validator(TicketKeys.parse(List.of(Tickets.spki(key))));
    }

    private static Refusal refusal(TicketValidator.Result r) {
        assertTrue(r instanceof TicketValidator.Result.Refused, "refus attendu, obtenu : " + r);
        return ((TicketValidator.Result.Refused) r).reason();
    }

    private void assertRefused(Refusal expected, String ticket) {
        assertEquals(expected, refusal(validator().validate(ticket, NOW)));
    }

    private String withClaims(java.util.function.Consumer<Map<String, Object>> change) {
        Map<String, Object> c = Tickets.claims("jti-" + System.nanoTime());
        change.accept(c);
        return Tickets.sign(key, Tickets.header(key), c);
    }

    // ------------------------------------------------------------------ cas nominal

    @Test
    void nominalTicketIsAcceptedOnceAndOnlyOnce() {
        TicketValidator v = validator();
        String ticket = Tickets.valid(key, "jti-nominal");
        var first = v.validate(ticket, NOW);
        assertTrue(first instanceof TicketValidator.Result.Accepted);
        var accepted = (TicketValidator.Result.Accepted) first;
        assertEquals(Tickets.SUBJECT, accepted.subject());
        assertEquals("jti-nominal", accepted.jti());
        assertEquals(Refusal.REPLAYED, refusal(v.validate(ticket, NOW)));
    }

    @Test
    void jtiIsKeptUntilTheEndOfValidityToleranceIncluded() {
        validator().validate(Tickets.valid(key, "jti-ttl"), NOW);
        // exp = NOW + 60 ; il faut tenir jusqu'à exp + 5 : 65 s au moins.
        assertTrue(lastTtl.get() >= 65, "ttl = " + lastTtl.get());
    }

    // ------------------------------------------------------------------ dates : bornes

    @Test
    void lifetimeOfExactly60SecondsIsAccepted() {
        assertTrue(validator().validate(withClaims(c -> { c.put("iat", NOW); c.put("exp", NOW + 60); }), NOW)
                instanceof TicketValidator.Result.Accepted);
    }

    @Test
    void lifetimeOf61SecondsIsRefused() {
        assertRefused(Refusal.BAD_LIFETIME, withClaims(c -> c.put("exp", NOW + 61)));
    }

    @Test
    void expEqualToOrBeforeIatIsRefused() {
        assertRefused(Refusal.BAD_LIFETIME, withClaims(c -> c.put("exp", NOW)));
        assertRefused(Refusal.BAD_LIFETIME, withClaims(c -> c.put("exp", NOW - 1)));
    }

    @Test
    void expZeroIsRefusedWhateverTheOtherDates() {
        assertRefused(Refusal.BAD_CLAIM, withClaims(c -> c.put("exp", 0)));
        assertRefused(Refusal.BAD_CLAIM, withClaims(c -> { c.put("iat", 0); c.put("exp", 0); }));
        assertRefused(Refusal.BAD_CLAIM, withClaims(c -> c.put("iat", 0)));
    }

    @Test
    void negativeAndHugeDatesAreRefusedWithoutOverflow() {
        assertRefused(Refusal.BAD_CLAIM, withClaims(c -> c.put("exp", -1)));
        assertRefused(Refusal.BAD_CLAIM, withClaims(c -> c.put("exp", Long.MAX_VALUE)));
        assertRefused(Refusal.BAD_CLAIM, withClaims(c -> { c.put("iat", Long.MAX_VALUE - 10); c.put("exp", Long.MAX_VALUE); }));
        assertRefused(Refusal.BAD_CLAIM, withClaims(c -> c.put("exp", "9223372036854775808")));
        assertRefused(Refusal.BAD_CLAIM, withClaims(c -> c.put("exp", 9223372036854775808.0d)));
        assertRefused(Refusal.BAD_CLAIM, withClaims(c -> { c.put("iat", Long.MIN_VALUE); c.put("exp", Long.MAX_VALUE); }));
        assertRefused(Refusal.BAD_CLAIM, withClaims(c -> { c.put("iat", 253_402_300_800L); c.put("exp", 253_402_300_801L); }));
    }

    @Test
    void numbersOutsideLongOrNotIntegersAreRefused() {
        // Écrits à la main dans le JSON : un entier de 30 chiffres, un décimal, un exposant.
        for (String literal : List.of("123456789012345678901234567890", "1800000030.5", "1.8e9", "\"1800000030\"", "true", "[1800000030]")) {
            Map<String, Object> raw = new LinkedHashMap<>(Tickets.claims("jti-lit"));
            raw.put("exp", new RawJson(literal));
            assertRefused(Refusal.BAD_CLAIM, Tickets.sign(key, Tickets.header(key), raw));
        }
    }

    @Test
    void clockToleranceOnIat() {
        TicketValidator v = validator();
        // iat dans le futur de 5 s : toléré ; de 6 s : refusé.
        assertTrue(v.validate(withClaims(c -> { c.put("iat", NOW + 5); c.put("exp", NOW + 35); }), NOW)
                instanceof TicketValidator.Result.Accepted);
        assertEquals(Refusal.NOT_YET_VALID,
                refusal(v.validate(withClaims(c -> { c.put("iat", NOW + 6); c.put("exp", NOW + 36); }), NOW)));
    }

    @Test
    void clockToleranceOnExp() {
        TicketValidator v = validator();
        // exp = NOW - 5 : toléré ; exp = NOW - 6 : expiré.
        assertTrue(v.validate(withClaims(c -> { c.put("iat", NOW - 65); c.put("exp", NOW - 5); }), NOW)
                instanceof TicketValidator.Result.Accepted);
        assertEquals(Refusal.EXPIRED,
                refusal(v.validate(withClaims(c -> { c.put("iat", NOW - 66); c.put("exp", NOW - 6); }), NOW)));
    }

    @Test
    void expiredTicketIsRefused() {
        assertRefused(Refusal.EXPIRED, withClaims(c -> { c.put("iat", NOW - 600); c.put("exp", NOW - 540); }));
    }

    // ------------------------------------------------------------------ redémarrage de Keycloak

    @Test
    void ticketIssuedBeforeOrJustAfterStartIsRefusedBecauseItMayHaveBeenUsedBeforeRestart() {
        TicketKeys keys = TicketKeys.parse(List.of(Tickets.spki(key)));
        long started = NOW - 2; // démarré 2 s avant « maintenant »
        // iat = NOW est à moins de 5 s du démarrage : refusé. iat doit dépasser started + 5.
        assertEquals(Refusal.ISSUED_BEFORE_START, refusal(validator(keys, started).validate(Tickets.valid(key, "j1"), NOW)));
        assertEquals(Refusal.ISSUED_BEFORE_START, refusal(validator(keys, NOW - 5).validate(Tickets.valid(key, "j2"), NOW)));
        assertTrue(validator(keys, NOW - 6).validate(Tickets.valid(key, "j3"), NOW) instanceof TicketValidator.Result.Accepted);
    }

    @Test
    void ticketIssuedBeforeStartIsRefusedEvenIfNeverUsed() {
        TicketKeys keys = TicketKeys.parse(List.of(Tickets.spki(key)));
        // Redémarrage à NOW + 10 : un ticket émis à NOW, présenté à NOW + 20, est encore valide par ses dates.
        var v = validator(keys, NOW + 10);
        assertEquals(Refusal.ISSUED_BEFORE_START, refusal(v.validate(Tickets.valid(key, "j4"), NOW + 20)));
    }

    // ------------------------------------------------------------------ algorithme et signature

    @Test
    void algNoneIsRefused() {
        Map<String, Object> h = Tickets.header(key);
        h.put("alg", "none");
        String unsigned = Tickets.b64(Tickets.json(h)) + "." + Tickets.b64(Tickets.json(Tickets.claims("j"))) + ".";
        assertRefused(Refusal.MALFORMED, unsigned);
        assertRefused(Refusal.BAD_ALGORITHM, unsigned + "AAAA");
        assertRefused(Refusal.BAD_ALGORITHM, Tickets.sign(key, h, Tickets.claims("j")));
    }

    @Test
    void hs256WithThePublicKeyAsSecretIsRefused() {
        byte[] publicKeyBytes = key.getPublic().getEncoded();
        Map<String, Object> h = Tickets.header(key);
        h.put("alg", "HS256");
        assertRefused(Refusal.BAD_ALGORITHM, Tickets.hs256(publicKeyBytes, h, Tickets.claims("j")));
        // Même avec alg=ES256 déclaré, une signature HMAC ne vaut rien.
        String hmacTicket = Tickets.hs256(publicKeyBytes, Tickets.header(key), Tickets.claims("j2"));
        assertRefused(Refusal.BAD_SIGNATURE, hmacTicket);
    }

    @Test
    void rs256TicketIsRefused() throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        KeyPair rsa = g.generateKeyPair();
        Map<String, Object> h = Tickets.header(key);
        h.put("alg", "RS256");
        String input = Tickets.b64(Tickets.json(h)) + "." + Tickets.b64(Tickets.json(Tickets.claims("j")));
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initSign(rsa.getPrivate());
        s.update(input.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        assertRefused(Refusal.BAD_ALGORITHM, input + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(s.sign()));
    }

    @Test
    void otherAlgorithmNamesAreRefused() {
        for (Object alg : new Object[] {"es256", "ES384", "ES512", "EdDSA", "", 256, "ES256 "}) {
            Map<String, Object> h = Tickets.header(key);
            h.put("alg", alg);
            assertRefused(Refusal.BAD_ALGORITHM, Tickets.sign(key, h, Tickets.claims("j")));
        }
        Map<String, Object> noAlg = Tickets.header(key);
        noAlg.remove("alg");
        assertRefused(Refusal.BAD_ALGORITHM, Tickets.sign(key, noAlg, Tickets.claims("j")));
    }

    @Test
    void ticketSignedByAnotherKeyIsRefused() {
        KeyPair other = Tickets.newKey();
        // kid de la bonne clé, signature d'une autre.
        assertRefused(Refusal.BAD_SIGNATURE, Tickets.sign(other, Tickets.header(key), Tickets.claims("j")));
        // kid de l'autre clé : inconnue.
        assertRefused(Refusal.UNKNOWN_KEY, Tickets.valid(other, "j2"));
    }

    @Test
    void kidMissingOrWrongTypeIsRefused() {
        Map<String, Object> h = Tickets.header(key);
        h.remove("kid");
        assertRefused(Refusal.UNKNOWN_KEY, Tickets.sign(key, h, Tickets.claims("j")));
        h.put("kid", 42);
        assertRefused(Refusal.UNKNOWN_KEY, Tickets.sign(key, h, Tickets.claims("j")));
        h.put("kid", "essai-1"); // un kid libre n'est pas l'empreinte de la clé
        assertRefused(Refusal.UNKNOWN_KEY, Tickets.sign(key, h, Tickets.claims("j")));
    }

    @Test
    void critHeaderIsRefused() {
        Map<String, Object> h = Tickets.header(key);
        h.put("crit", new RawJson("[\"exp\"]"));
        assertRefused(Refusal.MALFORMED, Tickets.sign(key, h, Tickets.claims("j")));
    }

    @Test
    void tamperedPayloadOrSignatureIsRefused() {
        String ticket = Tickets.valid(key, "j-tamper");
        String[] p = ticket.split("\\.");
        String otherClaims = Tickets.b64(Tickets.json(Tickets.claims("j-autre")));
        assertRefused(Refusal.BAD_SIGNATURE, p[0] + "." + otherClaims + "." + p[2]);
        byte[] sig = Base64.getUrlDecoder().decode(p[2]);
        sig[10] ^= 1;
        assertRefused(Refusal.BAD_SIGNATURE, p[0] + "." + p[1] + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(sig));
    }

    @Test
    void signatureOfWrongLengthOrDerFormatIsRefused() throws Exception {
        String input = Tickets.b64(Tickets.json(Tickets.header(key))) + "." + Tickets.b64(Tickets.json(Tickets.claims("j")));
        Base64.Encoder b = Base64.getUrlEncoder().withoutPadding();
        assertRefused(Refusal.BAD_SIGNATURE, input + "." + b.encodeToString(new byte[63]));
        assertRefused(Refusal.BAD_SIGNATURE, input + "." + b.encodeToString(new byte[65]));
        Signature der = Signature.getInstance("SHA256withECDSA"); // signature DER, pas R||S
        der.initSign(key.getPrivate());
        der.update(input.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        assertRefused(Refusal.BAD_SIGNATURE, input + "." + b.encodeToString(der.sign()));
    }

    // ------------------------------------------------------------------ clés : rotation, fermé par défaut

    @Test
    void noKeyMeansNoTicketIsAccepted() {
        String ticket = Tickets.valid(key, "j-nokey");
        assertEquals(Refusal.NO_VALID_KEY, refusal(validator(TicketKeys.parse(List.of())).validate(ticket, NOW)));
        assertEquals(Refusal.NO_VALID_KEY, refusal(validator(TicketKeys.parse(null)).validate(ticket, NOW)));
        assertEquals(Refusal.NO_VALID_KEY, refusal(validator(TicketKeys.parse(List.of("garbage"))).validate(ticket, NOW)));
    }

    @Test
    void anInvalidEntryAmongValidKeysClosesEverything() {
        TicketKeys keys = TicketKeys.parse(List.of(Tickets.spki(key), "garbage"));
        assertEquals(Refusal.NO_VALID_KEY, refusal(validator(keys).validate(Tickets.valid(key, "j-bad"), NOW)));
    }

    @Test
    void twoKeysThenRemovalOfOne() {
        KeyPair next = Tickets.newKey();
        TicketKeys both = TicketKeys.parse(List.of(Tickets.spki(key), Tickets.spki(next)));
        assertTrue(validator(both).validate(Tickets.valid(key, "r1"), NOW) instanceof TicketValidator.Result.Accepted);
        assertTrue(validator(both).validate(Tickets.valid(next, "r2"), NOW) instanceof TicketValidator.Result.Accepted);
        TicketKeys onlyNext = TicketKeys.parse(List.of(Tickets.spki(next)));
        assertEquals(Refusal.UNKNOWN_KEY, refusal(validator(onlyNext).validate(Tickets.valid(key, "r3"), NOW)));
        assertTrue(validator(onlyNext).validate(Tickets.valid(next, "r4"), NOW) instanceof TicketValidator.Result.Accepted);
    }

    // ------------------------------------------------------------------ revendications

    @Test
    void everyClaimIsRequired() {
        for (String name : List.of("iss", "aud", "sub", "iat", "exp", "jti")) {
            assertRefused(Refusal.MISSING_CLAIM, withClaims(c -> c.remove(name)));
            assertRefused(Refusal.MISSING_CLAIM, withClaims(c -> c.put(name, new RawJson("null"))));
        }
    }

    @Test
    void issuerAndAudienceMustMatchExactly() {
        assertRefused(Refusal.BAD_ISSUER, withClaims(c -> c.put("iss", "https://autre.invalid")));
        assertRefused(Refusal.BAD_ISSUER, withClaims(c -> c.put("iss", Tickets.ISSUER + "/")));
        assertRefused(Refusal.BAD_AUDIENCE, withClaims(c -> c.put("aud", "fidju-backend")));
        assertRefused(Refusal.BAD_AUDIENCE, withClaims(c -> c.put("aud", Tickets.AUDIENCE.toUpperCase())));
    }

    @Test
    void audienceMustBeASingleString() {
        assertRefused(Refusal.BAD_CLAIM, withClaims(c -> c.put("aud", new RawJson("[\"" + Tickets.AUDIENCE + "\"]"))));
        assertRefused(Refusal.BAD_CLAIM, withClaims(c -> c.put("aud", new RawJson("[\"" + Tickets.AUDIENCE + "\",\"autre\"]"))));
    }

    @Test
    void subjectAndJtiMustBeWellFormedStrings() {
        assertRefused(Refusal.BAD_CLAIM, withClaims(c -> c.put("sub", 12)));
        assertRefused(Refusal.BAD_CLAIM, withClaims(c -> c.put("sub", "")));
        assertRefused(Refusal.BAD_CLAIM, withClaims(c -> c.put("sub", "a b")));
        assertRefused(Refusal.BAD_CLAIM, withClaims(c -> c.put("sub", "x".repeat(65))));
        assertRefused(Refusal.BAD_CLAIM, withClaims(c -> c.put("jti", "")));
        assertRefused(Refusal.BAD_CLAIM, withClaims(c -> c.put("jti", "a/b")));
        assertRefused(Refusal.BAD_CLAIM, withClaims(c -> c.put("jti", "j".repeat(129))));
        assertRefused(Refusal.BAD_CLAIM, withClaims(c -> c.put("jti", 7)));
    }

    @Test
    void duplicateKeysTrailingDataAndNonObjectsAreRefused() {
        String h = Tickets.b64(Tickets.json(Tickets.header(key)));
        String duplicate = "{\"iss\":\"" + Tickets.ISSUER + "\",\"aud\":\"" + Tickets.AUDIENCE + "\",\"sub\":\"" + Tickets.SUBJECT
                + "\",\"iat\":" + NOW + ",\"exp\":" + (NOW + 60) + ",\"exp\":" + (NOW + 30) + ",\"jti\":\"j\"}";
        assertRefused(Refusal.MALFORMED, Tickets.signRaw(key.getPrivate(), h + "." + Tickets.b64(duplicate)));
        String ok = Tickets.json(Tickets.claims("j-trail"));
        assertRefused(Refusal.MALFORMED, Tickets.signRaw(key.getPrivate(), h + "." + Tickets.b64(ok + "{}")));
        assertRefused(Refusal.MALFORMED, Tickets.signRaw(key.getPrivate(), h + "." + Tickets.b64("[]")));
        assertRefused(Refusal.MALFORMED, Tickets.signRaw(key.getPrivate(), h + "." + Tickets.b64("\"texte\"")));
    }

    // ------------------------------------------------------------------ forme du ticket

    @Test
    void malformedOrOversizedTicketsAreRefused() {
        TicketValidator v = validator();
        assertEquals(Refusal.NO_PARAMETER, refusal(v.validate(null, NOW)));
        assertEquals(Refusal.NO_PARAMETER, refusal(v.validate("", NOW)));
        for (String bad : List.of("abc", "a.b", "a.b.c.d", "..", "a..c", "é.é.é", "a b.c.d", "a.b.c=", "a+b.c.d")) {
            assertEquals(Refusal.MALFORMED, refusal(v.validate(bad, NOW)), bad);
        }
        assertEquals(Refusal.TOO_LONG, refusal(v.validate("a".repeat(TicketValidator.MAX_TICKET_LENGTH + 1), NOW)));
        // Une signature valide mais un ticket trop long reste refusé : la borne passe d'abord.
        Map<String, Object> big = Tickets.claims("j-big");
        big.put("pad", "x".repeat(TicketValidator.MAX_TICKET_LENGTH));
        assertEquals(Refusal.TOO_LONG, refusal(v.validate(Tickets.sign(key, Tickets.header(key), big), NOW)));
    }

    @Test
    void configurationMissingMeansClosed() {
        TicketKeys keys = TicketKeys.parse(List.of(Tickets.spki(key)));
        String ticket = Tickets.valid(key, "j-conf");
        assertEquals(Refusal.BAD_CONFIGURATION, refusal(new TicketValidator(null, Tickets.AUDIENCE, keys, STARTED, (j, t) -> true).validate(ticket, NOW)));
        assertEquals(Refusal.BAD_CONFIGURATION, refusal(new TicketValidator(Tickets.ISSUER, " ", keys, STARTED, (j, t) -> true).validate(ticket, NOW)));
        assertEquals(Refusal.BAD_CONFIGURATION, refusal(new TicketValidator(Tickets.ISSUER, Tickets.AUDIENCE, keys, Long.MAX_VALUE, (j, t) -> true).validate(ticket, NOW)));
    }

    // ------------------------------------------------------------------ usage unique

    @Test
    void aRefusedTicketDoesNotConsumeItsJti() {
        TicketValidator v = validator();
        v.validate(withClaims(c -> { c.put("jti", "j-keep"); c.put("exp", NOW + 61); }), NOW);
        v.validate(withClaims(c -> { c.put("jti", "j-keep"); c.put("aud", "autre"); }), NOW);
        assertEquals(0, consumeCalls.get());
        assertTrue(v.validate(Tickets.valid(key, "j-keep"), NOW) instanceof TicketValidator.Result.Accepted);
    }

    @Test
    void storeFailureMeansRefusal() {
        var v = new TicketValidator(Tickets.ISSUER, Tickets.AUDIENCE, TicketKeys.parse(List.of(Tickets.spki(key))), STARTED,
                (j, t) -> { throw new IllegalStateException("base indisponible"); });
        assertEquals(Refusal.STORE_FAILURE, refusal(v.validate(Tickets.valid(key, "j-store"), NOW)));
    }

    @Test
    void simultaneousPresentationsLetExactlyOneThrough() throws Exception {
        TicketValidator v = validator();
        String ticket = Tickets.valid(key, "j-race");
        int threads = 16;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            results.add(pool.submit(() -> {
                go.await();
                return v.validate(ticket, NOW) instanceof TicketValidator.Result.Accepted;
            }));
        }
        go.countDown();
        int accepted = 0;
        for (Future<Boolean> f : results) {
            if (f.get()) {
                accepted++;
            }
        }
        pool.shutdown();
        assertEquals(1, accepted);
    }

    @Test
    void differentJtisAreIndependent() {
        TicketValidator v = validator();
        Set<String> ok = new HashSet<>();
        for (int i = 0; i < 20; i++) {
            if (v.validate(Tickets.valid(key, "j-" + i), NOW) instanceof TicketValidator.Result.Accepted a) {
                ok.add(a.jti());
            }
        }
        assertEquals(20, ok.size());
        assertFalse(used.isEmpty());
    }

    /** Valeur JSON écrite telle quelle (pour fabriquer des nombres ou des types hors norme). */
    private record RawJson(String literal) {
        @Override
        public String toString() {
            return literal;
        }
    }
}
