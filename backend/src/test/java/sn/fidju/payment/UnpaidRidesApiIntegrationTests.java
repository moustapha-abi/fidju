package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Liste « Courses non payées » ({@code listUnpaidRides}, L1-PAY-02, partie 1) de bout en bout dans le cœur : jetons
 * signés localement et contrôles réels de la sécurité, contrôleur, service du module Paiement, lecture des courses par
 * l'API publique du module Courses ({@code RideQueries}) et des services par celle du module Chauffeurs
 * ({@code ShiftQueries}), et vraie base PostgreSQL avec PostGIS (Testcontainers).
 *
 * <p>Les courses sont écrites directement en base au statut voulu, avec leur journal (création, puis fin de course à
 * l'heure voulue) : l'heure de fin de course, clé du tri, vient de la transition vers {@code TERMINEE}. Les paiements
 * échoués sont écrits directement (aucun paiement mobile n'existe encore, L1-PAY-02).
 *
 * <p>Chaque test part de tables de courses et de paiements vides, avec deux véhicules actifs et leurs tablettes, un
 * service ouvert du chauffeur A sur V1 et un service fermé du chauffeur B sur V2, et laisse ces tables vides.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, numéro de test
 * ({@code +22170000000x}) et nom inventé qui ne désigne personne.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class, UnpaidRideTestClockConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class UnpaidRidesApiIntegrationTests {

    private static final String UNPAID = "/api/v1/payments/unpaid-rides";

    /** Attente maximale de la fin d'une livraison asynchrone des événements de course. */
    private static final Duration DELIVERY_WAIT = Duration.ofSeconds(20);

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006e1");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006e2");
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006f1");
    private static final UUID T2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006f2");

    private static final String PHONE = "+221700000009";
    private static final String CUSTOMER = "Client Fictif Impaye";

    /** Heure de fin de course de référence : les courses se terminent à quelques minutes d'écart. */
    private static final Instant T0 = Instant.parse("2026-11-05T09:00:00Z");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private UnpaidRideTestClockConfiguration.SettableClock clock;

    private UUID driverA;
    private UUID driverB;
    private UUID openShift;
    private UUID closedShift;

    @BeforeEach
    void anOpenAndAClosedShift() {
        // Un jour après la fin des courses de référence : toutes dans la borne de séjour de 90 jours.
        clock.set(T0.plus(Duration.ofDays(1)));
        emptyTables();
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        insertVehicle(V1, "ZG-801");
        insertVehicle(V2, "ZG-802");
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.insert(jdbc, T2, V2);
        TestTablets.ensureRoleTablet(jdbc);
        driverA = UUID.randomUUID();
        driverB = UUID.randomUUID();
        openShift = insertShift(driverA, V1, false);
        closedShift = insertShift(driverB, V2, true);
    }

    @AfterEach
    void leaveNoRideNorPayment() {
        // Les écouteurs des événements de course tournent dans un autre fil : leurs livraisons sont terminées avant de
        // vider les tables.
        await().atMost(DELIVERY_WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication p WHERE EXISTS (SELECT 1 FROM fidju.rides r"
                                + " WHERE p.serialized_event LIKE '%' || r.id::text || '%')",
                        Integer.class))
                .isZero());
        emptyTables();
    }

    private void emptyTables() {
        jdbc.update("DELETE FROM fidju.payment_idempotent_requests");
        TestDatabase.owner().update("DELETE FROM fidju.payment_settings");
        TestDatabase.owner().update("DELETE FROM fidju.payment_settings_changes");
        jdbc.update("DELETE FROM fidju.payments");
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat)

    @Test
    void theRouteRequiresAToken() throws Exception {
        mvc.perform(get(UNPAID))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    static Stream<String> allowedRoles() {
        return Stream.of("OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN");
    }

    @ParameterizedTest(name = "listUnpaidRides en {0}")
    @MethodSource("allowedRoles")
    void theBackOfficeRolesReadTheList(String role) throws Exception {
        UUID ride = insertUnpaid("HELEE", "CASH", driverA, V1, openShift, T0);

        list(role, "")
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].ride.id").value(ride.toString()))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    /** PASSENGER, DRIVER et TABLET sont refusés par le filtre, avant toute lecture des paramètres. */
    @ParameterizedTest(name = "listUnpaidRides refusée en {0}")
    @ValueSource(strings = {"PASSENGER", "DRIVER", "TABLET"})
    void theOtherRolesAreRefused(String role) throws Exception {
        insertUnpaid("HELEE", "CASH", driverA, V1, openShift, T0);

        mvc.perform(get(UNPAID + "?limit=0").header(HttpHeaders.AUTHORIZATION, bearer(role)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    // ---------------------------------------------------------------- contenu de la liste

    /**
     * Seules les courses TERMINEE sans paiement réussi figurent, par heure de fin croissante, avec la vue Ride (date,
     * véhicule, service, montant dû, mode choisi) et sans dernier paiement quand il n'y en a pas.
     */
    @Test
    void onlyCompletedUnpaidRidesAreListedByCompletionTime() throws Exception {
        UUID later = insertUnpaid("HELEE", "CASH", driverA, V1, openShift, T0.plusSeconds(600));
        UUID earlier = insertUnpaid("OPERATEUR", "WAVE", driverA, V1, openShift, T0);
        insertRideInStatus("PAYEE", driverA, V1, openShift);
        insertRideInStatus("EN_COURSE", driverA, V1, openShift);
        insertRideInStatus("ANNULEE", driverA, V1, openShift);

        list("FLEET_MANAGER", "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].ride.id").value(earlier.toString()))
                .andExpect(jsonPath("$.items[0].ride.status").value("TERMINEE"))
                .andExpect(jsonPath("$.items[0].ride.origin").value("OPERATEUR"))
                .andExpect(jsonPath("$.items[0].ride.completedAt").value("2026-11-05T09:00:00Z"))
                .andExpect(jsonPath("$.items[0].ride.vehicle.id").value(V1.toString()))
                .andExpect(jsonPath("$.items[0].ride.vehicle.plateNumber").value("ZG-801"))
                .andExpect(jsonPath("$.items[0].ride.shiftId").value(openShift.toString()))
                .andExpect(jsonPath("$.items[0].ride.amountDueXof").value(500))
                .andExpect(jsonPath("$.items[0].ride.paymentMethod").value("WAVE"))
                .andExpect(jsonPath("$.items[0].ride.paymentStatus").value(nullValue()))
                .andExpect(jsonPath("$.items[0].ride.mobilePaymentDeadlineAt").value(nullValue()))
                .andExpect(jsonPath("$.items[0].lastPayment").value(nullValue()))
                .andExpect(jsonPath("$.items[0].overdue").value(false))
                .andExpect(jsonPath("$.items[1].ride.id").value(later.toString()))
                .andExpect(jsonPath("$.items[1].ride.paymentMethod").value("CASH"))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    /** Une course TERMINEE dont le paiement a échoué figure avec sa dernière tentative. */
    @Test
    void aRideWithAFailedPaymentIsListedWithItsLastAttempt() throws Exception {
        UUID ride = insertUnpaid("HELEE", "WAVE", driverA, V1, openShift, T0);
        insertFailedPayment(ride, Instant.parse("2026-11-05T09:01:00Z"));
        UUID last = insertFailedPayment(ride, Instant.parse("2026-11-05T09:05:00Z"));

        String body = list("OPERATOR", "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].lastPayment.id").value(last.toString()))
                .andExpect(jsonPath("$.items[0].lastPayment.rideId").value(ride.toString()))
                .andExpect(jsonPath("$.items[0].lastPayment.method").value("WAVE"))
                .andExpect(jsonPath("$.items[0].lastPayment.status").value("FAILED"))
                .andExpect(jsonPath("$.items[0].lastPayment.amountXof").value(500))
                .andExpect(jsonPath("$.items[0].lastPayment.createdAt").value("2026-11-05T09:05:00Z"))
                .andExpect(jsonPath("$.items[0].overdue").value(false))
                .andReturn().getResponse().getContentAsString();
        assertThat(firstLastPayment(body).has("checkoutUrl")).isTrue();
    }

    /**
     * Motif d'écart de lastPayment (Payment.discrepancyReason, contrat 3.5.0) : clé écrite pour le gestionnaire de
     * flotte et l'administrateur, absente pour l'opérateur et le support.
     */
    @ParameterizedTest(name = "motif d'écart en {0}")
    @MethodSource("allowedRoles")
    void theDiscrepancyReasonFollowsThePaymentRule(String role) throws Exception {
        UUID ride = insertUnpaid("HELEE", "WAVE", driverA, V1, openShift, T0);
        insertFailedPayment(ride, Instant.parse("2026-11-05T09:01:00Z"));

        String body = list(role, "").andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        JsonNode payment = firstLastPayment(body);
        boolean expected = role.equals("FLEET_MANAGER") || role.equals("ADMIN");
        assertThat(payment.has("discrepancyReason")).as(role).isEqualTo(expected);
        if (expected) {
            assertThat(payment.get("discrepancyReason").isNull()).isTrue();
        }
    }

    /**
     * Numéro du client : même vue du back-office pour les quatre rôles de la route, {@code ADMIN} compris (décision du
     * product owner titulaire du 12 novembre 2026), comme pour {@code OPERATOR}, {@code FLEET_MANAGER} et
     * {@code SUPPORT}.
     */
    @ParameterizedTest(name = "numéro du client servi à {0}")
    @MethodSource("allowedRoles")
    void theCustomerPhoneAndNameAreServedToEveryRoleOfTheRoute(String role) throws Exception {
        insertUnpaid("OPERATEUR", "CASH", driverA, V1, openShift, T0);

        list(role, "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].ride.passenger.displayName").value(CUSTOMER))
                .andExpect(jsonPath("$.items[0].ride.passenger.phoneNumber").value(PHONE));
    }

    /** Opérateur et administrateur à la fois : même vue. */
    @Test
    void anOperatorWhoIsAlsoAdministratorSeesTheSameView() throws Exception {
        insertUnpaid("OPERATEUR", "CASH", driverA, V1, openShift, T0);

        mvc.perform(get(UNPAID).header(
                        HttpHeaders.AUTHORIZATION,
                        TestTokens.token("fidju-backoffice", "OPERATOR", "ADMIN")
                                .subject(UUID.randomUUID().toString())
                                .bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].ride.passenger.phoneNumber").value(PHONE));
    }

    // ---------------------------------------------------------------- délai d'attente (overdue)

    /**
     * Course en espèces sur un service fermé : en retard. Course mobile sur un service fermé, sans échéance : pas en
     * retard (aucun délai inventé). Course en espèces sur un service ouvert : pas en retard.
     */
    @Test
    void overdueFollowsTheClosedShiftForCashRidesOnly() throws Exception {
        UUID cashOpen = insertUnpaid("HELEE", "CASH", driverA, V1, openShift, T0);
        UUID cashClosed = insertUnpaid("HELEE", "CASH", driverB, V2, closedShift, T0.plusSeconds(60));
        UUID waveClosed = insertUnpaid("HELEE", "WAVE", driverB, V2, closedShift, T0.plusSeconds(120));

        list("OPERATOR", "")
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[0].ride.id").value(cashOpen.toString()))
                .andExpect(jsonPath("$.items[0].overdue").value(false))
                .andExpect(jsonPath("$.items[1].ride.id").value(cashClosed.toString()))
                .andExpect(jsonPath("$.items[1].overdue").value(true))
                .andExpect(jsonPath("$.items[2].ride.id").value(waveClosed.toString()))
                .andExpect(jsonPath("$.items[2].overdue").value(false));
        list("OPERATOR", "overdue=true")
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].ride.id").value(cashClosed.toString()));
        list("OPERATOR", "overdue=false")
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[0].ride.id").value(cashOpen.toString()))
                .andExpect(jsonPath("$.items[1].ride.id").value(waveClosed.toString()));
    }

    /**
     * Course mobile avec échéance (L1-PAY-02, partie 4) : en retard dès que l'heure du serveur atteint l'échéance, pas
     * avant, et servie avec elle ({@code ride.mobilePaymentDeadlineAt}) ; une course mobile sans échéance sur un
     * service fermé n'est pas en retard (aucun délai inventé).
     */
    @Test
    void aMobileRideIsOverdueOnceItsDeadlineIsReached() throws Exception {
        Instant deadline = T0.plusSeconds(300);
        UUID waiting = insertUnpaid("OPERATEUR", "WAVE", driverA, V1, openShift, T0);
        setDeadline(waiting, deadline.plusSeconds(600));
        UUID late = insertUnpaid("OPERATEUR", "WAVE", driverA, V1, openShift, T0.plusSeconds(60));
        setDeadline(late, deadline);
        UUID withoutDeadline = insertUnpaid("OPERATEUR", "WAVE", driverB, V2, closedShift, T0.plusSeconds(120));

        clock.set(deadline.minusSeconds(1));
        list("OPERATOR", "overdue=true").andExpect(jsonPath("$.items.length()").value(0));

        clock.set(deadline);
        list("OPERATOR", "")
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[0].ride.id").value(waiting.toString()))
                .andExpect(jsonPath("$.items[0].overdue").value(false))
                .andExpect(jsonPath("$.items[0].ride.mobilePaymentDeadlineAt")
                        .value(deadline.plusSeconds(600).toString()))
                .andExpect(jsonPath("$.items[1].ride.id").value(late.toString()))
                .andExpect(jsonPath("$.items[1].overdue").value(true))
                .andExpect(jsonPath("$.items[1].ride.mobilePaymentDeadlineAt").value(deadline.toString()))
                .andExpect(jsonPath("$.items[2].ride.id").value(withoutDeadline.toString()))
                .andExpect(jsonPath("$.items[2].overdue").value(false))
                .andExpect(jsonPath("$.items[2].ride.mobilePaymentDeadlineAt").value(nullValue()));
        list("OPERATOR", "overdue=true")
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].ride.id").value(late.toString()));

        clock.set(deadline.plusSeconds(600));
        list("OPERATOR", "overdue=true").andExpect(jsonPath("$.items.length()").value(2));
    }

    /** Échéance posée directement, comme le fait {@code completeRide} à la fin de course (V43). */
    private void setDeadline(UUID ride, Instant deadline) {
        jdbc.update(
                "UPDATE fidju.rides SET mobile_payment_deadline_at = ? WHERE id = ?",
                deadline.atOffset(ZoneOffset.UTC),
                ride);
    }

    /** Le filtre overdue écarte des courses après leur lecture : la pagination reste continue et sans doublon. */
    @Test
    void theOverdueFilterPaginatesWithoutGapNorDuplicate() throws Exception {
        List<UUID> overdue = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            insertUnpaid("HELEE", "CASH", driverA, V1, openShift, T0.plusSeconds(i * 60L));
            overdue.add(insertUnpaid("HELEE", "CASH", driverB, V2, closedShift, T0.plusSeconds(i * 60L + 30)));
        }

        assertThat(allIds("overdue=true", 4)).containsExactlyElementsOf(overdue);
    }

    // ---------------------------------------------------------------- filtres

    @Test
    void theListIsFilteredByDriverShiftMethodAndCompletionTime() throws Exception {
        UUID a1 = insertUnpaid("HELEE", "CASH", driverA, V1, openShift, T0);
        UUID a2 = insertUnpaid("HELEE", "WAVE", driverA, V1, openShift, T0.plusSeconds(3600));
        UUID b1 = insertUnpaid("HELEE", "CASH", driverB, V2, closedShift, T0.plusSeconds(7200));

        assertThat(allIds("driverId=" + driverA, 20)).containsExactly(a1, a2);
        assertThat(allIds("driverId=" + driverB, 20)).containsExactly(b1);
        assertThat(allIds("driverId=" + UUID.randomUUID(), 20)).isEmpty();
        assertThat(allIds("shiftId=" + closedShift, 20)).containsExactly(b1);
        assertThat(allIds("paymentMethod=CASH", 20)).containsExactly(a1, b1);
        assertThat(allIds("paymentMethod=WAVE", 20)).containsExactly(a2);
        assertThat(allIds("paymentMethod=ORANGE_MONEY", 20)).isEmpty();
        // from inclus, to exclu, sur l'heure de fin de course.
        assertThat(allIds("from=2026-11-05T10:00:00Z", 20)).containsExactly(a2, b1);
        assertThat(allIds("to=2026-11-05T10:00:00Z", 20)).containsExactly(a1);
        assertThat(allIds("from=2026-11-05T09:00:00.001Z&to=2026-11-05T11:00:00Z", 20)).containsExactly(a2);
        assertThat(allIds("driverId=" + driverA + "&paymentMethod=CASH", 20)).containsExactly(a1);
        // Un filtre vide n'est pas un filtre.
        assertThat(allIds("overdue=&paymentMethod=", 20)).containsExactly(a1, a2, b1);
    }

    // ---------------------------------------------------------------- pagination et tri

    /** Tri stable : deux courses terminées à la même heure sont départagées par leur identifiant. */
    @Test
    void pagesFollowEachOtherInAStableOrder() throws Exception {
        List<UUID> expected = new ArrayList<>();
        List<UUID> sameTime = new ArrayList<>();
        sameTime.add(insertUnpaid("HELEE", "CASH", driverA, V1, openShift, T0.plusSeconds(60)));
        sameTime.add(insertUnpaid("HELEE", "CASH", driverA, V1, openShift, T0.plusSeconds(60)));
        // Ordre de PostgreSQL sur uuid : octets non signés, soit l'ordre du texte en minuscules.
        sameTime.sort(Comparator.comparing(UUID::toString));
        UUID first = insertUnpaid("HELEE", "CASH", driverA, V1, openShift, T0);
        UUID last = insertUnpaid("HELEE", "CASH", driverA, V1, openShift, T0.plusSeconds(120));
        UUID beforeLast = insertUnpaid("HELEE", "WAVE", driverB, V2, closedShift, T0.plusSeconds(90));
        expected.add(first);
        expected.addAll(sameTime);
        expected.add(beforeLast);
        expected.add(last);

        String page1 = list("OPERATOR", "limit=2")
                .andExpect(jsonPath("$.items.length()").value(2))
                .andReturn().getResponse().getContentAsString();
        assertThat(mapper.readTree(page1).get("nextCursor").isTextual()).isTrue();
        assertThat(allIds("", 2)).containsExactlyElementsOf(expected);
        assertThat(allIds("", 5)).containsExactlyElementsOf(expected);
        assertThat(allIds("", 100)).containsExactlyElementsOf(expected);
    }

    @Test
    void theDefaultPageHoldsTwentyRides() throws Exception {
        for (int i = 0; i < 21; i++) {
            insertUnpaid("HELEE", "CASH", driverA, V1, openShift, T0.plusSeconds(i));
        }

        list("OPERATOR", "")
                .andExpect(jsonPath("$.items.length()").value(20))
                .andExpect(jsonPath("$.nextCursor").isString());
    }

    // ---------------------------------------------------------------- durée de séjour (ADR 0061, décision 9)

    /** Une course terminée il y a 89 jours 23 heures est listée ; il y a 90 jours et 1 seconde, elle n'est plus. */
    @Test
    void aRideIsListedForNinetyDaysAfterItsEnd() throws Exception {
        Instant now = Instant.parse("2026-11-16T12:00:00Z");
        clock.set(now);
        UUID inside = insertUnpaid("HELEE", "CASH", driverA, V1, openShift,
                now.minus(Duration.ofDays(89)).minus(Duration.ofHours(23)));
        UUID onTheLimit = insertUnpaid("HELEE", "CASH", driverA, V1, openShift, now.minus(Duration.ofDays(90)));
        insertUnpaid("HELEE", "CASH", driverA, V1, openShift, now.minus(Duration.ofDays(90)).minusSeconds(1));

        assertThat(allIds("", 20)).containsExactly(onTheLimit, inside);

        // Le temps passe : la borne est évaluée à chaque requête.
        clock.set(now.plusSeconds(1));
        assertThat(allIds("", 20)).containsExactly(inside);
    }

    /**
     * Durée de séjour saisie par {@code updatePaymentSettings} (L1-PAY-02, partie 3b) : appliquée dès l'enregistrement,
     * à toutes les courses, dans les deux sens ; sans saisie, 90 jours.
     */
    @Test
    void theListingDurationSavedBySettingsIsApplied() throws Exception {
        Instant now = Instant.parse("2026-11-16T12:00:00Z");
        clock.set(now);
        UUID fortyDaysOld = insertUnpaid("HELEE", "CASH", driverA, V1, openShift, now.minus(Duration.ofDays(40)));
        UUID eightyDaysOld = insertUnpaid("HELEE", "CASH", driverA, V1, openShift, now.minus(Duration.ofDays(80)));
        UUID hundredDaysOld = insertUnpaid("HELEE", "CASH", driverA, V1, openShift, now.minus(Duration.ofDays(100)));

        assertThat(allIds("", 20)).containsExactly(eightyDaysOld, fortyDaysOld);

        saveSettings("{\"mobilePaymentTimeoutSeconds\":30,\"unpaidRideListingDays\":45}");
        assertThat(allIds("", 20)).containsExactly(fortyDaysOld);

        saveSettings("{\"mobilePaymentTimeoutSeconds\":30,\"unpaidRideListingDays\":364}");
        assertThat(allIds("", 20)).containsExactly(hundredDaysOld, eightyDaysOld, fortyDaysOld);

        // Une saisie sans durée de séjour laisse la valeur en vigueur.
        saveSettings("{\"mobilePaymentTimeoutSeconds\":60}");
        assertThat(allIds("", 20)).containsExactly(hundredDaysOld, eightyDaysOld, fortyDaysOld);
    }

    private void saveSettings(String body) throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/v1/admin/payment/settings")
                        .header(HttpHeaders.AUTHORIZATION, bearer("ADMIN"))
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isOk());
    }

    /** Aucun filtre ni aucune page ne fait réapparaître une course sortie. */
    @Test
    void theBoundAppliesBeforeTheFiltersAndThroughThePagination() throws Exception {
        Instant now = Instant.parse("2026-11-16T12:00:00Z");
        clock.set(now);
        Instant gone = now.minus(Duration.ofDays(91));
        Instant kept = now.minus(Duration.ofDays(5));
        insertUnpaid("HELEE", "CASH", driverB, V2, closedShift, gone);
        insertUnpaid("HELEE", "CASH", driverA, V1, openShift, gone.plusSeconds(60));
        UUID overdue = insertUnpaid("HELEE", "CASH", driverB, V2, closedShift, kept);
        UUID recent = insertUnpaid("HELEE", "WAVE", driverA, V1, openShift, kept.plusSeconds(60));

        assertThat(allIds("", 20)).containsExactly(overdue, recent);
        assertThat(allIds("overdue=true", 20)).containsExactly(overdue);
        assertThat(allIds("overdue=false", 20)).containsExactly(recent);
        assertThat(allIds("driverId=" + driverB, 20)).containsExactly(overdue);
        assertThat(allIds("shiftId=" + closedShift, 20)).containsExactly(overdue);
        assertThat(allIds("paymentMethod=CASH", 20)).containsExactly(overdue);
        assertThat(allIds("from=" + gone.minusSeconds(3600), 20)).containsExactly(overdue, recent);
        assertThat(allIds("to=" + kept.plusSeconds(30), 20)).containsExactly(overdue);
        assertThat(allIds("from=" + gone.minusSeconds(3600) + "&to=" + gone.plusSeconds(3600), 20)).isEmpty();
        assertThat(allIds("", 1)).containsExactly(overdue, recent);
        assertThat(allIds("overdue=true", 1)).containsExactly(overdue);
    }

    // ---------------------------------------------------------------- sortie à PAYEE

    /** Une course en sort dès qu'elle passe PAYEE (encaissement en espèces réel, recordCashPayment). */
    @Test
    void aRideLeavesTheListWhenItIsPaid() throws Exception {
        UUID paid = insertUnpaid("HELEE", "CASH", driverA, V1, openShift, T0);
        UUID other = insertUnpaid("HELEE", "CASH", driverA, V1, openShift, T0.plusSeconds(60));
        assertThat(allIds("", 20)).containsExactly(paid, other);

        mvc.perform(post("/api/v1/payments/cash")
                        .header(HttpHeaders.AUTHORIZATION, TestTokens.driverOn(T1).subject(driverA.toString()).bearer())
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"rideId\":\"" + paid + "\",\"amountXof\":500}"))
                .andExpect(status().isCreated());

        assertThat(allIds("", 20)).containsExactly(other);
    }

    // ---------------------------------------------------------------- paramètres invalides

    @ParameterizedTest(name = "paramètre invalide : {0}")
    @ValueSource(strings = {
        "limit=0", "limit=101", "limit=abc", "cursor=pas-un-curseur", "overdue=yes", "overdue=1", "driverId=abc",
        "shiftId=abc", "paymentMethod=PAYPAL", "paymentMethod=cash", "from=hier", "to=2026-13-45T00:00:00Z"
    })
    void anInvalidParameterIsRefused(String query) throws Exception {
        String field = query.substring(0, query.indexOf('='));
        list("OPERATOR", query)
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.type").value("https://fidju.sn/problems/"
                        + "VALIDATION_ERROR".toLowerCase(Locale.ROOT).replace('_', '-')))
                .andExpect(jsonPath("$.errors[0].field").value(field));
    }

    /** Un curseur d'une autre liste (listRides) est refusé. */
    @Test
    void aCursorOfAnotherListIsRefused() throws Exception {
        String foreign = Base64.getUrlEncoder().withoutPadding().encodeToString(
                ("r1:" + UUID.randomUUID() + ":2026-11-05T09:00:00Z").getBytes(StandardCharsets.UTF_8));

        list("OPERATOR", "cursor=" + foreign)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("cursor"));
    }

    // ---------------------------------------------------------------- journal de l'accès du support

    @Test
    void theSupportAccessIsLoggedWithoutPersonalData(CapturedOutput output) throws Exception {
        UUID ride = insertUnpaid("OPERATEUR", "CASH", driverA, V1, openShift, T0);
        UUID support = UUID.randomUUID();

        mvc.perform(get(UNPAID).header(
                        HttpHeaders.AUTHORIZATION, TestTokens.tokenFor("SUPPORT").subject(support.toString()).bearer()))
                .andExpect(status().isOk());

        assertThat(output.getOut())
                .contains("Accès du support " + support + " à la liste des courses non payées : 1 course(s) servie(s) ["
                        + ride + "]")
                .doesNotContain(PHONE)
                .doesNotContain(CUSTOMER);
    }

    // ---------------------------------------------------------------- outils

    private ResultActions list(String role, String query) throws Exception {
        MockHttpServletRequestBuilder request = get(query.isEmpty() ? UNPAID : UNPAID + "?" + query);
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(role)));
    }

    private static String bearer(String role) {
        return TestTokens.tokenFor(role).subject(UUID.randomUUID().toString()).bearer();
    }

    /** Identifiants de toutes les pages de la liste filtrée, en suivant les curseurs. */
    private List<UUID> allIds(String query, int limit) throws Exception {
        List<UUID> ids = new ArrayList<>();
        String cursor = null;
        for (int page = 0; page < 50; page++) {
            StringBuilder q = new StringBuilder("limit=").append(limit);
            if (!query.isEmpty()) {
                q.append('&').append(query);
            }
            if (cursor != null) {
                q.append("&cursor=").append(cursor);
            }
            String body = list("OPERATOR", q.toString())
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            JsonNode tree = mapper.readTree(body);
            assertThat(tree.get("items").size()).isLessThanOrEqualTo(limit);
            tree.get("items").forEach(item -> ids.add(UUID.fromString(item.get("ride").get("id").asText())));
            JsonNode next = tree.get("nextCursor");
            assertThat(next).isNotNull();
            if (next.isNull()) {
                return ids;
            }
            cursor = next.asText();
        }
        throw new AssertionError("Pagination sans fin.");
    }

    private JsonNode firstLastPayment(String body) throws Exception {
        return mapper.readTree(body).get("items").get(0).get("lastPayment");
    }

    private void insertVehicle(UUID id, String plate) {
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, ?, 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                id,
                plate);
    }

    private UUID insertShift(UUID driver, UUID vehicle, boolean closed) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km, ended_at,"
                        + " end_odometer_km, closed_by_role) VALUES (?, ?, ?, ?, '2026-11-05T06:00:00Z', 1000,"
                        + " CASE WHEN ? THEN CAST('2026-11-05T18:00:00Z' AS timestamptz) END,"
                        + " CASE WHEN ? THEN 1050 END,"
                        + " CASE WHEN ? THEN 'DRIVER' END)",
                id,
                driver,
                vehicle,
                closed ? "CLOSED" : "OPEN",
                closed,
                closed,
                closed);
        return id;
    }

    /**
     * Course terminée et non payée, écrite directement avec son journal : création ({@code EN_COURSE}) puis fin de
     * course ({@code TERMINEE}) enregistrée à {@code endedAt}. Prix annoncé et montant dû 500 XOF. Une course saisie par
     * l'opérateur a un client fictif.
     */
    private UUID insertUnpaid(String origin, String method, UUID driver, UUID vehicle, UUID shift, Instant endedAt) {
        UUID id = insertRide(origin, "TERMINEE", method, driver, vehicle, shift, 2);
        insertEvent(id, 1, null, "EN_COURSE", driver, endedAt.minusSeconds(900));
        insertEvent(id, 2, "EN_COURSE", "TERMINEE", driver, endedAt);
        return id;
    }

    /** Course hélée au statut donné (payée, en cours ou annulée), en espèces, avec son journal de fin si besoin. */
    private void insertRideInStatus(String status, UUID driver, UUID vehicle, UUID shift) {
        long events = switch (status) {
            case "PAYEE" -> 3;
            case "ANNULEE" -> 2;
            default -> 1;
        };
        UUID id = insertRide("HELEE", status, "CASH", driver, vehicle, shift, events);
        insertEvent(id, 1, null, "EN_COURSE", driver, T0.minusSeconds(900));
        if (status.equals("PAYEE")) {
            insertEvent(id, 2, "EN_COURSE", "TERMINEE", driver, T0.minusSeconds(60));
            insertEvent(id, 3, "TERMINEE", "PAYEE", driver, T0.minusSeconds(30));
        } else if (status.equals("ANNULEE")) {
            insertEvent(id, 2, "EN_COURSE", "ANNULEE", driver, T0.minusSeconds(60));
        }
    }

    /**
     * Course écrite directement. {@code version} est le nombre d'événements de son journal : la séquence d'un événement
     * est la version de la course qu'il produit, la transition suivante prend donc {@code version + 1}. La révision est
     * écrite égale à la version ({@code rides_revision_ck} : {@code revision >= version}).
     */
    private UUID insertRide(
            String origin, String status, String method, UUID driver, UUID vehicle, UUID shift, long version) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        boolean operator = origin.equals("OPERATEUR");
        boolean cancelled = status.equals("ANNULEE");
        boolean paid = status.equals("PAYEE");
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, customer_phone, customer_name, customer_language, price_estimate_id,"
                        + " created_at, started_at, cancelled_at, cancelled_by_user_id, cancelled_by_role,"
                        + " cancellation_reason, cancelled_from_status, final_price_xof, paid_at, payment_status)"
                        + " VALUES (?, ?, ?, ?, ?, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, ?, ?, ?, ?, ?,"
                        + " '2026-11-05T07:00:00Z', '2026-11-05T07:00:00Z', CASE WHEN ? THEN now() END, ?, ?, ?, ?,"
                        + " CASE WHEN ? THEN 500 END, CASE WHEN ? THEN now() END, CASE WHEN ? THEN 'SUCCEEDED' END)",
                id,
                origin,
                status,
                version,
                version,
                driver,
                vehicle,
                shift,
                fare,
                method,
                operator ? PHONE : null,
                operator ? CUSTOMER : null,
                operator ? "fr" : null,
                operator ? UUID.randomUUID() : null,
                cancelled,
                cancelled ? driver : null,
                cancelled ? "DRIVER" : null,
                cancelled ? "Motif fictif d'annulation" : null,
                cancelled ? "SUR_PLACE" : null,
                paid,
                paid,
                paid);
        return id;
    }

    private void insertEvent(UUID ride, long sequence, String from, String to, UUID driver, Instant at) {
        jdbc.update(
                "INSERT INTO fidju.ride_events (id, ride_id, sequence, from_status, to_status, actor_user_id,"
                        + " actor_role, recorded_at) VALUES (?, ?, ?, ?, ?, ?, 'DRIVER', ?)",
                UUID.randomUUID(),
                ride,
                sequence,
                from,
                to,
                driver,
                at.atOffset(ZoneOffset.UTC));
    }

    /** Paiement Wave échoué, reçu à l'heure donnée (action du système, sans auteur). */
    private UUID insertFailedPayment(UUID ride, Instant createdAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.payments (id, ride_id, shift_id, method, status, revision, amount_xof,"
                        + " announced_price_xof, amount_due_xof, created_at, failure_reason)"
                        + " VALUES (?, ?, ?, 'WAVE', 'FAILED', 2, 500, 500, 500, ?, 'PROVIDER_ERROR')",
                id,
                ride,
                openShift,
                createdAt.atOffset(ZoneOffset.UTC));
        return id;
    }
}
