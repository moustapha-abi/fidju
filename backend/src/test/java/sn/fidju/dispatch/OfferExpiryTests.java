package sn.fidju.dispatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import org.junit.jupiter.api.Test;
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
}
