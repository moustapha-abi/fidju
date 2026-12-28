package sn.fidju.fleet;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.hibernate.exception.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.shared.IdGenerator;

/**
 * Service applicatif du module Flotte (L1-FLT-01) : véhicules, tablettes et association d'une tablette à un véhicule.
 *
 * <p>Règles d'association (opérations {@code assignTabletToVehicle} et {@code unassignTabletFromVehicle} du contrat) :
 *
 * <ul>
 *   <li>une tablette n'est associée qu'à un seul véhicule à la fois : déjà associée à un autre véhicule,
 *       {@code TABLET_ALREADY_ASSOCIATED} (la dissocier d'abord) ;
 *   <li>un véhicule n'a qu'une tablette ({@code Vehicle.tabletId}) : véhicule qui a déjà une autre tablette, même
 *       code ;
 *   <li>associer au véhicule déjà associé, ou dissocier une tablette libre, est sans effet ;
 *   <li>refusé pendant un service ouvert sur l'un des véhicules concernés ({@code VEHICLE_IN_SHIFT}) ;
 *   <li>une tablette révoquée ne peut plus être associée, quel que soit le véhicule demandé, y compris celui auquel
 *       elle est encore associée ({@code TABLET_REVOKED_NOT_ASSIGNABLE}, contrôlé avant tous les autres refus ; ADR
 *       0041, point 4) ; elle peut toujours être dissociée.
 * </ul>
 *
 * <p>Révocation ({@code revokeTablet}, ADR 0040, point 9 ; ADR 0041, points 1 à 3) : seule l'heure de révocation est
 * posée, une fois pour toutes ; l'association et le service ouvert ne sont pas touchés. Les jetons de la tablette sont
 * refusés dès la requête suivante par la sécurité du cœur, qui relit la fiche à chaque requête
 * ({@link TabletDirectory}). L'événement {@link TabletAssociationChanged} est publié à chaque association ou dissociation effective (le module
 * {@code account} ferme alors les sessions STOMP de la tablette) ; l'événement {@link TabletRevoked} est publié à la première révocation ; le module
 * {@code account} ferme alors, après la validation, les sessions STOMP de la tablette.
 *
 * <p>Journaux : chaque modification est journalisée avec les identifiants concernés, le {@code sub} du compte qui l'a
 * faite ({@link FleetActor}) et, pour une mise à jour, les noms des champs modifiés ; jamais une valeur saisie.
 *
 * <p>Chaque modification verrouille les lignes concernées (tablette, puis véhicule) jusqu'à la fin de la transaction ;
 * les contraintes de la base ({@code tablets_vehicle_uk}, {@code tablets_imei_uk}, {@code vehicles_plate_number_uk})
 * tiennent les mêmes règles en cas de requêtes concurrentes.
 */
@Service
@Transactional
public class FleetService {

    private static final Logger log = LoggerFactory.getLogger(FleetService.class);

    private static final Sort VEHICLE_ORDER = Sort.by("plateNumber", "id");
    private static final Sort TABLET_ORDER = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id"));

    private final VehicleRepository vehicles;
    private final TabletRepository tablets;
    private final IdGenerator ids;
    private final Clock clock;
    private final ObjectProvider<VehicleShiftGuard> shiftGuards;
    private final ApplicationEventPublisher events;
    private final OdometerLedger odometerLedger;

    FleetService(
            VehicleRepository vehicles,
            TabletRepository tablets,
            IdGenerator ids,
            Clock clock,
            ObjectProvider<VehicleShiftGuard> shiftGuards,
            ApplicationEventPublisher events,
            OdometerLedger odometerLedger) {
        this.vehicles = vehicles;
        this.tablets = tablets;
        this.ids = ids;
        this.clock = clock;
        this.shiftGuards = shiftGuards;
        this.events = events;
        this.odometerLedger = odometerLedger;
    }

    // ---------------------------------------------------------------- véhicules

