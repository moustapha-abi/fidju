package sn.fidju.driver;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.util.unit.DataSize;
import sn.fidju.account.UserDirectory;
import sn.fidju.driver.DriverDocumentAccessTrace.Action;
import sn.fidju.shared.IdGenerator;

/**
 * Lecture du fichier d'une pièce (L1-DRV-03) sans base : contrôleur, service, gestionnaire d'erreurs et chiffrement
 * réels, stockage et journal simulés. Les rôles et le journal en base sont dans
 * {@link DriverDocumentApiIntegrationTests}. Clé et pièce factices.
 */
class DriverDocumentFileTests {

    private static final Instant NOW = Instant.parse("2026-12-29T10:00:00Z");
    private static final byte[] PDF = "%PDF-1.7\nCONTENU-FICTIF".getBytes(StandardCharsets.US_ASCII);

    private final UUID reader = UUID.randomUUID();
    private final UUID driver = UUID.randomUUID();
    private final UUID document = UUID.randomUUID();
    private final DriverDocumentProperties properties = new DriverDocumentProperties(
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            DataSize.ofKilobytes(1),
            1,
            DataSize.ofKilobytes(1),
            java.time.Duration.ZERO);
    private final DriverDocumentCipher cipher = new DriverDocumentCipher(properties);
    private final DriverDocumentStore store = mock(DriverDocumentStore.class);
    private final DriverDocumentAccessTrace trace = mock(DriverDocumentAccessTrace.class);
    private MockMvc mvc;

    @BeforeEach
    void prepare() {
        DriverDocumentService service = new DriverDocumentService(
                store,
                trace,
                cipher,
                properties,
                mock(DriverLicenses.class),
                mock(UserDirectory.class),
                mock(IdGenerator.class),
                Clock.fixed(NOW, ZoneOffset.UTC));
        mvc = MockMvcBuilders.standaloneSetup(new DriverDocumentController(
                        service,
                        cipher,
                        mock(ShiftIdempotency.class),
                        mock(DriverDocumentImageGate.class),
                        new ObjectMapper()))
                .setControllerAdvice(new DriverProblemHandler())
                .build();
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("factice")
                        .header("alg", "none")
                        .subject(reader.toString())
                        .build()));
        when(store.find(driver, document))
                .thenReturn(Optional.of(new DriverDocumentStore.Row(
                        document,
                        driver,
                        DriverDocumentType.ID_CARD,
                        DriverDocumentStatus.CURRENT,
                        null,
                        null,
                        null,
                        "application/pdf",
                        PDF.length,
                        reader,
                        "FLEET_MANAGER",
                        NOW)));
        when(store.file(document))
                .thenReturn(cipher.encrypt(PDF, DriverDocumentService.fileContext(driver, document)));
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void theFileIsDecryptedServedWithoutCachingAndRecorded() throws Exception {
        mvc.perform(get(path(document)))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, "application/pdf"))
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
                .andExpect(content().bytes(PDF));

        verify(trace).record(Action.DOWNLOADED, driver, document, reader, NOW);
    }

    @Test
    void anUnknownPieceIsNotFoundAndNotRecorded() throws Exception {
        mvc.perform(get(path(UUID.randomUUID())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("RESOURCE_NOT_FOUND"));

        verifyNoInteractions(trace);
    }

    @Test
    void whenTheReadCannotBeRecordedNothingIsServed() {
        doThrow(new IllegalStateException("journal indisponible"))
                .when(trace)
                .record(any(), any(), any(), any(), any());

        assertThatThrownBy(() -> mvc.perform(get(path(document))))
                .hasRootCauseInstanceOf(IllegalStateException.class);
    }

    @Test
    void theFileNeverAppearsInItsTextForm() {
        assertThat(new DriverDocumentService.DocumentFile("application/pdf", PDF))
                .hasToString("DocumentFile[contentType=application/pdf]");
    }

    private String path(UUID documentId) {
        return "/api/v1/drivers/" + driver + "/documents/" + documentId + "/file";
    }
}
