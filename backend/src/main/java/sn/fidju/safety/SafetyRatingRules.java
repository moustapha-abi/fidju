package sn.fidju.safety;

import java.util.Optional;
import java.util.UUID;
import sn.fidju.account.Role;
import sn.fidju.ride.RideQueries.RideParties;
import sn.fidju.ride.RideStatus;

/**
 * Règles de {@code rateRide} (L1-SAF-02, partie 1) : contrôle du corps, course notable, personne notée, empreinte
 * d'idempotence. Sans accès à la base.
 */
final class SafetyRatingRules {

    /** Longueur maximale du commentaire, en caractères ({@code RatingCreate.comment.maxLength}). */
    static final int COMMENT_MAX_LENGTH = 1000;

    static final int SCORE_MIN = 1;
    static final int SCORE_MAX = 5;

    private SafetyRatingRules() {}

    /**
     * Contrôle du corps : {@code rideId} et {@code score} obligatoires, note entière de 1 à 5, commentaire de 1000
     * caractères au plus. Un commentaire vide ou blanc est un commentaire absent. Le caractère nul, que la base ne peut
     * pas conserver, est refusé.
     *
     * @throws SafetyException {@code 400 VALIDATION_ERROR} sur le champ en cause
     */
    static SafetyRatingOrder order(SafetyRatingBody body) {
        if (body.rideId() == null) {
            throw SafetyException.invalid("rideId", "Le champ rideId est obligatoire.");
        }
        if (body.score() == null) {
            throw SafetyException.invalid("score", "Le champ score est obligatoire.");
        }
        if (body.score() < SCORE_MIN || body.score() > SCORE_MAX) {
            throw SafetyException.invalid("score", "La note est un entier de 1 à 5.");
        }
        String comment = body.comment();
        if (comment != null) {
            if (comment.codePointCount(0, comment.length()) > COMMENT_MAX_LENGTH) {
                throw SafetyException.invalid("comment", "Le commentaire est limité à 1000 caractères.");
            }
            if (comment.indexOf('\u0000') >= 0) {
                throw SafetyException.invalid("comment", "Le commentaire contient un caractère non autorisé.");
            }
            if (comment.isBlank()) {
                comment = null;
            }
        }
        return new SafetyRatingOrder(body.rideId(), body.score(), comment);
    }

    /** Une course se note une fois terminée : {@code TERMINEE} ou {@code PAYEE} (contrat, {@code rateRide}). */
    static boolean isRateable(RideStatus status) {
        return status == RideStatus.TERMINEE || status == RideStatus.PAYEE;
    }

    /**
     * Personne notée par l'auteur : le chauffeur attribué pour le passager ; le compte du passager pour le chauffeur,
     * vide pour une course sans compte passager (course hélée, course saisie par l'opérateur), que le chauffeur peut
     * noter quand même ({@code Rating.targetUserId} absente pour un client sans compte).
     *
     * @param raterRole rôle de l'auteur, {@code PASSENGER} ou {@code DRIVER} ({@link SafetyRules#raisingRole})
     */
    static Optional<UUID> target(Role raterRole, RideParties ride) {
        return Optional.ofNullable(raterRole == Role.PASSENGER ? ride.driverId() : ride.passengerId());
    }

    /**
     * Forme canonique de la requête pour l'idempotence : la course, la note et le commentaire. Seule son empreinte
     * SHA-256 est conservée. Deux requêtes de même clé et de corps différents sont deux requêtes :
     * {@code 422 IDEMPOTENCY_KEY_REUSED}.
     */
    static String fingerprint(SafetyRatingOrder order) {
        return "rideId=" + order.rideId() + "|score=" + order.score() + "|comment="
                + (order.comment() == null ? "-" : "+" + order.comment());
    }
}