    /**
     * Enregistre un véhicule, sans tablette. Immatriculation déjà prise : {@code VEHICLE_PLATE_ALREADY_EXISTS}.
     *
     * <p><b>Relevé initial</b> (décision du product owner, issue #123) : le kilométrage de départ saisi devient le premier
     * relevé valide du véhicule, d'origine {@code MANUAL} (saisie du gestionnaire), daté de la création et signé par le
     * compte qui crée le véhicule. Il est écrit dans la même transaction, par {@link OdometerLedger} : une création
     * refusée n'écrit aucun relevé. Le dernier relevé valide existe ainsi dès la première prise de service.
     *
     * @throws org.springframework.security.access.AccessDeniedException auteur sans {@code sub} UUID ou sans rôle
     *     {@code FLEET_MANAGER} ni {@code ADMIN} (rôles de la route), {@code 403}
     */
    public Vehicle createVehicle(NewVehicle request) {
        FleetActor.Author author = FleetActor.requiredAuthor();
        Instant now = now();
        VehicleEntity vehicle = VehicleEntity.create(ids.newId(), request, now);
        if (vehicles.existsByPlateNumberIgnoreCase(vehicle.plateNumber())) {
            throw plateAlreadyExists();
        }
        saveAndFlush(() -> vehicles.saveAndFlush(vehicle));
        odometerLedger.append(
                vehicle,
                OdometerReadingEntity.manual(
                        ids.newId(), vehicle.getId(), vehicle.odometerKm(), null, author, now, now));
        log.info("Véhicule {} enregistré par le compte {}, statut {}, relevé initial de {} km.", vehicle.getId(),
                FleetActor.current(), vehicle.status(), vehicle.odometerKm());
        return vehicle.toView(null);
    }

    @Transactional(readOnly = true)
    public Vehicle getVehicle(UUID vehicleId) {
        return findVehicle(vehicleId).orElseThrow(() -> notFound("Véhicule inconnu."));
    }

    /**
     * Même vue que {@link #getVehicle}, vide pour un véhicule inconnu.
     *
     * <p>À utiliser par un appelant qui tolère l'absence : aucune exception ne traverse la frontière transactionnelle,
     * si bien que la transaction de l'appelant n'est pas marquée comme à annuler.
     */
    @Transactional(readOnly = true)
    public Optional<Vehicle> findVehicle(UUID vehicleId) {
        return vehicles.findById(vehicleId).map(vehicle -> vehicle.toView(tabletIdOf(vehicleId)));
    }

    /** Véhicules triés par immatriculation, tous ou d'un seul statut ({@code status} {@code null} : tous). */
    @Transactional(readOnly = true)
    public List<Vehicle> listVehicles(VehicleStatus status) {
        List<VehicleEntity> found =
                status == null ? vehicles.findAll(VEHICLE_ORDER) : vehicles.findByStatus(status, VEHICLE_ORDER);
        return withTablets(found);
    }

    /**
     * Page de véhicules triés par immatriculation (opération {@code listVehicles} du contrat), tous ou d'un seul statut.
     *
     * @param cursor {@code nextCursor} de la page précédente ; {@code null} ou vide pour la première page
     * @param limit taille de la page, de 1 à 100 ; {@code null} : 20
     * @throws FleetException {@code VALIDATION_ERROR} sur {@code cursor} ou {@code limit} invalide
     */
    @Transactional(readOnly = true)
    public FleetPage<Vehicle> listVehicles(VehicleStatus status, String cursor, Integer limit) {
        return vehiclePage(cursor, limit, (plate, id, onePlus) -> status == null
                ? vehicles.findPageAfter(plate, id, onePlus)
                : vehicles.findPageByStatusAfter(status, plate, id, onePlus));
    }

