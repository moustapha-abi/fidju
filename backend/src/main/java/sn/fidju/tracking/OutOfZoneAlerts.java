package sn.fidju.tracking;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.driver.ShiftPeriod;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.IdGenerator;
import sn.fidju.tracking.AlertRepository.NewOutOfZoneAlert;
import sn.fidju.tracking.PositionRepository.NewPosition;

/**
 * Alerte « sortie de la zone de service pendant un service » ({@link AlertType#OUT_OF_ZONE}, L1-TRK-03, partie 3a).
 * La circulation hors service ({@code OFF_DUTY_MOVEMENT}) n'est pas traitée ici.
 *
 * <p><strong>Règle</strong> : un point en service, mesuré pendant un service, est une <em>sortie</em> quand il est hors
 * de la zone de service et que le point précédent du <strong>même service</strong> (par heure de mesure) était dans la
 * zone. Le contrat ne dit rien du premier point d'un service ; l'ADR 0063 (section A, décision 1) le tranche : sans
 * point précédent dans ce service, un premier point hors zone vaut sortie. Tant que le véhicule reste hors zone, les points suivants
 * ne sont pas des sorties : pas de doublon par position. Les points hors service n'entrent jamais ici (c'est l'autre
 * alerte).
 *
 * <p><strong>Une seule alerte ouverte par service</strong> (décision du product owner titulaire du 19 novembre 2026) :
 * tant que l'alerte {@code OUT_OF_ZONE} d'un service n'est pas accusée (statut {@code OPEN}), aucune autre n'est créée
 * pour ce service, même après un retour dans la zone et une nouvelle sortie, et même pour un lot de positions renvoyé
 * après une coupure. Une nouvelle sortie après l'accusé de réception ouvre une nouvelle alerte. La règle est tenue par
 * la base (index unique partiel, migration V33) : la détection tente l'insertion et ignore le refus, sans lecture
 * préalable, donc sans fenêtre entre la lecture et l'écriture ; le verrou du véhicule ne fait que passer les lots
 * l'un après l'autre.
 *
 * <p><strong>Sans zone de service tracée</strong> : aucune alerte, on ne sort pas d'une zone qui n'existe pas. C'est
 * pourquoi la zone est lue par le dépôt interne ({@link ZoneRepository#checkServiceArea}), qui distingue « aucune zone »
 * de « point hors zone », là où {@link ServiceZones#isInServiceArea} répond {@code false} dans les deux cas.
 *
 * <p><strong>Lots renvoyés après une coupure</strong> : les points du lot sont traités dans l'ordre de leur heure de
 * mesure, après leur enregistrement, et le point précédent est lu dans les positions enregistrées du service, pas dans
 * l'ordre d'arrivée. L'alerte porte la position et l'heure de mesure ({@code positionRecordedAt}) du premier point hors
 * zone ; {@code createdAt} reste l'heure du serveur (ADR 0015, point 6). Rejouer un lot ne crée rien de plus : les points déjà
 * enregistrés ne sont pas réexaminés, et le dépôt refuse l'insertion quand le service a une alerte ouverte ou déjà une
 * alerte pour cette heure de sortie. La règle « une alerte ouverte par service » est tenue par la migration V33 ; l'état
 * de la zone se déduit des positions déjà stockées.
 *
 * <p><strong>Après le dernier accusé</strong> (ADR 0063, section A : une nouvelle alerte n'est créée qu'à une
 * nouvelle sortie après l'accusé) : aucune alerte pour une sortie mesurée avant le dernier accusé de réception d'une
 * alerte {@code OUT_OF_ZONE} du même service, par exemple un point plus ancien de l'excursion déjà alertée arrivé après
 * l'accusé. Limite acceptée : une excursion distincte, découverte tardivement et mesurée avant l'accusé, n'ouvre pas
 * d'alerte.
 *
 * <p><strong>Service clos</strong> (choix B du titulaire, 19 novembre 2026) : des points mesurés pendant le service et
 * reçus après sa fermeture peuvent encore révéler une sortie ; au plus une alerte {@code OUT_OF_ZONE} au total pour un
 * service clos, tous statuts confondus (ouverte ou accusée) : si le service en porte déjà une, rien n'est créé. Pour un
 * service ouvert, la règle reste une seule alerte ouverte à la fois (index V33). Les deux décisions sont prises sous le
 * verrou de ligne du service, pris par l'appelant avant les verrous d'alerte (voir {@code PositionService}) ; aucune
 * contrainte en base n'exprime le cas clos (l'état du service vit dans une autre table), la sérialisation par ce
 * verrou la tient.
 *
 * <p><strong>Point tardif dans la zone</strong> : pour chaque point du lot dans la zone, le point en service déjà
 * enregistré qui le suit immédiatement dans le même service (hors lot : un point du lot est examiné à son tour) est
 * réexaminé ; s'il est hors zone, il devient une sortie selon l'ordre de mesure, et l'alerte porte sa position et son
 * heure de mesure (même insertion sans doublon). Exemple : lot 1 hors zone à 08:01 et 08:03, lot 2 tardif dans la zone
 * à 08:02 : 08:03 est une sortie, mais l'alerte de 08:01 est encore ouverte, donc une seule alerte ; si elle a été
 * accusée à 08:02, une seconde alerte, à 08:03 ; accusée à 08:04, aucune (sortie mesurée avant l'accusé).
 *
 * <p>Aucune fermeture automatique : le contrat ne prévoit pas de {@code RESOLVED} pour ce type
 * ({@code acknowledgeAlert}). L'alerte se traite par l'accusé de réception. Limite connue : un point plus ancien arrivé
 * dans un lot ultérieur, hors zone, devant un point hors zone déjà alerté, ne crée rien : tant que l'alerte du service
 * est ouverte, le dépôt refuse ; une fois accusée, la sortie est antérieure à l'accusé. L'alerte déjà créée n'est pas
 * retirée.
 *
 * <p><strong>Temps réel</strong> : {@code ALERT_RAISED} sur {@code /topic/alerts} ({@link AlertMessages}), envoyé après
 * la validation de la transaction qui enregistre le lot.
 *
 * <p>Journal : identifiants de l'alerte, du véhicule, du service et du chauffeur ; jamais une coordonnée.
 */
