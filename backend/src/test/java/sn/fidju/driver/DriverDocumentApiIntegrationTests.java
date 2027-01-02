package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import sn.fidju.TestDatabase;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Pièces du dossier chauffeur (L1-DRV-03) de bout en bout, sur la vraie base (Testcontainers) : rôles, journal,
 * chiffrement réellement appliqué, envoi refusé ou interrompu sans pièce partielle. Clé et pièces factices.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
            // Clé factice de test (32 octets nuls en Base64).
            "fidju.driver.documents.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            "fidju.driver.documents.max-file-size=1KB",
            "fidju.driver.documents.image-wait-timeout=200ms"
        })
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
@ExtendWith(OutputCaptureExtension.class)
class DriverDocumentApiIntegrationTests {

    private static final String KEY = "Idempotency-Key";
    private static final String NUMBER = "NUMERO-FICTIF-7788";
    private static final String MARKER = "CONTENU-FICTIF-DU-FICHIER";
    private static final byte[] PDF = ("%PDF-1.7\n" + MARKER).getBytes(StandardCharsets.US_ASCII);

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DriverDocumentCipher cipher;

    @Autowired
    private DriverDocumentImageGate imageGate;

    @LocalServerPort
    private int port;

    private final List<UUID> accounts = new ArrayList<>();
    private UUID manager;
    private UUID driver;
    private UUID otherDriver;

    @BeforeEach
    void prepare() {
        deleteDocuments();
        TestTablets.ensureRoleTablet(jdbc);
        accounts.clear();
        manager = insertAccount("Awa", "Diatta", "FLEET_MANAGER");
        driver = insertDriver("Lamine", "Sagna");
        otherDriver = insertDriver("Moussa", "Badji");
    }

    @AfterEach
    void clean() {
        deleteDocuments();
        for (UUID account : accounts) {
            jdbc.update("DELETE FROM fidju.user_driver_profiles WHERE user_id = ?", account);
            jdbc.update("DELETE FROM fidju.users WHERE id = ?", account);
        }
    }

    private void deleteDocuments() {
        TestDatabase.owner().update("DELETE FROM fidju.driver_document_access_traces");
        jdbc.update("DELETE FROM fidju.driver_documents");
        jdbc.update("DELETE FROM fidju.driver_idempotent_requests");
    }

    // ---------------------------------------------------------------- rôles

    static Stream<String> refusedRoles() {
        return Set.of("PASSENGER", "DRIVER", "OPERATOR", "SUPPORT", "TABLET").stream().sorted();
    }

