package sn.fidju.dispatch;

/**
 * Statut d'une proposition de course ({@code DispatchOfferStatus} du contrat, colonne {@code dispatch_offers.status},
 * migration V34). {@code PENDING} est le seul statut non final. {@code EXPIRED} et {@code WITHDRAWN} sont écrits par le
 * cœur (partie 4a) ; {@code ACCEPTED} et {@code DECLINED} par les réponses du chauffeur (partie 4b).
 */
enum OfferStatus {
    PENDING,
    ACCEPTED,
    DECLINED,
    EXPIRED,
    WITHDRAWN
}