@Component
class OutOfZoneAlerts {

    private static final Logger log = LoggerFactory.getLogger(OutOfZoneAlerts.class);

    private final ZoneRepository zones;
    private final PositionRepository positions;
    private final AlertRepository alerts;
    private final AlertMessages messages;
    private final IdGenerator ids;
    private final Clock clock;

    OutOfZoneAlerts(
            ZoneRepository zones,
            PositionRepository positions,
            AlertRepository alerts,
            AlertMessages messages,
            IdGenerator ids,
            Clock clock) {
        this.zones = zones;
        this.positions = positions;
        this.alerts = alerts;
        this.messages = messages;
        this.ids = ids;
        this.clock = clock;
    }

    /**
     * Examine les points en service d'un lot tout juste enregistré pour le service {@code shift}. Exige la transaction
     * qui enregistre le lot et doit être appelée après l'insertion des positions : le point précédent d'un point du lot
     * est alors lu dans la base, lot compris.
     *
     * <p>{@code shift} est le service relu sous son verrou de ligne par l'appelant ({@code ShiftQueries#lockShift},
     * pris avant les verrous d'alerte) : son état, ouvert ou clos, est celui sur lequel on décide.
     *
     * @return nombre d'alertes créées
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public int detectOnPositions(ShiftPeriod shift, List<NewPosition> accepted) {
        List<NewPosition> ordered = accepted.stream()
                .filter(NewPosition::onDuty)
                .sorted(Comparator.comparing(NewPosition::recordedAt))
                .toList();
        if (ordered.isEmpty()) {
            return 0;
        }
        UUID vehicleId = shift.vehicleId();
        // Verrou avant toute lecture des alertes : deux lots du véhicule qui se croisent passent l'un après l'autre.
        alerts.lockOutOfZone(vehicleId);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        Set<Instant> batchTimes = ordered.stream().map(NewPosition::recordedAt).collect(Collectors.toSet());
        boolean closed = !shift.isOpen();
        int created = 0;
        for (NewPosition position : ordered) {
            GeoPoint point = new GeoPoint(position.lat(), position.lng());
            ZoneRepository.ServiceAreaCheck check = zones.checkServiceArea(point);
            if (check.serviceZones() == 0) {
                log.debug("Aucune zone de service enregistrée : pas d'alerte de sortie de zone (véhicule {}).",
                        vehicleId);
                return created;
            }
            if (check.covered()) {
                created += examineStoredSuccessor(shift, position, batchTimes, now, closed);
                continue;
            }
            Optional<GeoPoint> previous = positions.findPointBefore(
                    vehicleId, shift.shiftId(), shift.startedAt(), position.recordedAt());
            if (!isExit(false, previous.map(before -> zones.checkServiceArea(before).covered()))) {
                continue;
            }
            created += raise(shift, point, position.recordedAt(), now, closed);
        }
        return created;
    }

    /**
     * Un point du lot est dans la zone : le point déjà enregistré qui le suit dans le même service, s'il n'est pas du
     * lot (sinon il est examiné à son tour), était peut-être jugé contre un point plus ancien. S'il est hors zone, c'est
     * désormais une sortie : alerte à sa position et à son heure de mesure.
     *
     * @return nombre d'alertes créées (0 ou 1)
     */
    private int examineStoredSuccessor(
            ShiftPeriod shift, NewPosition inside, Set<Instant> batchTimes, Instant now, boolean closed) {
        Optional<PositionRepository.MeasuredPoint> next = positions.findPointAfter(
                shift.vehicleId(), shift.shiftId(), shift.startedAt(), inside.recordedAt());
        if (next.isEmpty() || batchTimes.contains(next.get().recordedAt())) {
            return 0;
        }
        ZoneRepository.ServiceAreaCheck check = zones.checkServiceArea(next.get().point());
        if (check.serviceZones() == 0 || check.covered()) {
            return 0;
        }
        return raise(shift, next.get().point(), next.get().recordedAt(), now, closed);
    }

