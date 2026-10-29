package sn.fidju.account.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Profil {@code dev} : le client {@code fidju-dev-cli} est reconnu, l'émetteur par défaut est le royaume local en
 * {@code http://} ({@code application-dev.yml}), les autres règles restent les mêmes.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("dev")
@Import({TestJwtDecoderConfiguration.class, TestDatabaseConfiguration.class})
class DevProfileSecurityTests {

    @Autowired
    private MockMvc mvc;

    @Test
    void tokenFromLocalHttpRealmIsAcceptedInDevProfile() throws Exception {
        mvc.perform(get("/api/test/driver").header(HttpHeaders.AUTHORIZATION, devToken("fidju-driver-app", "DRIVER")))
                .andExpect(status().isOk())
                .andExpect(content().json("[\"ROLE_DRIVER\"]", true));
    }

    @Test
    void devCliIsAcceptedInDevProfile() throws Exception {
        mvc.perform(get("/api/test/admin")
                        .header(HttpHeaders.AUTHORIZATION, devToken("fidju-dev-cli", "ADMIN")))
                .andExpect(status().isOk())
                .andExpect(content().json("[\"ROLE_ADMIN\"]", true));
    }

    @Test
    void devCliStillIgnoresRolesOutsideTheContract() throws Exception {
        mvc.perform(get("/api/test/any-role")
                        .header(
                                HttpHeaders.AUTHORIZATION,
                                devToken("fidju-dev-cli", "default-roles-fidju", "offline_access")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void roleScopeOfApplicationClientsStillApplies() throws Exception {
        mvc.perform(get("/api/test/admin")
                        .header(HttpHeaders.AUTHORIZATION, devToken("fidju-driver-app", "ADMIN")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    /** Jeton émis par le royaume local du profil {@code dev}. */
    private static String devToken(String azp, String... realmRoles) {
        return TestTokens.token(azp, realmRoles).issuer(TestTokens.DEV_ISSUER).bearer();
    }
}