    /**
     * Page de véhicules triés par immatriculation, pour les seuls statuts donnés : même ordre, même curseur et mêmes
     * contrôles que {@link #listVehicles(VehicleStatus, String, Integer)}. Sert à la vue « Flotte en direct » du module
     * {@code tracking} ({@code listLatestVehiclePositions}), qui écarte les véhicules retirés.
     *
     * @param statuses statuts retenus, au moins un
     * @param cursor {@code nextCursor} de la page précédente ; {@code null} ou vide pour la première page
     * @param limit taille de la page, de 1 à 100 ; {@code null} : 20
     * @throws FleetException {@code VALIDATION_ERROR} sur {@code cursor} ou {@code limit} invalide
     */
    @Transactional(readOnly = true)
    public FleetPage<Vehicle> listVehiclesWithStatusIn(Set<VehicleStatus> statuses, String cursor, Integer limit) {
        if (statuses == null || statuses.isEmpty()) {
            throw new IllegalArgumentException("Au moins un statut de véhicule est attendu.");
        }
        Set<VehicleStatus> retained = Set.copyOf(statuses);
        return vehiclePage(
                cursor, limit, (plate, id, onePlus) -> vehicles.findPageByStatusInAfter(retained, plate, id, onePlus));
    }

    /** Lecture d'une page de véhicules après la clé (immatriculation, identifiant). */
    @FunctionalInterface
    private interface VehiclePageQuery {
        List<VehicleEntity> after(String plate, UUID id, Pageable onePlus);
    }

    private FleetPage<Vehicle> vehiclePage(String cursor, Integer limit, VehiclePageQuery query) {
        int size = FleetRules.pageLimit(limit);
        FleetCursor.VehicleKey after = FleetCursor.readVehicle(cursor);
        String plate = after == null ? FleetCursor.FIRST_PLATE : after.plateNumber();
        UUID id = after == null ? FleetCursor.MIN_ID : after.id();
        List<VehicleEntity> found = query.after(plate, id, PageRequest.of(0, size + 1));
        if (found.size() <= size) {
            return new FleetPage<>(withTablets(found), null);
        }
        List<VehicleEntity> items = found.subList(0, size);
        VehicleEntity last = items.get(size - 1);
        return new FleetPage<>(withTablets(items), FleetCursor.vehicle(last.plateNumber(), last.getId()));
    }

    private List<Vehicle> withTablets(List<VehicleEntity> found) {
        if (found.isEmpty()) {
            return List.of();
        }
        Map<UUID, UUID> tabletByVehicle = tablets.findByVehicleIdIn(found.stream().map(VehicleEntity::getId).toList())
                .stream()
                .collect(Collectors.toMap(TabletEntity::vehicleId, TabletEntity::getId));
        return found.stream()
                .map(vehicle -> vehicle.toView(tabletByVehicle.get(vehicle.getId())))
                .toList();
    }

    /**
     * Modifie les champs présents. Passage à {@code MAINTENANCE} ou {@code RETIRED} pendant un service ouvert :
     * {@code VEHICLE_IN_SHIFT}. Immatriculation prise par un autre véhicule : {@code VEHICLE_PLATE_ALREADY_EXISTS}.
     * Changement de statut journalisé.
     */
    public Vehicle updateVehicle(UUID vehicleId, VehicleChanges changes) {
        VehicleEntity vehicle = vehicles.findByIdForUpdate(vehicleId).orElseThrow(() -> notFound("Véhicule inconnu."));
        VehicleStatus previousStatus = vehicle.status();

        if (changes.plateNumber() != null) {
            String plate = FleetRules.plateNumber(changes.plateNumber());
            if (vehicle.isOtherPlate(plate) && vehicles.existsByPlateNumberIgnoreCaseAndIdNot(plate, vehicleId)) {
                throw plateAlreadyExists();
            }
        }
        if (VehicleEntity.takesOutOfService(previousStatus, changes.status()) && hasOpenShift(vehicleId)) {
            throw inShift();
        }

        List<String> changed = vehicle.apply(changes);
        saveAndFlush(() -> vehicles.saveAndFlush(vehicle));
        if (!changed.isEmpty()) {
            // Noms des champs seulement, jamais leurs valeurs (C59).
            log.info("Véhicule {} modifié par le compte {} : {}.", vehicleId, FleetActor.current(), changed);
        }
        if (vehicle.status() != previousStatus) {
            log.info("Véhicule {} : statut {} -> {}, par le compte {}.", vehicleId, previousStatus, vehicle.status(),
                    FleetActor.current());
        }
        return vehicle.toView(tabletIdOf(vehicleId));
    }