    /** Crée l'alerte (sans doublon : une seule ouverte par service, sous le verrou du véhicule) et annonce {@code ALERT_RAISED} ; 1 si créée. */
    private int raise(ShiftPeriod shift, GeoPoint point, Instant recordedAt, Instant now, boolean closed) {
        UUID alertId = ids.newId();
        boolean inserted = alerts.insertOutOfZone(new NewOutOfZoneAlert(
                alertId, shift.vehicleId(), shift.driverId(), shift.shiftId(), point, recordedAt, now), closed);
        if (!inserted) {
            // Alerte du service ouverte, sortie déjà alertée, mesurée avant le dernier accusé, ou service clos déjà alerté.
            log.debug("Sortie de zone sans nouvelle alerte (alerte ouverte, sortie déjà alertée, mesurée avant le dernier"
                            + " accusé, ou alerte déjà créée pour un service clos) pour le service {} (véhicule {}).",
                    shift.shiftId(), shift.vehicleId());
            return 0;
        }
        log.info("Alerte {} « sortie de zone » ouverte : véhicule {}, service {}, chauffeur {}.",
                alertId, shift.vehicleId(), shift.shiftId(), shift.driverId());
        // ALERT_RAISED sur /topic/alerts, envoyé après la validation de la transaction qui enregistre le lot.
        messages.raised(alertId);
        return 1;
    }

    /**
     * Vrai si le point est une sortie : hors de la zone alors que le point précédent du service était dans la zone, ou
     * qu'il n'y a pas de point précédent dans ce service.
     *
     * @param inside le point est dans la zone
     * @param previousInside le point précédent du service est dans la zone ; vide s'il n'y en a pas
     */
    static boolean isExit(boolean inside, Optional<Boolean> previousInside) {
        return !inside && previousInside.orElse(true);
    }
}
