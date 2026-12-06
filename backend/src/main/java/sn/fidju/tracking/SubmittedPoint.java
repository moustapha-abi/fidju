package sn.fidju.tracking;

import java.time.Instant;

/**
 * Point reçu dans un lot ({@code PositionPoint} du contrat), tel que lu, avant contrôle : un champ absent vaut
 * {@code null}. L'heure de mesure est déjà tronquée à la milliseconde (ADR 0015, point 2).
 *
 * <p>Position d'un tricycle conduit par un salarié : {@link #toString()} ne montre ni les coordonnées, ni la vitesse, ni
 * le cap, ni la précision.
 *
 * @param index position du point dans le lot envoyé ({@code rejected[].index})
 * @param source source reçue, {@code null} si absente (facultative dans le contrat) : voir {@link #effectiveSource()}
 */
record SubmittedPoint(
        int index,
        Instant recordedAt,
        Double lat,
        Double lng,
        PositionSource source,
        Double speedMetersPerSecond,
        Double headingDegrees,
        Double accuracyMeters) {

    /**
     * Source retenue pour le point : la source reçue si elle est présente, sinon {@code TABLET}. Le contrat rend
     * {@code source} facultative et la déduit de l'appelant, toujours {@code TABLET} sur {@code submitPositions} ; une
     * source présente et autre que {@code TABLET} reste rejetée ({@code SOURCE_NOT_ALLOWED}).
     */
    PositionSource effectiveSource() {
        return source == null ? PositionSource.TABLET : source;
    }

    /**
     * Forme canonique du point pour l'empreinte d'idempotence : même point, même texte, quelle que soit l'écriture JSON
     * des nombres ({@code 12} ou {@code 12.0}).
     */
    String canonical() {
        return recordedAt + "|" + effectiveSource() + "|" + lat + "|" + lng + "|" + speedMetersPerSecond + "|" + headingDegrees
                + "|" + accuracyMeters;
    }

    /** Ni coordonnée, ni vitesse, ni cap dans un journal. */
    @Override
    public String toString() {
        return "SubmittedPoint[index=" + index + ", source=" + source + ", coordonnées masquées]";
    }
}
