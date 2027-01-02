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

/** Limite de débit de {@code getSharedRide} par adresse : {@code 429 RATE_LIMITED} avec {@code Retry-After}. Seuil d'essai. */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
    "fidju.anonymous-access.shared-ride.per-ip-limit=2",
    "fidju.anonymous-access.shared-ride.per-ip-window=1h"
})
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
class SharedRideRateLimitIntegrationTests {

    @Autowired
    private MockMvc mvc;

    @Test
    void beyondTheLimitTheAddressIsRefusedWhateverTheLink() throws Exception {
        for (int i = 0; i < 2; i++) {
            mvc.perform(get("/api/v1/shared-rides/jeton-fictif-inconnu-" + i)).andExpect(status().isNotFound());
        }

        mvc.perform(get("/api/v1/shared-rides/jeton-fictif-inconnu-2"))
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists(HttpHeaders.RETRY_AFTER))
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"))
                .andExpect(jsonPath("$.instance").value("/api/v1/shared-rides/masque"));
    }
}
