package sn.fidju.dispatch;

/**
 * Statut d'une proposition de course ({@code DispatchOfferStatus} du contrat, colonne {@code dispatch_offers.status},
 * migration V34). {@code PENDING} est le seul statut non final. La partie 4a n'écrit que {@code EXPIRED} et
 * {@code WITHDRAWN} ; {@code ACCEPTED} et {@code DECLINED} viennent avec les routes de réponse du chauffeur (partie 4b).
 */
enum OfferStatus {
    PENDING,
    ACCEPTED,
    DECLINED,
    EXPIRED,
    WITHDRAWN
}
