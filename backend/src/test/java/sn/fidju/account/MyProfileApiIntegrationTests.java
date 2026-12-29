package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import sn.fidju.TestDatabaseConfiguration;
import sn.fidju.TestTablets;
import sn.fidju.account.security.TestJwtDecoderConfiguration;
import sn.fidju.account.security.TestTokens;
import sn.fidju.driver.DriverRatingProvider;

/**
 * {@code getMyProfile} (L1-DRV-04) de bout en bout : sécurité, profil du seul appelant, note du chauffeur arrêtée à
 * minuit (ADR 0033) et journaux sans numéro ni nom. Les notes viennent d'une SPI de test.
 *
 * <p><strong>Données de test fictives</strong>.
 */
@SpringBootTest(properties = {
    "fidju.security.oidc.issuer-uri=" + TestTokens.ISSUER,
    "logging.level.org.springframework.web=DEBUG",
    "logging.level.sn.fidju=DEBUG"
})
@AutoConfigureMockMvc
@Import({
    TestJwtDecoderConfiguration.class,
    TestDatabaseConfiguration.class,
    MyProfileApiIntegrationTests.RatingsAndClock.class
})
@ExtendWith(OutputCaptureExtension.class)
class MyProfileApiIntegrationTests {

    private static final String ME = "/api/v1/me";

    /** 23 h 59 à Dakar. */
    private static final Instant BEFORE_MIDNIGHT = Instant.parse("2026-12-28T23:59:00Z");

    /** Notes enregistrées par la SPI de test : instant et valeur, par chauffeur. */
    static final class Ratings implements DriverRatingProvider {

        private record Rating(UUID driverId, Instant at, int score) {}

        private final List<Rating> ratings = new ArrayList<>();

        void add(UUID driverId, Instant at, int score) {
            ratings.add(new Rating(driverId, at, score));
        }

