package sn.fidju.tracking;

import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Schéma {@code HeldDriverActionsReport}, contrôlé : forme du corps de {@code reportHeldDriverActions}. Les heures sont
 * celles du téléphone, <strong>telles qu'envoyées</strong> ; le service les tronque et les ramène à l'heure de réception.
 */
record HeldDriverActionsReport(Instant reportedAt, Instant countersStartedAt, List<Driver> drivers) {

    static final int MAX_DRIVERS = 10;

    /** {@code maxItems} des listes par type : un élément par type au plus. */
    static final int MAX_TYPES = 9;

    /** Heures admises du téléphone, bornes comprises : au-delà, PostgreSQL ne peut pas les garder. */
    static final Instant EARLIEST = Instant.parse("1970-01-01T00:00:00Z");

    static final Instant LATEST = Instant.parse("9999-12-31T23:59:59Z");

    HeldDriverActionsReport {
        drivers = List.copyOf(drivers);
    }

    /** Forme canonique du signalement, pour l'empreinte de la clé d'idempotence : jamais journalisée. */
    String fingerprint() {
        StringBuilder text = new StringBuilder("reportedAt=" + reportedAt + "|countersStartedAt=" + countersStartedAt);
        for (Driver driver : drivers) {
            text.append("\n").append(driver.driverId()).append('|').append(driver.shiftId()).append('|')
                    .append(driver.held().byType()).append('|').append(driver.oldestHeldAt()).append('|')
                    .append(driver.expiredTotals().byType());
            // Ajoutée seulement si elle est envoyée : l'empreinte d'un signalement sans elle reste celle d'avant 3.29.0.
            if (driver.oldestHeldSafetyAlertAt() != null) {
                text.append('|').append(driver.oldestHeldSafetyAlertAt());
            }
        }
        return text.toString();
    }

    /** Données d'activité des chauffeurs : seul leur nombre est montré. */
    @Override
    public String toString() {
        return "HeldDriverActionsReport[chauffeurs=" + drivers.size() + "]";
    }

    /**
     * Ce que le téléphone garde pour un chauffeur.
     *
     * @param shiftId service connu du téléphone, {@code null} sinon
     * @param oldestHeldAt {@code null} si et seulement si {@code held} est vide
     * @param oldestHeldSafetyAlertAt {@code null} sans {@code SAFETY_ALERT} gardée, ou d'un téléphone qui ne l'envoie
     *     pas encore
     * @param expiredTotals totaux cumulés des actions supprimées à 72 heures, pas un écart
     */
    record Driver(
            UUID driverId,
            UUID shiftId,
            HeldDriverActionCounts held,
            Instant oldestHeldAt,
            Instant oldestHeldSafetyAlertAt,
            HeldDriverActionCounts expiredTotals) {

        @Override
        public String toString() {
            return "Driver[comptes masqués]";
        }
    }

    /** Corps tel que reçu. */
    record Request(Instant reportedAt, Instant countersStartedAt, List<DriverRequest> drivers) {

        @Override
        public String toString() {
            return "HeldDriverActionsReport.Request[chauffeurs=" + (drivers == null ? 0 : drivers.size()) + "]";
        }

