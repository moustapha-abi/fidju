package sn.fidju.payment;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Durée de séjour d'une course impayée dans {@code listUnpaidRides} (préfixe {@code fidju.payment}), fixée par l'ADR
 * 0061, décision 9 : 90 jours. C'est la valeur de {@code PaymentSettings.unpaidRideListingDays} du contrat (3.8.0). Les
 * paramètres d'administration ({@code getPaymentSettings}, {@code updatePaymentSettings}) ne sont pas encore dans le
 * cœur : cette propriété donne la valeur en vigueur en attendant la table des paramètres, qui la remplacera. Une valeur
 * hors de 1 à 364 empêche le cœur de démarrer, avec un message qui nomme la propriété.
 *
 * @param unpaidRideListingDays nombre de jours de 24 heures, comptés depuis la fin de la course, pendant lesquels une
 *     course impayée reste dans la liste ; de 1 à 364 (au plus 364 jours : la course est anonymisée à 12 mois, issue
 *     #322)
 */
@ConfigurationProperties("fidju.payment")
record UnpaidRideListingProperties(@DefaultValue("90") int unpaidRideListingDays) {

    /** Valeur décidée par l'ADR 0061, décision 9. */
    static final int DECIDED_DAYS = 90;

    static final int MIN_DAYS = 1;
    static final int MAX_DAYS = 364;

    UnpaidRideListingProperties {
        if (unpaidRideListingDays < MIN_DAYS || unpaidRideListingDays > MAX_DAYS) {
            throw new IllegalArgumentException("fidju.payment.unpaid-ride-listing-days doit être compris entre "
                    + MIN_DAYS + " et " + MAX_DAYS + " jours (valeur reçue : " + unpaidRideListingDays + ").");
        }
    }

    /**
     * Message d'avertissement du démarrage quand la valeur diffère de la valeur décidée (90 jours), {@code null}
     * sinon. Toute autre valeur impose de mettre à jour au préalable la politique de confidentialité et le registre des
     * traitements (avis de l'agent conformité). Aucune donnée personnelle.
     */
    static String warningFor(int days) {
        if (days == DECIDED_DAYS) {
            return null;
        }
        return "fidju.payment.unpaid-ride-listing-days = " + days + " jours, au lieu de " + DECIDED_DAYS
                + " (ADR 0061, décision 9) : toute autre valeur impose de mettre à jour au préalable la politique de"
                + " confidentialité et le registre des traitements.";
    }
}
