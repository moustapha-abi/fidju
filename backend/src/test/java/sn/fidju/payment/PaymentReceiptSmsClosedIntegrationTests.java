package sn.fidju.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/**
 * Sans texte ni limite saisis (configuration du dépôt), le reçu ne part pas (L1-PAY-04).
 *
 * <p><strong>Données de test fictives</strong>.
 */
@SpringBootTest(properties = "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER)
@AutoConfigureMockMvc
@Import({TestDatabaseConfiguration.class, TestJwtDecoderConfiguration.class})
class PaymentReceiptSmsClosedIntegrationTests {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PaymentReceiptSmsService service;

    private UUID ride;

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM fidju.rides WHERE id = ?", ride);
    }

    @Test
    void nothingIsSentNorRecordedAndTheRouteIsClosed() throws Exception {
        ride = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO fidju.rides (id, origin, status, version, revision, pickup_point, dropoff_point, fare_id,"
                        + " announced_price_xof, discount_xof, amount_due_xof, payment_method, customer_phone,"
                        + " price_estimate_id, created_at, final_price_xof, paid_at) VALUES (?, 'OPERATEUR', 'PAYEE',"
                        + " 1, 1, ST_SetSRID(ST_MakePoint(0.2, 0.1), 4326)::geography,"
                        + " ST_SetSRID(ST_MakePoint(0.4, 0.3), 4326)::geography,"
                        + " (SELECT id FROM fidju.fares WHERE effective_until IS NULL), 500, 0, 500, 'CASH',"
                        + " '+221770000821', ?, now(), 500, now())",
                ride,
                UUID.randomUUID());

        service.requestAutomatic(ride);
        mvc.perform(post("/api/v1/rides/" + ride + "/receipt/sms")
                        .header(HttpHeaders.AUTHORIZATION,
                                TestTokens.tokenFor("OPERATOR").subject(UUID.randomUUID().toString()).bearer())
                        .header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));

        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM fidju.payment_receipt_sms_dispatches WHERE ride_id = ?",
                        Integer.class,
                        ride))
                .isZero();
    }
}
