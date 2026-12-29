package sn.fidju.driver;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.OptionalInt;

/**
 * Règle de l'alerte d'expiration du permis (L1-DRV-03), en jours du fuseau métier. Un permis est expiré quand sa date
 * d'expiration est passée ; le jour même, il ne l'est pas encore.
 */
final class DriverLicenseNoticeRules {

    private DriverLicenseNoticeRules() {}

    /**
     * Vrai si le permis demande une alerte.
     *
     * @param noticeDays préavis saisi ({@code licenseExpiryNoticeDays}), vide s'il ne l'a jamais été
     */
    static boolean needsAlert(LocalDate expiresOn, LocalDate today, OptionalInt noticeDays) {
        Objects.requireNonNull(expiresOn, "expiresOn");
        Objects.requireNonNull(today, "today");
        if (noticeDays.isEmpty()) {
            return needsAlertWithoutNotice(expiresOn, today);
        }
        // Expiré compris : le nombre de jours restants est alors négatif.
        return ChronoUnit.DAYS.between(today, expiresOn) <= noticeDays.getAsInt();
    }

    /**
     * Préavis jamais saisi : question 121 du contrat, option B retenue par le product owner titulaire le 29 décembre
     * 2026 (alerte pour un permis déjà expiré seulement).
     */
    private static boolean needsAlertWithoutNotice(LocalDate expiresOn, LocalDate today) {
        return expiresOn.isBefore(today);
    }
}
