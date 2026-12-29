package sn.fidju.payment;

import java.util.UUID;

/**
 * Faux fournisseur du développement et des tests : aucune requête ne sort du cœur, aucun argent n'est débité. L'adresse
 * rendue est sous le domaine réservé {@code .invalid} : elle ne mène nulle part.
 */
final class FakeWaveCheckoutGateway implements WaveCheckoutGateway {

    static final String SESSION_PREFIX = "fake-cos-";
    static final String LAUNCH_URL_BASE = "https://wave.fake.invalid/c/";

    @Override
    public Session createSession(UUID paymentId, long amountXof) {
        return new Session(SESSION_PREFIX + paymentId, LAUNCH_URL_BASE + paymentId, null);
    }
}
