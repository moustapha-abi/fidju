package sn.fidju.pricing;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.shared.PhoneNumber;

/**
 * API publique du module Tarification : contrôle d'une estimation du prix à la création d'une course
 * ({@code docs/conception/evenements-modules.md}, section 3.5, {@code PriceEstimates}), pour le module {@code ride}
 * ({@code createPassengerRide}, {@code createOperatorRide}). La création d'une estimation reste interne au module (route
 * {@code createPriceEstimate}).
 */
@Service
public class PriceEstimates {

    private final EstimateRepository estimates;
    private final FareRepository fares;
    private final Clock clock;

    PriceEstimates(EstimateRepository estimates, FareRepository fares, Clock clock) {
        this.estimates = estimates;
        this.fares = fares;
        this.clock = clock;
    }

    /**
     * Contrôle l'estimation {@code estimateId} pour une course que crée le compte {@code accountId} : estimation connue
     * et demandée par ce compte, non expirée, tarif inchangé depuis, même numéro de client si l'opérateur en a saisi
     * un. Rien n'est écrit.
     *
     * <p>La version du tarif en vigueur est verrouillée en partage ({@code SELECT ... FOR SHARE}) jusqu'à la fin de la
     * transaction : appelée dans la transaction qui crée la course, cette méthode garantit qu'aucune modification du
     * tarif ne s'intercale entre le contrôle et la création (la modification attend). La transaction ne doit donc pas
     * être en lecture seule.
     *
     * @param accountId compte qui crée la course ({@code sub} du jeton)
     * @param customerPhone numéro du client de la course ({@code createOperatorRide}), ou {@code null}
     * @return {@link EstimateCheck.Valid} avec le prix annoncé, la réduction et le montant dû ; sinon le motif du refus
     */
    @Transactional
    public EstimateCheck check(UUID estimateId, UUID accountId, PhoneNumber customerPhone) {
        Objects.requireNonNull(estimateId, "estimateId");
        Objects.requireNonNull(accountId, "accountId");
        UUID currentFareId = lockCurrentFareId();
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        return EstimateRules.check(
                estimates.findById(estimateId).orElse(null), accountId, customerPhone, currentFareId, now);
    }

    /**
     * Identifiant de la version en vigueur, verrouillée en partage. Une lecture vide signifie qu'une modification vient
     * de clore la version attendue : la lecture suivante voit la nouvelle version (même règle que
     * {@link FareAdministration}).
     */
    private UUID lockCurrentFareId() {
        for (int attempt = 0; attempt < FareAdministration.LOCK_ATTEMPTS; attempt++) {
            var current = fares.findCurrentForShare();
            if (current.isPresent()) {
                return current.get().getId();
            }
        }
        throw FareService.noCurrentFare();
    }
}
