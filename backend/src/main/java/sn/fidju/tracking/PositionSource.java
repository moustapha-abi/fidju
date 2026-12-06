package sn.fidju.tracking;

/**
 * Source d'une position ({@code PositionSource} du contrat). {@code TABLET} : tablette du tricycle, seule source au
 * pilote (ADR 0003) ; sur {@code submitPositions}, une source absente vaut {@code TABLET} (contrat : facultative, déduite
 * de l'appelant). {@code GPS_DEVICE} : boîtier GPS, réservé à un lot ultérieur, refusé sur
 * {@code submitPositions} ({@code SOURCE_NOT_ALLOWED}).
 */
enum PositionSource {
    TABLET,
    GPS_DEVICE
}