        @Override
        public RatingTotals totals(UUID driverId, Instant from, Instant to) {
            List<Rating> window = ratings.stream()
                    .filter(r -> r.driverId().equals(driverId) && !r.at().isBefore(from) && r.at().isBefore(to))
                    .toList();
            return new RatingTotals(window.size(), window.stream().mapToLong(Rating::score).sum());
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class RatingsAndClock {

        @Bean
        @Primary
        Ratings profileRatings() {
            return new Ratings();
        }

        @Bean
        @Primary
        MutableClock profileTestClock() {
            return new MutableClock(BEFORE_MIDNIGHT);
        }
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private Ratings ratings;

    @Autowired
    private MutableClock clock;

    private final Map<UUID, String> accounts = new java.util.LinkedHashMap<>();

    @BeforeEach
    void setUp() {
        clock.set(BEFORE_MIDNIGHT);
        ratings.ratings.clear();
        TestTablets.ensureRoleTablet(jdbc);
    }

    @AfterEach
    void cleanUp() {
        accounts.keySet().forEach(id -> jdbc.update("DELETE FROM fidju.users WHERE id = ?", id));
        accounts.clear();
    }

    @ParameterizedTest
    @ValueSource(strings = {"DRIVER", "OPERATOR", "FLEET_MANAGER", "SUPPORT", "ADMIN"})
    void eachRoleReadsItsOwnProfileOnly(String role) throws Exception {
        UUID other = account(role, "Ousmane", "Sarr", null, true);
        UUID caller = account(role, "Awa", "Diatta", null, true);

        // Paramètres et en-têtes visant l'autre compte : sans effet.
        String body = as(role, caller, get(ME)
                        .param("id", other.toString())
                        .param("userId", other.toString())
                        .header("X-User-Id", other.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(caller.toString()))
                .andExpect(jsonPath("$.phoneNumber").value(accounts.get(caller)))
                .andExpect(jsonPath("$.firstName").value("Awa"))
                .andExpect(jsonPath("$.lastName").value("Diatta"))
                .andExpect(jsonPath("$.language").value("fr"))
                .andExpect(jsonPath("$.roles[0]").value(role))
                .andExpect(jsonPath("$.roles.length()").value(1))
                .andReturn().getResponse().getContentAsString();

        assertThat((Map<String, Object>) JsonPath.read(body, "$")).containsOnlyKeys(
                "id", "phoneNumber", "firstName", "lastName", "language", "roles", "averageRating");
        assertThat(body).doesNotContain("Ousmane", "Sarr", other.toString(), accounts.get(other));
    }

    @Test
    void theStoredLanguageIsReturned() throws Exception {
        UUID driver = account("DRIVER", "Awa", "Diatta", "wo", true);

        as("DRIVER", driver, get(ME)).andExpect(jsonPath("$.language").value("wo"));
    }

    /** {@code PASSENGER} attend la question 92 ; {@code TABLET} n'est pas admis par le contrat. */
    @ParameterizedTest
    @ValueSource(strings = {"PASSENGER", "TABLET"})
    void otherRolesAreRefused(String role) throws Exception {
        UUID caller = account("PASSENGER", null, null, null, true);

        as(role, caller, get(ME)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void withoutATokenTheRouteAnswers401() throws Exception {
        mvc.perform(get(ME))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value("UNAUTHENTICATED"));
    }

    @Test
    void anAccountUnknownToTheCoreIsRefused() throws Exception {
        as("ADMIN", UUID.randomUUID(), get(ME))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("FORBIDDEN"));
    }

    @Test
    void aDisabledAccountIsRefused() throws Exception {
        UUID driver = account("DRIVER", "Awa", "Diatta", "fr", false);

        as("DRIVER", driver, get(ME))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("ACCOUNT_DISABLED"));
    }

    @Test
    void theDriverRatingOnlyChangesAtMidnight() throws Exception {
        UUID driver = account("DRIVER", "Awa", "Diatta", "fr", true);
        Instant yesterday = Instant.parse("2026-12-27T12:00:00Z");
        for (int i = 0; i < 4; i++) {
            ratings.add(driver, yesterday, 5);
        }
        ratings.add(driver, Instant.parse("2026-12-28T12:00:00Z"), 1);

        // Quatre notes avant le dernier minuit : sous le seuil, la note du jour ne compte pas encore.
        String body = as("DRIVER", driver, get(ME)).andReturn().getResponse().getContentAsString();
        assertThat(body).contains("\"averageRating\":null");

        clock.set(Instant.parse("2026-12-29T00:00:00Z"));
        as("DRIVER", driver, get(ME)).andExpect(jsonPath("$.averageRating").value(4.2));
    }

    @Test
    void theRatingIsNotReturnedOutsideADriverCall() throws Exception {
        UUID account = account("DRIVER,ADMIN", "Awa", "Diatta", "fr", true);
        for (int i = 0; i < 5; i++) {
            ratings.add(account, Instant.parse("2026-12-27T12:00:00Z"), 5);
        }

        as("ADMIN", account, get(ME))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roles[0]").value("DRIVER"))
                .andExpect(jsonPath("$.roles[1]").value("ADMIN"))
                .andExpect(jsonPath("$.averageRating").value((Object) null));
        as("DRIVER", account, get(ME)).andExpect(jsonPath("$.averageRating").value(5.0));
    }

    @Test
    void logsCarryNeitherPhoneNumberNorName(CapturedOutput output) throws Exception {
        UUID driver = account("DRIVER", "Fatoumata", "Sagna", "fr", true);
        UUID disabled = account("DRIVER", "Ibrahima", "Coly", "fr", false);

        as("DRIVER", driver, get(ME)).andExpect(status().isOk());
        as("DRIVER", disabled, get(ME)).andExpect(status().isForbidden());

        // Le journal de débogage de Spring MVC a bien écrit la réponse, sous sa forme masquée.
        assertThat(output).contains("UserProfile[id=" + driver);
        assertThat(output)
                .doesNotContain("Fatoumata", "Sagna", "Ibrahima", "Coly")
                .doesNotContain(accounts.get(driver).substring(4), accounts.get(disabled).substring(4));
    }

    private UUID account(String roles, String firstName, String lastName, String language, boolean enabled) {
        UUID id = UUID.randomUUID();
        String phone = "+22176" + String.format("%07d", ThreadLocalRandom.current().nextInt(10_000_000));
        jdbc.update("INSERT INTO fidju.users (id, phone_number, first_name, last_name, language, roles, enabled,"
                        + " created_at, created_by_id, updated_at, updated_by_id) VALUES (?, ?, ?, ?, ?,"
                        + " CAST(string_to_array(?, ',') AS varchar(20)[]), ?, ?, ?, ?, ?)",
                id, phone, firstName, lastName, language, roles, enabled,
                BEFORE_MIDNIGHT.atOffset(ZoneOffset.UTC), id, BEFORE_MIDNIGHT.atOffset(ZoneOffset.UTC), id);
        accounts.put(id, phone);
        return id;
    }

    private ResultActions as(String role, UUID subject, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header(
                HttpHeaders.AUTHORIZATION,
                TestTokens.tokenFor(role).subject(subject.toString()).bearer()));
    }
}
