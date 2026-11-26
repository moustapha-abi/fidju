package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.Role;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Fin de course par le chauffeur ({@code completeRide}, L1-RID-04, partie 3b), de bout en bout dans le cœur : jetons
 * signés localement et contrôles réels de la sécurité (rôle et tablette appelante), contrôleur, idempotence, service,
 * et vraie base PostgreSQL avec PostGIS (Testcontainers). Les courses sont écrites directement en base, pour fixer leur
 * origine, leur statut, leur destination, leur prix et leur montant dû.
 *
 * <p>Chaque test part de tables de courses vides, avec deux véhicules actifs, leurs tablettes et un service ouvert par
 * chauffeur, et laisse les tables de courses vides.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, numéro de test
 * ({@code +22170000000x}), nom, libellé et motif inventés qui ne désignent personne.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@RecordApplicationEvents
@ExtendWith(OutputCaptureExtension.class)
class RideCompletionApiIntegrationTests {

    private static final String RIDES = "/api/v1/rides";
    private static final String KEY = "Idempotency-Key";
    private static final String UTC_INSTANT = "\\d{4}-\\d{2}-\\d{2}T[0-9:.]+Z";

    /** Attente maximale de la fin d'une livraison asynchrone d'événement. */
    private static final Duration DELIVERY_WAIT = Duration.ofSeconds(20);

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006e1");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006e2");

    /** Tablettes des véhicules V1 et V2 (ADR 0040). */
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006f1");
    private static final UUID T2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000006f2");

    /** Coordonnées, libellé, numéro et nom fictifs et reconnaissables, cherchés dans les réponses et les journaux. */
    private static final double POSITION_LAT = 0.4646464646;
    private static final double POSITION_LNG = 0.5757575757;
    private static final double DROPOFF_LAT = 0.3131313131;
    private static final double DROPOFF_LNG = 0.6262626262;
    private static final String DROPOFF_LABEL = "Lieu Fictif Fin De Course";
    private static final UUID DROPOFF_LANDMARK = UUID.fromString("0190d0a0-0000-7000-8000-0000000006a1");
    private static final String PHONE = "+221700000006";
    private static final String CUSTOMER_NAME = "Client Fictif Fin De Course";

    /** Prix annoncé des courses écrites par le test, différent du tarif en vigueur : il ne doit jamais changer. */
    private static final long ANNOUNCED_PRICE = 700L;

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationEvents events;

    private UUID driverA;
    private UUID driverB;
    private UUID shiftA;
    private UUID shiftB;

    @BeforeEach
    void twoDriversOnShift() {
        // Aucun délai d'attente du paiement mobile saisi au départ : chaque test fixe le sien (V41).
        TestDatabase.owner().update("DELETE FROM fidju.payment_settings");
        emptyRideTables();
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
        driverA = UUID.randomUUID();
        driverB = UUID.randomUUID();
        shiftA = insertOpenShift(driverA, V1);
        shiftB = insertOpenShift(driverB, V2);
        TestTablets.ensureRoleTablet(jdbc);
    }

    @AfterEach
    void leaveNoRide() {
        TestDatabase.owner().update("DELETE FROM fidju.payment_settings");
        // Les écouteurs de RideStatusChanged tournent dans un autre fil : leurs livraisons sont terminées avant de
        // vider les tables.
        await().atMost(DELIVERY_WAIT).untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication p WHERE EXISTS (SELECT 1 FROM fidju.rides r"
                                + " WHERE p.serialized_event LIKE '%' || r.id::text || '%')",
                        Integer.class))
                .isZero());
        emptyRideTables();
    }

    private void emptyRideTables() {
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat : DRIVER)

    static Stream<String> allRoles() {
        return ALL_ROLES.stream().sorted();
    }

    @Test
    void theRouteRequiresAToken() throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, "EN_COURSE");

        mvc.perform(post(path(ride)).header(KEY, UUID.randomUUID().toString()))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        assertStatus(ride, "EN_COURSE");
        assertStoredResponseCount(0);
    }

    /**
     * {@code x-roles: [DRIVER]} : les six autres rôles sont refusés par le filtre (403), avant toute lecture de
     * l'en-tête {@code Idempotency-Key} et du corps ; rien n'est mémorisé ni écrit.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("allRoles")
    void onlyTheDriverRoleIsAccepted(String role) throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, "EN_COURSE");
        UUID subject = role.equals("DRIVER") ? driverA : UUID.randomUUID();

        var response = complete(subject, role, ride, UUID.randomUUID(), null).andReturn().getResponse();

        if (role.equals("DRIVER")) {
            assertThat(response.getStatus()).isEqualTo(200);
            assertStoredResponseCount(1);
        } else {
            assertThat(response.getStatus()).as(role).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
            assertStatus(ride, "EN_COURSE");
            assertEventCount(ride, 0);
            assertStoredResponseCount(0);
        }
    }

    // ---------------------------------------------------------------- chemin nominal

    @Test
    void theAssignedDriverCompletesTheRideWithAJournalLineAndAnEvent() throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, "EN_COURSE");
        String occurredAt = "2026-11-07T08:24:59.123Z";
        UUID key = UUID.randomUUID();

        String body = complete(driverA, "DRIVER", ride, key,
                        "{\"position\":" + position() + ",\"occurredAt\":\"" + occurredAt + "\"}")
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(header().doesNotExist(RideIdempotency.REPLAYED_HEADER))
                .andExpect(jsonPath("$.id").value(ride.toString()))
                .andExpect(jsonPath("$.status").value("TERMINEE"))
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.revision").value(2))
                .andExpect(jsonPath("$.vehicle.id").value(V1.toString()))
                .andExpect(jsonPath("$.completedAt").value(matchesPattern(UTC_INSTANT)))
                .andExpect(jsonPath("$.startedAt").value(notNullValue()))
                // Montant dû visible à la fin de course (L1-RID-04) ; prix annoncé inchangé (ADR 0007, 0009).
                .andExpect(jsonPath("$.announcedPriceXof").value(ANNOUNCED_PRICE))
                .andExpect(jsonPath("$.discountXof").value(0))
                .andExpect(jsonPath("$.amountDueXof").value(ANNOUNCED_PRICE))
                // Pas encore de paiement (ADR 0009) ; course en espèces : pas d'échéance du paiement mobile (L1-PAY-02).
                .andExpect(jsonPath("$.paymentStatus").value(nullValue()))
                .andExpect(jsonPath("$.finalPriceXof").value(nullValue()))
                .andExpect(jsonPath("$.paidAt").value(nullValue()))
                .andExpect(jsonPath("$.mobilePaymentDeadlineAt").value(nullValue()))
                // ADR 0019 : pas de numéro du client sur la tablette après la prise en charge.
                .andExpect(jsonPath("$.passenger.phoneNumber").value(nullValue()))
                .andReturn().getResponse().getContentAsString();
        // La position reçue n'est ni conservée ni renvoyée.
        assertThat(body).doesNotContain(String.valueOf(POSITION_LAT)).doesNotContain(String.valueOf(POSITION_LNG));
        // Constat 10 de la revue de conformité (ADR 0019) : la réponse mémorisée avec la clé ne contient pas le numéro
        // du client d'une course saisie par l'opérateur, ni sa position.
        String stored = jdbc.queryForObject(
                "SELECT response_body FROM fidju.ride_idempotent_requests"
                        + " WHERE caller_id = ? AND idempotency_key = ? AND operation = 'completeRide'",
                String.class,
                driverA,
                key);
        assertThat(stored)
                .contains(ride.toString())
                .contains(CUSTOMER_NAME)
                .doesNotContain(PHONE)
                .doesNotContain("700000006")
                .doesNotContain(String.valueOf(POSITION_LAT))
                .doesNotContain(String.valueOf(POSITION_LNG));

        assertThat(jdbc.queryForMap("SELECT status, version, revision, announced_price_xof, amount_due_xof, paid_at"
                        + " FROM fidju.rides WHERE id = ?", ride))
                .containsEntry("status", "TERMINEE")
                .containsEntry("version", 2L)
                .containsEntry("revision", 2L)
                .containsEntry("announced_price_xof", ANNOUNCED_PRICE)
                .containsEntry("amount_due_xof", ANNOUNCED_PRICE)
                .containsEntry("paid_at", null);

        Map<String, Object> line = journalLine(ride);
        assertThat(line).containsEntry("sequence", 2L)
                .containsEntry("from_status", "EN_COURSE")
                .containsEntry("to_status", "TERMINEE")
                .containsEntry("actor", driverA.toString())
                .containsEntry("actor_role", "DRIVER")
                .containsEntry("occurred", occurredAt);
        // L'heure de fin servie est l'heure de réception écrite dans le journal.
        assertThat(Instant.parse((String) line.get("recorded")))
                .isEqualTo(Instant.parse(JsonPath.read(body, "$.completedAt")));

        RideStatusChanged change = singleEvent();
        assertThat(change.rideId()).isEqualTo(ride);
        assertThat(change.version()).isEqualTo(2L);
        assertThat(change.revision()).isEqualTo(2L);
        assertThat(change.origin()).isEqualTo(RideOrigin.OPERATEUR);
        assertThat(change.fromStatus()).isEqualTo(RideStatus.EN_COURSE);
        assertThat(change.toStatus()).isEqualTo(RideStatus.TERMINEE);
        assertThat(change.actor()).isEqualTo(new RideStatusChanged.Actor(driverA, Role.DRIVER));
        assertThat(change.driverId()).isEqualTo(driverA);
        assertThat(change.vehicleId()).isEqualTo(V1);
        assertThat(change.shiftId()).isEqualTo(shiftA);
        assertThat(change.occurredAt()).hasToString(occurredAt);

        // getRide sert ensuite la course terminée et son montant dû, au chauffeur comme au back-office ; une course
        // terminée non payée reste TERMINEE (ADR 0009).
        String completedAt = JsonPath.read(body, "$.completedAt");
        as(driverA, "DRIVER", get(RIDES + "/" + ride))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TERMINEE"))
                .andExpect(jsonPath("$.amountDueXof").value(ANNOUNCED_PRICE))
                .andExpect(jsonPath("$.completedAt").value(completedAt));
        as(UUID.randomUUID(), "OPERATOR", get(RIDES + "/" + ride))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TERMINEE"))
                .andExpect(jsonPath("$.amountDueXof").value(ANNOUNCED_PRICE))
                .andExpect(jsonPath("$.completedAt").value(completedAt));
        // Le journal des transitions (listRideEvents) porte la fin de course.
        as(UUID.randomUUID(), "OPERATOR", get(RIDES + "/" + ride + "/events"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].fromStatus").value("EN_COURSE"))
                .andExpect(jsonPath("$.items[0].toStatus").value("TERMINEE"))
                .andExpect(jsonPath("$.items[0].actor.role").value("DRIVER"));
    }

    /**
     * Course en mode mobile (Wave), délai d'attente jamais saisi : elle se termine et reste {@code TERMINEE}, sans
     * échéance (contrat 3.14.0, « Délai d'attente jamais saisi ») ; la première saisie ne lui en donne pas après coup.
     */
    @Test
    void aRideToBePaidByWaveWithoutATimeoutIsCompletedWithoutDeadlineForGood() throws Exception {
        UUID ride = insertRide("OPERATEUR", driverA, V1, shiftA, "EN_COURSE", true, ANNOUNCED_PRICE, 200L, "WAVE");

        complete(driverA, "DRIVER", ride, UUID.randomUUID(), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TERMINEE"))
                .andExpect(jsonPath("$.paymentMethod").value("WAVE"))
                .andExpect(jsonPath("$.announcedPriceXof").value(ANNOUNCED_PRICE))
                .andExpect(jsonPath("$.discountXof").value(ANNOUNCED_PRICE - 200L))
                .andExpect(jsonPath("$.amountDueXof").value(200))
                .andExpect(jsonPath("$.mobilePaymentDeadlineAt").value(nullValue()));
        assertStatus(ride, "TERMINEE");
        assertEventCount(ride, 1);
        assertThat(storedDeadline(ride)).isNull();

        setMobilePaymentTimeout(300);

        assertThat(storedDeadline(ride)).isNull();
        as(UUID.randomUUID(), "OPERATOR", get(RIDES + "/" + ride))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mobilePaymentDeadlineAt").value(nullValue()));
    }

    /**
     * Course Wave, délai saisi : l'échéance est l'heure de fin de course plus le délai en vigueur, renvoyée par
     * {@code completeRide}, stockée, servie par {@code getRide}, et jamais modifiée par un changement ultérieur du délai.
     */
    @Test
    void aRideToBePaidByWaveGetsTheCompletionTimePlusTheTimeoutAndKeepsItWhenTheTimeoutChanges() throws Exception {
        setMobilePaymentTimeout(300);
        UUID ride = insertRide("OPERATEUR", driverA, V1, shiftA, "EN_COURSE", true, ANNOUNCED_PRICE, 200L, "WAVE");

        String body = complete(driverA, "DRIVER", ride, UUID.randomUUID(), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TERMINEE"))
                .andExpect(jsonPath("$.mobilePaymentDeadlineAt").value(matchesPattern(UTC_INSTANT)))
                .andReturn().getResponse().getContentAsString();

        Instant completedAt = Instant.parse(JsonPath.read(body, "$.completedAt"));
        Instant deadline = Instant.parse(JsonPath.read(body, "$.mobilePaymentDeadlineAt"));
        assertThat(deadline).isEqualTo(completedAt.plusSeconds(300));
        assertThat(storedDeadline(ride)).isEqualTo(deadline);

        setMobilePaymentTimeout(900);

        assertThat(storedDeadline(ride)).isEqualTo(deadline);
        as(driverA, "DRIVER", get(RIDES + "/" + ride))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mobilePaymentDeadlineAt").value(deadline.toString()));
        as(UUID.randomUUID(), "OPERATOR", get(RIDES + "/" + ride))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mobilePaymentDeadlineAt").value(deadline.toString()));
    }

    @Test
    void aRideToBePaidByOrangeMoneyGetsADeadlineToo() throws Exception {
        setMobilePaymentTimeout(120);
        UUID ride =
                insertRide("OPERATEUR", driverA, V1, shiftA, "EN_COURSE", true, ANNOUNCED_PRICE, 200L, "ORANGE_MONEY");

        String body = complete(driverA, "DRIVER", ride, UUID.randomUUID(), null)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat(Instant.parse(JsonPath.read(body, "$.mobilePaymentDeadlineAt")))
                .isEqualTo(Instant.parse(JsonPath.read(body, "$.completedAt")).plusSeconds(120));
    }

    @Test
    void aCashRideHasNoDeadlineEvenWithATimeout() throws Exception {
        setMobilePaymentTimeout(300);
        UUID ride = insertRide(driverA, V1, shiftA, "EN_COURSE");

        complete(driverA, "DRIVER", ride, UUID.randomUUID(), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TERMINEE"))
                .andExpect(jsonPath("$.mobilePaymentDeadlineAt").value(nullValue()));
        assertThat(storedDeadline(ride)).isNull();
    }

    @Test
    void aWaveRideWithNothingDueIsPaidAtOnceWithoutDeadline() throws Exception {
        setMobilePaymentTimeout(300);
        UUID ride = insertRide("OPERATEUR", driverA, V1, shiftA, "EN_COURSE", true, ANNOUNCED_PRICE, 0L, "WAVE");

        complete(driverA, "DRIVER", ride, UUID.randomUUID(), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAYEE"))
                .andExpect(jsonPath("$.amountDueXof").value(0))
                .andExpect(jsonPath("$.mobilePaymentDeadlineAt").value(nullValue()));
        assertThat(storedDeadline(ride)).isNull();
    }

    /** Délai d'attente en vigueur : écrit directement dans la ligne unique des paramètres (V41). */
    private void setMobilePaymentTimeout(int seconds) {
        TestDatabase.owner().update("DELETE FROM fidju.payment_settings");
        TestDatabase.owner()
                .update("INSERT INTO fidju.payment_settings (id, mobile_payment_timeout_seconds,"
                                + " unpaid_ride_listing_days, updated_by_user_id, updated_at)"
                                + " VALUES (1, ?, 90, ?, now())",
                        seconds,
                        UUID.randomUUID());
    }

    private Instant storedDeadline(UUID ride) {
        java.sql.Timestamp stored = jdbc.queryForObject(
                "SELECT mobile_payment_deadline_at FROM fidju.rides WHERE id = ?", java.sql.Timestamp.class, ride);
        return stored == null ? null : stored.toInstant();
    }

    /** La course n'est plus active : le chauffeur peut démarrer une nouvelle course hélée. */
    @Test
    void theDriverIsFreeForAnotherRideOnceTheRideIsCompleted() throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, "EN_COURSE");
        String hailed = "{\"pickup\":{\"lat\":0.11,\"lng\":0.22}}";

        expectProblem(hail(hailed), 409, "RIDE_IN_PROGRESS");
        complete(driverA, "DRIVER", ride, UUID.randomUUID(), null).andExpect(status().isOk());
        hail(hailed).andExpect(status().isCreated());
    }

    // ---------------------------------------------------------------- course hélée : destination

    @Test
    void aHailedRideWithoutDestinationIsNotCompletedWithoutOne() throws Exception {
        UUID ride = insertRide("HELEE", driverA, V1, shiftA, "EN_COURSE", false, ANNOUNCED_PRICE, ANNOUNCED_PRICE,
                "CASH");

        expectProblem(complete(driverA, "DRIVER", ride, UUID.randomUUID(), null), 422, "DROPOFF_REQUIRED");
        expectProblem(complete(driverA, "DRIVER", ride, UUID.randomUUID(), "{\"position\":" + position() + "}"),
                422, "DROPOFF_REQUIRED");

        assertStatus(ride, "EN_COURSE");
        assertEventCount(ride, 0);
        assertThat(events.stream(RideStatusChanged.class)).isEmpty();
        assertThat(jdbc.queryForObject("SELECT dropoff_point IS NULL FROM fidju.rides WHERE id = ?", Boolean.class,
                        ride))
                .isTrue();
    }

    @Test
    void theDestinationGivenAtTheEndOfAHailedRideIsRecordedWithoutChangingItsPrice() throws Exception {
        UUID ride = insertRide("HELEE", driverA, V1, shiftA, "EN_COURSE", false, ANNOUNCED_PRICE, ANNOUNCED_PRICE,
                "CASH");

        String body = complete(driverA, "DRIVER", ride, UUID.randomUUID(), "{\"dropoff\":" + dropoff() + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TERMINEE"))
                .andExpect(jsonPath("$.origin").value("HELEE"))
                .andExpect(jsonPath("$.dropoff.point.lat").value(DROPOFF_LAT))
                .andExpect(jsonPath("$.dropoff.point.lng").value(DROPOFF_LNG))
                .andExpect(jsonPath("$.dropoff.label").value(DROPOFF_LABEL))
                .andExpect(jsonPath("$.dropoff.landmarkId").value(DROPOFF_LANDMARK.toString()))
                .andExpect(jsonPath("$.announcedPriceXof").value(ANNOUNCED_PRICE))
                .andExpect(jsonPath("$.amountDueXof").value(ANNOUNCED_PRICE))
                .andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.revision").value(2))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).contains(DROPOFF_LABEL);

        // Destination enregistrée en geography(Point, 4326) ; prix annoncé et montant dû inchangés.
        assertThat(jdbc.queryForMap("SELECT ST_Y(dropoff_point::geometry) AS lat, ST_X(dropoff_point::geometry) AS lng,"
                        + " ST_SRID(dropoff_point::geometry) AS srid, dropoff_label,"
                        + " dropoff_landmark_id::text AS landmark,"
                        + " announced_price_xof, amount_due_xof FROM fidju.rides WHERE id = ?", ride))
                .containsEntry("lat", DROPOFF_LAT)
                .containsEntry("lng", DROPOFF_LNG)
                .containsEntry("srid", 4326)
                .containsEntry("dropoff_label", DROPOFF_LABEL)
                .containsEntry("landmark", DROPOFF_LANDMARK.toString())
                .containsEntry("announced_price_xof", ANNOUNCED_PRICE)
                .containsEntry("amount_due_xof", ANNOUNCED_PRICE);
        assertEventCount(ride, 1);
        assertThat(singleEvent().origin()).isEqualTo(RideOrigin.HELEE);

        as(driverA, "DRIVER", get(RIDES + "/" + ride))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dropoff.label").value(DROPOFF_LABEL));
    }

    @Test
    void aHailedRideWithADestinationIsCompletedWithoutBody() throws Exception {
        UUID ride = insertRide("HELEE", driverA, V1, shiftA, "EN_COURSE", true, ANNOUNCED_PRICE, ANNOUNCED_PRICE,
                "CASH");

        complete(driverA, "DRIVER", ride, UUID.randomUUID(), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TERMINEE"))
                .andExpect(jsonPath("$.dropoff.point.lat").value(0.3))
                .andExpect(jsonPath("$.dropoff.point.lng").value(0.4));
    }

    /** Course saisie par l'opérateur : sa destination reste celle de la commande, celle du corps est ignorée. */
    @Test
    void theDestinationOfAnOrderedRideIsKept() throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, "EN_COURSE");

        complete(driverA, "DRIVER", ride, UUID.randomUUID(), "{\"dropoff\":" + dropoff() + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TERMINEE"))
                .andExpect(jsonPath("$.dropoff.point.lat").value(0.3))
                .andExpect(jsonPath("$.dropoff.point.lng").value(0.4))
                .andExpect(jsonPath("$.dropoff.label").value(nullValue()));
        assertThat(jdbc.queryForObject("SELECT ST_Y(dropoff_point::geometry) FROM fidju.rides WHERE id = ?",
                        Double.class, ride))
                .isEqualTo(0.3);
    }

    // ---------------------------------------------------------------- montant dû nul

    /**
     * Montant dû nul (réduction égale au prix annoncé) : la course passe aussitôt de {@code TERMINEE} à {@code PAYEE},
     * sans paiement (contrat, opération {@code completeRide}) ; deux transitions, journalisées et publiées.
     */
    @Test
    void aRideWithNothingDueIsPaidAtOnce() throws Exception {
        UUID ride = insertRide("OPERATEUR", driverA, V1, shiftA, "EN_COURSE", true, ANNOUNCED_PRICE, 0L, "CASH");

        String body = complete(driverA, "DRIVER", ride, UUID.randomUUID(), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PAYEE"))
                .andExpect(jsonPath("$.version").value(3))
                .andExpect(jsonPath("$.revision").value(3))
                .andExpect(jsonPath("$.announcedPriceXof").value(ANNOUNCED_PRICE))
                .andExpect(jsonPath("$.amountDueXof").value(0))
                .andExpect(jsonPath("$.finalPriceXof").value(0))
                .andExpect(jsonPath("$.paymentStatus").value(nullValue()))
                .andExpect(jsonPath("$.completedAt").value(matchesPattern(UTC_INSTANT)))
                .andExpect(jsonPath("$.paidAt").value(matchesPattern(UTC_INSTANT)))
                .andReturn().getResponse().getContentAsString();
        assertThat((String) JsonPath.read(body, "$.paidAt")).isEqualTo(JsonPath.read(body, "$.completedAt"));

        assertThat(jdbc.queryForMap("SELECT status, version, revision, final_price_xof, payment_status,"
                        + " last_payment_id FROM fidju.rides WHERE id = ?", ride))
                .containsEntry("status", "PAYEE")
                .containsEntry("version", 3L)
                .containsEntry("revision", 3L)
                .containsEntry("final_price_xof", 0L)
                .containsEntry("payment_status", null)
                .containsEntry("last_payment_id", null);
        assertThat(jdbc.queryForList("SELECT sequence || ':' || from_status || '>' || to_status || ':' || actor_role"
                        + " FROM fidju.ride_events WHERE ride_id = ? ORDER BY sequence", String.class, ride))
                .containsExactly("2:EN_COURSE>TERMINEE:DRIVER", "3:TERMINEE>PAYEE:SYSTEM");

        List<RideStatusChanged> changes = events.stream(RideStatusChanged.class).toList();
        assertThat(changes).extracting(RideStatusChanged::toStatus)
                .containsExactly(RideStatus.TERMINEE, RideStatus.PAYEE);
        assertThat(changes.get(1).fromStatus()).isEqualTo(RideStatus.TERMINEE);
        assertThat(changes.get(1).actor()).isNull();
        assertThat(changes.get(1).version()).isEqualTo(3L);
    }

    // ---------------------------------------------------------------- statuts interdits (409)

    /**
     * Tout statut autre que {@code EN_COURSE} : {@code 409 INVALID_RIDE_TRANSITION}. La course porte le chauffeur
     * appelant, même aux statuts où elle n'a normalement pas encore de chauffeur : c'est le statut seul qui est refusé.
     */
    @ParameterizedTest(name = "depuis {0}")
    @EnumSource(value = RideStatus.class, names = "EN_COURSE", mode = EnumSource.Mode.EXCLUDE)
    void anyOtherStatusIsAnInvalidTransition(RideStatus from) throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, from.name());

        expectProblem(complete(driverA, "DRIVER", ride, UUID.randomUUID(), "{\"dropoff\":" + dropoff() + "}"), 409,
                        "INVALID_RIDE_TRANSITION")
                .andExpect(jsonPath("$.detail").value(
                        "La course est au statut " + from + " ; cette action attend le statut EN_COURSE."));

        assertStatus(ride, from.name());
        assertEventCount(ride, 0);
        assertThat(events.stream(RideStatusChanged.class)).isEmpty();
    }

    /** Statut contrôlé avant la destination : une course hélée terminée sans destination reçoit 409, pas 422. */
    @Test
    void theStatusIsCheckedBeforeTheDestination() throws Exception {
        UUID ride = insertRide("HELEE", driverA, V1, shiftA, "TERMINEE", false, ANNOUNCED_PRICE, ANNOUNCED_PRICE,
                "CASH");

        expectProblem(complete(driverA, "DRIVER", ride, UUID.randomUUID(), null), 409, "INVALID_RIDE_TRANSITION");
    }

    // ---------------------------------------------------------------- périmètre du chauffeur (404)

    @Test
    void theRideOfAnotherDriverIsNotFound() throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, "EN_COURSE");

        // Autre chauffeur, sur son propre véhicule.
        expectProblem(complete(driverB, "DRIVER", ride, UUID.randomUUID(), null), 404, "RESOURCE_NOT_FOUND");
        // Autre chauffeur, depuis la tablette du véhicule de la course.
        String otherDriverOnT1 = TestTokens.driverOn(T1).subject(UUID.randomUUID().toString()).bearer();
        expectProblem(mvc.perform(post(path(ride))
                        .header(HttpHeaders.AUTHORIZATION, otherDriverOnT1)
                        .header(KEY, UUID.randomUUID().toString())), 404, "RESOURCE_NOT_FOUND");

        assertStatus(ride, "EN_COURSE");
        assertEventCount(ride, 0);
        assertThat(events.stream(RideStatusChanged.class)).isEmpty();
    }

    /** Règle « Tablette appelante » (ADR 0040) : depuis la tablette d'un autre véhicule, la course est inconnue. */
    @Test
    void theAssignedDriverCompletesTheRideOnlyFromTheTabletOfItsVehicle() throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, "EN_COURSE");

        String fromOtherTablet = TestTokens.driverOn(T2).subject(driverA.toString()).bearer();
        expectProblem(mvc.perform(post(path(ride))
                        .header(HttpHeaders.AUTHORIZATION, fromOtherTablet)
                        .header(KEY, UUID.randomUUID().toString())), 404, "RESOURCE_NOT_FOUND");
        assertStatus(ride, "EN_COURSE");
        assertEventCount(ride, 0);

        complete(driverA, "DRIVER", ride, UUID.randomUUID(), null).andExpect(status().isOk());
        assertEventCount(ride, 1);
    }

    /** Course inconnue, sans chauffeur ou identifiant mal formé : 404, avant le contrôle de la destination. */
    @Test
    void anUnknownUnassignedOrMalformedRideIsNotFound() throws Exception {
        expectProblem(complete(driverA, "DRIVER", UUID.randomUUID(), UUID.randomUUID(), null), 404,
                "RESOURCE_NOT_FOUND");
        UUID unassigned = insertRide(null, null, null, "DISPATCH_OPERATEUR");
        expectProblem(complete(driverA, "DRIVER", unassigned, UUID.randomUUID(), null), 404, "RESOURCE_NOT_FOUND");
        UUID otherHailed = insertRide("HELEE", driverB, V2, shiftB, "EN_COURSE", false, ANNOUNCED_PRICE,
                ANNOUNCED_PRICE, "CASH");
        expectProblem(complete(driverA, "DRIVER", otherHailed, UUID.randomUUID(), null), 404, "RESOURCE_NOT_FOUND");
        expectProblem(as(driverA, "DRIVER", post(RIDES + "/pas-un-uuid/complete")
                        .header(KEY, UUID.randomUUID().toString())), 404, "RESOURCE_NOT_FOUND");
        assertStatus(unassigned, "DISPATCH_OPERATEUR");
        assertStatus(otherHailed, "EN_COURSE");
    }

    // ---------------------------------------------------------------- corps et en-tête

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
        "destination sans point|{\"dropoff\":{\"label\":\"x\"}}|dropoff.point",
        "latitude de destination hors bornes|{\"dropoff\":{\"point\":{\"lat\":91,\"lng\":0.2}}}|dropoff.point.lat",
        "longitude de destination absente|{\"dropoff\":{\"point\":{\"lat\":0.1}}}|dropoff.point.lng",
        "latitude hors bornes|{\"position\":{\"lat\":91,\"lng\":0.2}}|position.lat",
        "longitude hors bornes|{\"position\":{\"lat\":0.1,\"lng\":-180.5}}|position.lng",
        "heure sans fuseau|{\"occurredAt\":\"2026-11-07T08:00:00\"}|occurredAt",
    })
    void anInvalidBodyIsRefusedOnItsFieldBeforeAnything(String name, String body, String field) throws Exception {
        UUID ride = insertRide("HELEE", driverA, V1, shiftA, "EN_COURSE", false, ANNOUNCED_PRICE, ANNOUNCED_PRICE,
                "CASH");

        expectProblem(complete(driverA, "DRIVER", ride, UUID.randomUUID(), body), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value(field));

        assertStatus(ride, "EN_COURSE");
        assertEventCount(ride, 0);
        assertStoredResponseCount(0);
    }

    @Test
    void aTooLongDestinationLabelIsRefused() throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, "EN_COURSE");
        String body = "{\"dropoff\":{\"point\":{\"lat\":0.1,\"lng\":0.2},\"label\":\"" + "x".repeat(201) + "\"}}";

        expectProblem(complete(driverA, "DRIVER", ride, UUID.randomUUID(), body), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("dropoff.label"));
        assertStatus(ride, "EN_COURSE");
    }

    @Test
    void theIdempotencyKeyIsRequiredAndIsAUuid() throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, "EN_COURSE");

        expectProblem(as(driverA, "DRIVER", post(path(ride))), 400, "IDEMPOTENCY_KEY_MISSING");
        expectProblem(as(driverA, "DRIVER", post(path(ride)).header(KEY, "pas-un-uuid")), 400, "VALIDATION_ERROR");

        assertStatus(ride, "EN_COURSE");
        assertStoredResponseCount(0);
    }

    // ---------------------------------------------------------------- idempotence

    @Test
    void replayingTheSameRequestReturnsTheSameResponseWithoutASecondTransition() throws Exception {
        UUID ride = insertRide("HELEE", driverA, V1, shiftA, "EN_COURSE", false, ANNOUNCED_PRICE, ANNOUNCED_PRICE,
                "CASH");
        UUID key = UUID.randomUUID();
        String body = "{\"dropoff\":" + dropoff() + ",\"position\":" + position() + "}";

        String first = complete(driverA, "DRIVER", ride, key, body)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String replay = complete(driverA, "DRIVER", ride, key, body)
                .andExpect(status().isOk())
                .andExpect(header().string(RideIdempotency.REPLAYED_HEADER, "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat(JSON.readTree(replay)).isEqualTo(JSON.readTree(first));
        assertThat((String) JsonPath.read(replay, "$.status")).isEqualTo("TERMINEE");
        assertEventCount(ride, 1);
        assertThat(events.stream(RideStatusChanged.class)).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT revision FROM fidju.rides WHERE id = ?", Long.class, ride))
                .isEqualTo(2L);
        assertStoredResponseCount(1);

        // Même clé, autre corps (sans destination, autre libellé, sans position) ou autre course : refusé.
        expectProblem(complete(driverA, "DRIVER", ride, key, "{\"position\":" + position() + "}"), 422,
                "IDEMPOTENCY_KEY_REUSED");
        expectProblem(complete(driverA, "DRIVER", ride, key,
                        body.replace(DROPOFF_LABEL, "Autre Lieu Fictif")), 422, "IDEMPOTENCY_KEY_REUSED");
        expectProblem(complete(driverA, "DRIVER", ride, key, "{\"dropoff\":" + dropoff() + "}"), 422,
                "IDEMPOTENCY_KEY_REUSED");
        UUID other = insertRide(driverB, V2, null, "DEMANDEE");
        expectProblem(complete(driverA, "DRIVER", other, key, body), 422, "IDEMPOTENCY_KEY_REUSED");
        // La même clé ne sert pas à une autre transition.
        expectProblem(as(driverA, "DRIVER", post(RIDES + "/" + ride + "/start").header(KEY, key.toString())), 422,
                "IDEMPOTENCY_KEY_REUSED");
        assertEventCount(ride, 1);
        assertStatus(ride, "TERMINEE");
    }

    /** Le rejeu d'une fin de course à montant dû nul rend la course PAYEE, sans troisième transition. */
    @Test
    void replayingTheCompletionOfARideWithNothingDueMakesNoOtherTransition() throws Exception {
        UUID ride = insertRide("OPERATEUR", driverA, V1, shiftA, "EN_COURSE", true, ANNOUNCED_PRICE, 0L, "CASH");
        UUID key = UUID.randomUUID();

        complete(driverA, "DRIVER", ride, key, null).andExpect(status().isOk());
        complete(driverA, "DRIVER", ride, key, "{}")
                .andExpect(status().isOk())
                .andExpect(header().string(RideIdempotency.REPLAYED_HEADER, "true"))
                .andExpect(jsonPath("$.status").value("PAYEE"));

        assertEventCount(ride, 2);
        assertThat(events.stream(RideStatusChanged.class)).hasSize(2);
    }

    /**
     * Refus {@code DROPOFF_REQUIRED} mémorisé avec la clé : le renvoi de la même requête rejoue le refus ; la tablette
     * envoie la destination avec une nouvelle clé (nouveau geste), la même clé avec un autre corps étant refusée.
     */
    @Test
    void aRefusalIsStoredAndReplayedWithTheSameKey() throws Exception {
        UUID ride = insertRide("HELEE", driverA, V1, shiftA, "EN_COURSE", false, ANNOUNCED_PRICE, ANNOUNCED_PRICE,
                "CASH");
        UUID key = UUID.randomUUID();

        expectProblem(complete(driverA, "DRIVER", ride, key, null), 422, "DROPOFF_REQUIRED");
        expectProblem(complete(driverA, "DRIVER", ride, key, null), 422, "DROPOFF_REQUIRED")
                .andExpect(header().string(RideIdempotency.REPLAYED_HEADER, "true"));
        expectProblem(complete(driverA, "DRIVER", ride, key, "{\"dropoff\":" + dropoff() + "}"), 422,
                "IDEMPOTENCY_KEY_REUSED");
        assertStoredResponseCount(1);
        assertStatus(ride, "EN_COURSE");

        complete(driverA, "DRIVER", ride, UUID.randomUUID(), "{\"dropoff\":" + dropoff() + "}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("TERMINEE"));
    }

    /**
     * Règle « Tablette appelante » (ADR 0040, point 5) : la même clé et le même corps envoyés par le même chauffeur
     * depuis la tablette d'un autre véhicule sont refusés comme une clé réutilisée, sans rejouer la réponse mémorisée.
     */
    @Test
    void replayingFromAnotherTabletIsRefusedAsAReusedKey() throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, "EN_COURSE");
        UUID key = UUID.randomUUID();
        complete(driverA, "DRIVER", ride, key, null).andExpect(status().isOk());

        String fromOtherTablet = TestTokens.driverOn(T2).subject(driverA.toString()).bearer();
        String refused = expectProblem(mvc.perform(post(path(ride))
                                .header(HttpHeaders.AUTHORIZATION, fromOtherTablet)
                                .header(KEY, key.toString())),
                        422, "IDEMPOTENCY_KEY_REUSED")
                .andExpect(header().doesNotExist(RideIdempotency.REPLAYED_HEADER))
                .andReturn().getResponse().getContentAsString();
        assertThat(refused).doesNotContain(CUSTOMER_NAME).doesNotContain("\"passenger\"");

        assertStatus(ride, "TERMINEE");
        assertEventCount(ride, 1);
    }

    // ---------------------------------------------------------------- concurrence

    /** Deux fins de course simultanées (deux clés : deux gestes) ne font qu'une transition, grâce au verrou. */
    @Test
    void twoSimultaneousCompletionsMakeOnlyOneTransition() throws Exception {
        UUID ride = insertRide(driverA, V1, shiftA, "EN_COURSE");
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<MvcResult>> futures = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                Callable<MvcResult> call = () -> {
                    start.await();
                    return complete(driverA, "DRIVER", ride, UUID.randomUUID(), null).andReturn();
                };
                futures.add(pool.submit(call));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<MvcResult> future : futures) {
                statuses.add(future.get(30, TimeUnit.SECONDS).getResponse().getStatus());
            }
            assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        } finally {
            pool.shutdownNow();
        }
        assertStatus(ride, "TERMINEE");
        assertEventCount(ride, 1);
    }

    // ---------------------------------------------------------------- journaux

    @Test
    void neitherThePositionsNorTheCustomerReachTheLogs(CapturedOutput output) throws Exception {
        UUID hailed = insertRide("HELEE", driverA, V1, shiftA, "EN_COURSE", false, ANNOUNCED_PRICE, ANNOUNCED_PRICE,
                "CASH");
        String body = "{\"dropoff\":" + dropoff() + ",\"position\":" + position() + "}";

        expectProblem(complete(driverA, "DRIVER", hailed, UUID.randomUUID(), "{\"position\":" + position() + "}"), 422,
                "DROPOFF_REQUIRED");
        complete(driverA, "DRIVER", hailed, UUID.randomUUID(), body).andExpect(status().isOk());
        expectProblem(complete(driverA, "DRIVER", hailed, UUID.randomUUID(), body), 409, "INVALID_RIDE_TRANSITION");
        expectProblem(complete(driverA, "DRIVER", hailed, UUID.randomUUID(),
                        "{\"dropoff\":{\"point\":{\"lat\":" + (90 + DROPOFF_LAT) + ",\"lng\":" + DROPOFF_LNG + "}}}"),
                400, "VALIDATION_ERROR");
        UUID ordered = insertRide("OPERATEUR", driverB, V2, shiftB, "EN_COURSE", true, ANNOUNCED_PRICE, 0L, "CASH");
        complete(driverB, "DRIVER", ordered, UUID.randomUUID(), body).andExpect(status().isOk());

        assertThat(output.getAll())
                .contains("Course " + hailed + " passée de EN_COURSE à TERMINEE par le chauffeur " + driverA)
                .contains("Course " + ordered + " à montant dû nul passée à PAYEE sans paiement");
        for (String secret : List.of(String.valueOf(POSITION_LAT), String.valueOf(POSITION_LNG),
                String.valueOf(DROPOFF_LAT), String.valueOf(DROPOFF_LNG), String.valueOf(90 + DROPOFF_LAT),
                "4646464646", "5757575757", "3131313131", "6262626262", DROPOFF_LABEL, PHONE, "700000006",
                CUSTOMER_NAME)) {
            assertThat(output.getAll()).as("journaux").doesNotContain(secret);
        }
    }

    // ---------------------------------------------------------------- outils

    private static String path(UUID ride) {
        return RIDES + "/" + ride + "/complete";
    }

    private static String position() {
        return "{\"lat\":" + POSITION_LAT + ",\"lng\":" + POSITION_LNG + "}";
    }

    private static String dropoff() {
        return "{\"point\":{\"lat\":" + DROPOFF_LAT + ",\"lng\":" + DROPOFF_LNG + "},\"label\":\"" + DROPOFF_LABEL
                + "\",\"landmarkId\":\"" + DROPOFF_LANDMARK + "\"}";
    }

    /** Fin de course par l'appelant ; {@code body} nul : requête sans corps ni type de contenu. */
    private ResultActions complete(UUID subject, String role, UUID ride, UUID key, String body) throws Exception {
        MockHttpServletRequestBuilder request = post(path(ride)).header(KEY, key.toString());
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return as(subject, role, request);
    }

    /** Course hélée du chauffeur A depuis la tablette de son véhicule. */
    private ResultActions hail(String body) throws Exception {
        return as(driverA, "DRIVER", post("/api/v1/driver/hailed-rides")
                .header(KEY, UUID.randomUUID().toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    /** Jeton du rôle ; un chauffeur appelle depuis la tablette du véhicule de son service ({@link #tabletOfDriver}). */
    private String bearer(UUID subject, String role) {
        TestTokens.Builder token = role.equals("DRIVER")
                ? TestTokens.driverOn(tabletOfDriver(subject))
                : TestTokens.tokenFor(role);
        return token.subject(subject.toString()).bearer();
    }

    private ResultActions as(UUID subject, String role, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(subject, role)));
    }

    private static ResultActions expectProblem(ResultActions actions, int status, String code) throws Exception {
        return actions.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.type").value(
                        "https://fidju.sn/problems/" + code.toLowerCase(Locale.ROOT).replace('_', '-')))
                .andExpect(jsonPath("$.title").value(notNullValue()))
                .andExpect(jsonPath("$.detail").value(notNullValue()));
    }

    private RideStatusChanged singleEvent() {
        List<RideStatusChanged> changes = events.stream(RideStatusChanged.class).toList();
        assertThat(changes).hasSize(1);
        return changes.get(0);
    }

    /** Dernière ligne du journal des événements de la course, heures au format du contrat (UTC, millisecondes). */
    private Map<String, Object> journalLine(UUID ride) {
        return jdbc.queryForMap(
                "SELECT sequence, from_status, to_status, actor_user_id::text AS actor, actor_role,"
                        + " to_char(occurred_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS.MS\"Z\"') AS occurred,"
                        + " to_char(recorded_at AT TIME ZONE 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS.MS\"Z\"') AS recorded"
                        + " FROM fidju.ride_events WHERE ride_id = ? ORDER BY sequence DESC LIMIT 1",
                ride);
    }

    private void assertStatus(UUID ride, String expected) {
        assertThat(jdbc.queryForObject("SELECT status FROM fidju.rides WHERE id = ?", String.class, ride))
                .isEqualTo(expected);
    }

    private void assertEventCount(UUID ride, int expected) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.ride_events WHERE ride_id = ?", Integer.class, ride))
                .isEqualTo(expected);
    }

    private void assertStoredResponseCount(int expected) {
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.ride_idempotent_requests", Integer.class))
                .isEqualTo(expected);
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
                        + " VALUES (?, ?, ?, 'OPEN', '2026-11-07T06:00:00Z', 1000)",
                id,
                driver,
                vehicle);
        return id;
    }

    /** Course saisie par l'opérateur, avec destination, prix {@link #ANNOUNCED_PRICE}, sans réduction, en espèces. */
    private UUID insertRide(UUID driver, UUID vehicle, UUID shift, String status) {
        return insertRide("OPERATEUR", driver, vehicle, shift, status, true, ANNOUNCED_PRICE, ANNOUNCED_PRICE, "CASH");
    }

    /**
     * Course écrite directement, version et révision à 1 (aucun événement de création : le test ne lit que les
     * événements qu'il provoque). Course saisie par l'opérateur : client fictif (numéro, nom, langue fr) et
     * estimation ; course hélée : sans client. Destination fictive (0.3, 0.4) sans libellé si {@code withDropoff}.
     * Réduction égale au prix annoncé moins le montant dû, comme le ferait un code promotionnel. Une course
     * {@code ANNULEE} porte une annulation fictive par le chauffeur.
     */
    private UUID insertRide(String origin, UUID driver, UUID vehicle, UUID shift, String status, boolean withDropoff,
            long announcedPrice, long amountDue, String paymentMethod) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        boolean operator = origin.equals("OPERATEUR");
        boolean started = origin.equals("HELEE") || Set.of("EN_COURSE", "TERMINEE", "PAYEE").contains(status);
        boolean accepted = operator && driver != null;
        boolean cancelled = status.equals("ANNULEE");
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, customer_phone, customer_name, customer_language, price_estimate_id,"
                        + " created_at, accepted_at, started_at, cancelled_at, cancelled_by_user_id, cancelled_by_role,"
                        + " cancellation_reason, cancelled_from_status) VALUES (?, ?, ?, 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " CASE WHEN ? THEN ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography END, ?, ?, ?, ?, ?,"
                        + " ?, ?, ?, ?, now(), CASE WHEN ? THEN now() END, CASE WHEN ? THEN now() END,"
                        + " CASE WHEN ? THEN now() END, ?, ?, ?, ?)",
                id,
                origin,
                status,
                driver,
                vehicle,
                shift,
                withDropoff,
                fare,
                announcedPrice,
                announcedPrice - amountDue,
                amountDue,
                paymentMethod,
                operator ? PHONE : null,
                operator ? CUSTOMER_NAME : null,
                operator ? "fr" : null,
                operator ? UUID.randomUUID() : null,
                accepted,
                started,
                cancelled,
                cancelled ? (driver != null ? driver : UUID.randomUUID()) : null,
                cancelled ? "DRIVER" : null,
                cancelled ? "Motif fictif" : null,
                cancelled ? "ACCEPTEE" : null);
        return id;
    }

    /**
     * Tablette du véhicule du service le plus récent du chauffeur, celle de V1 s'il n'en a pas : le chauffeur appelle
     * depuis la tablette de son véhicule (règle « Tablette appelante », ADR 0040).
     */
    private UUID tabletOfDriver(UUID driver) {
        List<UUID> vehicles = jdbc.query(
                "SELECT vehicle_id FROM fidju.shifts WHERE driver_id = ? ORDER BY started_at DESC",
                (row, index) -> row.getObject(1, UUID.class),
                driver);
        return !vehicles.isEmpty() && V2.equals(vehicles.get(0)) ? T2 : T1;
    }
}
