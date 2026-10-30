package sn.fidju.pricing;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.shared.IdGenerator;

/**
 * Administration du tarif unique (L1-PRC-01, ADR 0007) pour les routes du module : tarif en vigueur détaillé,
 * modification, historique. Interne au module ; les autres modules lisent le tarif par {@link FareService}.
 *
 * <p>Une modification verrouille la ligne de la version en vigueur, la clôt à la date d'effet de la nouvelle version et
 * crée celle-ci, dans une seule transaction. Deux modifications concurrentes passent l'une après l'autre ; l'index
 * unique {@code fares_current_uk} garantit en dernier recours qu'il ne reste qu'une version en vigueur. Chaque
 * modification est écrite dans le journal applicatif : {@code sub} de l'auteur, ancien et nouveau montant, rien
 * d'autre. Ce n'est pas un journal d'audit (décision du product owner en attente).
 */
@Service
@Transactional
class FareAdministration {

    private static final Logger log = LoggerFactory.getLogger(FareAdministration.class);

    /**
     * Tentatives de verrouillage de la version en vigueur : chaque échec signifie qu'une autre modification vient
     * d'être validée, donc qu'une version plus récente existe à la tentative suivante.
     */
    static final int LOCK_ATTEMPTS = 10;

    private final FareRepository fares;
    private final IdGenerator ids;
    private final Clock clock;

    FareAdministration(FareRepository fares, IdGenerator ids, Clock clock) {
        this.fares = fares;
        this.ids = ids;
        this.clock = clock;
    }

    /** Tarif en vigueur avec sa date d'effet et son auteur. */
    @Transactional(readOnly = true)
    public FareRecord currentRecord() {
        return fares.findCurrent().orElseThrow(FareService::noCurrentFare).toRecord();
    }

    /**
     * Fixe un nouveau prix (opération {@code updateFare} du contrat), en vigueur dès maintenant. Un prix égal au prix
     * en vigueur ne crée pas de version : la version en vigueur est renvoyée telle quelle (un renvoi de la même requête
     * ne crée pas de doublon).
     *
     * <p>L'auteur est le {@code sub} du jeton, obligatoirement un UUID (constat C79) : sans lui, la modification est
     * refusée avant toute lecture ou écriture de la base, et le {@code sub} reçu n'est écrit nulle part.
     *
     * @return la version en vigueur après la modification
     * @throws org.springframework.security.access.AccessDeniedException si l'auteur n'est pas identifié ({@code 403})
     * @throws PricingException {@code VALIDATION_ERROR} sur {@code priceXof} inférieur à 1
     */
    public FareRecord updatePrice(long priceXof) {
        UUID author = PricingActor.requiredUserId();
        FareRules.priceXof(priceXof);
        FareEntity current = lockCurrent();
        if (current.priceXof() == priceXof) {
            log.info("Tarif inchangé ({} XOF), demandé par le compte {}.", priceXof, PricingActor.forLog(author));
            return current.toRecord();
        }
        Instant effectiveFrom = current.nextEffectiveFrom(now());
        current.closeAt(effectiveFrom);
        // La version close est écrite avant l'insertion de la nouvelle : fares_current_uk n'admet qu'une version
        // sans fin de validité, et Hibernate écrirait sinon l'insertion en premier.
        fares.saveAndFlush(current);
        FareEntity next = fares.saveAndFlush(FareEntity.create(ids.newId(), priceXof, effectiveFrom, author));
        log.info("Tarif modifié par le compte {} : {} XOF -> {} XOF (version {}).",
                PricingActor.forLog(author), current.priceXof(), priceXof, next.getId());
        return next.toRecord();
    }

    /**
     * Page de l'historique (opération {@code listFareHistory} du contrat), du plus récent au plus ancien : date d'effet
     * décroissante, puis identifiant décroissant. Le premier élément de la première page est le tarif en vigueur.
     *
     * @param cursor {@code nextCursor} de la page précédente ; {@code null} ou vide pour la première page
     * @param limit taille de la page, de 1 à 100 ; {@code null} : 20
     * @throws PricingException {@code VALIDATION_ERROR} sur {@code cursor} ou {@code limit} invalide
     */
    @Transactional(readOnly = true)
    public FareRecord.Page history(String cursor, Integer limit) {
        int size = FareRules.pageLimit(limit);
        FareCursor.Key after = FareCursor.read(cursor);
        Instant from = after == null ? FareCursor.LAST_INSTANT : after.effectiveFrom();
        UUID id = after == null ? FareCursor.MAX_ID : after.id();
        List<FareEntity> found = fares.findPageBefore(from, id, PageRequest.of(0, size + 1));
        if (found.size() <= size) {
            return new FareRecord.Page(found.stream().map(FareEntity::toRecord).toList(), null);
        }
        List<FareEntity> items = found.subList(0, size);
        FareEntity last = items.get(size - 1);
        return new FareRecord.Page(
                items.stream().map(FareEntity::toRecord).toList(), FareCursor.of(last.effectiveFrom(), last.getId()));
    }

    private FareEntity lockCurrent() {
        for (int attempt = 0; attempt < LOCK_ATTEMPTS; attempt++) {
            Optional<FareEntity> current = fares.findCurrentForUpdate();
            if (current.isPresent()) {
                return current.get();
            }
        }
        throw FareService.noCurrentFare();
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }
}
