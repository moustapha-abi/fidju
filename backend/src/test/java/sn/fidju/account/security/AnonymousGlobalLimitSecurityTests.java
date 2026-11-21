package sn.fidju.account.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Compteur global de la limite de débit des appels sans compte : 2 appels au total par heure pour l'estimation, quelle
 * que soit l'adresse (beaucoup de passagers partagent l'adresse d'un opérateur mobile : le seuil par adresse est haut,
 * le compteur global protège le cœur). Valeurs d'essai propres au test, pas des valeurs décidées (question 51). Les
 * repères ont leur propre compteur et ne sont pas touchés.
 */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
    "fidju.pricing.estimate-validity=10m",
    "fidju.anonymous-access.price-estimate.per-ip-limit=1000",
    "fidju.anonymous-access.price-estimate.per-ip-window=1h",
    "fidju.anonymous-access.price-estimate.global-limit=2",
    "fidju.anonymous-access.price-estimate.global-window=1h",
    "fidju.anonymous-access.landmarks.per-ip-limit=1000",
    "fidju.anonymous-access.landmarks.per-ip-window=1h",
    "fidju.anonymous-access.landmarks.global-limit=1000",
    "fidju.anonymous-access.landmarks.global-window=1h"
})
@AutoConfigureMockMvc
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
class AnonymousGlobalLimitSecurityTests {

    private static final String BODY = "{\"pickup\":{\"lat\":0.5,\"lng\":0.5},\"dropoff\":{\"lat\":0.5,\"lng\":0.5}}";

    @Autowired
    private MockMvc mvc;

    @Test
    void theThirdAnonymousEstimateIsRefusedWhateverItsAddressAndTheOtherOperationIsNotAffected() throws Exception {
        assertThat(callFrom("203.0.113.31").andReturn().getResponse().getStatus()).isIn(201, 422);
        assertThat(callFrom("203.0.113.32").andReturn().getResponse().getStatus()).isIn(201, 422);

        var refused = callFrom("203.0.113.33")
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.code").value("RATE_LIMITED"))
                .andReturn().getResponse();
        assertThat(Long.parseLong(refused.getHeader(HttpHeaders.RETRY_AFTER))).isBetween(1L, 3600L);

        mvc.perform(get("/api/v1/places/landmarks").with(request -> {
                    request.setRemoteAddr("203.0.113.33");
                    return request;
                }))
                .andExpect(status().isOk());
    }

    private ResultActions callFrom(String address) throws Exception {
        MockHttpServletRequestBuilder request = post("/api/v1/pricing/estimates")
                .contentType(MediaType.APPLICATION_JSON)
                .content(BODY)
                .with(servletRequest -> {
                    servletRequest.setRemoteAddr(address);
                    return servletRequest;
                });
        return mvc.perform(request);
    }
}