    @ParameterizedTest
    @MethodSource("refusedRoles")
    void everyOtherRoleIsRefusedAndNothingIsWritten(String role) throws Exception {
        String bearer = TestTokens.tokenFor(role).bearer();
        for (AbstractMockHttpServletRequestBuilder<?> request : List.<AbstractMockHttpServletRequestBuilder<?>>of(
                get(documents(driver)),
                get(documents(driver) + "/" + UUID.randomUUID()),
                get(file(driver, UUID.randomUUID())),
                change(driver, UUID.randomUUID(), "{\"documentNumber\":\"X\"}"),
                delete(documents(driver) + "/" + UUID.randomUUID()),
                upload(driver, "ID_CARD", PDF))) {
            mvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer)).andExpect(status().isForbidden());
        }
        assertCounts(0, 0, 0);
    }

    @Test
    void withoutTokenTheDossierIsClosed() throws Exception {
        mvc.perform(get(documents(driver))).andExpect(status().isUnauthorized());
        mvc.perform(get(file(driver, UUID.randomUUID()))).andExpect(status().isUnauthorized());
        mvc.perform(upload(driver, "ID_CARD", PDF)).andExpect(status().isUnauthorized());
        mvc.perform(change(driver, UUID.randomUUID(), "{\"documentNumber\":\"X\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(delete(documents(driver) + "/" + UUID.randomUUID())).andExpect(status().isUnauthorized());
        assertCounts(0, 0, 0);
    }

    /**
     * Refus au filtre, avant la lecture du corps : sur une vraie connexion HTTP, l'envoi annonce 12 Mo, au-delà de la
     * limite du conteneur, et n'en transmet que le début. Une lecture du multipart répondrait 422.
     */
    @ParameterizedTest
    @MethodSource("refusedRoles")
    void anOversizedUploadOfARefusedRoleIsRefusedBeforeItsBodyIsRead(String role) throws Exception {
        String answer = sendOversizedUpload(TestTokens.tokenFor(role).bearer());

        assertThat(answer).startsWith("HTTP/1.1 403");
        assertCounts(0, 0, 0);
    }

    /** Témoin du test précédent : pour un rôle admis, le même envoi est lu et refusé pour sa taille. */
    @Test
    void theSameOversizedUploadOfTheFleetManagerIsRefusedForItsSize() throws Exception {
        String answer = sendOversizedUpload(
                TestTokens.token("fidju-backoffice", "FLEET_MANAGER").subject(manager.toString()).bearer());

        assertThat(answer).startsWith("HTTP/1.1 422").contains("DOCUMENT_FILE_INVALID");
        assertCounts(0, 0, 0);
    }

    // ---------------------------------------------------------------- images sans métadonnées

    @Test
    void anImageIsStoredWithoutItsExifBlock() throws Exception {
        byte[] photo = DriverDocumentTestImages.jpegWithExif(8, 8, 1);

        String body = asManager(upload(driver, "PHOTO", photo))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        UUID id = UUID.fromString(JsonPath.read(body, "$.id"));
        byte[] stored = cipher.decrypt(
                jdbc.queryForObject(
                        "SELECT content FROM fidju.driver_document_files WHERE document_id = ?", byte[].class, id),
                DriverDocumentService.fileContext(driver, id));
        assertThat(new String(stored, StandardCharsets.ISO_8859_1))
                .doesNotContain("Exif", DriverDocumentTestImages.GPS_MARKER);
        assertThat(JsonPath.<Integer>read(body, "$.sizeBytes")).isEqualTo(stored.length);
    }

    @Test
    void anImageAnnouncingHugeDimensionsIsRefusedAndNothingIsWritten() throws Exception {
        asManager(upload(driver, "PHOTO", DriverDocumentTestImages.pngAnnouncing(100_000, 100_000)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("DOCUMENT_FILE_INVALID"));
        assertCounts(0, 0, 0);
    }

    // ---------------------------------------------------------------- ajout, chiffrement, remplacement, lectures

    @Test
    void anImageBeyondTheMemoryBudgetIsRefusedAndNothingIsWritten() throws Exception {
        asManager(upload(driver, "PHOTO", DriverDocumentTestImages.pngAnnouncing(3_800, 3_800, 16, 6)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("DOCUMENT_FILE_INVALID"));

        assertCounts(0, 0, 0);
    }

    @Test
    void anImageWaitingTooLongIsRefusedAndNothingIsWrittenNorRemembered() throws Exception {
        CountDownLatch busy = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Thread other = new Thread(() -> imageGate.run(() -> {
            busy.countDown();
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return null;
        }));
        other.start();
        UUID key = UUID.randomUUID();
        byte[] photo = DriverDocumentTestImages.jpeg(8, 8);
        try {
            assertThat(busy.await(5, TimeUnit.SECONDS)).isTrue();

            asManager(upload(driver, "PHOTO", photo).header(KEY, key))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(header().string(HttpHeaders.RETRY_AFTER, "1"))
                    .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.type").value("https://fidju.sn/problems/document-processing-busy"))
                    .andExpect(jsonPath("$.title").value("Traitement des pièces occupé"))
                    .andExpect(jsonPath("$.status").value(503))
                    .andExpect(jsonPath("$.code").value("DOCUMENT_PROCESSING_BUSY"))
                    .andExpect(jsonPath("$.detail")
                            .value("Une autre image est en cours de traitement. "
                                    + "Renvoyez la pièce après le délai indiqué."))
                    .andExpect(jsonPath("$.instance").value(documents(driver)));
            assertCounts(0, 0, 0);
            assertThat(count("fidju.driver_idempotent_requests")).isZero();
            // Un PDF n'attend pas : il n'est pas décodé.
            create(driver, "ID_CARD", null);
        } finally {
            release.countDown();
            other.join(5_000);
        }

        // Le refus n'est pas mémorisé : le renvoi avec la même clé est traité, pas rejoué.
        asManager(upload(driver, "PHOTO", photo).header(KEY, key))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist(ShiftIdempotency.REPLAYED_HEADER))
                .andExpect(jsonPath("$.type").value("PHOTO"));
        assertCounts(2, 2, 2);
    }

    @Test
    void theFleetManagerAndTheAdminRecordTheThreePieces() throws Exception {
        asManager(upload(driver, "ID_CARD", PDF).param("documentNumber", NUMBER).param("issuedOn", "2024-05-02"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.driverId").value(driver.toString()))
                .andExpect(jsonPath("$.type").value("ID_CARD"))
                .andExpect(jsonPath("$.status").value("CURRENT"))
                .andExpect(jsonPath("$.documentNumber").value(NUMBER))
                .andExpect(jsonPath("$.issuedOn").value("2024-05-02"))
                .andExpect(jsonPath("$.contentType").value("application/pdf"))
                .andExpect(jsonPath("$.sizeBytes").value(PDF.length))
                .andExpect(jsonPath("$.uploadedBy.userId").value(manager.toString()))
                .andExpect(jsonPath("$.uploadedBy.role").value("FLEET_MANAGER"))
                .andExpect(jsonPath("$.uploadedBy.displayName").value("Awa Diatta"));
        asManager(upload(driver, "DRIVING_LICENSE", PDF).param("expiresOn", "2028-01-31"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.expiresOn").value("2028-01-31"));
        as(UUID.randomUUID(), "ADMIN", upload(driver, "PHOTO", DriverDocumentTestImages.jpeg(8, 8)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.contentType").value("image/jpeg"));
        assertCounts(3, 3, 3);
    }

    @Test
    void theStoredFileAndNumberAreEncrypted(CapturedOutput output) throws Exception {
        UUID id = create(driver, "ID_CARD", NUMBER);

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT d.document_number, f.content FROM fidju.driver_documents d"
                        + " JOIN fidju.driver_document_files f ON f.document_id = d.id WHERE d.id = ?",
                id);
        byte[] content = (byte[]) row.get("content");
        assertThat(new String(content, StandardCharsets.ISO_8859_1)).doesNotContain(MARKER).doesNotContain("%PDF");
        assertThat(new String((byte[]) row.get("document_number"), StandardCharsets.ISO_8859_1))
                .doesNotContain(NUMBER);
        assertThat(cipher.decrypt(content, DriverDocumentService.fileContext(driver, id))).isEqualTo(PDF);
        assertThat(output.getAll()).doesNotContain(NUMBER).doesNotContain(MARKER);
    }

    @Test
    void aNewPieceReplacesTheCurrentOneOfItsType() throws Exception {
        UUID first = create(driver, "ID_CARD", null);
        create(driver, "PHOTO", null);
        UUID second = create(driver, "ID_CARD", null);

        asManager(get(documents(driver)).param("type", "ID_CARD"))
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[0].id").value(second.toString()))
                .andExpect(jsonPath("$.items[0].status").value("CURRENT"))
                .andExpect(jsonPath("$.items[1].id").value(first.toString()))
                .andExpect(jsonPath("$.items[1].status").value("REPLACED"));
        asManager(get(documents(driver)).param("status", "CURRENT")).andExpect(jsonPath("$.items", hasSize(2)));
        assertThat(actions(first)).containsOnly("ADDED", "REPLACED", "LISTED");
    }

    @Test
    void theListIsSortedByTypeThenNewestAndPaged() throws Exception {
        create(driver, "PHOTO", null);
        UUID license = create(driver, "DRIVING_LICENSE", null);
        UUID card = create(driver, "ID_CARD", null);
        create(otherDriver, "ID_CARD", null);

        String page = asManager(get(documents(driver)).param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(card.toString()))
                .andExpect(jsonPath("$.items[1].id").value(license.toString()))
                .andReturn().getResponse().getContentAsString();
        asManager(get(documents(driver)).param("limit", "2").param("cursor", JsonPath.<String>read(page, "$.nextCursor")))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].type").value("PHOTO"))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
        asManager(get(documents(driver)).param("limit", "101")).andExpect(status().isBadRequest());
        asManager(get(documents(driver)).param("cursor", "abc")).andExpect(status().isBadRequest());
        asManager(get(documents(driver)).param("type", "PASSPORT")).andExpect(status().isBadRequest());
    }

    @Test
    void everyConsultationIsRecordedWithWhoWhenAndWhichPiece() throws Exception {
        UUID id = create(driver, "ID_CARD", NUMBER);
        TestDatabase.owner().update("DELETE FROM fidju.driver_document_access_traces");

        asManager(get(documents(driver) + "/" + id)).andExpect(status().isOk());
        asManager(get(documents(driver))).andExpect(status().isOk());
        asManager(get(documents(otherDriver))).andExpect(status().isOk());

        List<Map<String, Object>> traces = jdbc.queryForList(
                "SELECT action, driver_id, document_id, accessed_by_user_id, accessed_at"
                        + " FROM fidju.driver_document_access_traces ORDER BY accessed_at, id");
        assertThat(traces).extracting(t -> t.get("action")).containsExactly("VIEWED", "LISTED", "LISTED");
        assertThat(traces).extracting(t -> t.get("document_id")).containsExactly(id, id, null);
        assertThat(traces).extracting(t -> t.get("driver_id")).containsExactly(driver, driver, otherDriver);
        assertThat(traces).allSatisfy(t -> {
            assertThat(t.get("accessed_by_user_id")).isEqualTo(manager);
            assertThat(t.get("accessed_at")).isNotNull();
        });
    }

    @Test
    void theCoreCannotRewriteItsJournal() throws Exception {
        create(driver, "ID_CARD", null);

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> jdbc.update("DELETE FROM fidju.driver_document_access_traces"))
                .hasStackTraceContaining("permission denied");
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        jdbc.update("UPDATE fidju.driver_document_access_traces SET action = 'VIEWED'"))
                .hasStackTraceContaining("permission denied");
    }

    @Test
    void anUnknownDriverOrAPieceOfAnotherDriverIsNotFound() throws Exception {
        UUID id = create(driver, "ID_CARD", null);

        asManager(get(documents(UUID.randomUUID()))).andExpect(status().isNotFound());
        asManager(get(documents(manager))).andExpect(status().isNotFound());
        asManager(upload(UUID.randomUUID(), "ID_CARD", PDF)).andExpect(status().isNotFound());
        asManager(get(documents(otherDriver) + "/" + id))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        asManager(get(documents(driver) + "/pas-un-uuid")).andExpect(status().isNotFound());
        assertCounts(1, 1, 1);
    }

    // ---------------------------------------------------------------- lecture du fichier

    /** Une pièce existante : le refus vient du rôle, pas de la pièce, et rien n'est lu ni journalisé. */
    @ParameterizedTest
    @MethodSource("refusedRoles")
    void everyOtherRoleIsRefusedTheFileOfAnExistingPiece(String role) throws Exception {
        UUID id = create(driver, "ID_CARD", null);

        mvc.perform(get(file(driver, id)).header(HttpHeaders.AUTHORIZATION, TestTokens.tokenFor(role).bearer()))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));

        assertThat(actions(id)).containsExactly("ADDED");
    }

    @Test
    void theFleetManagerAndTheAdminReadTheDecryptedFileWithoutCaching(CapturedOutput output) throws Exception {
        UUID id = create(driver, "ID_CARD", NUMBER);
        UUID admin = UUID.randomUUID();

        for (ResultActions answer : List.of(
                asManager(get(file(driver, id))), as(admin, "ADMIN", get(file(driver, id))))) {
            answer.andExpect(status().isOk())
                    .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "application/pdf"))
                    .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                    .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                    .andExpect(content().bytes(PDF));
        }

        List<Map<String, Object>> traces = jdbc.queryForList(
                "SELECT driver_id, document_id, accessed_by_user_id, accessed_at"
                        + " FROM fidju.driver_document_access_traces WHERE action = 'DOWNLOADED'");
        assertThat(traces).extracting(t -> t.get("accessed_by_user_id")).containsExactlyInAnyOrder(manager, admin);
        assertThat(traces).allSatisfy(t -> {
            assertThat(t.get("driver_id")).isEqualTo(driver);
            assertThat(t.get("document_id")).isEqualTo(id);
            assertThat(t.get("accessed_at")).isNotNull();
        });
        assertThat(output.getAll()).doesNotContain(MARKER).doesNotContain(NUMBER);
    }

    @ParameterizedTest
    @MethodSource("images")
    void anImageIsReadBackAsStoredWithItsType(String contentType, byte[] sent) throws Exception {
        String body = asManager(upload(driver, "PHOTO", sent))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        UUID id = UUID.fromString(JsonPath.read(body, "$.id"));
        byte[] stored = cipher.decrypt(
                jdbc.queryForObject(
                        "SELECT content FROM fidju.driver_document_files WHERE document_id = ?", byte[].class, id),
                DriverDocumentService.fileContext(driver, id));

        asManager(get(file(driver, id)))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, contentType))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(content().bytes(stored));
    }

    static Stream<Arguments> images() throws IOException {
        return Stream.of(
                Arguments.of("image/jpeg", DriverDocumentTestImages.jpeg(8, 8)),
                Arguments.of("image/png", DriverDocumentTestImages.png(8, 8)));
    }

    @Test
    void aReplacedPieceCanStillBeRead() throws Exception {
        UUID first = create(driver, "ID_CARD", null);
        create(driver, "ID_CARD", null);

        asManager(get(file(driver, first))).andExpect(status().isOk()).andExpect(content().bytes(PDF));
    }

    @Test
    void theFileOfAnUnknownPieceOrOfAnotherDriverIsNotFoundAndNotRecorded() throws Exception {
        UUID id = create(driver, "ID_CARD", null);

        for (String path : List.of(
                file(driver, UUID.randomUUID()),
                file(otherDriver, id),
                file(UUID.randomUUID(), id),
                documents(driver) + "/pas-un-uuid/file")) {
            asManager(get(path))
                    .andExpect(status().isNotFound())
                    .andExpect(content().contentType(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        }

        assertThat(actions(id)).containsExactly("ADDED");
        assertThat(count("fidju.driver_document_access_traces WHERE action = 'DOWNLOADED'")).isZero();
    }

    // ---------------------------------------------------------------- aucun enregistrement partiel

    @Test
    void aRefusedUploadWritesNothing() throws Exception {
        asManager(upload(driver, "DRIVING_LICENSE", PDF))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("DOCUMENT_EXPIRY_REQUIRED"));
        asManager(upload(driver, "ID_CARD", "texte simple".getBytes(StandardCharsets.UTF_8)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("DOCUMENT_FILE_INVALID"));
        asManager(upload(driver, "ID_CARD", ("%PDF-" + "x".repeat(2000)).getBytes(StandardCharsets.US_ASCII)))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("DOCUMENT_FILE_INVALID"));
        asManager(multipart(documents(driver)).param("type", "ID_CARD"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("file"));
        asManager(upload(driver, "PASSPORT", PDF)).andExpect(status().isBadRequest());
        asManager(upload(driver, "ID_CARD", PDF).param("issuedOn", "hier")).andExpect(status().isBadRequest());
        assertCounts(0, 0, 0);
    }

    /** Vraie connexion HTTP coupée au milieu du corps : ni fiche, ni fichier, ni trace. */
    @Test
    void anInterruptedUploadWritesNothing() throws Exception {
        String bearer = TestTokens.token("fidju-backoffice", "FLEET_MANAGER").subject(manager.toString()).bearer();
        String start = "--limite\r\nContent-Disposition: form-data; name=\"type\"\r\n\r\nID_CARD\r\n"
                + "--limite\r\nContent-Disposition: form-data; name=\"file\"; filename=\"piece.pdf\"\r\n"
                + "Content-Type: application/pdf\r\n\r\n%PDF-1.7\n" + MARKER;
        String head = "POST " + documents(driver) + " HTTP/1.1\r\nHost: localhost\r\nAuthorization: " + bearer
                + "\r\nContent-Type: multipart/form-data; boundary=limite\r\nContent-Length: 800\r\n"
                + "Connection: close\r\n\r\n";
        ByteArrayOutputStream answer = new ByteArrayOutputStream();
        try (Socket socket = new Socket("localhost", port)) {
            socket.setSoTimeout(30_000);
            OutputStream out = socket.getOutputStream();
            out.write((head + start).getBytes(StandardCharsets.US_ASCII));
            out.flush();
            socket.shutdownOutput();
            try (InputStream in = socket.getInputStream()) {
                in.transferTo(answer);
            } catch (IOException e) {
                // Le serveur peut fermer sans répondre : seul compte ce qui est enregistré.
            }
        }

        assertThat(answer.toString(StandardCharsets.UTF_8)).doesNotContain(" 201 ");
        assertCounts(0, 0, 0);
    }

    @Test
    void whenTheJournalCannotBeWrittenNothingIsKeptNorServed() throws Exception {
        UUID id = create(driver, "ID_CARD", NUMBER);
        JdbcTemplate owner = TestDatabase.owner();
        owner.execute("REVOKE INSERT ON fidju.driver_document_access_traces FROM fidju_app");
        try {
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> asManager(upload(driver, "ID_CARD", PDF)))
                    .isNotNull();
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> asManager(get(documents(driver) + "/" + id)))
                    .isNotNull();
            org.assertj.core.api.Assertions.assertThatThrownBy(() -> asManager(get(file(driver, id))))
                    .isNotNull();
        } finally {
            owner.execute("GRANT INSERT ON fidju.driver_document_access_traces TO fidju_app");
        }
        assertCounts(1, 1, 1);
        assertThat(jdbc.queryForObject("SELECT status FROM fidju.driver_documents WHERE id = ?", String.class, id))
                .isEqualTo("CURRENT");
    }

    // ---------------------------------------------------------------- idempotence

    @Test
    void aReplayedUploadCreatesNoSecondPieceAndKeepsNoClearNumber() throws Exception {
        UUID key = UUID.randomUUID();
        String first = asManager(upload(driver, "ID_CARD", PDF).param("documentNumber", NUMBER).header(KEY, key))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        asManager(upload(driver, "ID_CARD", PDF).param("documentNumber", NUMBER).header(KEY, key))
                .andExpect(status().isCreated())
                .andExpect(header().string(ShiftIdempotency.REPLAYED_HEADER, "true"))
                .andExpect(jsonPath("$.id").value(JsonPath.<String>read(first, "$.id")))
                .andExpect(jsonPath("$.documentNumber").value(NUMBER));
        asManager(upload(driver, "ID_CARD", "%PDF-autre".getBytes(StandardCharsets.US_ASCII))
                        .param("documentNumber", NUMBER).header(KEY, key))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));

        assertCounts(1, 1, 1);
        assertThat(jdbc.queryForObject("SELECT response_body FROM fidju.driver_idempotent_requests", String.class))
                .doesNotContain(NUMBER);
    }

    // ---------------------------------------------------------------- correction et suppression

    /** Une pièce existante : le refus vient du rôle, et rien n'est modifié ni journalisé. */
    @ParameterizedTest
    @MethodSource("refusedRoles")
    void everyOtherRoleCanNeitherCorrectNorDeleteAnExistingPiece(String role) throws Exception {
        UUID id = create(driver, "ID_CARD", NUMBER);
        String bearer = TestTokens.tokenFor(role).bearer();

        mvc.perform(change(driver, id, "{\"documentNumber\":null}").header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isForbidden());
        mvc.perform(delete(documents(driver) + "/" + id).header(HttpHeaders.AUTHORIZATION, bearer))
                .andExpect(status().isForbidden());

        assertCounts(1, 1, 1);
        assertThat(jdbc.queryForObject(
                        "SELECT document_number FROM fidju.driver_documents WHERE id = ?", byte[].class, id))
                .isNotNull();
    }

    @Test
    void aCorrectionChangesOnlyTheSentFieldsAndNullClearsThem(CapturedOutput output) throws Exception {
        UUID id = create(driver, "ID_CARD", NUMBER);

        asManager(change(driver, id, "{\"issuedOn\":\"2024-05-02\",\"expiresOn\":\"2034-05-01\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(id.toString()))
                .andExpect(jsonPath("$.status").value("CURRENT"))
                .andExpect(jsonPath("$.documentNumber").value(NUMBER))
                .andExpect(jsonPath("$.issuedOn").value("2024-05-02"))
                .andExpect(jsonPath("$.expiresOn").value("2034-05-01"));
        asManager(change(driver, id, "{\"documentNumber\":\"AUTRE-FICTIF-12\",\"expiresOn\":null}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documentNumber").value("AUTRE-FICTIF-12"))
                .andExpect(jsonPath("$.issuedOn").value("2024-05-02"))
                .andExpect(jsonPath("$.expiresOn").value(nullValue()));

        byte[] stored = jdbc.queryForObject(
                "SELECT document_number FROM fidju.driver_documents WHERE id = ?", byte[].class, id);
        assertThat(cipher.decrypt(stored, DriverDocumentService.numberContext(driver, id)))
                .isEqualTo("AUTRE-FICTIF-12".getBytes(StandardCharsets.UTF_8));
        asManager(get(file(driver, id))).andExpect(content().bytes(PDF));
        assertThat(actions(id)).containsOnly("ADDED", "UPDATED", "DOWNLOADED");
        assertThat(actions(id).stream().filter("UPDATED"::equals)).hasSize(2);
        assertThat(output.getAll()).doesNotContain(NUMBER).doesNotContain("AUTRE-FICTIF-12");
    }

    @Test
    void aRefusedCorrectionChangesNothing() throws Exception {
        UUID license = create(driver, "DRIVING_LICENSE", null);

        asManager(change(driver, license, "{\"expiresOn\":null}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("DOCUMENT_EXPIRY_REQUIRED"));
        for (String body : List.of("{}", "[]", "{\"expiresOn\":\"\"}", "{\"issuedOn\":\"hier\"}",
                "{\"documentNumber\":12}", "{\"documentNumber\":\"" + "9".repeat(51) + "\"}")) {
            asManager(change(driver, license, body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        }

        assertThat(jdbc.queryForObject(
                        "SELECT expires_on::text FROM fidju.driver_documents WHERE id = ?", String.class, license))
                .isEqualTo("2028-01-31");
        assertThat(actions(license)).containsExactly("ADDED");
    }

    @Test
    void aDeletedPieceLosesItsFileAndKeepsItsJournal() throws Exception {
        UUID replaced = create(driver, "ID_CARD", null);
        UUID current = create(driver, "ID_CARD", NUMBER);

        asManager(delete(documents(driver) + "/" + current))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        assertThat(count("fidju.driver_documents")).isEqualTo(1);
        assertThat(count("fidju.driver_document_files")).isEqualTo(1);
        assertThat(actions(current)).containsExactlyInAnyOrder("ADDED", "DELETED");
        assertThat(jdbc.queryForObject(
                        "SELECT status FROM fidju.driver_documents WHERE id = ?", String.class, replaced))
                .isEqualTo("REPLACED");
        asManager(get(documents(driver) + "/" + current)).andExpect(status().isNotFound());
        asManager(get(file(driver, current))).andExpect(status().isNotFound());
        asManager(delete(documents(driver) + "/" + current))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
    }

    @Test
    void aPieceOfAnotherDriverOrUnknownIsNeitherCorrectedNorDeleted() throws Exception {
        UUID id = create(driver, "ID_CARD", null);

        for (String path : List.of(
                documents(otherDriver) + "/" + id,
                documents(UUID.randomUUID()) + "/" + id,
                documents(driver) + "/" + UUID.randomUUID(),
                documents(driver) + "/pas-un-uuid")) {
            asManager(patch(path).contentType(MediaType.APPLICATION_JSON).content("{\"documentNumber\":\"X\"}"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
            asManager(delete(path))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));
        }

        assertCounts(1, 1, 1);
    }

    @Test
    void aReplayedCorrectionIsWrittenOnceAndKeepsNoClearNumber() throws Exception {
        UUID id = create(driver, "ID_CARD", null);
        UUID key = UUID.randomUUID();
        String body = "{\"documentNumber\":\"" + NUMBER + "\"}";

        asManager(change(driver, id, body).header(KEY, key)).andExpect(status().isOk());
        asManager(change(driver, id, body).header(KEY, key))
                .andExpect(status().isOk())
                .andExpect(header().string(ShiftIdempotency.REPLAYED_HEADER, "true"))
                .andExpect(jsonPath("$.documentNumber").value(NUMBER));
        asManager(change(driver, id, "{\"documentNumber\":null}").header(KEY, key))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));

        assertThat(actions(id)).containsExactlyInAnyOrder("ADDED", "UPDATED");
        assertThat(jdbc.queryForObject("SELECT response_body FROM fidju.driver_idempotent_requests", String.class))
                .doesNotContain(NUMBER);
    }

    @Test
    void theStoredFingerprintCannotBeComputedFromTheRequestAlone() throws Exception {
        UUID id = create(driver, "ID_CARD", null);

        asManager(change(driver, id, "{\"documentNumber\":\"" + NUMBER + "\"}").header(KEY, UUID.randomUUID()))
                .andExpect(status().isOk());

        byte[] stored = jdbc.queryForObject(
                "SELECT request_hash FROM fidju.driver_idempotent_requests", byte[].class);
        String prefix = "updateDriverDocument\n{\"driverId\":\"" + driver + "\",\"documentId\":\"" + id
                + "\",\"documentNumber\":[\"";
        assertThat(stored)
                .isNotEqualTo(ShiftIdempotency.sha256(prefix + NUMBER + "\"]}"))
                .isEqualTo(ShiftIdempotency.sha256(prefix + cipher.keyedHash(NUMBER) + "\"]}"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void anEmptyOrBlankNumberClearsIt(String number) throws Exception {
        UUID id = create(driver, "ID_CARD", NUMBER);

        asManager(change(driver, id, "{\"documentNumber\":\"" + number + "\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documentNumber").value(nullValue()));

        assertThat(jdbc.queryForObject(
                        "SELECT document_number FROM fidju.driver_documents WHERE id = ?", byte[].class, id))
                .isNull();
    }

    @Test
    void aReplayedDeletionAnswers204AgainAndIsRecordedOnce() throws Exception {
        UUID id = create(driver, "ID_CARD", null);
        UUID other = create(driver, "PHOTO", null);
        UUID key = UUID.randomUUID();

        asManager(delete(documents(driver) + "/" + id).header(KEY, key))
                .andExpect(status().isNoContent())
                .andExpect(header().doesNotExist(ShiftIdempotency.REPLAYED_HEADER))
                .andExpect(content().string(""));
        asManager(delete(documents(driver) + "/" + id).header(KEY, key))
                .andExpect(status().isNoContent())
                .andExpect(header().string(ShiftIdempotency.REPLAYED_HEADER, "true"))
                .andExpect(content().string(""));
        asManager(delete(documents(driver) + "/" + other).header(KEY, key))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"));

        assertThat(actions(id)).containsExactlyInAnyOrder("ADDED", "DELETED");
        assertThat(count("fidju.driver_documents")).isEqualTo(1);
    }

    @Test
    void withoutJournalNothingIsCorrectedNorDeleted() throws Exception {
        UUID id = create(driver, "ID_CARD", NUMBER);
        JdbcTemplate owner = TestDatabase.owner();
        owner.execute("REVOKE INSERT ON fidju.driver_document_access_traces FROM fidju_app");
        try {
            org.assertj.core.api.Assertions.assertThatThrownBy(
                            () -> asManager(change(driver, id, "{\"documentNumber\":null}")))
                    .isNotNull();
            org.assertj.core.api.Assertions.assertThatThrownBy(
                            () -> asManager(delete(documents(driver) + "/" + id)))
                    .isNotNull();
        } finally {
            owner.execute("GRANT INSERT ON fidju.driver_document_access_traces TO fidju_app");
        }
        assertCounts(1, 1, 1);
        assertThat(jdbc.queryForObject(
                        "SELECT document_number FROM fidju.driver_documents WHERE id = ?", byte[].class, id))
                .isNotNull();
    }

    // ---------------------------------------------------------------- aides

    private static AbstractMockHttpServletRequestBuilder<?> change(UUID driverId, UUID documentId, String body) {
        return patch(documents(driverId) + "/" + documentId)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
    }

    private static String documents(UUID driverId) {
        return "/api/v1/drivers/" + driverId + "/documents";
    }

    private static String file(UUID driverId, UUID documentId) {
        return documents(driverId) + "/" + documentId + "/file";
    }

    /** Envoi multipart annonçant 12 Mo dont seul le début est transmis ; rend la réponse HTTP reçue. */
    private String sendOversizedUpload(String bearer) throws IOException {
        String start = "--limite\r\nContent-Disposition: form-data; name=\"file\"; filename=\"piece.pdf\"\r\n"
                + "Content-Type: application/pdf\r\n\r\n%PDF-1.7\n";
        String head = "POST " + documents(driver) + " HTTP/1.1\r\nHost: localhost\r\nAuthorization: " + bearer
                + "\r\nContent-Type: multipart/form-data; boundary=limite\r\nContent-Length: 12582912\r\n"
                + "Connection: close\r\n\r\n";
        ByteArrayOutputStream answer = new ByteArrayOutputStream();
        try (Socket socket = new Socket("localhost", port)) {
            socket.setSoTimeout(30_000);
            OutputStream out = socket.getOutputStream();
            out.write((head + start).getBytes(StandardCharsets.US_ASCII));
            out.flush();
            socket.shutdownOutput();
            try (InputStream in = socket.getInputStream()) {
                in.transferTo(answer);
            } catch (IOException e) {
                // Connexion fermée après la réponse sans que le corps annoncé ait été reçu.
            }
        }
        return answer.toString(StandardCharsets.UTF_8);
    }

    private static MockMultipartHttpServletRequestBuilder upload(UUID driverId, String type, byte[] content) {
        MockMultipartHttpServletRequestBuilder builder = multipart(documents(driverId));
        builder.file(new MockMultipartFile("file", "piece", "application/octet-stream", content));
        builder.param("type", type);
        return builder;
    }

    private UUID create(UUID driverId, String type, String number) throws Exception {
        AbstractMockHttpServletRequestBuilder<?> request = upload(driverId, type, PDF);
        if (number != null) {
            request.param("documentNumber", number);
        }
        if (type.equals("DRIVING_LICENSE")) {
            request.param("expiresOn", "2028-01-31");
        }
        String body = asManager(request).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return UUID.fromString(JsonPath.read(body, "$.id"));
    }

    private ResultActions as(UUID sub, String role, AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        String token = TestTokens.token("fidju-backoffice", role).subject(sub.toString()).bearer();
        return mvc.perform(request.header(HttpHeaders.AUTHORIZATION, token));
    }

    private ResultActions asManager(AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
        return as(manager, "FLEET_MANAGER", request);
    }

    private List<String> actions(UUID documentId) {
        return jdbc.queryForList(
                "SELECT action FROM fidju.driver_document_access_traces WHERE document_id = ?",
                String.class,
                documentId);
    }

    /** Fiches, fichiers et traces d'ajout : toujours les mêmes nombres. */
    private void assertCounts(int documents, int files, int added) {
        assertThat(count("fidju.driver_documents")).isEqualTo(documents);
        assertThat(count("fidju.driver_document_files")).isEqualTo(files);
        assertThat(count("fidju.driver_document_access_traces WHERE action = 'ADDED'")).isEqualTo(added);
    }

    private int count(String from) {
        return jdbc.queryForObject("SELECT count(*) FROM " + from, Integer.class);
    }

    private UUID insertDriver(String firstName, String lastName) {
        UUID id = insertAccount(firstName, lastName, "DRIVER");
        String employeeNumber = "MAT-D" + id.toString().substring(0, 8);
        jdbc.update(
                "INSERT INTO fidju.user_driver_profiles (user_id, employee_number, license_number) VALUES (?, ?, ?)",
                id,
                employeeNumber,
                "PERMIS-FICTIF-" + employeeNumber);
        return id;
    }

    private UUID insertAccount(String firstName, String lastName, String role) {
        UUID id = UUID.randomUUID();
        String phone = "+22170" + ThreadLocalRandom.current().nextInt(1_000_000, 10_000_000);
        Timestamp at = Timestamp.from(Instant.parse("2026-10-01T08:00:00Z"));
        jdbc.update(
                "INSERT INTO fidju.users (id, phone_number, first_name, last_name, roles, enabled, created_at,"
                        + " created_by_id, updated_at, updated_by_id)"
                        + " VALUES (?, ?, ?, ?, ARRAY[?]::varchar(20)[], true, ?, ?, ?, ?)",
                id, phone, firstName, lastName, role, at, id, at, id);
        accounts.add(id);
        return id;
    }
}