    /**
     * Véhicule verrouillé ({@code SELECT ... FOR UPDATE}) jusqu'à la fin de la transaction de l'appelant, pour
     * l'ouverture d'un service par le module {@code driver} ({@code evenements-modules.md}, section 3.2) : l'ouverture
     * et le changement de statut du véhicule passent par le même verrou, si bien qu'un service ne s'ouvre pas sur un
     * véhicule qui passe en entretien, et qu'un véhicule ne passe pas en entretien pendant qu'un service s'ouvre.
     *
     * <p>Exige une transaction en cours ; ne lève aucune exception métier (véhicule inconnu : vide), pour ne pas marquer
     * la transaction de l'appelant comme à annuler.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Vehicle> lockVehicle(UUID vehicleId) {
        return vehicles.findByIdForUpdate(vehicleId).map(vehicle -> vehicle.toView(tabletIdOf(vehicleId)));
    }

    // ---------------------------------------------------------------- tablettes

    /** Enregistre une tablette, non associée. IMEI déjà enregistré : {@code TABLET_IMEI_ALREADY_EXISTS}. */
    public Tablet registerTablet(NewTablet request) {
        TabletEntity tablet = TabletEntity.create(ids.newId(), request, now());
        if (tablets.existsByImei(tablet.imei())) {
            throw imeiAlreadyExists();
        }
        saveAndFlush(() -> tablets.saveAndFlush(tablet));
        log.info("Tablette {} enregistrée par le compte {}.", tablet.getId(), FleetActor.current());
        return tablet.toView();
    }

    @Transactional(readOnly = true)
    public Tablet getTablet(UUID tabletId) {
        return tablets.findById(tabletId).map(TabletEntity::toView).orElseThrow(() -> notFound("Tablette inconnue."));
    }

    /**
     * Tablettes, de la plus récemment enregistrée à la plus ancienne : toutes ({@code associated} {@code null}), les
     * associées ({@code true}) ou les libres ({@code false}).
     */
    @Transactional(readOnly = true)
    public List<Tablet> listTablets(Boolean associated) {
        List<TabletEntity> found;
        if (associated == null) {
            found = tablets.findAll(TABLET_ORDER);
        } else if (associated) {
            found = tablets.findByVehicleIdIsNotNull(TABLET_ORDER);
        } else {
            found = tablets.findByVehicleIdIsNull(TABLET_ORDER);
        }
        return found.stream().map(TabletEntity::toView).toList();
    }

    /**
     * Page de tablettes, de la plus récemment enregistrée à la plus ancienne (opération {@code listTablets} du
     * contrat) : toutes ({@code associated} {@code null}), les associées ({@code true}) ou les libres ({@code false}).
     *
     * @param cursor {@code nextCursor} de la page précédente ; {@code null} ou vide pour la première page
     * @param limit taille de la page, de 1 à 100 ; {@code null} : 20
     * @throws FleetException {@code VALIDATION_ERROR} sur {@code cursor} ou {@code limit} invalide
     */
    @Transactional(readOnly = true)
    public FleetPage<Tablet> listTablets(Boolean associated, String cursor, Integer limit) {
        int size = FleetRules.pageLimit(limit);
        FleetCursor.TabletKey before = FleetCursor.readTablet(cursor);
        Instant createdAt = before == null ? FleetCursor.LAST_INSTANT : before.createdAt();
        UUID id = before == null ? FleetCursor.MAX_ID : before.id();
        Pageable onePlus = PageRequest.of(0, size + 1);
        List<TabletEntity> found;
        if (associated == null) {
            found = tablets.findPageBefore(createdAt, id, onePlus);
        } else if (associated) {
            found = tablets.findAssociatedPageBefore(createdAt, id, onePlus);
        } else {
            found = tablets.findFreePageBefore(createdAt, id, onePlus);
        }
        if (found.size() <= size) {
            return new FleetPage<>(found.stream().map(TabletEntity::toView).toList(), null);
        }
        List<TabletEntity> items = found.subList(0, size);
        TabletEntity last = items.get(size - 1);
        return new FleetPage<>(
                items.stream().map(TabletEntity::toView).toList(), FleetCursor.tablet(last.createdAt(), last.getId()));
    }

