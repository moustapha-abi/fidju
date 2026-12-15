package sn.fidju.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.PropertySourcesPlaceholdersResolver;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.transaction.PlatformTransactionManager;

/** Tâche d'expiration des propositions (L1-DSP-01, partie 4a), sans base : attribution et transactions simulées. */
class OfferExpiryTests {

    private final DispatchAttribution attribution = mock(DispatchAttribution.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);

    private OfferExpiry expiry() {
        return new OfferExpiry(attribution, transactions, new OfferExpiryProperties(Duration.ofSeconds(5)));
    }

    @Test
    void everyDueOfferIsHandledInItsOwnTransactionUntilNoneIsLeft() {
        when(attribution.expireNext()).thenReturn(true, true, true, false);

        int handled = expiry().expireDue();

        assertThat(handled).isEqualTo(3);
        verify(attribution, times(4)).expireNext();
        verify(transactions, times(4)).commit(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void nothingDueDoesNothingMore() {
        when(attribution.expireNext()).thenReturn(false);

        assertThat(expiry().expireDue()).isZero();
    }

    /** Un échec annule sa transaction et arrête la passe ; la proposition reste en attente pour la passe suivante. */
    @Test
    void aFailureStopsThePassAndRollsBackOnlyItsOwnTransaction() {
        when(attribution.expireNext()).thenReturn(true).thenThrow(new IllegalStateException("panne"));

        int handled = expiry().expireDue();

        assertThat(handled).isEqualTo(1);
        verify(transactions, times(1)).commit(org.mockito.ArgumentMatchers.any());
        verify(transactions, times(1)).rollback(org.mockito.ArgumentMatchers.any());
    }

    @Test
    void theIntervalIsTechnicalAndStrictlyPositive() {
        assertThat(new OfferExpiryProperties(Duration.ofSeconds(5)).interval()).isEqualTo(Duration.ofSeconds(5));
        assertThatThrownBy(() -> new OfferExpiryProperties(Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OfferExpiryProperties(Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /**
     * La tâche reste active en production : le fichier de réglages du cœur (celui de production, pas celui des tests)
     * donne 5 s, et sans aucune valeur la propriété prend aussi 5 s. Seuls les tests la coupent (P365D, fichier de test).
     */
    @Test
    void productionKeepsTheExpiryTaskActiveEveryFiveSeconds() throws IOException {
        List<PropertySource<?>> loaded = new YamlPropertySourceLoader()
                .load("production", new ClassPathResource("application.yml"));
        MutablePropertySources sources = new MutablePropertySources();
        loaded.forEach(sources::addLast);
        Binder binder =
                new Binder(ConfigurationPropertySources.from(sources), new PropertySourcesPlaceholdersResolver(sources));

        Duration configured = binder.bind("fidju.dispatch.offer-expiry.interval", Duration.class)
                .orElseThrow(() -> new AssertionError("intervalle absent du fichier de production"));
        assertThat(configured).isEqualTo(Duration.ofSeconds(5));

        Binder empty = new Binder(ConfigurationPropertySources.from(new MutablePropertySources()));
        OfferExpiryProperties withoutAnyValue = empty
                .bindOrCreate("fidju.dispatch.offer-expiry", OfferExpiryProperties.class);
        assertThat(withoutAnyValue.interval()).isEqualTo(Duration.ofSeconds(5));
    }
}
