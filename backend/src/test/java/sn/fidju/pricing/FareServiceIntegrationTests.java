package sn.fidju.pricing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static sn.fidju.pricing.PricingSchemaIntegrationTests.INITIAL_FARE;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import sn.fidju.TestDatabaseConfiguration;

/**
 * Service du tarif sur la vraie base, transactions réelles (aucune transaction de test) : chaque appel valide ou annule
 * sa propre transaction, comme en exploitation.
 */
@SpringBootTest
@Import(TestDatabaseConfiguration.class)
class FareServiceIntegrationTests {

    private static final UUID ADMIN = UUID.fromString("0190d0a0-0000-7000-8000-0000000000ad");

    @Autowired
    private FareService fares;

    @Autowired
    private FareAdministration administration;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void keepOnlyTheInitialFare() {
        PricingSchemaIntegrationTests.resetToInitialFare();
    }

    @Test
    void publicApiGivesTheIdAndPriceOfTheFareInForce() {
        assertThat(fares.currentFare()).isEqualTo(new CurrentFare(INITIAL_FARE, 500));

        FareRecord updated = asAdministrator(() -> administration.updatePrice(600));

        assertThat(fares.currentFare()).isEqualTo(new CurrentFare(updated.id(), 600));
        assertThat(updated.createdBy().userId()).isEqualTo(ADMIN);
    }

    /** Constat C79 : sans auteur identifié (aucun jeton, {@code sub} qui n'est pas un UUID), aucune version créée. */
    @Test
    void anUnidentifiedAuthorIsRefusedAndNothingIsWritten() {
        assertThatThrownBy(() -> administration.updatePrice(600)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> as("770000999", () -> administration.updatePrice(600)))
                .isInstanceOf(AccessDeniedException.class)
                .hasMessageNotContaining("770000999");

        assertThat(jdbc.queryForList("SELECT id FROM fidju.fares", UUID.class)).containsExactly(INITIAL_FARE);
        assertThat(fares.currentFare()).isEqualTo(new CurrentFare(INITIAL_FARE, 500));
    }

    @Test
    void successiveUpdatesFormAChainWithoutGapNorOverlap() {
        for (long price : new long[] {600, 700, 800}) {
            asAdministrator(() -> administration.updatePrice(price));
        }

        assertChain(4, 800L);
    }

    /**
     * Plusieurs administrateurs modifient le tarif au même instant : les modifications passent l'une après l'autre et
     * il ne reste jamais qu'un tarif en vigueur.
     */
    @Test
    void concurrentUpdatesLeaveASingleFareInForce() throws Exception {
        int writers = 6;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(writers);
        List<Long> prices = new ArrayList<>();
        try {
            List<Future<FareRecord>> tasks = new ArrayList<>();
            for (int i = 0; i < writers; i++) {
                long price = 600 + 10L * i;
                prices.add(price);
                tasks.add(pool.submit(() -> {
                    start.await();
                    return asAdministrator(() -> administration.updatePrice(price));
                }));
            }
            start.countDown();
            for (Future<FareRecord> task : tasks) {
                assertThat(task.get(60, TimeUnit.SECONDS).effectiveUntil()).isNull();
            }
        } finally {
            pool.shutdownNow();
        }

        List<Map<String, Object>> chain = assertChain(writers + 1, null);
        assertThat(chain.stream().skip(1).map(row -> (Long) row.get("price_xof")))
                .containsExactlyInAnyOrderElementsOf(prices);
        assertThat(fares.currentFare().priceXof()).isEqualTo(chain.get(chain.size() - 1).get("price_xof"));
    }

    /** Appel sous le jeton d'un administrateur identifié ({@code sub} UUID), sur le fil courant seulement. */
    private static <T> T asAdministrator(Supplier<T> call) {
        return as(ADMIN.toString(), call);
    }

    /** Appel sous un jeton de {@code sub} donné, contexte de sécurité du fil courant rétabli ensuite. */
    private static <T> T as(String subject, Supplier<T> call) {
        Jwt jwt = Jwt.withTokenValue("jeton-de-test").header("alg", "none").subject(subject).build();
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new JwtAuthenticationToken(jwt, List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        SecurityContextHolder.setContext(context);
        try {
            return call.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    /**
     * Versions par date d'effet croissante : la première est le tarif initial, chacune est close à la date d'effet de la
     * suivante, la dernière seule est en vigueur.
     */
    private List<Map<String, Object>> assertChain(int size, Long currentPrice) {
        List<Map<String, Object>> chain = jdbc.queryForList(
                "SELECT id, price_xof, effective_from, effective_until FROM fidju.fares ORDER BY effective_from, id");
        assertThat(chain).hasSize(size);
        assertThat(chain.get(0).get("id")).isEqualTo(INITIAL_FARE);
        for (int i = 0; i < size - 1; i++) {
            Timestamp until = (Timestamp) chain.get(i).get("effective_until");
            Timestamp nextFrom = (Timestamp) chain.get(i + 1).get("effective_from");
            assertThat(until).as("fin de validité de la version %d", i).isEqualTo(nextFrom);
            assertThat(nextFrom).isAfter((Timestamp) chain.get(i).get("effective_from"));
        }
        Map<String, Object> last = chain.get(size - 1);
        assertThat(last.get("effective_until")).isNull();
        if (currentPrice != null) {
            assertThat(last.get("price_xof")).isEqualTo(currentPrice);
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fidju.fares WHERE effective_until IS NULL", Integer.class))
                .isEqualTo(1);
        return chain;
    }
}
