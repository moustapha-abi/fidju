package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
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
 * {@code listDrivers} (L1-DSP-02, partie 2a) de bout en bout dans le cœur : jetons signés localement et contrôles réels
 * de la sécurité (filtre puis {@code @PreAuthorize}), contrôleur, service, annuaire du module Comptes, services ouverts,
 * courses actives lues par la SPI {@link DriverRideActivity} (module {@code ride}), module Flotte, et vraie base
 * PostgreSQL avec PostGIS (Testcontainers). Journaux en {@code DEBUG} pour le cœur et Spring MVC, qui écrit alors le
 * corps de réponse par son {@code toString()}. Ces niveaux sont posés par {@link LoggingSystem} avant chaque test et
 * remis à leur valeur héritée après, et non par les propriétés du contexte : le système de journalisation est global, et
 * un niveau posé par propriété survivrait au contexte et fuirait vers les tests d'autres modules.
 *
 * <p>Chaque test part d'un annuaire vide et y écrit ses comptes ; ses véhicules, services et courses portent des
 * identifiants propres au test et sont supprimés à la fin. Les services d'autres chauffeurs laissés par d'autres tests
 * n'entrent pas dans la liste : seuls les comptes de l'annuaire y figurent.
 *
 * <p><strong>Données de test fictives</strong> : noms, numéros ({@code +22170000xxxx}) et matricules inventés, qui ne
 * désignent personne.
 */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER
})
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class DriverListApiIntegrationTests {

    private static final String DRIVERS = "/api/v1/drivers";

    private static final List<String> DEBUG_LOGGERS = List.of("sn.fidju", "org.springframework.web");

    private static final List<String> ALL_ROLES =
            List.of("ADMIN", "DRIVER", "FLEET_MANAGER", "OPERATOR", "PASSENGER", "SUPPORT", "TABLET");
    private static final Set<String> ALLOWED = Set.of("OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN");

    /** Clés exactes d'un élément pour l'opérateur et le support : pas de {@code averageRating} (ADR 0033). */
    private static final Set<String> KEYS_WITHOUT_RATING = Set.of(
            "id", "firstName", "lastName", "phoneNumber", "employeeNumber", "availability", "currentShiftId",
            "currentVehicle", "enabled");

    /** Clés exactes d'un élément pour le gestionnaire de flotte et l'administrateur. */
    private static final Set<String> KEYS_WITH_RATING = Set.of(
            "id", "firstName", "lastName", "phoneNumber", "employeeNumber", "availability", "currentShiftId",
            "currentVehicle", "averageRating", "enabled");

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private LoggingSystem loggingSystem;

    private final List<UUID> rides = new ArrayList<>();
    private final List<UUID> shifts = new ArrayList<>();
    private final List<UUID> vehicles = new ArrayList<>();

    @BeforeEach
    void debugLogs() {
        DEBUG_LOGGERS.forEach(logger -> loggingSystem.setLogLevel(logger, LogLevel.DEBUG));
    }

    @AfterEach
    void restoreLogLevels() {
        DEBUG_LOGGERS.forEach(logger -> loggingSystem.setLogLevel(logger, null));
    }

    @BeforeEach
    void emptyDirectory() {
        emptyUsers();
        TestTablets.ensureRoleTablet(jdbc);
    }

    @AfterEach
    void removeTestRows() {
        for (UUID ride : rides) {
            jdbc.update("DELETE FROM fidju.ratings WHERE ride_id = ?", ride);
            jdbc.update("DELETE FROM fidju.ride_events WHERE ride_id = ?", ride);
            jdbc.update("DELETE FROM fidju.rides WHERE id = ?", ride);
        }
        for (UUID shift : shifts) {
            jdbc.update("DELETE FROM fidju.cash_handovers WHERE shift_id = ?", shift);
            jdbc.update("DELETE FROM fidju.shifts WHERE id = ?", shift);
        }
        for (UUID vehicle : vehicles) {
            TestDatabase.owner().update("DELETE FROM fidju.odometer_readings WHERE vehicle_id = ?", vehicle);
            jdbc.update("DELETE FROM fidju.vehicles WHERE id = ?", vehicle);
        }
        emptyUsers();
    }

    private void emptyUsers() {
        jdbc.update("DELETE FROM fidju.user_driver_profiles");
        jdbc.update("DELETE FROM fidju.users");
    }

    // ---------------------------------------------------------------- rôles (x-roles du contrat)

    static Stream<String> allRoles() {
        return ALL_ROLES.stream();
    }

    @Test
    void aTokenIsRequired() throws Exception {
        mvc.perform(get(DRIVERS))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @ParameterizedTest(name = "listDrivers en {0}")
    @MethodSource("allRoles")
    void onlyTheRolesOfTheContractListTheDrivers(String role) throws Exception {
        insertDriver("Fictif", "Chauffeur", "+221700001001", "MAT-T001", true);

        var response = asRole(role, get(DRIVERS)).andReturn().getResponse();

        if (ALLOWED.contains(role)) {
            assertThat(response.getStatus()).as(role).isEqualTo(200);
            assertThat((List<?>) JsonPath.read(response.getContentAsString(), "$.items")).hasSize(1);
        } else {
            assertThat(response.getStatus()).as(role).isEqualTo(403);
            assertThat((String) JsonPath.read(response.getContentAsString(), "$.code")).isEqualTo("FORBIDDEN");
        }
    }

    /**
     * Refus au filtre, avant toute lecture des paramètres : un paramètre invalide ne donne pas {@code 400} aux rôles
     * refusés, et aucune autre méthode n'ouvre le chemin.
     */
    @ParameterizedTest(name = "refus au filtre en {0}")
    @ValueSource(strings = {"DRIVER", "TABLET", "PASSENGER"})
    void refusedRolesAreStoppedBeforeTheParametersAreRead(String role) throws Exception {
        asRole(role, get(DRIVERS).param("limit", "0").param("availability", "INCONNU").param("cursor", "%%%"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        asRole(role, post(DRIVERS)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    // ---------------------------------------------------------------- contenu, tri et pagination

    @Test
    void driversAreSortedByLastNameThenFirstNameThenIdentifier() throws Exception {
        UUID lowId = UUID.fromString("00000000-0000-4000-8000-000000000001");
        UUID highId = UUID.fromString("ffffffff-ffff-4fff-bfff-ffffffffffff");
        UUID sagna = insertDriver("Lamine", "Sagna", "+221700001011", "MAT-T011", true);
        UUID badjiMoussa = insertDriver("Moussa", "Badji", "+221700001012", "MAT-T012", true);
        UUID badjiAwa = insertDriver("Awa", "badji", "+221700001013", "MAT-T013", true);
        UUID coly = insertDriver("Fatou", "Coly", "+221700001014", "MAT-T014", true);
        insertDriverWithId(highId, "Jean", "Diatta", "+221700001015", "MAT-T015", true);
        insertDriverWithId(lowId, "Jean", "Diatta", "+221700001016", "MAT-T016", true);

        asRole("OPERATOR", get(DRIVERS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(contains(
                        badjiAwa.toString(),
                        badjiMoussa.toString(),
                        coly.toString(),
                        lowId.toString(),
                        highId.toString(),
                        sagna.toString())))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    @Test
    void pagesFollowTheCursorWithoutGapNorRepeat() throws Exception {
        List<String> expected = new ArrayList<>();
        for (int i = 1; i <= 5; i++) {
            expected.add(insertDriver("Prenom", "Nom" + i, "+22170000102" + i, "MAT-P0" + i, true).toString());
        }

        String first = asRole("OPERATOR", get(DRIVERS).param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(contains(expected.get(0), expected.get(1))))
                .andExpect(jsonPath("$.nextCursor").value(notNullValue()))
                .andReturn().getResponse().getContentAsString();
        String cursor = JsonPath.read(first, "$.nextCursor");
        // Curseur opaque : ni nom ni prénom, seulement l'identifiant du dernier chauffeur de la page.
        String decoded = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
        assertThat(decoded).isEqualTo("d1:" + expected.get(1)).doesNotContain("Nom");

        String second = asRole("SUPPORT", get(DRIVERS).param("limit", "2").param("cursor", cursor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(contains(expected.get(2), expected.get(3))))
                .andReturn().getResponse().getContentAsString();
        String third = JsonPath.read(second, "$.nextCursor");
        asRole("ADMIN", get(DRIVERS).param("limit", "2").param("cursor", third))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(contains(expected.get(4))))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    @Test
    void theDefaultPageHoldsTwentyDrivers() throws Exception {
        for (int i = 10; i < 31; i++) {
            insertDriver("Prenom", "Page" + i, "+2217000020" + i, "MAT-D" + i, true);
        }
        asRole("OPERATOR", get(DRIVERS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(20))
                .andExpect(jsonPath("$.nextCursor").value(notNullValue()));
        asRole("OPERATOR", get(DRIVERS).param("limit", "100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(21))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    @ParameterizedTest(name = "limit={0}")
    @ValueSource(strings = {"0", "101", "-1", "abc"})
    void anInvalidLimitIsRefused(String limit) throws Exception {
        expectValidationError(asRole("OPERATOR", get(DRIVERS).param("limit", limit)), "limit");
    }

    @Test
    void anInvalidCursorIsRefused() throws Exception {
        String unknownDriver = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(("d1:" + UUID.randomUUID()).getBytes(StandardCharsets.UTF_8));
        String otherList = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(("s1:" + UUID.randomUUID() + ":2026-10-30T07:00:00Z").getBytes(StandardCharsets.UTF_8));
        for (String cursor : List.of("%%%", "bm9u", unknownDriver, otherList, "a".repeat(513))) {
            expectValidationError(asRole("OPERATOR", get(DRIVERS).param("cursor", cursor)), "cursor");
        }
    }

    /**
     * Un curseur forgé avec l'identifiant d'un compte qui n'est pas un compte chauffeur est refusé : la liste ne révèle
     * ni l'existence de ce compte, ni le rang de son nom (revue de conformité, constat 1).
     */
    @Test
    void aCursorForgedWithANonDriverAccountIsRefused() throws Exception {
        insertDriver("Prenom", "Aaa", "+221700001141", "MAT-T141", true);
        insertDriver("Prenom", "Zzz", "+221700001142", "MAT-T142", true);
        UUID passenger = insertUser("Fictif", "Mmm", "+221700001143", "PASSENGER");
        UUID operator = insertUser("Fictif", "Nnn", "+221700001144", "OPERATOR");
        // Rôle DRIVER sans profil chauffeur : absent de la liste, donc pas une position valide non plus.
        UUID driverWithoutProfile = insertUser("Fictif", "Ooo", "+221700001145", "DRIVER");

        for (UUID forged : List.of(passenger, operator, driverWithoutProfile)) {
            String cursor = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(("d1:" + forged).getBytes(StandardCharsets.UTF_8));
            for (String role : List.of("OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN")) {
                expectValidationError(asRole(role, get(DRIVERS).param("cursor", cursor)), "cursor");
            }
        }
    }

    @Test
    void anUnknownAvailabilityIsRefused() throws Exception {
        expectValidationError(asRole("OPERATOR", get(DRIVERS).param("availability", "BUSY")), "availability");
        expectValidationError(asRole("OPERATOR", get(DRIVERS).param("availability", "available")), "availability");
    }

    @Test
    void onlyDriverAccountsAreListed() throws Exception {
        UUID driver = insertDriver("Fictif", "Chauffeur", "+221700001031", "MAT-T031", true);
        insertUser("Fictif", "Operateur", "+221700001032", "OPERATOR");
        insertUser("Fictif", "Gestionnaire", "+221700001033", "FLEET_MANAGER");
        insertUser("Fictif", "Passager", "+221700001034", "PASSENGER");

        asRole("OPERATOR", get(DRIVERS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(contains(driver.toString())));
    }

    @Test
    void aDisabledDriverIsListedAsDisabled() throws Exception {
        UUID active = insertDriver("Actif", "Aaaa", "+221700001041", "MAT-T041", true);
        UUID disabled = insertDriver("Desactive", "Bbbb", "+221700001042", "MAT-T042", false);

        asRole("OPERATOR", get(DRIVERS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(contains(active.toString(), disabled.toString())))
                .andExpect(jsonPath("$.items[0].enabled").value(true))
                .andExpect(jsonPath("$.items[1].enabled").value(false));
    }

    @Test
    void anItemCarriesTheDirectoryFields() throws Exception {
        UUID driver = insertDriver("Awa", "Fictive", "+221700001051", "MAT-T051", true);

        asRole("OPERATOR", get(DRIVERS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(driver.toString()))
                .andExpect(jsonPath("$.items[0].firstName").value("Awa"))
                .andExpect(jsonPath("$.items[0].lastName").value("Fictive"))
                .andExpect(jsonPath("$.items[0].phoneNumber").value("+221700001051"))
                .andExpect(jsonPath("$.items[0].employeeNumber").value("MAT-T051"))
                .andExpect(jsonPath("$.items[0].enabled").value(true));
    }

    // ---------------------------------------------------------------- disponibilité

    @Test
    void availabilityFollowsTheOpenShiftAndTheActiveRide() throws Exception {
        UUID v1 = insertVehicle("ACTIVE", "F01");
        UUID v2 = insertVehicle("ACTIVE", null);
        UUID onRide = insertDriver("Aminata", "Aaa", "+221700001061", "MAT-T061", true);
        UUID available = insertDriver("Binta", "Bbb", "+221700001062", "MAT-T062", true);
        UUID offDuty = insertDriver("Cheikh", "Ccc", "+221700001063", "MAT-T063", true);
        UUID onRideShift = insertShift(onRide, v1, null);
        UUID availableShift = insertShift(available, v2, null);
        insertRide(onRide, v1, onRideShift, "ACCEPTEE");
        // Une course terminée ne rend pas le chauffeur occupé ; un service fermé ne le met pas en service.
        insertRide(available, v2, availableShift, "TERMINEE");
        insertShift(offDuty, v1, "2026-10-30T18:00:00Z");

        String plate1 = plateOf(v1);
        String plate2 = plateOf(v2);
        asRole("OPERATOR", get(DRIVERS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id")
                        .value(contains(onRide.toString(), available.toString(), offDuty.toString())))
                .andExpect(jsonPath("$.items[0].availability").value("ON_RIDE"))
                .andExpect(jsonPath("$.items[0].currentShiftId").value(onRideShift.toString()))
                .andExpect(jsonPath("$.items[0].currentVehicle.id").value(v1.toString()))
                .andExpect(jsonPath("$.items[0].currentVehicle.plateNumber").value(plate1))
                .andExpect(jsonPath("$.items[0].currentVehicle.fleetNumber").value("F01"))
                .andExpect(jsonPath("$.items[1].availability").value("AVAILABLE"))
                .andExpect(jsonPath("$.items[1].currentShiftId").value(availableShift.toString()))
                .andExpect(jsonPath("$.items[1].currentVehicle.id").value(v2.toString()))
                .andExpect(jsonPath("$.items[1].currentVehicle.plateNumber").value(plate2))
                .andExpect(jsonPath("$.items[1].currentVehicle.fleetNumber").value(nullValue()))
                .andExpect(jsonPath("$.items[2].availability").value("OFF_DUTY"))
                .andExpect(jsonPath("$.items[2].currentShiftId").value(nullValue()))
                .andExpect(jsonPath("$.items[2].currentVehicle").value(nullValue()));

        // Les clés hors service sont écrites à null, pas omises.
        String body = asRole("OPERATOR", get(DRIVERS)).andReturn().getResponse().getContentAsString();
        Map<String, Object> off = JsonPath.read(body, "$.items[2]");
        assertThat(off).containsEntry("currentShiftId", null).containsEntry("currentVehicle", null);
    }

    @Test
    void everyActiveRideStatusPutsTheDriverOnRide() throws Exception {
        List<UUID> drivers = new ArrayList<>();
        int i = 0;
        for (String status : List.of("ACCEPTEE", "SUR_PLACE", "EN_COURSE")) {
            i++;
            UUID vehicle = insertVehicle("ACTIVE", null);
            UUID driver = insertDriver("Prenom", "Statut" + i, "+22170000107" + i, "MAT-S0" + i, true);
            insertRide(driver, vehicle, insertShift(driver, vehicle, null), status);
            drivers.add(driver);
        }
        asRole("FLEET_MANAGER", get(DRIVERS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].availability").value(contains("ON_RIDE", "ON_RIDE", "ON_RIDE")));
    }

    @Test
    void theAvailabilityFilterKeepsTheSortAndThePagination() throws Exception {
        UUID v1 = insertVehicle("ACTIVE", null);
        UUID v2 = insertVehicle("ACTIVE", null);
        UUID v3 = insertVehicle("ACTIVE", null);
        UUID busy = insertDriver("Prenom", "Aaa", "+221700001081", "MAT-T081", true);
        UUID free1 = insertDriver("Prenom", "Bbb", "+221700001082", "MAT-T082", true);
        UUID off1 = insertDriver("Prenom", "Ccc", "+221700001083", "MAT-T083", true);
        UUID free2 = insertDriver("Prenom", "Ddd", "+221700001084", "MAT-T084", true);
        UUID off2 = insertDriver("Prenom", "Eee", "+221700001085", "MAT-T085", false);
        insertRide(busy, v1, insertShift(busy, v1, null), "SUR_PLACE");
        insertShift(free1, v2, null);
        insertShift(free2, v3, null);

        asRole("OPERATOR", get(DRIVERS).param("availability", "ON_RIDE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(contains(busy.toString())));
        String firstAvailable = asRole("OPERATOR", get(DRIVERS).param("availability", "AVAILABLE").param("limit", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(contains(free1.toString())))
                .andReturn().getResponse().getContentAsString();
        asRole("OPERATOR", get(DRIVERS).param("availability", "AVAILABLE").param("limit", "1")
                        .param("cursor", (String) JsonPath.read(firstAvailable, "$.nextCursor")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(contains(free2.toString())))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
        asRole("OPERATOR", get(DRIVERS).param("availability", "OFF_DUTY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[*].id").value(contains(off1.toString(), off2.toString())))
                .andExpect(jsonPath("$.items[*].availability").value(contains("OFF_DUTY", "OFF_DUTY")));
    }

    @Test
    void aFilterWithNoMatchingDriverGivesAnEmptyPage() throws Exception {
        insertDriver("Prenom", "Seul", "+221700001091", "MAT-T091", true);
        asRole("OPERATOR", get(DRIVERS).param("availability", "ON_RIDE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").value(empty()))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
        asRole("OPERATOR", get(DRIVERS).param("availability", "AVAILABLE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items").value(empty()));
    }

    // ---------------------------------------------------------------- note moyenne (ADR 0033)

    @ParameterizedTest(name = "pas de note en {0}")
    @ValueSource(strings = {"OPERATOR", "SUPPORT"})
    void operatorAndSupportNeverReceiveTheRatingKey(String role) throws Exception {
        UUID vehicle = insertVehicle("ACTIVE", null);
        UUID inService = insertDriver("Prenom", "Aaa", "+221700001101", "MAT-T101", true);
        insertDriver("Prenom", "Bbb", "+221700001102", "MAT-T102", true);
        insertShift(inService, vehicle, null);

        String body = asRole(role, get(DRIVERS)).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        List<Map<String, Object>> items = JsonPath.read(body, "$.items");
        assertThat(items).hasSize(2);
        for (Map<String, Object> item : items) {
            assertThat(item.keySet()).as(role).containsExactlyInAnyOrderElementsOf(KEYS_WITHOUT_RATING);
        }
        assertThat(body).doesNotContain("averageRating").doesNotContain("Rating");
    }

    @ParameterizedTest(name = "note nulle en {0}")
    @ValueSource(strings = {"FLEET_MANAGER", "ADMIN"})
    void fleetManagerAndAdminReceiveANullRatingWhileNoRatingExists(String role) throws Exception {
        UUID vehicle = insertVehicle("ACTIVE", null);
        UUID inService = insertDriver("Prenom", "Aaa", "+221700001111", "MAT-T111", true);
        insertDriver("Prenom", "Bbb", "+221700001112", "MAT-T112", true);
        insertShift(inService, vehicle, null);

        String body = asRole(role, get(DRIVERS)).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        List<Map<String, Object>> items = JsonPath.read(body, "$.items");
        assertThat(items).hasSize(2);
        for (Map<String, Object> item : items) {
            assertThat(item.keySet()).as(role).containsExactlyInAnyOrderElementsOf(KEYS_WITH_RATING);
            assertThat(item).containsEntry("averageRating", null);
        }
    }

    // ---------------------------------------------------------------- note moyenne calculée (ADR 0033, L1-SAF-02)

    @ParameterizedTest(name = "note calculée en {0}")
    @ValueSource(strings = {"FLEET_MANAGER", "ADMIN"})
    void fleetManagerAndAdminReceiveTheRoundedAverageOverTheTwelveMonthsAndNullBelowTheThreshold(String role)
            throws Exception {
        UUID rideOfRatings = insertRide(null, null, null, "TERMINEE");
        // 20 notes de total 87 (4,35) : 4.4 ; 20 notes de total 93 (4,65) : 4.7 ; 8 notes de total 38 (4,75) : 4.8 ;
        // 5 notes de total 25 : 5.0 ; 4 notes : null.
        UUID a = insertDriver("Prenom", "Aaa", "+221700001201", "MAT-T201", true);
        UUID b = insertDriver("Prenom", "Bbb", "+221700001202", "MAT-T202", true);
        UUID c = insertDriver("Prenom", "Ccc", "+221700001203", "MAT-T203", true);
        UUID d = insertDriver("Prenom", "Ddd", "+221700001204", "MAT-T204", true);
        UUID e = insertDriver("Prenom", "Eee", "+221700001205", "MAT-T205", true);
        insertRatings(rideOfRatings, a, 20, 87, "1 day");
        insertRatings(rideOfRatings, b, 20, 93, "1 day");
        insertRatings(rideOfRatings, c, 8, 38, "1 day");
        insertRatings(rideOfRatings, d, 5, 25, "1 day");
        insertRatings(rideOfRatings, e, 4, 20, "1 day");

        String body = asRole(role, get(DRIVERS)).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();

        // Valeurs JSON exactes (nombre à une décimale), jamais 4.35 ni 5.
        List<Map<String, Object>> items = JsonPath.read(body, "$.items");
        assertThat(items).extracting(item -> item.get("lastName")).containsExactly("Aaa", "Bbb", "Ccc", "Ddd", "Eee");
        assertThat(body).contains("\"averageRating\":4.4", "\"averageRating\":4.7", "\"averageRating\":4.8",
                "\"averageRating\":5.0", "\"averageRating\":null");
        assertThat(((Number) items.get(0).get("averageRating")).doubleValue()).isEqualTo(4.4);
        assertThat(((Number) items.get(1).get("averageRating")).doubleValue()).isEqualTo(4.7);
        assertThat(((Number) items.get(2).get("averageRating")).doubleValue()).isEqualTo(4.8);
        assertThat(((Number) items.get(3).get("averageRating")).doubleValue()).isEqualTo(5.0);
        assertThat(items.get(4)).containsEntry("averageRating", null);
    }

    @Test
    void aRatingRecordedMoreThanTwelveMonthsAgoIsNotCountedAndAFirstOneJustInsideIs() throws Exception {
        UUID rideOfRatings = insertRide(null, null, null, "TERMINEE");
        UUID withOld = insertDriver("Prenom", "Aaa", "+221700001211", "MAT-T211", true);
        UUID withRecent = insertDriver("Prenom", "Bbb", "+221700001212", "MAT-T212", true);
        // Quatre notes récentes et une de 13 mois : seules quatre comptent, donc null.
        insertRatings(rideOfRatings, withOld, 4, 20, "1 day");
        insertRating(rideOfRatings, withOld, "PASSENGER", 5, "13 months");
        // Quatre notes récentes et une de 11 mois : cinq comptent.
        insertRatings(rideOfRatings, withRecent, 4, 20, "1 day");
        insertRating(rideOfRatings, withRecent, "PASSENGER", 5, "11 months");

        String body = asRole("FLEET_MANAGER", get(DRIVERS)).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();

        List<Map<String, Object>> items = JsonPath.read(body, "$.items");
        assertThat(items.get(0)).containsEntry("averageRating", null);
        assertThat(((Number) items.get(1).get("averageRating")).doubleValue()).isEqualTo(5.0);
    }

    @Test
    void theNotesAGivenByDriversNeverCountInADriversAverage() throws Exception {
        UUID rideOfRatings = insertRide(null, null, null, "TERMINEE");
        UUID target = insertDriver("Prenom", "Aaa", "+221700001221", "MAT-T221", true);
        insertRatings(rideOfRatings, target, 4, 20, "1 day");
        // Notes du côté chauffeur vers passager visant le même compte : jamais comptées.
        insertRating(rideOfRatings, target, "DRIVER", 1, "1 day");

        String body = asRole("ADMIN", get(DRIVERS)).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();

        List<Map<String, Object>> items = JsonPath.read(body, "$.items");
        assertThat(items.get(0)).containsEntry("averageRating", null);
    }

    @ParameterizedTest(name = "pas de note, même existante, en {0}")
    @ValueSource(strings = {"OPERATOR", "SUPPORT"})
    void operatorAndSupportDoNotReceiveTheRatingEvenWhenRatingsExist(String role) throws Exception {
        UUID rideOfRatings = insertRide(null, null, null, "TERMINEE");
        UUID rated = insertDriver("Prenom", "Aaa", "+221700001231", "MAT-T231", true);
        insertRatings(rideOfRatings, rated, 20, 87, "1 day");

        String body = asRole(role, get(DRIVERS)).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();

        List<Map<String, Object>> items = JsonPath.read(body, "$.items");
        assertThat(items).hasSize(1);
        assertThat(items.get(0).keySet()).containsExactlyInAnyOrderElementsOf(KEYS_WITHOUT_RATING);
        assertThat(body).doesNotContain("averageRating").doesNotContain("4.4");
    }

    @Test
    void aBackOfficeAccountWithBothRolesSeesTheRating() throws Exception {
        insertDriver("Prenom", "Aaa", "+221700001121", "MAT-T121", true);
        String body = mvc.perform(get(DRIVERS).header(
                        HttpHeaders.AUTHORIZATION,
                        TestTokens.token("fidju-backoffice", "OPERATOR", "FLEET_MANAGER").bearer()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        Map<String, Object> item = JsonPath.read(body, "$.items[0]");
        assertThat(item).containsEntry("averageRating", null);
    }

    // ---------------------------------------------------------------- journaux

    @Test
    void neitherNamesNorNumbersReachTheLogs(CapturedOutput output) throws Exception {
        UUID vehicle = insertVehicle("ACTIVE", null);
        UUID driver = insertDriver("Prenomjournal", "Nomjournal", "+221700001131", "MAT-JOURNAL", true);
        insertShift(driver, vehicle, null);
        insertDriver("Autreprenom", "Autrenom", "+221700001132", "MAT-JOURNAL2", false);

        for (String role : List.of("OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN")) {
            String first = asRole(role, get(DRIVERS).param("limit", "1"))
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            String next = JsonPath.read(first, "$.nextCursor");
            asRole(role, get(DRIVERS).param("limit", "1").param("cursor", next)).andExpect(status().isOk());
        }

        assertThat(output.getAll())
                .doesNotContain("Prenomjournal")
                .doesNotContain("Nomjournal")
                .doesNotContain("Autreprenom")
                .doesNotContain("Autrenom")
                .doesNotContain("221700001131")
                .doesNotContain("221700001132")
                .doesNotContain("MAT-JOURNAL");
    }

    // ---------------------------------------------------------------- outils

    private ResultActions asRole(String role, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).bearer()));
    }

    private static void expectValidationError(ResultActions actions, String field) throws Exception {
        actions.andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.errors[0].field").value(field));
    }

    private UUID insertDriver(String firstName, String lastName, String phone, String employeeNumber, boolean enabled) {
        return insertDriverWithId(UUID.randomUUID(), firstName, lastName, phone, employeeNumber, enabled);
    }

    /** Compte chauffeur fictif et son profil, écrits directement comme le ferait {@code createUser}. */
    private UUID insertDriverWithId(
            UUID id, String firstName, String lastName, String phone, String employeeNumber, boolean enabled) {
        insertAccount(id, firstName, lastName, phone, "DRIVER", enabled);
        jdbc.update(
                "INSERT INTO fidju.user_driver_profiles (user_id, employee_number, license_number) VALUES (?, ?, ?)",
                id,
                employeeNumber,
                "PERMIS-FICTIF-" + employeeNumber);
        return id;
    }

    private UUID insertUser(String firstName, String lastName, String phone, String role) {
        UUID id = UUID.randomUUID();
        insertAccount(id, firstName, lastName, phone, role, true);
        return id;
    }

    private void insertAccount(UUID id, String firstName, String lastName, String phone, String role, boolean enabled) {
        Timestamp at = Timestamp.from(Instant.parse("2026-10-01T08:00:00Z"));
        jdbc.update(
                "INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, ?, ?, ARRAY[?]::varchar(20)[], ?, ?, ?, ?, ?)",
                id, phone, firstName, lastName, role, enabled, at, id, at, id);
    }

    private UUID insertVehicle(String status, String fleetNumber) {
        UUID id = UUID.randomUUID();
        String plate = "ZG-L" + ThreadLocalRandom.current().nextInt(100_000, 1_000_000);
        jdbc.update(
                "INSERT INTO fidju.vehicles (id, plate_number, fleet_number, model, seat_capacity, odometer_km, status,"
                        + " created_at) VALUES (?, ?, ?, 'Modèle fictif', 3, 1000, ?, now())",
                id,
                plate,
                fleetNumber,
                status);
        vehicles.add(id);
        return id;
    }

    private String plateOf(UUID vehicle) {
        return jdbc.queryForObject("SELECT plate_number FROM fidju.vehicles WHERE id = ?", String.class, vehicle);
    }

    /** Service ouvert, ou fermé à {@code endedAt} s'il est donné. */
    private UUID insertShift(UUID driver, UUID vehicle, String endedAt) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.shifts (id, driver_id, vehicle_id, status, started_at, start_odometer_km, ended_at,"
                        + " end_odometer_km, closed_by_role) VALUES (?, ?, ?, ?, '2026-10-30T07:00:00Z'::timestamptz,"
                        + " 1000, ?::timestamptz, ?, ?)",
                id,
                driver,
                vehicle,
                endedAt == null ? "OPEN" : "CLOSED",
                endedAt,
                endedAt == null ? null : 1010L,
                endedAt == null ? null : "DRIVER");
        shifts.add(id);
        return id;
    }

    /** {@code count} notes de passagers au chauffeur, de total {@code sum} (notes de 1 à 5), enregistrées il y a {@code age}. */
    private void insertRatings(UUID ride, UUID target, int count, int sum, String age) {
        int remaining = sum;
        for (int i = 0; i < count; i++) {
            int left = count - i - 1;
            int score = Math.min(5, remaining - left);
            insertRating(ride, target, "PASSENGER", score, age);
            remaining -= score;
        }
        assertThat(remaining).isZero();
    }

    private void insertRating(UUID ride, UUID target, String raterRole, int score, String age) {
        jdbc.update(
                "INSERT INTO fidju.ratings (id, ride_id, rater_user_id, rater_role, target_user_id, score, created_at)"
                        + " VALUES (?, ?, ?, ?, ?, ?, now() - ?::interval)",
                UUID.randomUUID(),
                ride,
                UUID.randomUUID(),
                raterRole,
                target,
                score,
                age);
    }

    /**
     * Course saisie par l'opérateur écrite directement (même forme que dans {@code OperatorDispatchApiIntegrationTests}),
     * client fictif.
     */
    private UUID insertRide(UUID driver, UUID vehicle, UUID shift, String status) {
        UUID id = UUID.randomUUID();
        UUID fare = jdbc.queryForObject("SELECT id FROM fidju.fares WHERE effective_until IS NULL", UUID.class);
        boolean started = status.equals("EN_COURSE") || status.equals("TERMINEE") || status.equals("PAYEE");
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, driver_id, vehicle_id, shift_id,"
                        + " pickup_point, dropoff_point, fare_id, announced_price_xof, discount_xof, amount_due_xof,"
                        + " payment_method, customer_phone, customer_name, customer_language, price_estimate_id,"
                        + " created_at, started_at) VALUES (?, 'OPERATEUR', ?, 1, 1, ?, ?, ?,"
                        + " ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography, ?, 500, 0, 500, 'CASH', ?, ?, 'fr', ?,"
                        + " '2026-10-30T08:00:00Z'::timestamptz, CASE WHEN ? THEN now() END)",
                id,
                status,
                driver,
                vehicle,
                shift,
                fare,
                "+221700000099",
                "Client Fictif Liste",
                UUID.randomUUID(),
                started);
        rides.add(id);
        return id;
    }
}
