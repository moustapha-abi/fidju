package sn.fidju.tracking;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Lot de positions envoyé sous l'identité du chauffeur ({@code PositionBatch} du contrat, rôle {@code DRIVER}) : le
 * service est obligatoire et le lot contient au moins un point. Les points gardent l'ordre de l'envoi.
 */
record PositionBatch(UUID shiftId, List<SubmittedPoint> points) {

    PositionBatch {
        Objects.requireNonNull(shiftId, "shiftId");
        points = List.copyOf(points);
        if (points.isEmpty()) {
            throw new IllegalArgumentException("Lot vide.");
        }
    }

    /** Forme canonique du lot pour l'empreinte d'idempotence : service, puis chaque point dans l'ordre de l'envoi. */
    String fingerprint() {
        StringBuilder text = new StringBuilder("shift=").append(shiftId);
        for (SubmittedPoint point : points) {
            text.append('\n').append(point.canonical());
        }
        return text.toString();
    }

    /** Ni coordonnée ni heure de mesure dans un journal. */
    @Override
    public String toString() {
        return "PositionBatch[shiftId=" + shiftId + ", points=" + points.size() + "]";
    }
}
