package sn.fidju.safety;

import sn.fidju.ride.RideQueries.RideParties;

/**
 * Règles de {@code reportRideIssue} (L1-SAF-02, partie 4) : contrôle du corps, course signalable, empreinte
 * d'idempotence. Sans accès à la base. L'appartenance de l'appelant à la course est celle de
 * {@link SafetyRules#raisingRole}, la même que pour {@code rateRide}.
 */
final class SafetyReportRules {

    /** Longueur maximale de la description, en caractères ({@code ReportCreate.description.maxLength}). */
    static final int DESCRIPTION_MAX_LENGTH = 2000;

    private SafetyReportRules() {}

    /**
     * Contrôle du corps : {@code rideId} et {@code description} obligatoires, description de 1 à 2000 caractères. Une
     * description vide ou blanche est refusée (un signalement sans texte n'a rien à traiter). Le caractère nul, que la
     * base ne peut pas conserver, est refusé. Les messages ne recopient jamais la description.
     *
     * @throws SafetyException {@code 400 VALIDATION_ERROR} sur le champ en cause
     */
    static SafetyReportOrder order(SafetyReportBody body) {
        if (body.rideId() == null) {
            throw SafetyException.invalid("rideId", "Le champ rideId est obligatoire.");
        }
        String description = body.description();
        if (description == null) {
            throw SafetyException.invalid("description", "Le champ description est obligatoire.");
        }
        if (description.isBlank()) {
            throw SafetyException.invalid("description", "La description ne peut pas être vide.");
        }
        if (description.codePointCount(0, description.length()) > DESCRIPTION_MAX_LENGTH) {
            throw SafetyException.invalid("description", "La description est limitée à 2000 caractères.");
        }
        if (description.indexOf('\u0000') >= 0) {
            throw SafetyException.invalid("description", "La description contient un caractère non autorisé.");
        }
        return new SafetyReportOrder(body.rideId(), description);
    }

    /**
     * Une course se signale une fois close : {@code TERMINEE} ou {@code PAYEE}, ou {@code ANNULEE} après attribution
     * d'un chauffeur (contrat, {@code reportRideIssue}). Une course annulée avant toute attribution n'a pas de
     * chauffeur : elle n'est pas signalable.
     */
    static boolean isReportable(RideParties ride) {
        return switch (ride.status()) {
            case TERMINEE, PAYEE -> true;
            case ANNULEE -> ride.driverId() != null;
            default -> false;
        };
    }

    /**
     * Forme canonique de la requête pour l'idempotence : la course et la description. Seule son empreinte SHA-256 est
     * conservée. Deux requêtes de même clé et de corps différents sont deux requêtes :
     * {@code 422 IDEMPOTENCY_KEY_REUSED}.
     */
    static String fingerprint(SafetyReportOrder order) {
        return "rideId=" + order.rideId() + "|description=" + order.description();
    }
}