        /**
         * @throws PositionException {@code VALIDATION_ERROR} : champ obligatoire absent, heure hors de
         *     {@link #EARLIEST} à {@link #LATEST}, liste trop longue, chauffeur ou
         *     type répété, compte nul ou négatif, {@code oldestHeldAt} incohérent avec {@code heldActions},
         *     {@code oldestHeldSafetyAlertAt} sans {@code SAFETY_ALERT} dans {@code heldActions}, ou
         *     {@code countersStartedAt} postérieur à {@code reportedAt}
         */
        HeldDriverActionsReport validated() {
            required(reportedAt, "reportedAt");
            required(countersStartedAt, "countersStartedAt");
            required(drivers, "drivers");
            bounded(reportedAt, "reportedAt");
            bounded(countersStartedAt, "countersStartedAt");
            // Deux heures de la même horloge, celle du téléphone, comparées avant tout ajustement.
            if (countersStartedAt.isAfter(reportedAt)) {
                throw PositionException.invalid(
                        "countersStartedAt", "Le champ countersStartedAt ne peut pas être postérieur à reportedAt.");
            }
            if (drivers.size() > MAX_DRIVERS) {
                throw PositionException.invalid("drivers", "Au plus " + MAX_DRIVERS + " chauffeurs.");
            }
            List<Driver> result = new ArrayList<>(drivers.size());
            Set<UUID> seen = new HashSet<>();
            for (int index = 0; index < drivers.size(); index++) {
                String path = "drivers[" + index + "]";
                DriverRequest driver = drivers.get(index);
                required(driver, path);
                required(driver.driverId(), path + ".driverId");
                if (!seen.add(driver.driverId())) {
                    throw PositionException.invalid(path + ".driverId", "Chaque chauffeur figure au plus une fois.");
                }
                HeldDriverActionCounts held = counts(driver.heldActions(), path + ".heldActions");
                if (held.isEmpty() != (driver.oldestHeldAt() == null)) {
                    throw PositionException.invalid(
                            path + ".oldestHeldAt",
                            "Le champ oldestHeldAt est obligatoire si heldActions n'est pas vide, et absent sinon.");
                }
                if (driver.oldestHeldAt() != null) {
                    bounded(driver.oldestHeldAt(), path + ".oldestHeldAt");
                }
                // Obligatoire avec une SAFETY_ALERT, mais son absence est admise (téléphone pas encore à jour).
                if (driver.oldestHeldSafetyAlertAt() != null) {
                    String field = path + ".oldestHeldSafetyAlertAt";
                    if (held.count(HeldDriverActionType.SAFETY_ALERT) == 0) {
                        throw PositionException.invalid(
                                field, "Le champ oldestHeldSafetyAlertAt exige une SAFETY_ALERT dans heldActions.");
                    }
                    bounded(driver.oldestHeldSafetyAlertAt(), field);
                }
                result.add(new Driver(
                        driver.driverId(),
                        driver.shiftId(),
                        held,
                        driver.oldestHeldAt(),
                        driver.oldestHeldSafetyAlertAt(),
                        counts(driver.expiredActionTotals(), path + ".expiredActionTotals")));
            }
            return new HeldDriverActionsReport(reportedAt, countersStartedAt, result);
        }

        private static HeldDriverActionCounts counts(List<HeldDriverActionCounts.Item> items, String path) {
            required(items, path);
            if (items.size() > MAX_TYPES) {
                throw PositionException.invalid(path, "Au plus " + MAX_TYPES + " éléments.");
            }
            Map<HeldDriverActionType, Integer> counts = new EnumMap<>(HeldDriverActionType.class);
            for (HeldDriverActionCounts.Item item : items) {
                required(item, path);
                required(item.type(), path + ".type");
                if (item.count() == null || item.count() < 1) {
                    throw PositionException.invalid(path + ".count", "Le champ count vaut au moins 1.");
                }
                if (counts.put(item.type(), item.count()) != null) {
                    throw PositionException.invalid(path, "Chaque type figure au plus une fois.");
                }
            }
            return new HeldDriverActionCounts(counts);
        }

        private static void bounded(Instant value, String field) {
            if (value.isBefore(EARLIEST) || value.isAfter(LATEST)) {
                throw PositionException.invalid(field, "Le champ " + field + " est hors des dates admises.");
            }
        }

        private static void required(Object value, String field) {
            if (value == null) {
                throw PositionException.invalid(field, "Le champ " + field + " est obligatoire.");
            }
        }
    }

    /** Schéma {@code HeldDriverActions} tel que reçu. */
    record DriverRequest(
            UUID driverId,
            UUID shiftId,
            List<HeldDriverActionCounts.Item> heldActions,
            Instant oldestHeldAt,
            Instant oldestHeldSafetyAlertAt,
            List<HeldDriverActionCounts.Item> expiredActionTotals) {

        @Override
        public String toString() {
            return "HeldDriverActions[comptes masqués]";
        }
    }
}
