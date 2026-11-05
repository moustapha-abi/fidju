package sn.fidju.account.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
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
        mvc.perform(get("/api/test/back-office")
                        .header(HttpHeaders.AUTHORIZATION, devToken("fidju-backoffice", "OPERATOR")))
                .andExpect(status().isOk())
                .andExpect(content().json("[\"ROLE_OPERATOR\"]", true));
    }

    /**
     * Même en développement, un jeton DRIVER n'est admis que d'un client de tablette dont la fiche existe (ADR 0040) :
     * ni l'app chauffeur publique, ni le client de ligne de commande, ni les clients de tablette nommés autrement que
     * {@code fidju-tablette-<tabletId>}.
     */
    @Test
    void driverTokensOfClientsThatIdentifyNoTabletAreRefusedInDevProfile() throws Exception {
        for (String client : new String[] {"fidju-driver-app", "fidju-dev-cli", "fidju-tablette-dev-1"}) {
            mvc.perform(get("/api/test/driver").header(HttpHeaders.AUTHORIZATION, devToken(client, "DRIVER")))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("TABLET_IDENTITY_REQUIRED"));
        }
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

    /**
     * Revue de #102 (R87) : le client de développement, qui peut faire valoir tous les rôles, n'obtient
     * l'administration du tarif qu'avec {@code ADMIN} ; avec {@code TABLET} seul, refus au filtre.
     */
    @Test
    void devCliWithoutAdminRoleCannotAdministerTheFare() throws Exception {
        String tablet = devToken("fidju-dev-cli", "TABLET");
        mvc.perform(put("/api/v1/admin/pricing/fare")
                        .header(HttpHeaders.AUTHORIZATION, tablet)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"priceXof\":600}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
        mvc.perform(get("/api/v1/admin/pricing/fares").header(HttpHeaders.AUTHORIZATION, tablet))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    /** Jeton émis par le royaume local du profil {@code dev}. */
    private static String devToken(String azp, String... realmRoles) {
        return TestTokens.token(azp, realmRoles).issuer(TestTokens.DEV_ISSUER).bearer();
    }
}
