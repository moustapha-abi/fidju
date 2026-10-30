package sn.fidju.shared;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;

/**
 * Fuseau métier du cœur (ADR 0015, point 5) : le seul fuseau dans lequel le cœur raisonne en jour local (échéance
 * d'entretien par date, journée de service, bornes d'un rapport). Lu dans la propriété {@code fidju.business-zone}
 * ({@code Africa/Dakar}), jamais déduit du fuseau du serveur.
 *
 * <p>Le code ne suppose pas que ce fuseau est UTC+0 : une date du jour se calcule toujours par {@link #today(Clock)}.
 *
 * @param zoneId fuseau IANA
 */
public record BusinessZone(ZoneId zoneId) {

    public BusinessZone {
        Objects.requireNonNull(zoneId, "zoneId");
    }

    /** Date du jour dans le fuseau métier, à l'instant donné par {@code clock}. */
    public LocalDate today(Clock clock) {
        return LocalDate.ofInstant(clock.instant(), zoneId);
    }
}
