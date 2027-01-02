package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Consultation des paiements ({@code getPayment} et {@code listRidePayments}, L1-PAY-01, partie 3) de bout en bout dans
 * le cœur : jetons signés localement et contrôles réels de la sécurité (tablette appelante comprise), contrôleur,
 * service du module Paiement, lecture de la course par l'API publique du module Courses ({@code RideQueries}) et vraie
 * base PostgreSQL avec PostGIS (Testcontainers).
 *
 * <p>Les courses et les paiements sont écrits directement en base. Chaque test part de tables de courses et de
 * paiements vides, avec deux véhicules actifs, leurs tablettes et un service ouvert par chauffeur, et les laisse vides.
 *
 * <p>Les courses des tests généraux sont hélées : sans compte passager, le rôle {@code PASSENGER} n'y voit aucun
 * paiement. Une course commandée depuis l'app (L1-RID-01, {@code rides.passenger_id}) a un compte passager : son
 * passager lit les paiements de sa course et un autre passager reçoit 404 ({@link #thePassengerOfAnAppRideReadsItsPayments}
 * et {@link #anotherPassengerDoesNotSeeThePaymentsOfAnAppRide}). La règle d'appartenance est aussi vérifiée par
 * {@link PaymentReaderScopeTests}.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0 et motif d'écart inventé.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class PaymentConsultationApiIntegrationTests {

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000008e1");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000008e2");
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000008f1");
    private static final UUID T2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000008f2");

    /** Motif fictif et reconnaissable, cherché dans les réponses et les journaux. */
    private static final String REASON = "Motif fictif d'ecart de test 8K";

    private static final Instant T0 = Instant.parse("2026-11-05T09:00:00Z");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper mapper;

    private UUID driverA;
    private UUID driverB;
    private UUID shiftA;
    private UUID shiftB;

    /** Course du chauffeur A sur V1 : deux paiements Wave puis un encaissement en espèces de A avec motif. */
    private UUID rideA;

    private UUID failed;
    private UUID cancelled;
    private UUID cash;

    /** Course du chauffeur B sur V2, avec un encaissement en espèces de B. */
    private UUID rideB;

    private UUID cashOfB;

    /** Course du chauffeur A dont l'encaissement a été enregistré par le chauffeur B (autre auteur que le chauffeur). */
    private UUID rideAWithOtherAuthor;

    private UUID cashByOtherAuthor;

    /** Course du chauffeur A sans aucun paiement. */
    private UUID rideWithoutPayment;

    @BeforeEach
    void ridesAndPayments() {
        emptyTables();
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        insertVehicle(V1, "ZG-901");
        insertVehicle(V2, "ZG-902");
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.insert(jdbc, T2, V2);
        TestTablets.ensureRoleTablet(jdbc);
        driverA = UUID.randomUUID();
        driverB = UUID.randomUUID();
        shiftA = insertOpenShift(driverA, V1);
        shiftB = insertOpenShift(driverB, V2);

        rideA = insertRide(driverA, V1, shiftA);
        // Insérés dans le désordre : la liste est triée par heure de réception.
        cash = insertPayment(rideA, shiftA, "CASH", "SUCCEEDED", T0.plusSeconds(120), 450, driverA, REASON);
        failed = insertPayment(rideA, shiftA, "WAVE", "FAILED", T0, 500, null, null);
        cancelled = insertPayment(rideA, shiftA, "WAVE", "CANCELLED", T0.plusSeconds(60), 500, null, null);

        rideB = insertRide(driverB, V2, shiftB);
        cashOfB = insertPayment(rideB, shiftB, "CASH", "SUCCEEDED", T0, 450, driverB, REASON);

        rideAWithOtherAuthor = insertRide(driverA, V1, shiftA);
        cashByOtherAuthor = insertPayment(rideAWithOtherAuthor, shiftB, "CASH", "SUCCEEDED", T0, 450, driverB, REASON);

        rideWithoutPayment = insertRide(driverA, V1, shiftA);
    }

    @AfterEach
    void leaveNoRideNorPayment() {
        emptyTables();
    }

    private void emptyTables() {
        jdbc.update("DELETE FROM fidju.payment_idempotent_requests");
        jdbc.update("DELETE FROM fidju.payments");
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat)

    @Test
    void bothRoutesRequireAToken() throws Exception {
        mvc.perform(get(payment(cash)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        mvc.perform(get(ridePayments(rideA)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    static Stream<String> backOfficeRoles() {
        return Stream.of("OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN");
    }

    @ParameterizedTest(name = "lecture en {0}")
    @MethodSource("backOfficeRoles")
    void theBackOfficeRolesReadAnyPayment(String role) throws Exception {
        call(payment(cashOfB), bearer(role))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").value(cashOfB.toString()))
                .andExpect(jsonPath("$.rideId").value(rideB.toString()));
        call(ridePayments(rideB), bearer(role))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(cashOfB.toString()))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    @Test
    void theAssignedDriverReadsFromTheTabletOfTheRideVehicle() throws Exception {
        call(payment(failed), driverToken(driverA, T1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(failed.toString()));
        call(ridePayments(rideA), driverToken(driverA, T1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(3));
    }

    /** TABLET n'est pas dans les {@code x-roles} : refusé par le filtre, avant toute lecture des paramètres. */
    @Test
    void theTabletRoleIsRefused() throws Exception {
        call(payment(cash), bearer("TABLET")).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
        call(ridePayments(rideA) + "?limit=0", bearer("TABLET"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    // ---------------------------------------------------------------- périmètre : passager, chauffeur

    /**
     * Course hélée : sans compte passager (le compte n'existe que pour une course d'origine {@code APP}), le passager
     * reçoit 404, comme {@code getRide}.
     */
    @Test
    void aPassengerSeesNoPayment() throws Exception {
        call(payment(cash), bearer("PASSENGER")).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        call(ridePayments(rideA), bearer("PASSENGER"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    /** Course d'origine APP du passager A : A lit le paiement et la liste de sa course (200), sans numéro de client. */
    @Test
    void thePassengerOfAnAppRideReadsItsPayments() throws Exception {
        UUID passengerA = UUID.randomUUID();
        UUID appRide = insertAppRide(passengerA);
        UUID appCash = insertPayment(appRide, shiftA, "CASH", "SUCCEEDED", T0, 450, driverA, REASON);
        String token = passengerToken(passengerA);

        String one = call(payment(appCash), token).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String page = call(ridePayments(appRide), token).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(mapper.readTree(one).path("id").asText()).isEqualTo(appCash.toString());
        assertThat(mapper.readTree(page).path("items")).hasSize(1);
        assertThat(mapper.readTree(page).path("items").get(0).path("id").asText()).isEqualTo(appCash.toString());
        for (String body : new String[] {one, page}) {
            assertThat(body).doesNotContain("+221").doesNotContain("phoneNumber").doesNotContain(REASON);
        }
    }

    /** Course d'origine APP du passager A : le passager B reçoit 404, comme pour une course inconnue. */
    @Test
    void anotherPassengerDoesNotSeeThePaymentsOfAnAppRide() throws Exception {
        UUID appRide = insertAppRide(UUID.randomUUID());
        UUID appCash = insertPayment(appRide, shiftA, "CASH", "SUCCEEDED", T0, 450, driverA, REASON);
        String passengerB = passengerToken(UUID.randomUUID());

        call(payment(appCash), passengerB)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        call(ridePayments(appRide), passengerB)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void aDriverDoesNotSeeThePaymentsOfAnotherDriversRide() throws Exception {
        call(payment(cashOfB), driverToken(driverA, T1))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        call(ridePayments(rideB), driverToken(driverA, T1))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        call(payment(cash), driverToken(driverB, T2))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        call(ridePayments(rideA), driverToken(driverB, T2))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    /** Règle « Tablette appelante » : le chauffeur attribué, depuis la tablette d'un autre véhicule, reçoit 404. */
    @Test
    void theAssignedDriverFromAnotherVehicleTabletIsRefused() throws Exception {
        call(payment(cash), driverToken(driverA, T2)).andExpect(status().isNotFound());
        call(ridePayments(rideA), driverToken(driverA, T2)).andExpect(status().isNotFound());
    }

    // ---------------------------------------------------------------- contenu

    @Test
    void thePaymentIsRenderedWithTheContractFields() throws Exception {
        JsonNode body = read(call(payment(cash), bearer("FLEET_MANAGER")).andExpect(status().isOk()));

        assertThat(body.get("id").asText()).isEqualTo(cash.toString());
        assertThat(body.get("rideId").asText()).isEqualTo(rideA.toString());
        assertThat(body.get("method").asText()).isEqualTo("CASH");
        assertThat(body.get("status").asText()).isEqualTo("SUCCEEDED");
        assertThat(body.get("revision").asLong()).isEqualTo(1);
        assertThat(body.get("amountXof").asLong()).isEqualTo(450);
        assertThat(body.get("amountDueXof").asLong()).isEqualTo(500);
        assertThat(body.get("announcedPriceXof").asLong()).isEqualTo(500);
        assertThat(body.get("refundedAmountXof").asLong()).isZero();
        assertThat(body.get("recordedBy").get("userId").asText()).isEqualTo(driverA.toString());
        assertThat(body.get("recordedBy").get("role").asText()).isEqualTo("DRIVER");
        assertThat(body.get("createdAt").asText()).isEqualTo("2026-11-05T09:02:00Z");
        assertThat(body.get("completedAt").asText()).isEqualTo("2026-11-05T09:02:00Z");
        // Aucun paiement mobile n'est encore créé par le cœur : pas de lien de paiement à servir.
        assertThat(body.has("checkoutUrl")).isTrue();
        assertThat(body.get("checkoutUrl").isNull()).isTrue();
    }

    @Test
    void aPaymentWithoutAuthorHasNoRecordedBy() throws Exception {
        call(payment(failed), bearer("OPERATOR"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.method").value("WAVE"))
                .andExpect(jsonPath("$.recordedBy").value(nullValue()))
                .andExpect(jsonPath("$.completedAt").value(nullValue()));
    }

    // ---------------------------------------------------------------- motif d'écart (question 40)

    /**
     * Motif d'écart d'un encaissement du chauffeur A : clé écrite, avec le motif, pour le chauffeur A (auteur), le
     * gestionnaire de flotte et l'administrateur ; clé absente pour l'opérateur et le support.
     */
    @ParameterizedTest(name = "motif d'écart de getPayment en {0}")
    @ValueSource(strings = {"DRIVER", "FLEET_MANAGER", "ADMIN", "OPERATOR", "SUPPORT"})
    void getPaymentRendersTheDiscrepancyReasonOnlyToItsAudience(String role) throws Exception {
        JsonNode body = read(call(payment(cash), tokenOf(role)).andExpect(status().isOk()));

        boolean expected = !role.equals("OPERATOR") && !role.equals("SUPPORT");
        assertThat(body.has("discrepancyReason")).as(role).isEqualTo(expected);
        if (expected) {
            assertThat(body.get("discrepancyReason").asText()).isEqualTo(REASON);
        }
    }

    @ParameterizedTest(name = "motif d'écart de listRidePayments en {0}")
    @ValueSource(strings = {"DRIVER", "FLEET_MANAGER", "ADMIN", "OPERATOR", "SUPPORT"})
    void listRidePaymentsRendersTheDiscrepancyReasonOnlyToItsAudience(String role) throws Exception {
        JsonNode items = read(call(ridePayments(rideA), tokenOf(role)).andExpect(status().isOk())).get("items");

        // Gestionnaire et administrateur : la clé de chaque élément, à null sans motif (paiements Wave). Chauffeur
        // auteur : la clé du seul encaissement qu'il a saisi. Opérateur et support : aucune clé.
        boolean everyItem = role.equals("FLEET_MANAGER") || role.equals("ADMIN");
        boolean onlyTheCash = role.equals("DRIVER");
        assertThat(items).hasSize(3);
        for (int i = 0; i < items.size(); i++) {
            boolean expected = everyItem || (onlyTheCash && i == 2);
            assertThat(items.get(i).has("discrepancyReason")).as(role + " " + i).isEqualTo(expected);
        }
        if (everyItem || onlyTheCash) {
            assertThat(items.get(2).get("discrepancyReason").asText()).isEqualTo(REASON);
        }
        if (everyItem) {
            assertThat(items.get(0).get("discrepancyReason").isNull()).isTrue();
        }
        if (!everyItem && !onlyTheCash) {
            assertThat(items.toString()).as(role).doesNotContain(REASON);
        }
    }

    /**
     * Chauffeur attribué à la course mais autre que l'auteur de l'encaissement : motif absent sur les deux routes ; le
     * gestionnaire de flotte et l'administrateur le reçoivent.
     */
    @Test
    void anotherDriverThanTheAuthorDoesNotReceiveTheReason() throws Exception {
        String viaPayment = call(payment(cashByOtherAuthor), driverToken(driverA, T1))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(mapper.readTree(viaPayment).has("discrepancyReason")).isFalse();
        assertThat(viaPayment).doesNotContain(REASON);

        String viaList = call(ridePayments(rideAWithOtherAuthor), driverToken(driverA, T1))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        assertThat(mapper.readTree(viaList).get("items").get(0).has("discrepancyReason")).isFalse();
        assertThat(viaList).doesNotContain(REASON);

        for (String role : List.of("FLEET_MANAGER", "ADMIN")) {
            assertThat(read(call(payment(cashByOtherAuthor), bearer(role)).andExpect(status().isOk()))
                            .get("discrepancyReason")
                            .asText())
                    .as(role)
                    .isEqualTo(REASON);
        }
    }

    // ---------------------------------------------------------------- liste d'une course : ordre et pages

    @Test
    void theAttemptsAreListedByCreationTimeAscending() throws Exception {
        call(ridePayments(rideA), bearer("OPERATOR"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[0].id").value(failed.toString()))
                .andExpect(jsonPath("$.items[1].id").value(cancelled.toString()))
                .andExpect(jsonPath("$.items[2].id").value(cash.toString()))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    @Test
    void aRideWithoutPaymentHasAnEmptyPage() throws Exception {
        call(ridePayments(rideWithoutPayment), bearer("OPERATOR"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(0))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    @Test
    void theListIsPaginatedByCursorWithoutGapNorDuplicate() throws Exception {
        List<UUID> ids = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        while (true) {
            String query = "?limit=1" + (cursor == null ? "" : "&cursor=" + cursor);
            JsonNode page = read(call(ridePayments(rideA) + query, bearer("OPERATOR")).andExpect(status().isOk()));
            assertThat(page.get("items").size()).isEqualTo(1);
            ids.add(UUID.fromString(page.get("items").get(0).get("id").asText()));
            pages++;
            JsonNode next = page.get("nextCursor");
            assertThat(next).isNotNull();
            if (next.isNull()) {
                break;
            }
            cursor = next.asText();
            assertThat(pages).isLessThan(10);
        }
        assertThat(ids).containsExactly(failed, cancelled, cash);

        JsonNode twoThenOne = read(call(ridePayments(rideA) + "?limit=2", bearer("OPERATOR")).andExpect(status().isOk()));
        assertThat(twoThenOne.get("items").size()).isEqualTo(2);
        assertThat(twoThenOne.get("nextCursor").isNull()).isFalse();
    }

    @Test
    void anInvalidLimitOrCursorIsRefused() throws Exception {
        for (String limit : List.of("0", "101", "abc")) {
            call(ridePayments(rideA) + "?limit=" + limit, bearer("OPERATOR"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }
        call(ridePayments(rideA) + "?cursor=pas-un-curseur", bearer("OPERATOR"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value("cursor"));
    }

    /** Un curseur délivré pour une autre course est refusé. */
    @Test
    void aCursorOfAnotherRideIsRefused() throws Exception {
        JsonNode page = read(call(ridePayments(rideA) + "?limit=1", bearer("OPERATOR")).andExpect(status().isOk()));
        String cursor = page.get("nextCursor").asText();

        call(ridePayments(rideAWithOtherAuthor) + "?cursor=" + cursor, bearer("OPERATOR"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("cursor"));
        String forged = Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(("r1:" + rideA + ":" + cash + ":pas-une-heure").getBytes(StandardCharsets.UTF_8));
        call(ridePayments(rideA) + "?cursor=" + forged, bearer("OPERATOR")).andExpect(status().isBadRequest());
    }

    // ---------------------------------------------------------------- inconnus

    @Test
    void anUnknownPaymentOrRideIsNotFound() throws Exception {
        for (String role : List.of("OPERATOR", "ADMIN", "FLEET_MANAGER", "SUPPORT")) {
            call(payment(UUID.randomUUID()), bearer(role))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
            call(ridePayments(UUID.randomUUID()), bearer(role))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        }
        call("/api/v1/payments/pas-un-uuid", bearer("OPERATOR"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
                .andExpect(jsonPath("$.detail").value("Paiement inconnu."));
        call("/api/v1/rides/pas-un-uuid/payments", bearer("OPERATOR"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
                .andExpect(jsonPath("$.detail").value("Course inconnue."));
    }

    // ---------------------------------------------------------------- accès du support journalisé

    @Test
    void theSupportAccessIsLoggedWithIdentifiersOnly(CapturedOutput output) throws Exception {
        UUID support = UUID.randomUUID();
        String token = TestTokens.tokenFor("SUPPORT").subject(support.toString()).bearer();

        call(payment(cash), token).andExpect(status().isOk());
        call(ridePayments(rideA), token).andExpect(status().isOk());

        assertThat(output.getOut())
                .contains("Accès du support " + support + " au paiement " + cash + " de la course " + rideA + ".")
                .contains("Accès du support " + support + " aux paiements de la course " + rideA + " : 3 paiement(s) servi(s) ["
                        + failed + ", " + cancelled + ", " + cash + "].")
                .doesNotContain(REASON);
    }

    @Test
    void anAccessOfAnotherRoleIsNotLoggedAsASupportAccess(CapturedOutput output) throws Exception {
        call(payment(cash), bearer("OPERATOR")).andExpect(status().isOk());
        call(ridePayments(rideA), bearer("FLEET_MANAGER")).andExpect(status().isOk());

        assertThat(output.getOut()).doesNotContain("Accès du support").doesNotContain(REASON);
    }

    // ---------------------------------------------------------------- outils

    private static String payment(UUID id) {
        return "/api/v1/payments/" + id;
    }

    private static String ridePayments(UUID rideId) {
        return "/api/v1/rides/" + rideId + "/payments";
    }

    private ResultActions call(String uri, String authorization) throws Exception {
        return mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(uri)
                .header(HttpHeaders.AUTHORIZATION, authorization));
    }

    private JsonNode read(ResultActions result) throws Exception {
        return mapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private static String bearer(String role) {
        return TestTokens.tokenFor(role).subject(UUID.randomUUID().toString()).bearer();
    }

    private static String passengerToken(UUID passenger) {
        return TestTokens.tokenFor("PASSENGER").subject(passenger.toString()).bearer();
    }

    /** Course d'origine {@code APP} {@code TERMINEE} du passager, attribuée au chauffeur A, écrite directement. */
    private UUID insertAppRide(UUID passenger) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, price_estimate_id, passenger_id, created_at, started_at)"
                        + " VALUES (?, 'APP', 'TERMINEE', 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', ?, ?,"
                        + " now(), now())",
                id,
                driverA,
                V1,
                shiftA,
                fare,
                UUID.randomUUID(),
                passenger);
        return id;
    }

    private static String driverToken(UUID driver, UUID tablet) {
        return TestTokens.driverOn(tablet).subject(driver.toString()).bearer();
    }

    /** Jeton du rôle donné ; {@code DRIVER} : le chauffeur A sur la tablette de son véhicule. */
    private String tokenOf(String role) {
        return role.equals("DRIVER") ? driverToken(driverA, T1) : bearer(role);
    }

    private void insertVehicle(UUID id, String plate) {
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, ?, 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                id,
                plate);
    }

    private UUID insertOpenShift(UUID driver, UUID vehicle) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', '2026-11-05T06:00:00Z', 1000)",
                id,
                driver,
                vehicle);
        return id;
    }

    /** Course hélée {@code TERMINEE}, écrite directement, prix annoncé et montant dû 500 XOF, en espèces. */
    private UUID insertRide(UUID driver, UUID vehicle, UUID shift) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, created_at, started_at) VALUES (?, 'HELEE', 'TERMINEE', 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH',"
                        + " now(), now())",
                id,
                driver,
                vehicle,
                shift,
                fare);
        return id;
    }

    /**
     * Paiement écrit directement, reçu à l'heure donnée ; prix annoncé et montant dû 500 XOF. Un paiement réussi est
     * terminé à l'heure de réception. L'auteur est un chauffeur, ou aucun (action du système).
     */
    private UUID insertPayment(
            UUID ride, UUID shift, String method, String status, Instant createdAt, long amount, UUID author, String reason) {
        UUID id = UUID.randomUUID();
        boolean succeeded = status.equals("SUCCEEDED");
        jdbc.update(
                "INSERT INTO fidju.payments (id, ride_id, shift_id, method, status, revision, amount_xof,"
                        + " announced_price_xof, amount_due_xof, discrepancy_reason, recorded_by_user_id,"
                        + " recorded_by_role, created_at, completed_at, failure_reason)"
                        + " VALUES (?, ?, ?, ?, ?, 1, ?, 500, 500, ?, ?, ?, ?, ?, ?)",
                id,
                ride,
                shift,
                method,
                status,
                amount,
                reason,
                author,
                author == null ? null : "DRIVER",
                createdAt.atOffset(ZoneOffset.UTC),
                succeeded ? createdAt.atOffset(ZoneOffset.UTC) : null,
                "FAILED".equals(status) ? "PROVIDER_ERROR" : null);
        return id;
    }
}
