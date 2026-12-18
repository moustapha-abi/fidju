package sn.fidju.ride;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jayway.jsonpath.JsonPath;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
 * Lecture de ses courses par le passager ({@code getRide}, {@code listRides}, {@code listRideEvents} en rôle
 * {@code PASSENGER}, L1-RID-01, partie « lecture ») de bout en bout dans le cœur : jetons signés localement, sécurité,
 * contrôleur, service, module Flotte et vraie base PostgreSQL avec PostGIS (Testcontainers). Les courses sont écrites
 * directement en base, pour fixer leur compte passager, leurs statuts et leurs heures de création.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, numéros de test
 * ({@code +22170000000x}), libellés et motifs inventés, identifiants tirés au hasard.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class PassengerRideReadApiIntegrationTests {

    private static final String RIDES = "/api/v1/rides";

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000004e1");
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000004f1");

    private static final String PHONE = "+221700000005";
    private static final String CUSTOMER_NAME = "Cliente Fictive Passager";
    private static final String PICKUP_LABEL = "Départ fictif du passager";
    private static final String DROPOFF_LABEL = "Arrivée fictive du passager";
    private static final String REASON = "Motif fictif de l'annulation du passager";

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    private UUID passenger;
    private UUID otherPassenger;
    private UUID driver;
    private UUID operator;
    private UUID shift;

    @BeforeEach
    void oneDriverOnShiftAndTwoPassengers() {
        emptyRideTables();
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        jdbc.update("DELETE FROM fidju.planned_shift_changes");
        jdbc.update("DELETE FROM fidju.planned_shifts");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, 'ZG-601', 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                V1);
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.ensureRoleTablet(jdbc);
        passenger = UUID.randomUUID();
        otherPassenger = UUID.randomUUID();
        driver = UUID.randomUUID();
        operator = UUID.randomUUID();
        shift = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', '2026-10-30T06:00:00Z', 1000)",
                shift,
                driver,
                V1);
    }

    @AfterEach
    void leaveNoRide() {
        emptyRideTables();
    }

    private void emptyRideTables() {
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.ride_idempotent_requests");
    }

    // ---------------------------------------------------------------- getRide

    @Test
    void aPassengerReadsItsOwnRideInTheViewOfTheContract() throws Exception {
        UUID ride = insertAppRide(passenger, "ACCEPTEE", "2026-10-30T08:00:00Z", true);

        String body = as(passenger, get(RIDES + "/" + ride))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").value(ride.toString()))
                .andExpect(jsonPath("$.origin").value("APP"))
                .andExpect(jsonPath("$.status").value("ACCEPTEE"))
                .andExpect(jsonPath("$.paymentMethod").value("CASH"))
                .andExpect(jsonPath("$.announcedPriceXof").value(500))
                .andExpect(jsonPath("$.discountXof").value(0))
                .andExpect(jsonPath("$.amountDueXof").value(500))
                .andExpect(jsonPath("$.pickup.label").value(PICKUP_LABEL))
                .andExpect(jsonPath("$.dropoff.label").value(DROPOFF_LABEL))
                .andExpect(jsonPath("$.vehicle.plateNumber").value("ZG-601"))
                .andExpect(jsonPath("$.shiftId").value(nullValue()))
                // Le compte du passager est le sien ; ni nom ni numéro (pas de profil passager).
                .andExpect(jsonPath("$.passenger.id").value(passenger.toString()))
                .andExpect(jsonPath("$.passenger.displayName").value(nullValue()))
                .andExpect(jsonPath("$.passenger.phoneNumber").value(nullValue()))
                .andExpect(jsonPath("$.customerLanguage").value(nullValue()))
                .andExpect(jsonPath("$.cancellation").value(nullValue()))
                .andReturn().getResponse().getContentAsString();
        // Chauffeur inconnu de l'annuaire des comptes : driver nul, sans erreur, et aucun identifiant de service.
        assertThat(body).doesNotContain(driver.toString()).doesNotContain(shift.toString());
        assertThat(JSON.readTree(body).path("driver").isNull()).isTrue();
    }

    @Test
    void aPassengerReadsTheIdTheFirstNameAndANullRatingOfAKnownDriverOfItsAcceptedRide() throws Exception {
        java.sql.Timestamp at = java.sql.Timestamp.from(java.time.Instant.parse("2026-10-01T08:00:00Z"));
        jdbc.update(
                "INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, '+221700000052', 'Prenomfictif', 'Nomfictif', ARRAY['DRIVER']::varchar(20)[],"
                        + " true, ?, ?, ?, ?)",
                driver,
                at,
                driver,
                at,
                driver);
        try {
            UUID ride = insertAppRide(passenger, "ACCEPTEE", "2026-10-30T08:00:00Z", true);

            String body = as(passenger, get(RIDES + "/" + ride))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();

            JsonNode node = JSON.readTree(body).path("driver");
            assertThat(node.path("id").asText()).isEqualTo(driver.toString());
            assertThat(node.path("firstName").asText()).isEqualTo("Prenomfictif");
            // Aucune note : moins de 5 notes, clé écrite à null.
            assertThat(node.has("averageRating")).isTrue();
            assertThat(node.path("averageRating").isNull()).isTrue();
            assertThat(node.size()).isEqualTo(3);
            assertThat(body).doesNotContain("Nomfictif").doesNotContain("700000052").doesNotContain(shift.toString());
        } finally {
            jdbc.update("DELETE FROM fidju.users WHERE id = ?", driver);
        }
    }

    @Test
    void aCancelledRideDoesNotGiveThePassengerTheAccountOfItsAuthor() throws Exception {
        UUID ride = insertAppRide(passenger, "ANNULEE", "2026-10-30T08:00:00Z", true);
        jdbc.update(
                "UPDATE fidju.rides SET cancelled_at = '2026-10-30T08:05:00Z', cancelled_by_user_id = ?,"
                        + " cancelled_by_role = 'DRIVER', cancellation_reason = ?, cancelled_from_status = 'ACCEPTEE'"
                        + " WHERE id = ?",
                driver,
                REASON,
                ride);

        String body = as(passenger, get(RIDES + "/" + ride))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cancellation.cancelledBy.role").value("DRIVER"))
                .andExpect(jsonPath("$.cancellation.cancelledBy.userId").value(nullValue()))
                .andExpect(jsonPath("$.cancellation.fromStatus").value("ACCEPTEE"))
                .andExpect(jsonPath("$.cancellation.cancelledAt").exists())
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain(driver.toString());
        // ADR 0084, décision 3 (contrat 3.25.0) : le motif du chauffeur est absent de la vue du passager.
        assertThat(JSON.readTree(body).path("cancellation").has("reason")).as("clé reason").isFalse();
        assertThat(body).doesNotContain(REASON);
    }

    /** Décision 3 de l'ADR 0084 : détail, liste et journal retirent le motif d'un chauffeur ou d'un opérateur. */
    @ParameterizedTest(name = "annulation par {0}")
    @ValueSource(strings = {"DRIVER", "OPERATOR"})
    void theReasonOfTheDriverOrTheOperatorIsAbsentFromEveryViewOfThePassenger(String author) throws Exception {
        UUID ride = insertCancelledRide(author, passenger);

        String detail = as(passenger, get(RIDES + "/" + ride)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String list = as(passenger, get(RIDES)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String journal = as(passenger, get(RIDES + "/" + ride + "/events")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        JsonNode detailCancellation = JSON.readTree(detail).path("cancellation");
        JsonNode listCancellation = JSON.readTree(list).path("items").path(0).path("cancellation");
        for (JsonNode cancellation : List.of(detailCancellation, listCancellation)) {
            assertThat(cancellation.has("reason")).as("clé reason").isFalse();
            assertThat(cancellation.path("cancelledBy").path("role").asText()).isEqualTo(author);
            assertThat(cancellation.path("fromStatus").asText()).isEqualTo("ACCEPTEE");
            assertThat(cancellation.path("cancelledAt").asText()).isEqualTo("2026-10-30T08:05:00Z");
        }
        JsonNode cancelEvent = cancelEvent(journal);
        assertThat(cancelEvent.has("reason")).isTrue();
        assertThat(cancelEvent.get("reason").isNull()).as("reason du journal").isTrue();
        assertThat(cancelEvent.path("actor").path("role").asText()).isEqualTo(author);
        assertThat(cancelEvent.path("fromStatus").asText()).isEqualTo("ACCEPTEE");
        assertThat(cancelEvent.path("occurredAt").asText()).isEqualTo("2026-10-30T08:05:00Z");
        for (String body : List.of(detail, list, journal)) {
            assertThat(body).doesNotContain(REASON);
        }
    }

    /** L'autre sens : le motif du chauffeur ou de l'opérateur reste servi au back-office et au chauffeur attribué. */
    @ParameterizedTest(name = "annulation par {0}, lue par {1}")
    @CsvSource({"DRIVER,OPERATOR", "DRIVER,DRIVER", "OPERATOR,OPERATOR", "OPERATOR,FLEET_MANAGER", "OPERATOR,SUPPORT"})
    void theReasonOfTheDriverOrTheOperatorIsStillServedToTheBackOfficeAndTheDriver(String author, String reader)
            throws Exception {
        UUID ride = insertCancelledRide(author, passenger);
        String bearer = reader.equals("DRIVER")
                ? TestTokens.driverOn(T1).subject(driver.toString()).bearer()
                : TestTokens.tokenFor(reader).bearer();

        String detail = mvc.perform(get(RIDES + "/" + ride).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String journal = mvc.perform(get(RIDES + "/" + ride + "/events").header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertThat((String) JsonPath.read(detail, "$.cancellation.reason")).isEqualTo(REASON);
        assertThat(cancelEvent(journal).path("reason").asText()).isEqualTo(REASON);
    }

    /** Critère 2 : le passager relit son propre motif, dans le détail, la liste et le journal. */
    @Test
    void thePassengerStillReadsHisOwnReason() throws Exception {
        UUID ride = insertCancelledRide("PASSENGER", passenger);

        String detail = as(passenger, get(RIDES + "/" + ride)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String list = as(passenger, get(RIDES)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        String journal = as(passenger, get(RIDES + "/" + ride + "/events")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        assertThat((String) JsonPath.read(detail, "$.cancellation.reason")).isEqualTo(REASON);
        assertThat((String) JsonPath.read(list, "$.items[0].cancellation.reason")).isEqualTo(REASON);
        assertThat(cancelEvent(journal).path("reason").asText()).isEqualTo(REASON);
    }

    private static JsonNode cancelEvent(String journal) throws Exception {
        for (JsonNode item : JSON.readTree(journal).path("items")) {
            if ("ANNULEE".equals(item.path("toStatus").asText())) {
                return item;
            }
        }
        throw new AssertionError("Aucun événement vers ANNULEE dans le journal.");
    }

    /**
     * Course du passager annulée depuis {@code ACCEPTEE} par {@code authorRole} le 2026-10-30 à 08:05:00Z, avec le motif
     * fictif, et son journal (création, acceptation, annulation).
     */
    private UUID insertCancelledRide(String authorRole, UUID owner) {
        UUID ride = insertAppRide(owner, "ANNULEE", "2026-10-30T08:00:00Z", true);
        UUID author = authorRole.equals("DRIVER") ? driver : authorRole.equals("PASSENGER") ? owner : operator;
        jdbc.update(
                "UPDATE fidju.rides SET cancelled_at = '2026-10-30T08:05:00Z', cancelled_by_user_id = ?,"
                        + " cancelled_by_role = ?, cancellation_reason = ?, cancelled_from_status = 'ACCEPTEE'"
                        + " WHERE id = ?",
                author,
                authorRole,
                REASON,
                ride);
        insertEvent(ride, 1, null, "DEMANDEE", owner, "PASSENGER");
        insertEvent(ride, 2, "DEMANDEE", "ACCEPTEE", driver, "DRIVER");
        jdbc.update(
                "INSERT INTO fidju.ride_events (id, ride_id, sequence, from_status, to_status, actor_user_id,"
                        + " actor_role, occurred_at, recorded_at) VALUES (?, ?, 3, 'ACCEPTEE', 'ANNULEE', ?, ?,"
                        + " '2026-10-30T08:05:00Z', '2026-10-30T08:05:01Z')",
                UUID.randomUUID(),
                ride,
                author,
                authorRole);
        return ride;
    }

    /** Course d'un autre passager, hélée, saisie par l'opérateur, inconnue, mal formée : la même réponse. */
    @Test
    void aRideOutsideThePassengersPerimeterLooksExactlyLikeAnUnknownRide() throws Exception {
        UUID others = insertAppRide(otherPassenger, "RECHERCHE", "2026-10-30T08:00:00Z", false);
        UUID hailed = insertRide("HELEE", null, "TERMINEE", "2026-10-30T09:00:00Z", true, null);
        UUID byOperator = insertRide("OPERATEUR", null, "RECHERCHE", "2026-10-30T10:00:00Z", false, PHONE);

        JsonNode unknown = problemOf(
                expectProblem(as(passenger, get(RIDES + "/" + UUID.randomUUID())), 404, "RESOURCE_NOT_FOUND"));
        for (String path : List.of(others.toString(), hailed.toString(), byOperator.toString(), "pas-un-uuid")) {
            String body = expectProblem(as(passenger, get(RIDES + "/" + path)), 404, "RESOURCE_NOT_FOUND")
                    .andReturn().getResponse().getContentAsString();
            JsonNode problem = JSON.readTree(body);
            for (String field : List.of("type", "title", "status", "detail", "code")) {
                assertThat(problem.get(field)).as(field).isEqualTo(unknown.get(field));
            }
            assertThat(body).doesNotContain(PHONE).doesNotContain(CUSTOMER_NAME);
        }
    }

    @Test
    void anAnonymizedRideIsReadByItsPassengerLikeByTheOtherRoles() throws Exception {
        UUID ride = insertAppRide(passenger, "ANNULEE", "2025-10-01T08:00:00Z", true);
        jdbc.update(
                "UPDATE fidju.rides SET cancelled_at = '2025-10-01T08:05:00Z', cancelled_by_user_id = ?,"
                        + " cancelled_by_role = 'PASSENGER', cancellation_reason = NULL,"
                        + " cancelled_from_status = 'ACCEPTEE', pickup_point = NULL, pickup_label = NULL,"
                        + " dropoff_point = NULL, dropoff_label = NULL, anonymized_at = '2026-10-02T00:00:00Z'"
                        + " WHERE id = ?",
                passenger,
                ride);

        String body = as(passenger, get(RIDES + "/" + ride))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dropoff").value(nullValue()))
                .andExpect(jsonPath("$.passenger.id").value(passenger.toString()))
                .andExpect(jsonPath("$.passenger.displayName").value(nullValue()))
                .andExpect(jsonPath("$.cancellation.fromStatus").value("ACCEPTEE"))
                .andReturn().getResponse().getContentAsString();
        JsonNode read = JSON.readTree(body);
        // Départ et motif effacés : absents ou nuls (le client traite un champ absent comme null).
        assertThat(read.path("pickup").isMissingNode() || read.path("pickup").isNull()).as("départ effacé").isTrue();
        assertThat(read.path("cancellation").path("reason").isMissingNode() || read.path("cancellation").path("reason").isNull()).as("motif effacé").isTrue();
        assertThat(body).doesNotContain(PICKUP_LABEL).doesNotContain(DROPOFF_LABEL).doesNotContain(REASON);
    }

    // ---------------------------------------------------------------- listRides

    @Test
    void theListHoldsOnlyTheRidesOfThePassengerNewestFirst() throws Exception {
        UUID oldest = insertAppRide(passenger, "PAYEE", "2026-10-30T08:00:00Z", true);
        // ANNULEE écrite avant RECHERCHE : elle passe par RECHERCHE à l'insertion, et une seule course ouverte par
        // passager est admise (V45, ADR 0069).
        UUID middle = insertAppRide(passenger, "ANNULEE", "2026-10-30T09:00:00Z", false);
        UUID newest = insertAppRide(passenger, "RECHERCHE", "2026-10-30T10:00:00Z", false);
        insertAppRide(otherPassenger, "RECHERCHE", "2026-10-30T11:00:00Z", false);
        insertRide("HELEE", null, "TERMINEE", "2026-10-30T12:00:00Z", true, null);
        insertRide("OPERATEUR", null, "RECHERCHE", "2026-10-30T13:00:00Z", false, PHONE);

        String page = as(passenger, get(RIDES))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nextCursor").value(nullValue()))
                .andReturn().getResponse().getContentAsString();

        assertThat(ids(page)).containsExactly(newest.toString(), middle.toString(), oldest.toString());
        assertThat(page)
                .doesNotContain(PHONE)
                .doesNotContain(CUSTOMER_NAME)
                .doesNotContain(driver.toString())
                .doesNotContain(shift.toString());
        // Un passager sans course reçoit une page vide.
        as(UUID.randomUUID(), get(RIDES)).andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
    }

    @Test
    void thePassengerPagesThroughItsRidesWithTheCursor() throws Exception {
        List<UUID> created = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            // PAYEE : une seule course ouverte par passager (V45, ADR 0069) ; le statut est sans effet sur la pagination.
            created.add(insertAppRide(passenger, "PAYEE", "2026-10-30T0" + (i + 1) + ":00:00Z", false));
            insertAppRide(otherPassenger, "PAYEE", "2026-10-30T0" + (i + 1) + ":30:00Z", false);
        }

        List<String> seen = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            MockHttpServletRequestBuilder request = get(RIDES).param("limit", "2");
            if (cursor != null) {
                request = request.param("cursor", cursor);
            }
            String page = as(passenger, request)
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            seen.addAll(ids(page));
            cursor = JsonPath.read(page, "$.nextCursor");
            pages++;
        } while (cursor != null && pages < 10);

        assertThat(pages).isEqualTo(3);
        assertThat(seen)
                .containsExactly(
                        created.get(4).toString(),
                        created.get(3).toString(),
                        created.get(2).toString(),
                        created.get(1).toString(),
                        created.get(0).toString());
    }

    @Test
    void theFiltersOnlyApplyToTheRidesOfThePassenger() throws Exception {
        // ANNULEE écrite avant RECHERCHE : une seule course ouverte par passager (V45, ADR 0069).
        insertAppRide(passenger, "ANNULEE", "2026-10-30T09:00:00Z", false);
        UUID searching = insertAppRide(passenger, "RECHERCHE", "2026-10-30T08:00:00Z", false);
        insertAppRide(otherPassenger, "RECHERCHE", "2026-10-30T10:00:00Z", false);

        String byStatus = as(passenger, get(RIDES).param("status", "RECHERCHE"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(ids(byStatus)).containsExactly(searching.toString());
        String byOrigin = as(passenger, get(RIDES).param("origin", "HELEE"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(ids(byOrigin)).isEmpty();
    }

    @Test
    void theCustomerPhoneFilterIsRefusedToThePassenger() throws Exception {
        insertAppRide(passenger, "RECHERCHE", "2026-10-30T08:00:00Z", false);

        expectProblem(as(passenger, get(RIDES).param("customerPhone", PHONE)), 400, "VALIDATION_ERROR")
                .andExpect(jsonPath("$.errors[0].field").value("customerPhone"));
        // Les paramètres restent contrôlés.
        expectProblem(as(passenger, get(RIDES).param("limit", "0")), 400, "VALIDATION_ERROR");
        expectProblem(as(passenger, get(RIDES).param("cursor", "pas-un-curseur")), 400, "VALIDATION_ERROR");
    }

    // ---------------------------------------------------------------- listRideEvents

    @Test
    void aPassengerReadsTheJournalOfItsRideWithoutAccountsOfTheAuthors() throws Exception {
        UUID ride = insertAppRide(passenger, "ACCEPTEE", "2026-10-30T08:00:00Z", true);
        insertEvent(ride, 1, null, "DEMANDEE", passenger, "PASSENGER");
        insertEvent(ride, 2, "DEMANDEE", "RECHERCHE", null, "SYSTEM");
        insertEvent(ride, 3, "RECHERCHE", "ACCEPTEE", operator, "OPERATOR");

        String body = as(passenger, get(RIDES + "/" + ride + "/events"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[0].actor.role").value("PASSENGER"))
                .andExpect(jsonPath("$.items[0].actor.userId").value(nullValue()))
                .andExpect(jsonPath("$.items[2].actor.role").value("OPERATOR"))
                .andExpect(jsonPath("$.items[2].actor.userId").value(nullValue()))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain(operator.toString()).doesNotContain(passenger.toString());
    }

    @Test
    void theJournalOfARideOfSomeoneElseIsAnUnknownRide() throws Exception {
        UUID others = insertAppRide(otherPassenger, "RECHERCHE", "2026-10-30T08:00:00Z", false);
        UUID hailed = insertRide("HELEE", null, "TERMINEE", "2026-10-30T09:00:00Z", true, null);
        insertEvent(others, 1, null, "DEMANDEE", otherPassenger, "PASSENGER");
        insertEvent(hailed, 1, null, "EN_COURSE", driver, "DRIVER");

        for (UUID ride : List.of(others, hailed, UUID.randomUUID())) {
            String body = expectProblem(as(passenger, get(RIDES + "/" + ride + "/events")), 404, "RESOURCE_NOT_FOUND")
                    .andReturn().getResponse().getContentAsString();
            assertThat(body).doesNotContain("\"items\"");
        }
    }

    // ---------------------------------------------------------------- autres rôles : aucune régression

    @Test
    void theBackOfficeStillSeesEveryRideAndTheAccountOfThePassenger() throws Exception {
        UUID app = insertAppRide(passenger, "ACCEPTEE", "2026-10-30T08:00:00Z", true);
        UUID hailed = insertRide("HELEE", null, "TERMINEE", "2026-10-30T09:00:00Z", true, null);
        UUID byOperator = insertRide("OPERATEUR", null, "RECHERCHE", "2026-10-30T10:00:00Z", false, PHONE);

        for (String role : List.of("OPERATOR", "FLEET_MANAGER", "SUPPORT")) {
            String token = TestTokens.tokenFor(role).subject(UUID.randomUUID().toString()).bearer();
            String page = mvc.perform(get(RIDES).header(HttpHeaders.AUTHORIZATION, token))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            assertThat(ids(page)).as(role).containsExactly(byOperator.toString(), hailed.toString(), app.toString());
            assertThat((String) JsonPath.read(page, "$.items[2].passenger.id"))
                    .as(role)
                    .isEqualTo(passenger.toString());
            assertThat((String) JsonPath.read(page, "$.items[2].shiftId")).as(role).isEqualTo(shift.toString());
            assertThat((String) JsonPath.read(page, "$.items[0].passenger.phoneNumber"))
                    .as(role)
                    .isEqualTo(PHONE);
        }
    }

    @Test
    void theAttributedDriverStillReadsHisRideOnHisTabletAndNobodyElseDoes() throws Exception {
        UUID app = insertAppRide(passenger, "ACCEPTEE", "2026-10-30T08:00:00Z", true);
        String driverToken = TestTokens.driverOn(T1).subject(driver.toString()).bearer();

        mvc.perform(get(RIDES + "/" + app).header(HttpHeaders.AUTHORIZATION, driverToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(app.toString()));
        String page = mvc.perform(get(RIDES).header(HttpHeaders.AUTHORIZATION, driverToken))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(ids(page)).containsExactly(app.toString());
        // Un autre chauffeur ne la voit pas.
        expectProblem(
                mvc.perform(get(RIDES + "/" + app)
                        .header(
                                HttpHeaders.AUTHORIZATION,
                                TestTokens.driverOn(T1)
                                        .subject(UUID.randomUUID().toString())
                                        .bearer())),
                404,
                "RESOURCE_NOT_FOUND");
    }

    // ---------------------------------------------------------------- journaux

    @Test
    void noPlaceNorReasonNorAccountReachesTheLogs(CapturedOutput output) throws Exception {
        UUID ride = insertAppRide(passenger, "ANNULEE", "2026-10-30T08:00:00Z", true);
        jdbc.update(
                "UPDATE fidju.rides SET cancelled_at = '2026-10-30T08:05:00Z', cancelled_by_user_id = ?,"
                        + " cancelled_by_role = 'PASSENGER', cancellation_reason = ?, cancelled_from_status = 'ACCEPTEE'"
                        + " WHERE id = ?",
                passenger,
                REASON,
                ride);
        insertEvent(ride, 1, null, "DEMANDEE", passenger, "PASSENGER");

        as(passenger, get(RIDES)).andExpect(status().isOk());
        as(passenger, get(RIDES + "/" + ride)).andExpect(status().isOk());
        as(passenger, get(RIDES + "/" + ride + "/events")).andExpect(status().isOk());
        as(otherPassenger, get(RIDES + "/" + ride)).andExpect(status().isNotFound());

        for (String secret : List.of(PICKUP_LABEL, DROPOFF_LABEL, REASON, PHONE, CUSTOMER_NAME, "700000005")) {
            assertThat(output.getAll()).as("journaux").doesNotContain(secret);
        }
    }

    // ---------------------------------------------------------------- outils

    private static List<String> ids(String page) {
        return JsonPath.read(page, "$.items[*].id");
    }

    private ResultActions as(UUID subject, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(
                HttpHeaders.AUTHORIZATION,
                TestTokens.tokenFor("PASSENGER").subject(subject.toString()).bearer()));
    }

    private static JsonNode problemOf(ResultActions actions) throws Exception {
        return JSON.readTree(actions.andReturn().getResponse().getContentAsString());
    }

    private static ResultActions expectProblem(ResultActions actions, int status, String code) throws Exception {
        return actions.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(status))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.type")
                        .value("https://fidju.sn/problems/"
                                + code.toLowerCase(Locale.ROOT).replace('_', '-')));
    }

    /** Course commandée depuis l'app par {@code owner}, avec ou sans chauffeur attribué. */
    private UUID insertAppRide(UUID owner, String status, String createdAt, boolean assigned) {
        return insertRide("APP", owner, status, createdAt, assigned, null);
    }

    /**
     * Course écrite directement : {@code APP} avec compte passager, {@code HELEE} ou {@code OPERATEUR} (client saisi,
     * estimation) sans compte passager.
     */
    private UUID insertRide(
            String origin, UUID owner, String status, String createdAt, boolean assigned, String customerPhone) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        boolean started = origin.equals("HELEE");
        // Une course annulée porte son annulation complète (rides_cancellation_ck) : écrite après coup, par un
        // opérateur et avec un motif fictif, que certains tests réécrivent.
        boolean cancelled = status.equals("ANNULEE");
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, passenger_id, driver_id, vehicle_id,"
                        + " shift_id, pickup_point, pickup_label, dropoff_point, dropoff_label, fare_id,"
                        + " announced_price_xof, discount_xof, amount_due_xof, payment_method, customer_phone,"
                        + " customer_name, customer_language, price_estimate_id, created_at, started_at)"
                        + " VALUES (?, ?, ?, 1, 1, ?, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, ?, 500, 0, 500, 'CASH', ?, ?, ?,"
                        + " ?, ?::timestamptz, ?::timestamptz)",
                id,
                origin,
                cancelled ? "RECHERCHE" : status,
                owner,
                assigned ? driver : null,
                assigned ? V1 : null,
                assigned ? shift : null,
                PICKUP_LABEL,
                DROPOFF_LABEL,
                fare,
                customerPhone,
                customerPhone == null ? null : CUSTOMER_NAME,
                customerPhone == null ? null : "fr",
                customerPhone == null ? null : UUID.randomUUID(),
                createdAt,
                started ? createdAt : null);
        if (cancelled) {
            jdbc.update(
                    "UPDATE fidju.rides SET status = 'ANNULEE', cancelled_at = created_at + interval '5 minutes',"
                            + " cancelled_by_user_id = ?, cancelled_by_role = 'OPERATOR', cancellation_reason = ?,"
                            + " cancelled_from_status = 'RECHERCHE' WHERE id = ?",
                    operator,
                    REASON,
                    id);
        }
        return id;
    }

    private void insertEvent(UUID ride, long sequence, String from, String to, UUID actor, String actorRole) {
        jdbc.update(
                "INSERT INTO fidju.ride_events (id, ride_id, sequence, from_status, to_status, actor_user_id,"
                        + " actor_role, occurred_at, recorded_at) VALUES (?, ?, ?, ?, ?, ?, ?, now(), now())",
                UUID.randomUUID(),
                ride,
                sequence,
                from,
                to,
                actor,
                actorRole);
    }
}