    /** Modifie le modèle, le numéro de SIM ou la version de l'app. */
    public Tablet updateTablet(UUID tabletId, TabletChanges changes) {
        TabletEntity tablet = tablets.findByIdForUpdate(tabletId).orElseThrow(() -> notFound("Tablette inconnue."));
        List<String> changed = tablet.apply(changes);
        saveAndFlush(() -> tablets.saveAndFlush(tablet));
        if (!changed.isEmpty()) {
            // Noms des champs seulement, jamais leurs valeurs : ni numéro de SIM ni IMEI (C47, C59).
            log.info("Tablette {} modifiée par le compte {} : {}.", tabletId, FleetActor.current(), changed);
        }
        return tablet.toView();
    }

    // ---------------------------------------------------------------- association

    /** Associe la tablette au véhicule (règles : voir la description de la classe). */
    public Tablet assignTablet(UUID tabletId, UUID vehicleId) {
        TabletEntity tablet = tablets.findByIdForUpdate(tabletId).orElseThrow(() -> notFound("Tablette inconnue."));
        // Quel que soit le véhicule demandé, avant tout autre contrôle (ADR 0041, point 4).
        if (tablet.isRevoked()) {
            throw TabletEntity.revokedNotAssignable();
        }
        vehicles.findByIdForUpdate(vehicleId).orElseThrow(() -> notFound("Véhicule inconnu."));

        if (vehicleId.equals(tablet.vehicleId())) {
            return tablet.toView();
        }
        UUID previousVehicle = tablet.vehicleId();
        if (hasOpenShift(vehicleId) || (previousVehicle != null && hasOpenShift(previousVehicle))) {
            throw inShift();
        }
        if (previousVehicle != null) {
            throw new FleetException(
                    FleetErrorCode.TABLET_ALREADY_ASSOCIATED,
                    "La tablette est déjà associée à un autre véhicule : la dissocier d'abord.");
        }
        if (tablets.findByVehicleId(vehicleId).isPresent()) {
            throw vehicleAlreadyHasTablet();
        }

        Instant at = now();
        tablet.assignTo(vehicleId, at);
        saveAndFlush(() -> tablets.saveAndFlush(tablet));
        events.publishEvent(new TabletAssociationChanged(tabletId, at));
        log.info("Tablette {} associée au véhicule {} par le compte {}.", tabletId, vehicleId, FleetActor.current());
        return tablet.toView();
    }

    /** Dissocie la tablette de son véhicule ; sans effet si elle est libre. Service ouvert : {@code VEHICLE_IN_SHIFT}. */
    public Tablet unassignTablet(UUID tabletId) {
        TabletEntity tablet = tablets.findByIdForUpdate(tabletId).orElseThrow(() -> notFound("Tablette inconnue."));
        UUID vehicleId = tablet.vehicleId();
        if (vehicleId == null) {
            return tablet.toView();
        }
        // Verrou du véhicule, dans le même ordre que l'association (tablette, puis véhicule).
        vehicles.findByIdForUpdate(vehicleId);
        if (hasOpenShift(vehicleId)) {
            throw inShift();
        }
        tablet.unassign();
        saveAndFlush(() -> tablets.saveAndFlush(tablet));
        events.publishEvent(new TabletAssociationChanged(tabletId, now()));
        log.info("Tablette {} dissociée du véhicule {} par le compte {}.", tabletId, vehicleId, FleetActor.current());
        return tablet.toView();
    }

