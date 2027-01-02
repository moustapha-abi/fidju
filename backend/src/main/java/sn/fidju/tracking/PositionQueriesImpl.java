package sn.fidju.tracking;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.shared.GeoPoint;

/**
 * Implémentation de l'API publique {@link PositionQueries}, sur le dépôt interne des positions.
 *
 * <p><strong>Ancienneté</strong> (décision du product owner titulaire du 21 novembre 2026, question Q2 de la PR #364,
 * option B) : quand le délai de la tablette silencieuse est saisi ({@code silentTabletThresholdSeconds} des paramètres de suivi), un service dont la dernière position
 * en service a été reçue par le serveur il y a <strong>plus</strong> que ce délai est écarté (strictement plus que le
 * délai, comme {@link SilentTabletAlerts#isSilent} ; exactement le délai reste retenu). La référence diffère pourtant
 * de celle de l'alerte : l'alerte prend le maximum de {@code received_at} du service, le filtre le {@code received_at}
 * de la dernière position <em>mesurée</em>. Le filtre n'est jamais plus permissif que l'alerte (même seuil, même
 * horloge, même borne) et il est plus strict quand la dernière position mesurée est arrivée avant une position plus
 * ancienne. Même source de seuil ({@link TrackingSettingsStore#silentTabletThreshold()}, lu à chaque appel),
 * même horloge du cœur et même heure, la <strong>réception</strong> ({@code received_at}, ADR 0015, point 6), pas
 * l'heure de mesure de l'appareil, qui peut être fausse ou en retard après une coupure. Sans seuil saisi, aucun filtre
 * et aucune valeur par défaut n'est inventée.
 */
@Component
class PositionQueriesImpl implements PositionQueries {

    private final PositionRepository positions;
    private final TrackingSettingsStore settings;
    private final Clock clock;

    PositionQueriesImpl(PositionRepository positions, TrackingSettingsStore settings, Clock clock) {
        this.positions = positions;
        this.settings = settings;
        this.clock = clock;
    }

    @Override
    @Transactional(readOnly = true)
    public List<VehiclePosition> findOnDutyWithin(Collection<ShiftOnVehicle> shifts, GeoPoint center, int radiusMeters) {
        Objects.requireNonNull(shifts, "shifts");
        Objects.requireNonNull(center, "center");
        if (radiusMeters < 1) {
            throw new IllegalArgumentException("Le rayon est d'au moins 1 mètre.");
        }
        return positions.findLatestOnDutyWithin(shifts, center, radiusMeters, receivedNotBefore());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<VehiclePosition> findLatestOfShift(ShiftOnVehicle shift) {
        Objects.requireNonNull(shift, "shift");
        return positions.findLatestOfShift(shift.vehicleId(), shift.shiftId(), shift.startedAt())
                .map(position -> new VehiclePosition(position.vehicleId(), position.point(), position.recordedAt()));
    }

    /** Réception la plus ancienne encore acceptée ; nulle sans seuil fixé (aucun filtre). */
    private Instant receivedNotBefore() {
        return settings.silentTabletThreshold()
                .map(threshold -> receivedNotBefore(clock.instant().truncatedTo(ChronoUnit.MILLIS), threshold))
                .orElse(null);
    }

    /** Instant avant lequel une réception rend la tablette silencieuse ({@link SilentTabletAlerts#isSilent}). */
    static Instant receivedNotBefore(Instant now, Duration threshold) {
        return now.minus(threshold);
    }
}
