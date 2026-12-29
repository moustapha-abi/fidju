package sn.fidju.pricing;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.shared.IdGenerator;

/**
 * API publique du module Tarification : usages des codes promotionnels (L1-PRC-02 ;
 * {@code docs/conception/evenements-modules.md}, section 3.5), pour le module {@code ride}.
 *
 * <p>Les deux méthodes s'appellent dans la transaction qui crée ou annule la course : l'usage est écrit ou libéré avec
 * elle, et disparaît si elle est annulée. Un code activé ou sa période ne sont pas revérifiés à la création : la
 * réduction est celle de l'estimation, seuls les usages restants sont contrôlés de nouveau (contrat,
 * {@code createPassengerRide}).
 *
 * <p>Concurrence : la ligne du code est verrouillée ({@code FOR UPDATE}) jusqu'à la fin de la transaction ; deux courses
 * qui visent le dernier usage passent l'une après l'autre, et la seconde lit le compte à jour.
 */
@Service
public class PromoCodeRedemptions {

    private static final Logger log = LoggerFactory.getLogger(PromoCodeRedemptions.class);

    private final EstimateRepository estimates;
    private final PromoCodeStore codes;
    private final PromoCodeRedemptionStore redemptions;
    private final IdGenerator ids;
    private final Clock clock;

    PromoCodeRedemptions(
            EstimateRepository estimates,
            PromoCodeStore codes,
            PromoCodeRedemptionStore redemptions,
            IdGenerator ids,
            Clock clock) {
        this.estimates = estimates;
        this.codes = codes;
        this.redemptions = redemptions;
        this.ids = ids;
        this.clock = clock;
    }

    /**
     * Enregistre l'usage du code de l'estimation {@code estimateId} pour la course {@code rideId}. L'estimation doit
     * avoir été contrôlée par {@link PriceEstimates#check} dans la même transaction. Une course ne porte qu'un usage.
     *
     * @throws IllegalArgumentException si l'estimation est inconnue
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public PromoCodeRedemption redeem(UUID estimateId, UUID rideId) {
        Objects.requireNonNull(estimateId, "estimateId");
        Objects.requireNonNull(rideId, "rideId");
        StoredEstimate estimate = estimates
                .findById(estimateId)
                .orElseThrow(() -> new IllegalArgumentException("Estimation inconnue."));
        if (estimate.promo() == null) {
            return new PromoCodeRedemption.NoCode();
        }
        PromoCode code = codes.findForUpdate(estimate.promo().id()).orElseThrow().promoCode();
        if (PromoCodeRules.isExhausted(code)) {
            return new PromoCodeRedemption.Exhausted();
        }
        boolean byPassenger = estimate.createdByRole() == EstimateRequesterRole.PASSENGER;
        UUID passengerUserId = byPassenger ? estimate.createdByUserId() : null;
        var customerPhone = byPassenger ? null : estimate.customerPhone();
        if (PromoCodeRules.passengerLimitReached(
                code, redemptions.countApplied(code.id(), passengerUserId, customerPhone))) {
            return new PromoCodeRedemption.PassengerLimitReached();
        }
        Instant now = now();
        redemptions.insert(
                ids.newId(),
                code.id(),
                rideId,
                passengerUserId,
                customerPhone,
                estimate.createdByUserId(),
                estimate.createdByRole(),
                estimate.discountXof(),
                now);
        redemptions.countUsage(code.id(), now);
        log.info("Usage du code promotionnel {} enregistré pour la course {} : {} XOF.",
                code.id(), rideId, estimate.discountXof());
        return new PromoCodeRedemption.Redeemed(code.code(), estimate.discountXof());
    }

    /**
     * Libère l'usage de la course annulée {@code rideId} : il n'est plus compté, ni au total ni pour le passager. Sans
     * effet si la course n'a pas d'usage ou s'il est déjà libéré.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void release(UUID rideId) {
        Objects.requireNonNull(rideId, "rideId");
        redemptions.release(rideId, now()).ifPresent(codeId -> {
            redemptions.uncountUsage(codeId);
            log.info("Usage du code promotionnel {} libéré : course {} annulée.", codeId, rideId);
        });
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