    // ---------------------------------------------------------------- révocation

    /**
     * Révoque la tablette ({@code revokeTablet}) : heure du cœur, association et autres champs inchangés, service
     * ouvert non touché (ADR 0041, point 3). Idempotente : une tablette déjà révoquée est rendue telle quelle, avec la
     * date de la première révocation. La ligne est verrouillée ({@code SELECT ... FOR UPDATE}) : de deux demandes
     * concurrentes, la seconde lit la révocation de la première et n'écrit rien ; le déclencheur
     * {@code tablets_revocation_guard} (V19) refuse en plus toute réécriture de la date.
     *
     * <p>Journal : tablette, compte auteur ({@code sub}, {@link FleetActor}) et heure ; aucune donnée du chauffeur.
     *
     * @throws FleetException {@code RESOURCE_NOT_FOUND} si la tablette est inconnue
     */
    public Tablet revokeTablet(UUID tabletId) {
        TabletEntity tablet = tablets.findByIdForUpdate(tabletId).orElseThrow(() -> notFound("Tablette inconnue."));
        Instant at = now();
        if (!tablet.revoke(at)) {
            log.info("Tablette {} déjà révoquée le {} : demande du compte {} sans effet.", tabletId,
                    tablet.revokedAt(), FleetActor.current());
            return tablet.toView();
        }
        saveAndFlush(() -> tablets.saveAndFlush(tablet));
        events.publishEvent(new TabletRevoked(tabletId, at));
        log.info("Tablette {} révoquée le {} par le compte {}.", tabletId, at, FleetActor.current());
        return tablet.toView();
    }

    // ---------------------------------------------------------------- outils

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MILLIS);
    }

    private UUID tabletIdOf(UUID vehicleId) {
        return tablets.findByVehicleId(vehicleId).map(TabletEntity::getId).orElse(null);
    }

    private boolean hasOpenShift(UUID vehicleId) {
        return shiftGuards.orderedStream().anyMatch(guard -> guard.hasOpenShift(vehicleId));
    }

    /**
     * Écrit tout de suite ; une contrainte d'unicité violée par une requête concurrente devient l'erreur métier qui lui
     * correspond.
     */
    private static <T> T saveAndFlush(Supplier<T> write) {
        try {
            return write.get();
        } catch (DataIntegrityViolationException e) {
            throw translate(e);
        }
    }

    static RuntimeException translate(DataIntegrityViolationException e) {
        return switch (violatedConstraint(e)) {
            case "vehicles_plate_number_uk" -> plateAlreadyExists();
            case "tablets_imei_uk" -> imeiAlreadyExists();
            case "tablets_vehicle_uk" -> vehicleAlreadyHasTablet();
            default -> e;
        };
    }

    private static String violatedConstraint(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation && violation.getConstraintName() != null) {
                return violation.getConstraintName().toLowerCase(Locale.ROOT);
            }
        }
        return "";
    }

    private static FleetException notFound(String detail) {
        return new FleetException(FleetErrorCode.RESOURCE_NOT_FOUND, detail);
    }

    private static FleetException plateAlreadyExists() {
        return new FleetException(
                FleetErrorCode.VEHICLE_PLATE_ALREADY_EXISTS, "Cette immatriculation est déjà enregistrée.");
    }

    private static FleetException imeiAlreadyExists() {
        return new FleetException(FleetErrorCode.TABLET_IMEI_ALREADY_EXISTS, "Cet IMEI est déjà enregistré.");
    }

    private static FleetException vehicleAlreadyHasTablet() {
        return new FleetException(
                FleetErrorCode.TABLET_ALREADY_ASSOCIATED,
                "Le véhicule a déjà une tablette associée : la dissocier d'abord.");
    }

    private static FleetException inShift() {
        return new FleetException(FleetErrorCode.VEHICLE_IN_SHIFT, "Un service est ouvert sur le véhicule.");
    }
}
