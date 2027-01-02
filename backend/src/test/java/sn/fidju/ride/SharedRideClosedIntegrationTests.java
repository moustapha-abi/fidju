package sn.fidju.ride;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;

/** {@code getSharedRide} sans limite de débit configurée : route fermée, jamais ouverte sans limite. */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER
})
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
class SharedRideClosedIntegrationTests {

    @Autowired
    private MockMvc mvc;

    @Test
    void withoutAConfiguredLimitTheRouteIsClosed() throws Exception {
        mvc.perform(get("/api/v1/shared-rides/jeton-fictif-inconnu"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().doesNotExist(HttpHeaders.RETRY_AFTER))
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"));
    }
}
