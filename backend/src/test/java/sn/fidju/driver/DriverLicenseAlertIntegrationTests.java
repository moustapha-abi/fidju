package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Alerte d'expiration du permis (L1-DRV-03) de bout en bout sur la vraie base : téléversement, préavis, passage
 * quotidien, registre des publications et écouteur du module Suivi. Préavis : valeurs d'essai saisies par le test.
 * Dates relatives au jour du fuseau métier ; clé et pièces factices.
 */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
    // Clé factice de test (32 octets nuls en Base64).
    "fidju.driver.documents.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
})
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class DriverLicenseAlertIntegrationTests {

    /** Nom et numéro fictifs, distinctifs, cherchés dans les journaux. */
    private static final String FIRST_NAME = "Prénomfictif";

    private static final String LAST_NAME = "Nomfictif";
    private static final String LICENSE_NUMBER = "PERMIS-TEMOIN-90817";
    private static final List<String> DEBUG_LOGGERS =
            List.of("sn.fidju", "org.springframework.web", "org.springframework.jdbc", "org.springframework.modulith");

    private static final byte[] PDF = "%PDF-1.7\nfictif".getBytes(StandardCharsets.US_ASCII);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DriverLicenses licenses;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private LoggingSystem loggingSystem;

    private final LocalDate today = LocalDate.now(ZoneId.of("Africa/Dakar"));
    private UUID driver;

    @BeforeEach
    void aDriverWithoutSettingsNorLicense() {
        emptyTables();
        driver = insertDriver();
    }

    @AfterEach
    void clean() {
        DEBUG_LOGGERS.forEach(logger -> loggingSystem.setLogLevel(logger, null));
        emptyTables();
        jdbc.update("DELETE FROM fidju.user_driver_profiles WHERE user_id = ?", driver);
        jdbc.update("DELETE FROM fidju.users WHERE id = ?", driver);
    }

    private void emptyTables() {
        awaitDeliveries();
        jdbc.update("DELETE FROM fidju.alerts WHERE type = 'DRIVER_LICENSE_EXPIRING'");
        TestDatabase.owner().update("DELETE FROM fidju.driver_document_access_traces");
        jdbc.update("DELETE FROM fidju.driver_documents");
        TestDatabase.owner().update("DELETE FROM fidju.driver_settings");
    }

    @Test
    void withoutSettingsOnlyAnExpiredLicenseRaisesOneAlert() throws Exception {
        upload(today);
        assertThat(alerts()).as("expire aujourd'hui, préavis jamais saisi").isEmpty();

        UUID document = upload(today.minusDays(1));

        assertThat(alerts()).containsExactly("OPEN " + document + " " + today.minusDays(1));
        dailyCheck();
        dailyCheck();
        assertThat(alerts()).containsExactly("OPEN " + document + " " + today.minusDays(1));
    }

    @Test
    void savingAndChangingTheNoticeReevaluatesAtOnce() throws Exception {
        UUID document = upload(today.plusDays(20));

        saveNotice(19);
        assertThat(alerts()).isEmpty();

        saveNotice(20);
        assertThat(alerts()).containsExactly("OPEN " + document + " " + today.plusDays(20));

        saveNotice(5);
        assertThat(alerts()).containsExactly("RESOLVED " + document + " " + today.plusDays(20));
    }

    @Test
    void theDailyCheckOpensTheAlertWhenTimeReachesTheNotice() throws Exception {
        saveNotice(10);
        UUID document = upload(today.plusDays(30));
        assertThat(alerts()).isEmpty();

        // Le temps qui passe, simulé en rapprochant l'échéance.
        jdbc.update("UPDATE fidju.driver_documents SET expires_on = ? WHERE id = ?", today.plusDays(10), document);
        dailyCheck();

        assertThat(alerts()).containsExactly("OPEN " + document + " " + today.plusDays(10));
    }

    @Test
    void aRenewedLicenseOutOfNoticeClosesTheAlert() throws Exception {
        saveNotice(10);
        UUID first = upload(today.plusDays(3));

        upload(today.plusDays(400));

        assertThat(alerts()).containsExactly("RESOLVED " + first + " " + today.plusDays(3));
    }

    @Test
    void aNewLicenseStillInNoticeReplacesTheAlert() throws Exception {
        saveNotice(10);
        UUID first = upload(today.plusDays(3));

        UUID second = upload(today.plusDays(8));

        assertThat(alerts()).containsExactly(
                "RESOLVED " + first + " " + today.plusDays(3), "OPEN " + second + " " + today.plusDays(8));
    }

    @Test
    void aRemovedLicenseClosesTheAlert() throws Exception {
        UUID document = upload(today.minusDays(1));

        // deleteDriverDocument n'est pas encore servie : suppression directe, puis le même appel qu'elle fera.
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.update("DELETE FROM fidju.driver_documents WHERE id = ?", document);
            licenses.licenseChanged(driver, document);
        });
        awaitDeliveries();

        assertThat(alerts()).containsExactly("RESOLVED " + document + " " + today.minusDays(1));
    }

    /**
     * Journaux en {@code DEBUG} à l'ouverture, au remplacement puis à la fermeture de l'alerte : ni date d'expiration,
     * ni nom du chauffeur, ni numéro de permis. Dates fixes, pour ne pas les confondre avec les horodatages.
     */
    @Test
    void noExpiryDateNameNorLicenseNumberIsLogged(CapturedOutput output) throws Exception {
        DEBUG_LOGGERS.forEach(logger -> loggingSystem.setLogLevel(logger, LogLevel.DEBUG));
        LocalDate expired = LocalDate.parse("2020-03-17");
        LocalDate replacement = LocalDate.parse("2020-04-23");
        LocalDate renewed = LocalDate.parse("2098-06-15");

        UUID first = upload(expired);
        UUID second = upload(replacement);
        upload(renewed);

        // Les trois transitions ont bien eu lieu et sont journalisées : la recherche ne porte pas sur un journal vide.
        assertThat(alerts())
                .containsExactly("RESOLVED " + first + " " + expired, "RESOLVED " + second + " " + replacement);
        assertThat(output.getAll())
                .contains("« permis » ouverte", "« permis » close")
                .doesNotContain(FIRST_NAME, LAST_NAME, LICENSE_NUMBER, "PERMIS-FICTIF-")
                .doesNotContain("2020-03-17", "17/03/2020", "2020-04-23", "23/04/2020", "2098-06-15", "15/06/2098");
    }

    private List<String> alerts() {
        return jdbc.queryForList(
                "SELECT status || ' ' || driver_document_id || ' ' || due_date FROM fidju.alerts"
                        + " WHERE type = 'DRIVER_LICENSE_EXPIRING' AND driver_id = ? ORDER BY due_date",
                String.class,
                driver);
    }

    private void dailyCheck() {
        licenses.publishDue();
        awaitDeliveries();
    }

    private void awaitDeliveries() {
        await().untilAsserted(() -> assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.event_publication WHERE event_type = ?",
                        Integer.class,
                        DriverLicenseExpiryChanged.class.getName()))
                .isZero());
    }

    private UUID upload(LocalDate expiresOn) throws Exception {
        String body = mvc.perform(multipart("/api/v1/drivers/{driverId}/documents", driver)
                        .file(new MockMultipartFile("file", "piece", "application/octet-stream", PDF))
                        .param("type", "DRIVING_LICENSE")
                        .param("expiresOn", expiresOn.toString())
                        .param("documentNumber", LICENSE_NUMBER)
                        .header(HttpHeaders.AUTHORIZATION, bearer("ADMIN")))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        awaitDeliveries();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    private void saveNotice(int days) throws Exception {
        mvc.perform(put("/api/v1/admin/driver/settings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"licenseExpiryNoticeDays\":" + days + ",\"plannedShiftToleranceMinutes\":0}")
                        .header(HttpHeaders.AUTHORIZATION, bearer("ADMIN")))
                .andExpect(status().isOk());
        awaitDeliveries();
    }

    private static String bearer(String role) {
        return TestTokens.token("fidju-backoffice", role).subject(UUID.randomUUID().toString()).bearer();
    }

    private UUID insertDriver() {
        UUID id = UUID.randomUUID();
        String phone = "+22170" + ThreadLocalRandom.current().nextInt(1_000_000, 10_000_000);
        Timestamp at = Timestamp.from(Instant.parse("2026-10-01T08:00:00Z"));
        jdbc.update(
                "INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, ?, ?, ARRAY['DRIVER']::varchar(20)[], true, ?, ?, ?, ?)",
                id, phone, FIRST_NAME, LAST_NAME, at, id, at, id);
        jdbc.update(
                "INSERT INTO fidju.user_driver_profiles (user_id, employee_number, license_number) VALUES (?, ?, ?)",
                id, "MAT-L" + id.toString().substring(0, 8), "PERMIS-FICTIF-" + id.toString().substring(0, 8));
        return id;
    }
}
