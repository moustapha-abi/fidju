package sn.fidju.safety;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.notNullValue;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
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
import org.springframework.boot.test.autoconfigure.web.servlet.MockMvcPrint;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;
import sn.fidju.ride.RideQueries;
import sn.fidju.ride.RideQueries.RideParties;
import sn.fidju.ride.RideStatus;

/**
 * Déclenchement d'une alerte de sécurité ({@code triggerSafetyAlert}, L1-SAF-01, partie 1) de bout en bout dans le
 * cœur : jetons signés localement et contrôles réels de la sécurité, contrôleur, idempotence, service, module Suivi et
 * vraie base PostgreSQL avec PostGIS (Testcontainers). Les courses sont écrites directement en base pour fixer leur
 * statut, leur chauffeur et leur véhicule.
 *
 * <p>Les courses n'ont pas encore de colonne de compte passager (L1-RID-01 : le module Courses ne l'expose pas, la
 * lecture {@code findParties} rend donc toujours un passager nul) : le passager est simulé en remplaçant la réponse de
 * {@code RideQueries.findParties} ({@link MockitoSpyBean}), le reste de la chaîne est réel.
 *
 * <p><strong>Données de test fictives</strong> : points arbitraires autour du point 0, 0, identifiants aléatoires,
 * numéro de test.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class SafetyAlertApiIntegrationTests {

    private static final String SAFETY = "/api/v1/safety/alerts";
    private static final String ALERTS = "/api/v1/alerts";
    private static final String KEY = "Idempotency-Key";

    private static final UUID V1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000005e1");
    private static final UUID V2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000005e2");
    private static final UUID T1 = UUID.fromString("0190d0a0-0000-7000-8000-0000000005f1");
    private static final UUID T2 = UUID.fromString("0190d0a0-0000-7000-8000-0000000005f2");

    private static final double LAT = 0.4848484848;
    private static final double LNG = 0.5959595959;
    private static final String PHONE = "+221700000007";

    private static final Set<String> ALL_ROLES =
            Set.of("PASSENGER", "DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN", "TABLET");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoSpyBean
    private RideQueries rideQueries;

    private UUID driver;
    private UUID shift;

    @BeforeEach
    void aVehicleAndADriverOnShift() {
        clean();
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
        TestDatabase.owner().update("DELETE FROM fidju.cash_handover_validations");
        jdbc.update("DELETE FROM fidju.cash_handovers");
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.maintenance_plans");
        jdbc.update("DELETE FROM fidju.tablets");
        TestDatabase.owner().update("DELETE FROM fidju.odometer_readings");
        jdbc.update("DELETE FROM fidju.vehicles");
        insertVehicle(V1, "ZG-701");
        insertVehicle(V2, "ZG-702");
        TestTablets.insert(jdbc, T1, V1);
        TestTablets.insert(jdbc, T2, V2);
        TestTablets.ensureRoleTablet(jdbc);
        driver = UUID.randomUUID();
        shift = insertOpenShift(driver, V1);
        insertDriverAccount(driver);
    }

    @AfterEach
    void leaveNothing() {
        clean();
        jdbc.update("DELETE FROM fidju.shifts");
        jdbc.update("DELETE FROM fidju.users WHERE phone_number = '+221770005678'");
    }

    private void clean() {
        jdbc.update("DELETE FROM fidju.alerts");
        jdbc.update("DELETE FROM fidju.ride_events");
        jdbc.update("DELETE FROM fidju.rides");
        jdbc.update("DELETE FROM fidju.safety_idempotent_requests");
        TestDatabase.owner().update("DELETE FROM fidju.safety_escalation_settings");
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat)

    static Stream<String> allRoles() {
        return ALL_ROLES.stream().sorted();
    }

    @Test
    void theRouteRequiresAToken() throws Exception {
        UUID ride = insertRide("EN_COURSE", driver, V1, shift);

        mvc.perform(post(SAFETY)
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(ride)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
        assertThat(alertCount()).isZero();
    }

    /** triggerSafetyAlert : PASSENGER, DRIVER ; les rôles du back-office et la tablette sont refusés (403). */
    @ParameterizedTest(name = "triggerSafetyAlert en {0}")
    @MethodSource("allRoles")
    void triggerSafetyAlertAcceptsExactlyTheRolesOfTheContract(String role) throws Exception {
        UUID ride = insertRide("EN_COURSE", driver, V1, shift);
        UUID subject = role.equals("DRIVER") ? driver : UUID.randomUUID();
        if (role.equals("PASSENGER")) {
            passengerOf(ride, subject, "EN_COURSE");
        }

        var response = trigger(subject, role, UUID.randomUUID(), body(ride)).andReturn().getResponse();

        switch (role) {
            case "DRIVER", "PASSENGER" -> assertThat(response.getStatus()).as(role).isEqualTo(201);
            default -> {
                assertThat(response.getStatus()).as(role).isEqualTo(403);
                assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
                assertThat(alertCount()).isZero();
            }
        }
    }

    // ---------------------------------------------------------------- déclenchement

    @ParameterizedTest
    @ValueSource(strings = {"ACCEPTEE", "SUR_PLACE", "EN_COURSE"})
    void theAssignedDriverRaisesTheAlertInEachActiveState(String status) throws Exception {
        UUID ride = insertRide(status, driver, V1, shift);

        String response = trigger(driver, "DRIVER", UUID.randomUUID(), body(ride, LAT, LNG))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("SAFETY"))
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.rideId").value(ride.toString()))
                .andExpect(jsonPath("$.vehicle.id").value(V1.toString()))
                .andExpect(jsonPath("$.createdAt").value(notNullValue()))
                .andExpect(jsonPath("$.raisedBy.userId").value(driver.toString()))
                .andExpect(jsonPath("$.driver.id").value(driver.toString()))
                .andExpect(jsonPath("$.driver.firstName").value("Prénomfictif"))
                .andExpect(jsonPath("$.driver.lastName").doesNotExist())
                .andExpect(jsonPath("$.passenger").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.raisedBy.role").value("DRIVER"))
                .andExpect(jsonPath("$.position.lat").value(LAT))
                .andExpect(jsonPath("$.position.lng").value(LNG))
                .andReturn().getResponse().getContentAsString();

        UUID id = UUID.fromString(JsonPath.read(response, "$.id"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.alerts WHERE id = ? AND type = 'SAFETY'",
                        Integer.class, id))
                .isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ACCEPTEE", "SUR_PLACE", "EN_COURSE"})
    void thePassengerOfTheRideRaisesTheAlertInEachActiveState(String status) throws Exception {
        UUID ride = insertRide(status, driver, V1, shift);
        UUID passenger = UUID.randomUUID();
        passengerOf(ride, passenger, status);

        trigger(passenger, "PASSENGER", UUID.randomUUID(), body(ride))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("SAFETY"))
                .andExpect(jsonPath("$.raisedBy.userId").value(passenger.toString()))
                .andExpect(jsonPath("$.raisedBy.role").value("PASSENGER"))
                .andExpect(jsonPath("$.passenger.id").value(passenger.toString()))
                .andExpect(jsonPath("$.vehicle.id").value(V1.toString()))
                .andExpect(jsonPath("$.passenger.phoneNumber").doesNotExist());
        assertThat(alertCount()).isEqualTo(1);
    }

    /**
     * Vraie course d'origine APP ({@code rides.passenger_id}, L1-RID-01), sans lecture des parties remplacée : le
     * passager A déclenche l'alerte sur sa course {@code ACCEPTEE} (201), le passager B reçoit 404 ; aucune réponse ne
     * porte de numéro de client.
     */
    @Test
    void thePassengerOfARealAppRideRaisesTheAlertAndAnotherPassengerIsNotFound() throws Exception {
        UUID passengerA = UUID.randomUUID();
        UUID ride = insertAppRide("ACCEPTEE", passengerA);

        String created = trigger(passengerA, "PASSENGER", UUID.randomUUID(), body(ride))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("SAFETY"))
                .andExpect(jsonPath("$.raisedBy.userId").value(passengerA.toString()))
                .andExpect(jsonPath("$.raisedBy.role").value("PASSENGER"))
                .andExpect(jsonPath("$.passenger.id").value(passengerA.toString()))
                .andReturn().getResponse().getContentAsString();
        assertThat(alertCount()).isEqualTo(1);

        String refused = trigger(UUID.randomUUID(), "PASSENGER", UUID.randomUUID(), body(ride))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"))
                .andReturn().getResponse().getContentAsString();
        assertThat(alertCount()).isEqualTo(1);

        for (String response : new String[] {created, refused}) {
            assertThat(response).doesNotContain("+221").doesNotContain(PHONE).doesNotContain("\"phoneNumber\":\"");
        }
    }

    /**
     * ADR 0069, décision 3 : l'alerte rendue au chauffeur, à la création comme au rejeu, ne porte pas l'identifiant du
     * compte du passager ; le passager de la même course reçoit le sien.
     */
    @Test
    void theAlertRaisedByTheDriverNeverCarriesThePassengerAccountEvenOnReplay() throws Exception {
        UUID passengerA = UUID.randomUUID();
        UUID ride = insertAppRide("ACCEPTEE", passengerA);
        UUID key = UUID.randomUUID();

        String created = trigger(driver, "DRIVER", key, body(ride))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.raisedBy.userId").value(driver.toString()))
                .andExpect(jsonPath("$.raisedBy.role").value("DRIVER"))
                .andExpect(jsonPath("$.passenger.id").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        assertThat(created).doesNotContain(passengerA.toString());

        // Réponse mémorisée avant le contrat 3.15.0 : elle portait l'identifiant. Le masquage est fait à la restitution.
        jdbc.update(
                "UPDATE fidju.safety_idempotent_requests SET response_body = jsonb_set(response_body::jsonb,"
                        + " '{passenger}', jsonb_build_object('id', ?::text))::text WHERE idempotency_key = ?",
                passengerA.toString(),
                key);
        String replay = trigger(driver, "DRIVER", key, body(ride))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.passenger.id").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        assertThat(replay).doesNotContain(passengerA.toString());

        trigger(passengerA, "PASSENGER", UUID.randomUUID(), body(ride))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.passenger.id").value(passengerA.toString()))
                .andExpect(jsonPath("$.raisedBy.userId").value(passengerA.toString()));
    }

    // ---------------------------------------------------------------- refus

    @ParameterizedTest
    @ValueSource(strings = {"DEMANDEE", "RECHERCHE", "DISPATCH_OPERATEUR", "TERMINEE", "ANNULEE"})
    void aRideOutsideTheThreeActiveStatesIsRefusedWithRideNotActive(String status) throws Exception {
        UUID ride = UUID.randomUUID();
        doReturn(Optional.of(new RideParties(ride, RideStatus.valueOf(status), null, driver, V1, shift)))
                .when(rideQueries)
                .findParties(ride);

        expectProblem(trigger(driver, "DRIVER", UUID.randomUUID(), body(ride)), 409, "RIDE_NOT_ACTIVE");
        assertThat(alertCount()).isZero();
    }

    @Test
    void anUnknownRideIsNotFound() throws Exception {
        expectProblem(trigger(driver, "DRIVER", UUID.randomUUID(), body(UUID.randomUUID())), 404, "RESOURCE_NOT_FOUND");
        expectProblem(trigger(UUID.randomUUID(), "PASSENGER", UUID.randomUUID(), body(UUID.randomUUID())), 404,
                "RESOURCE_NOT_FOUND");
        assertThat(alertCount()).isZero();
    }

    @Test
    void anotherDriverAnotherPassengerAndAnotherTabletAreNotFound() throws Exception {
        UUID ride = insertRide("EN_COURSE", driver, V1, shift);
        UUID otherDriver = UUID.randomUUID();
        insertOpenShift(otherDriver, V2);
        passengerOf(ride, UUID.randomUUID(), "EN_COURSE");

        // Un autre chauffeur, depuis la tablette de son propre véhicule.
        expectProblem(trigger(otherDriver, "DRIVER", UUID.randomUUID(), body(ride)), 404, "RESOURCE_NOT_FOUND");
        // Un autre passager.
        expectProblem(trigger(UUID.randomUUID(), "PASSENGER", UUID.randomUUID(), body(ride)), 404,
                "RESOURCE_NOT_FOUND");
        assertThat(alertCount()).isZero();
    }

    @Test
    void theAssignedDriverOnTheTabletOfAnotherVehicleIsNotFound() throws Exception {
        UUID ride = insertRide("EN_COURSE", driver, V1, shift);

        expectProblem(
                mvc.perform(post(SAFETY)
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.driverOn(T2).subject(driver.toString()).bearer())
                        .header(KEY, UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(ride))),
                404,
                "RESOURCE_NOT_FOUND");
        assertThat(alertCount()).isZero();
    }

    @Test
    void theIdempotencyKeyIsRequired() throws Exception {
        UUID ride = insertRide("EN_COURSE", driver, V1, shift);

        expectProblem(
                mvc.perform(post(SAFETY)
                        .header(HttpHeaders.AUTHORIZATION, bearer(driver, "DRIVER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(ride))),
                400,
                "IDEMPOTENCY_KEY_MISSING");
        assertThat(alertCount()).isZero();
    }

    @Test
    void anInvalidBodyIsRefusedBeforeAnythingIsStored() throws Exception {
        expectProblem(trigger(driver, "DRIVER", UUID.randomUUID(), "{}"), 400, "VALIDATION_ERROR");
        UUID ride = insertRide("EN_COURSE", driver, V1, shift);
        expectProblem(trigger(driver, "DRIVER", UUID.randomUUID(), body(ride, 95.5, LNG)), 400, "VALIDATION_ERROR");
        assertThat(alertCount()).isZero();
        assertThat(storedResponses()).isZero();
    }

    // ---------------------------------------------------------------- idempotence

    @Test
    void replayingTheSameRequestReturnsTheSameAlertWithoutDuplicate() throws Exception {
        UUID ride = insertRide("EN_COURSE", driver, V1, shift);
        UUID key = UUID.randomUUID();

        String first = trigger(driver, "DRIVER", key, body(ride, LAT, LNG))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String second = trigger(driver, "DRIVER", key, body(ride, LAT, LNG))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat((String) JsonPath.read(second, "$.id")).isEqualTo(JsonPath.read(first, "$.id"));
        assertThat(alertCount()).isEqualTo(1);
        assertThat(storedResponses()).isEqualTo(1);
    }

    @Test
    void theSameKeyWithAnotherBodyIsRefused() throws Exception {
        UUID ride = insertRide("EN_COURSE", driver, V1, shift);
        UUID key = UUID.randomUUID();

        trigger(driver, "DRIVER", key, body(ride, LAT, LNG)).andExpect(status().isCreated());
        expectProblem(trigger(driver, "DRIVER", key, body(ride)), 422, "IDEMPOTENCY_KEY_REUSED");

        assertThat(alertCount()).isEqualTo(1);
    }

    @Test
    void aMemorisedResponseIsPurgedAfterItsRetention() throws Exception {
        UUID ride = insertRide("EN_COURSE", driver, V1, shift);
        trigger(driver, "DRIVER", UUID.randomUUID(), body(ride)).andExpect(status().isCreated());
        jdbc.update("UPDATE fidju.safety_idempotent_requests SET created_at = now() - interval '31 days'");

        assertThat(jdbc.update(
                        "DELETE FROM fidju.safety_idempotent_requests WHERE created_at < now() - interval '30 days'"))
                .isEqualTo(1);
        assertThat(storedResponses()).isZero();
    }

    // ---------------------------------------------------------------- lecture et accusé de réception

    @Test
    void theAlertIsListedReadAndAcknowledgedByTheBackOffice() throws Exception {
        UUID ride = insertRide("EN_COURSE", driver, V1, shift);
        String created = trigger(driver, "DRIVER", UUID.randomUUID(), body(ride, LAT, LNG))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(created, "$.id");

        mvc.perform(get(ALERTS).param("type", "SAFETY").header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "OPERATOR")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(id))
                .andExpect(jsonPath("$.items[0].type").value("SAFETY"));
        mvc.perform(get(ALERTS + "/" + id).header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "SUPPORT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.rideId").value(ride.toString()))
                .andExpect(jsonPath("$.raisedBy.role").value("DRIVER"));

        mvc.perform(post(ALERTS + "/" + id + "/acknowledge")
                        .header(HttpHeaders.AUTHORIZATION, bearer(UUID.randomUUID(), "OPERATOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACKNOWLEDGED"))
                .andExpect(jsonPath("$.type").value("SAFETY"));
        assertThat(jdbc.queryForObject("SELECT status FROM fidju.alerts WHERE id = ?::uuid", String.class, id))
                .isEqualTo("ACKNOWLEDGED");
    }

    // ---------------------------------------------------------------- base de données

    @Test
    void theSchemaRefusesASafetyAlertWithoutRideOrRaiser() {
        UUID ride = insertRide("EN_COURSE", driver, V1, shift);

        org.junit.jupiter.api.Assertions.assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                () -> jdbc.update(
                        "INSERT INTO fidju.alerts (id, type, status, created_at, ride_id) VALUES (?, 'SAFETY', 'OPEN',"
                                + " now(), ?)",
                        UUID.randomUUID(),
                        ride));
        org.junit.jupiter.api.Assertions.assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                () -> jdbc.update(
                        "INSERT INTO fidju.alerts (id, type, status, created_at, ride_id, raised_by_id, raised_by_role)"
                                + " VALUES (?, 'SAFETY', 'OPEN', now(), ?, ?, 'OPERATOR')",
                        UUID.randomUUID(),
                        ride,
                        UUID.randomUUID()));
    }

    // ---------------------------------------------------------------- journaux

    @Test
    void theLogsCarryNeitherPositionNorNumber(CapturedOutput output) throws Exception {
        UUID ride = insertRide("EN_COURSE", driver, V1, shift);

        trigger(driver, "DRIVER", UUID.randomUUID(), body(ride, LAT, LNG)).andExpect(status().isCreated());

        assertThat(output.getAll()).doesNotContain("4848484", "5959595", PHONE);
    }

    // ---------------------------------------------------------------- échéance d'escalade (partie 2b-2a)

    /** Paramètres saisis : échéance = heure de création de l'alerte + délai en vigueur, une ligne, aucun numéro stocké. */
    @Test
    void theDeadlineIsTheCreationTimePlusTheTimeoutInForce() throws Exception {
        settingsInForce(90);
        UUID ride = insertRide("EN_COURSE", driver, V1, shift);

        String response = trigger(driver, "DRIVER", UUID.randomUUID(), body(ride, LAT, LNG))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        UUID alert = UUID.fromString(JsonPath.read(response, "$.id"));
        assertThat(deadlineRows()).isEqualTo(1);
        assertThat(secondsBetweenCreationAndDeadline(alert)).isEqualTo(90L);
        // Aucun numéro ni aucune position dans la table de l'échéance.
        assertThat(jdbc.queryForList(
                                "SELECT column_name FROM information_schema.columns"
                                        + " WHERE table_schema = 'fidju' AND table_name = 'safety_alert_escalations'"
                                        + " ORDER BY column_name",
                                String.class))
                .containsExactly("alert_id", "escalation_due_at");
    }

    @Test
    void withoutSettingsTheAlertHasNoDeadlineAndTheAnswerIsTheSame() throws Exception {
        UUID ride = insertRide("EN_COURSE", driver, V1, shift);

        trigger(driver, "DRIVER", UUID.randomUUID(), body(ride, LAT, LNG))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.type").value("SAFETY"))
                .andExpect(jsonPath("$.status").value("OPEN"));

        assertThat(alertCount()).isEqualTo(1);
        assertThat(deadlineRows()).isZero();
    }

    /** La réponse de l'API ne porte aucun champ d'échéance : avec ou sans paramètres, les mêmes champs. */
    @Test
    void theAnswerIsTheSameWithAndWithoutSettingsAndExposesNoDeadline() throws Exception {
        UUID ride = insertRide("EN_COURSE", driver, V1, shift);
        String without = trigger(driver, "DRIVER", UUID.randomUUID(), body(ride, LAT, LNG))
                .andReturn().getResponse().getContentAsString();
        clean();
        settingsInForce(90);
        ride = insertRide("EN_COURSE", driver, V1, shift);
        String with = trigger(driver, "DRIVER", UUID.randomUUID(), body(ride, LAT, LNG))
                .andReturn().getResponse().getContentAsString();

        Set<String> fieldsWithout = new java.util.HashSet<>();
        new com.fasterxml.jackson.databind.ObjectMapper().readTree(without).fieldNames().forEachRemaining(fieldsWithout::add);
        Set<String> fieldsWith = new java.util.HashSet<>();
        new com.fasterxml.jackson.databind.ObjectMapper().readTree(with).fieldNames().forEachRemaining(fieldsWith::add);
        assertThat(fieldsWith).isEqualTo(fieldsWithout);
        assertThat(with).doesNotContainIgnoringCase("escalation").doesNotContainIgnoringCase("deadline");
    }

    @Test
    void aLaterChangeOfTheTimeoutDoesNotMoveTheDeadline() throws Exception {
        settingsInForce(90);
        UUID ride = insertRide("EN_COURSE", driver, V1, shift);
        UUID alert = UUID.fromString(JsonPath.read(
                trigger(driver, "DRIVER", UUID.randomUUID(), body(ride, LAT, LNG))
                        .andReturn().getResponse().getContentAsString(),
                "$.id"));

        settingsInForce(600);

        assertThat(secondsBetweenCreationAndDeadline(alert)).isEqualTo(90L);
        // Une alerte créée ensuite (sur la même course : un chauffeur n'a qu'une course active) prend le nouveau délai.
        UUID second = UUID.fromString(JsonPath.read(
                trigger(driver, "DRIVER", UUID.randomUUID(), body(ride, LAT, LNG))
                        .andReturn().getResponse().getContentAsString(),
                "$.id"));
        assertThat(secondsBetweenCreationAndDeadline(second)).isEqualTo(600L);
        assertThat(secondsBetweenCreationAndDeadline(alert)).isEqualTo(90L);
    }

    @Test
    void theFirstEntryAfterAnAlertWithoutDeadlineGivesItNone() throws Exception {
        UUID ride = insertRide("EN_COURSE", driver, V1, shift);
        trigger(driver, "DRIVER", UUID.randomUUID(), body(ride, LAT, LNG)).andExpect(status().isCreated());

        settingsInForce(90);

        assertThat(alertCount()).isEqualTo(1);
        assertThat(deadlineRows()).isZero();
    }

    @Test
    void replayingTheSameRequestWritesTheDeadlineOnce() throws Exception {
        settingsInForce(90);
        UUID ride = insertRide("EN_COURSE", driver, V1, shift);
        UUID key = UUID.randomUUID();

        String first = trigger(driver, "DRIVER", key, body(ride, LAT, LNG))
                .andReturn().getResponse().getContentAsString();
        // Le délai change entre l'original et le rejeu : le rejeu ne réécrit rien.
        settingsInForce(600);
        String second = trigger(driver, "DRIVER", key, body(ride, LAT, LNG))
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andReturn().getResponse().getContentAsString();

        assertThat(second).isEqualTo(first);
        assertThat(alertCount()).isEqualTo(1);
        assertThat(deadlineRows()).isEqualTo(1);
        assertThat(secondsBetweenCreationAndDeadline(UUID.fromString(JsonPath.read(first, "$.id"))))
                .isEqualTo(90L);
    }

    @Test
    void aRefusedTriggerWritesNoDeadline() throws Exception {
        settingsInForce(90);
        // Course terminée vue par le chauffeur attribué (comme le test des états non actifs) : 409, pas 404.
        UUID ride = UUID.randomUUID();
        doReturn(Optional.of(new RideParties(ride, RideStatus.TERMINEE, null, driver, V1, shift)))
                .when(rideQueries)
                .findParties(ride);

        expectProblem(trigger(driver, "DRIVER", UUID.randomUUID(), body(ride)), 409, "RIDE_NOT_ACTIVE");

        assertThat(alertCount()).isZero();
        assertThat(deadlineRows()).isZero();
    }

    @Test
    void theDeadlineDisappearsWithItsAlert() throws Exception {
        settingsInForce(90);
        UUID ride = insertRide("EN_COURSE", driver, V1, shift);
        trigger(driver, "DRIVER", UUID.randomUUID(), body(ride)).andExpect(status().isCreated());
        assertThat(deadlineRows()).isEqualTo(1);

        jdbc.update("DELETE FROM fidju.alerts");

        assertThat(deadlineRows()).isZero();
    }

    /** {@code fidju_app} : SELECT et INSERT seuls sur l'échéance ; la cascade depuis les alertes reste possible. */
    @Test
    void theAppRoleCanOnlyReadAndInsertTheDeadline() {
        for (String kept : new String[] {"SELECT", "INSERT"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.safety_alert_escalations', ?)", Boolean.class, kept))
                    .as(kept)
                    .isTrue();
        }
        for (String revoked : new String[] {"UPDATE", "DELETE", "TRUNCATE"}) {
            assertThat(jdbc.queryForObject(
                            "SELECT has_table_privilege('fidju.safety_alert_escalations', ?)", Boolean.class, revoked))
                    .as(revoked)
                    .isFalse();
        }
    }

    private void settingsInForce(int timeoutSeconds) {
        TestDatabase.owner().update("DELETE FROM fidju.safety_escalation_settings");
        TestDatabase.owner()
                .update("INSERT INTO fidju.safety_escalation_settings (id, acknowledgement_timeout_seconds,"
                        + " escalation_phone_numbers, updated_by_user_id, updated_at)"
                        + " VALUES (1, ?, ARRAY['+221770000001'], ?, now())",
                        timeoutSeconds,
                        UUID.randomUUID());
    }

    private int deadlineRows() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.safety_alert_escalations", Integer.class);
    }

    /** Écart exact, en secondes, entre {@code alerts.created_at} et l'échéance. */
    private long secondsBetweenCreationAndDeadline(UUID alert) {
        return jdbc.queryForObject(
                "SELECT EXTRACT(EPOCH FROM (e.escalation_due_at - a.created_at))::bigint"
                        + " FROM fidju.safety_alert_escalations e JOIN fidju.alerts a ON a.id = e.alert_id"
                        + " WHERE e.alert_id = ?",
                Long.class,
                alert);
    }

    // ---------------------------------------------------------------- outils

    private static String body(UUID ride) {
        return "{\"rideId\":\"" + ride + "\"}";
    }

    private static String body(UUID ride, double lat, double lng) {
        return "{\"rideId\":\"" + ride + "\",\"position\":{\"lat\":" + lat + ",\"lng\":" + lng + "}}";
    }

    private ResultActions trigger(UUID subject, String role, UUID key, String body) throws Exception {
        return as(subject, role, post(SAFETY)
                .header(KEY, key.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions as(UUID subject, String role, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(subject, role)));
    }

    /** Jeton du rôle ; un chauffeur appelle depuis la tablette du véhicule de son service. */
    private String bearer(UUID subject, String role) {
        TestTokens.Builder token = role.equals("DRIVER")
                ? TestTokens.driverOn(tabletOfDriver(subject))
                : TestTokens.tokenFor(role);
        return token.subject(subject.toString()).bearer();
    }

    private UUID tabletOfDriver(UUID who) {
        List<UUID> vehicles = jdbc.query(
                "SELECT vehicle_id FROM fidju.shifts WHERE driver_id = ? ORDER BY started_at DESC",
                (row, index) -> row.getObject(1, UUID.class),
                who);
        return !vehicles.isEmpty() && V2.equals(vehicles.get(0)) ? T2 : T1;
    }

    /** La course a ce passager : la lecture des parties de la course est remplacée, le reste de la chaîne est réel. */
    private void passengerOf(UUID ride, UUID passenger, String status) {
        doReturn(Optional.of(new RideParties(ride, RideStatus.valueOf(status), passenger, driver, V1, shift)))
                .when(rideQueries)
                .findParties(ride);
    }

    private static ResultActions expectProblem(ResultActions actions, int status, String code) throws Exception {
        return actions.andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value(code))
                .andExpect(jsonPath("$.type").value(
                        "https://fidju.sn/problems/" + code.toLowerCase(Locale.ROOT).replace('_', '-')))
                .andExpect(jsonPath("$.detail").value(notNullValue()));
    }

    private int alertCount() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.alerts", Integer.class);
    }

    private int storedResponses() {
        return jdbc.queryForObject("SELECT count(*) FROM fidju.safety_idempotent_requests", Integer.class);
    }

    private void insertDriverAccount(UUID id) {
        jdbc.update("DELETE FROM fidju.users WHERE phone_number = '+221770005678'");
        jdbc.update(
                "INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, '+221770005678', 'Prénomfictif', 'Nomfictif', ARRAY['DRIVER']::varchar(20)[],"
                        + " true, now(), ?, now(), ?)",
                id,
                id,
                id);
    }

    private void insertVehicle(UUID id, String plate) {
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, model, seat_capacity, odometer_km, status, created_at)"
                        + " VALUES (?, ?, 'Modèle fictif', 3, 1000, 'ACTIVE', now())",
                id,
                plate);
    }

    private UUID insertOpenShift(UUID who, UUID vehicle) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km)"
                        + " VALUES (?, ?, ?, 'OPEN', '2026-10-31T06:00:00Z', 1000)",
                id,
                who,
                vehicle);
        return id;
    }

    /** Course opérateur écrite directement ; chauffeur, véhicule et service seulement pour les états actifs. */
    /** Course d'origine {@code APP} du passager, attribuée au chauffeur du test, sans client saisi. */
    private UUID insertAppRide(String status, UUID passenger) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, price_estimate_id, passenger_id, created_at)"
                        + " VALUES (?, 'APP', ?, 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', ?, ?,"
                        + " now())",
                id,
                status,
                driver,
                V1,
                shift,
                fare,
                UUID.randomUUID(),
                passenger);
        return id;
    }

    private UUID insertRide(String status, UUID rideDriver, UUID vehicle, UUID rideShift) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        boolean assigned = rideDriver != null
                && (status.equals("ACCEPTEE") || status.equals("SUR_PLACE") || status.equals("EN_COURSE"));
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, customer_phone, customer_name, customer_language, price_estimate_id,"
                        + " created_at, started_at) VALUES (?, 'OPERATEUR', ?, 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', ?,"
                        + " 'Client Fictif', 'fr', ?, now(), CASE WHEN ? THEN now() END)",
                id,
                status,
                assigned ? rideDriver : null,
                assigned ? vehicle : null,
                assigned ? rideShift : null,
                fare,
                PHONE,
                UUID.randomUUID(),
                status.equals("EN_COURSE"));
        return id;
    }
}
