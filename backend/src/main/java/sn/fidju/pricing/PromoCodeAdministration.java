package sn.fidju.pricing;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.shared.IdGenerator;

/**
 * Administration des codes promotionnels (L1-PRC-02, partie 1). Interne au module.
 *
 * <p>Chaque création et chaque modification écrit, dans la même transaction, une ligne du journal {@code
 * promo_code_changes} : qui, quand, avant, après. Des valeurs identiques à celles en vigueur ne changent rien et ne sont
 * pas journalisées. Le journal applicatif ne reçoit que des identifiants, jamais le code ni la description.
 *
 * <p>Un refus métier ({@link PricingException}) est levé avant toute écriture : la transaction n'est pas annulée, pour
 * que la réponse puisse être mémorisée avec sa clé d'idempotence.
 */
@Service
@Transactional(noRollbackFor = PricingException.class)
class PromoCodeAdministration {

    private static final Logger log = LoggerFactory.getLogger(PromoCodeAdministration.class);

    private static final String CURSOR_KIND = "p1";

    private final PromoCodeStore store;
    private final FareService fares;
    private final ObjectMapper mapper;
    private final IdGenerator ids;
    private final Clock clock;

    PromoCodeAdministration(
            PromoCodeStore store, FareService fares, ObjectMapper mapper, IdGenerator ids, Clock clock) {
        this.store = store;
        this.fares = fares;
        this.mapper = mapper;
        this.ids = ids;
        this.clock = clock;
    }

    /**
     * {@code createPromoCode}.
     *
     * @throws PricingException {@code VALIDATION_ERROR} (montant au moins égal au tarif en vigueur) ou {@code
     *     PROMO_CODE_ALREADY_EXISTS}
     */
    public PromoCode create(PromoCode.State state) {
        UUID author = PricingActor.requiredUserId();
        requireAmountBelowFare(state);
        UUID id = ids.newId();
        Instant now = now();
        if (!store.insert(id, state, author, now)) {
            throw PricingException.rejected(
                    PricingErrorCode.PROMO_CODE_ALREADY_EXISTS, "Ce code promotionnel existe déjà.");
        }
        store.journal(ids.newId(), id, author, now, null, json(state));
        log.info("Code promotionnel {} créé par le compte {}.", id, author);
        return store.find(id).orElseThrow().promoCode();
    }

    /** {@code getPromoCode}. */
    @Transactional(readOnly = true)
    public PromoCode get(UUID id) {
        return store.find(id).orElseThrow(PromoCodeAdministration::unknown).promoCode();
    }

    /**
     * {@code updatePromoCode} : seuls les champs présents sont modifiés.
     *
     * @param changes champs contrôlés par {@link PromoCodeRules#changes}
     * @throws PricingException {@code RESOURCE_NOT_FOUND}, {@code VALIDATION_ERROR} (incohérence avec les valeurs en
     *     vigueur, ou nouveau montant au moins égal au tarif en vigueur) ou {@code PROMO_CODE_NOT_EDITABLE}
     *     (réduction d'un code déjà utilisé)
     */
    public PromoCode update(UUID id, Map<String, Object> changes) {
        UUID author = PricingActor.requiredUserId();
        PromoCodeStore.Row row = store.findForUpdate(id).orElseThrow(PromoCodeAdministration::unknown);
        PromoCode.State before = row.promoCode().state();
        PromoCode.State after = PromoCodeRules.apply(before, changes);
        if (after.equals(before)) {
            return row.promoCode();
        }
        boolean discountChanged = !Objects.equals(before.discountAmountXof(), after.discountAmountXof())
                || !Objects.equals(before.discountPercent(), after.discountPercent());
        if (discountChanged && row.firstUsedAt() != null) {
            throw PricingException.rejected(
                    PricingErrorCode.PROMO_CODE_NOT_EDITABLE,
                    "La réduction d'un code déjà utilisé ne peut plus être modifiée.");
        }
        if (discountChanged) {
            requireAmountBelowFare(after);
        }
        store.update(id, after);
        store.journal(ids.newId(), id, author, now(), json(before), json(after));
        log.info("Code promotionnel {} modifié par le compte {}.", id, author);
        return store.find(id).orElseThrow().promoCode();
    }

    /**
     * {@code listPromoCodes} : date de création décroissante, puis identifiant décroissant.
     *
     * @param code recherche exacte, insensible à la casse ; {@code null} : pas de filtre
     */
    @Transactional(readOnly = true)
    public PromoCode.Page list(Boolean active, String code, String cursor, Integer limit) {
        int size = FareRules.pageLimit(limit);
        FareCursor.Key after = FareCursor.read(CURSOR_KIND, cursor);
        if (code != null && code.length() > PromoCodeRules.CODE_MAX_LENGTH) {
            throw PricingException.invalid("code", "Le code compte 30 caractères au plus.");
        }
        if (code != null && !PromoCodeRules.isCode(code)) {
            // Aucun code enregistré ne peut avoir cette forme.
            return new PromoCode.Page(List.of(), null);
        }
        List<PromoCode> found = store.findPageBefore(
                after == null ? FareCursor.LAST_INSTANT : after.effectiveFrom(),
                after == null ? FareCursor.MAX_ID : after.id(),
                active,
                code == null ? null : PromoCodeRules.normalize(code),
                size + 1);
        if (found.size() <= size) {
            return new PromoCode.Page(found, null);
        }
        List<PromoCode> items = found.subList(0, size);
        PromoCode last = items.get(size - 1);
        return new PromoCode.Page(items, FareCursor.of(CURSOR_KIND, last.createdAt(), last.id()));
    }

    /** Tarif en vigueur lu dans la transaction de l'écriture. */
    private void requireAmountBelowFare(PromoCode.State state) {
        if (state.discountAmountXof() != null) {
            PromoCodeRules.requireAmountBelowFare(state.discountAmountXof(), fares.currentFare().priceXof());
        }
    }

    private static PricingException unknown() {
        return PricingException.rejected(PricingErrorCode.RESOURCE_NOT_FOUND, "Code promotionnel introuvable.");
    }

    private String json(PromoCode.State state) {
        try {
            return mapper.writeValueAsString(state);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Code promotionnel non sérialisable.", e);
        }
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
