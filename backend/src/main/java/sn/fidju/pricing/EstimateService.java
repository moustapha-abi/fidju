package sn.fidju.pricing;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.IdGenerator;
import sn.fidju.shared.PhoneNumber;
import sn.fidju.tracking.ServiceZones;

/**
 * Création d'une estimation du prix ({@code createPriceEstimate}, L1-RID-02 partie 1 ; ADR 0007). Interne au module ;
 * le module {@code ride} contrôle une estimation par {@link PriceEstimates}.
 *
 * <p>Dans l'ordre : durée de validité configurée (sinon erreur serveur, rien d'écrit) ; départ et arrivée dans la zone
 * de service ({@code 422 OUTSIDE_SERVICE_AREA}, y compris sans aucune zone de service enregistrée) ; code promotionnel
 * vérifié par {@link PromoCodeVerification} ({@code 422 PROMO_CODE_INVALID}, {@code PROMO_CODE_EXHAUSTED} ou
 * {@code PROMO_CODE_PASSENGER_LIMIT_REACHED}), sous la limite des refus du compte tenue par {@link PromoCodeAttempts}
 * ({@code 429 RATE_LIMITED} au-delà ; un code accepté ne compte pas) ; puis l'estimation est écrite avec le tarif unique
 * en vigueur et la réduction du code ({@code amountDueXof} = prix - {@code discountXof}). Une estimation ne consomme aucun usage.
 *
 * <p>Ni point, ni numéro, ni code promotionnel n'est journalisé.
 */
@Service
class EstimateService {

    private static final Logger log = LoggerFactory.getLogger(EstimateService.class);

    private final EstimateRepository estimates;
    private final FareRepository fares;
    private final ServiceZones serviceZones;
    private final PricingProperties properties;
    private final PromoCodeVerification promoCodes;
    private final PromoCodeAttempts promoCodeAttempts;
    private final IdGenerator ids;
    private final Clock clock;

    EstimateService(
            EstimateRepository estimates,
            FareRepository fares,
            ServiceZones serviceZones,
            PricingProperties properties,
            PromoCodeVerification promoCodes,
            PromoCodeAttempts promoCodeAttempts,
            IdGenerator ids,
            Clock clock) {
        this.estimates = estimates;
        this.fares = fares;
        this.serviceZones = serviceZones;
        this.properties = properties;
        this.promoCodes = promoCodes;
        this.promoCodeAttempts = promoCodeAttempts;
        this.ids = ids;
        this.clock = clock;
        if (!properties.hasEstimateValidity()) {
            log.warn("{} n'est pas configurée : toute estimation du prix échouera tant qu'elle ne l'est pas.",
                    PricingProperties.ESTIMATE_VALIDITY);
        }
    }

    /**
     * Crée une estimation, dans la transaction de l'idempotence ({@link EstimateIdempotency}). Un refus métier
     * ({@link PricingException}) n'annule pas cette transaction : la réponse d'erreur y est mémorisée.
     *
     * @param customerPhone numéro du client saisi par l'opérateur, ou {@code null}
     * @param promoCode code promotionnel saisi, déjà contrôlé par {@link EstimateRules#promoCode}, ou {@code null}
     */
    @Transactional(propagation = Propagation.MANDATORY, noRollbackFor = PricingException.class)
    public PriceEstimateView create(
            UUID authorId,
            EstimateRequesterRole role,
            GeoPoint pickup,
            GeoPoint dropoff,
            PhoneNumber customerPhone,
            String promoCode) {
        var validity = properties.requiredEstimateValidity();
        checkServiceArea(pickup, dropoff);
        CurrentFare fare = fares.findCurrent().orElseThrow(FareService::noCurrentFare).toCurrentFare();
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        PromoCodeVerification.Applied applied = promoCode == null
                ? null
                : verifyPromoCode(promoCode, authorId, role, customerPhone, fare.priceXof(), now);
        long discountXof = applied == null ? 0L : applied.discountXof();
        StoredEstimate estimate = new StoredEstimate(
                ids.newId(),
                fare.id(),
                fare.priceXof(),
                discountXof,
                fare.priceXof() - discountXof,
                pickup,
                dropoff,
                authorId,
                role,
                customerPhone,
                now,
                EstimateRules.expiresAt(now, validity),
                applied == null ? null : applied.promo());
        estimates.insert(estimate);
        log.info("Estimation {} créée par le compte {} ({}) : {} XOF, tarif {}.",
                estimate.id(), authorId, role, fare.priceXof(), fare.id());
        return PriceEstimateView.of(estimate);
    }

    /**
     * Estimation sans compte ({@code createPriceEstimate} sans jeton, ADR 0061, décision 3) : même contrôle de zone et
     * même tarif en vigueur que {@link #create}, sans réduction ({@code discountXof} 0, {@code amountDueXof} = prix,
     * code promotionnel {@code null}). <strong>Rien n'est écrit</strong> : ni estimation, ni points, ni réponse mémorisée.
     * L'identifiant est généré pour respecter le schéma mais ne désigne aucune estimation : {@link PriceEstimates#check}
     * le traite comme inconnu. Ni point ni identifiant d'appelant n'est journalisé.
     */
    @Transactional(readOnly = true)
    public PriceEstimateView quote(GeoPoint pickup, GeoPoint dropoff) {
        var validity = properties.requiredEstimateValidity();
        checkServiceArea(pickup, dropoff);
        CurrentFare fare = fares.findCurrent().orElseThrow(FareService::noCurrentFare).toCurrentFare();
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        // Jamais passée au dépôt : sans auteur, sans numéro de client.
        StoredEstimate unsaved = new StoredEstimate(
                ids.newId(),
                fare.id(),
                fare.priceXof(),
                0L,
                fare.priceXof(),
                pickup,
                dropoff,
                null,
                null,
                null,
                now,
                EstimateRules.expiresAt(now, validity),
                null);
        return PriceEstimateView.of(unsaved);
    }

    /**
     * Vérifie le code sous la limite des refus du compte : seul un code refusé est compté. Un rejeu idempotent n'arrive
     * pas ici.
     */
    private PromoCodeVerification.Applied verifyPromoCode(
            String promoCode,
            UUID authorId,
            EstimateRequesterRole role,
            PhoneNumber customerPhone,
            long priceXof,
            Instant now) {
        promoCodeAttempts.requireWithinLimit(authorId);
        try {
            // Passager du code : le compte du passager appelant, ou le numéro du client saisi par l'opérateur.
            return promoCodes.verify(
                    promoCode,
                    role == EstimateRequesterRole.PASSENGER ? authorId : null,
                    role == EstimateRequesterRole.OPERATOR ? customerPhone : null,
                    priceXof,
                    now);
        } catch (PricingException refusal) {
            promoCodeAttempts.recordRefusal(authorId);
            throw refusal;
        }
    }

    private void checkServiceArea(GeoPoint pickup, GeoPoint dropoff) {
        boolean pickupIn = serviceZones.isInServiceArea(pickup);
        boolean dropoffIn = serviceZones.isInServiceArea(dropoff);
        if (pickupIn && dropoffIn) {
            return;
        }
        String detail;
        if (!pickupIn && !dropoffIn) {
            detail = "Le départ et l'arrivée sont hors de la zone de service.";
        } else if (!pickupIn) {
            detail = "Le départ est hors de la zone de service.";
        } else {
            detail = "L'arrivée est hors de la zone de service.";
        }
        throw PricingException.rejected(PricingErrorCode.OUTSIDE_SERVICE_AREA, detail);
    }
}
