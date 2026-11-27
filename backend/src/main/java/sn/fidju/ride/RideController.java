package sn.fidju.ride;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.fidju.shared.CallingTablet;
import sn.fidju.shared.GeoPoint;
import sn.fidju.shared.PassengerAccountMask;

/**
 * Routes des courses (tag {@code ride} du contrat) réalisées : {@code createHailedRide}, {@code createPassengerRide},
 * {@code createOperatorRide},
 * {@code cancelRide}, {@code markRideArrived}, {@code startRide}, {@code setRideDropoff}, {@code completeRide}, {@code getRide},
 * {@code listRideEvents} et {@code listRides}. Les rôles reprennent l'extension {@code x-roles} de chaque opération ;
 * ils sont aussi vérifiés par le filtre de sécurité, avant toute lecture de la requête
 * ({@code SecurityConfiguration}). Les erreurs sont rendues par {@link RideProblemHandler} ; celles des créations, de
 * l'annulation et des transitions du chauffeur sont rendues, et mémorisées avec la clé d'idempotence quand elle est
 * fournie, par {@link RideIdempotency}.
 *
 * <p>{@code Idempotency-Key} est obligatoire sur {@code createHailedRide}, {@code createPassengerRide}, {@code markRideArrived},
 * {@code startRide}, {@code setRideDropoff} et {@code completeRide} (rôle {@code DRIVER}) et sur {@code cancelRide} (paramètre
 * {@code IdempotencyKeyRequired} du contrat, quel que soit le rôle) : absent, {@code 400 IDEMPOTENCY_KEY_MISSING}. Il
 * est facultatif sur {@code createOperatorRide} (rôle {@code OPERATOR}) : absent, la requête est traitée sans rien
 * mémoriser, et un renvoi crée une autre course. Pas un UUID : {@code 400 VALIDATION_ERROR}. Le corps est contrôlé
 * avant la clé d'idempotence : un corps invalide reçoit {@code 400 VALIDATION_ERROR} sans rien mémoriser. L'heure du geste ({@code occurredAt}) n'est contrôlée que dans son
 * format (date-time avec fuseau) : sa valeur ne provoque jamais de refus (ADR 0015, point 6).
 */
@RestController
class RideController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    /** Champ {@code Ride.passenger.phoneNumber}. */
    private static final String PHONE_NUMBER = "phoneNumber";

    /**
     * {@code x-roles} de {@code createHailedRide}, {@code markRideArrived}, {@code startRide}, {@code setRideDropoff} et
     * {@code completeRide}.
     */
    static final String DRIVER_ROLE = "hasRole('DRIVER')";

    /** {@code x-roles} de {@code createPassengerRide}. */
    static final String PASSENGER_ROLE = "hasRole('PASSENGER')";

    /** {@code x-roles} de {@code createOperatorRide}. */
    static final String OPERATOR_ROLE = "hasRole('OPERATOR')";

    /** {@code x-roles} de {@code cancelRide}. */
    static final String CANCEL_ROLES = "hasAnyRole('PASSENGER', 'DRIVER', 'OPERATOR')";

    /** {@code x-roles} de {@code getRide}, de {@code listRideEvents} et de {@code listRides}. */
    static final String READ_ROLES = "hasAnyRole('PASSENGER', 'DRIVER', 'OPERATOR', 'FLEET_MANAGER', 'SUPPORT')";

    private final RideService rides;
    private final RideIdempotency idempotency;
    private final ObjectMapper mapper;

    RideController(RideService rides, RideIdempotency idempotency, ObjectMapper mapper) {
        this.rides = rides;
        this.idempotency = idempotency;
        this.mapper = mapper;
    }

    /**
     * Vue de l'appelant : pour le chauffeur, la réponse sans l'identifiant du compte passager (clés absentes, ADR 0069,
     * décision 3 ; contrat 3.15.0) ; inchangée pour le passager et le back-office. Les vues construites par
     * {@link RideViews} ne portent déjà pas ces identifiants pour le chauffeur : ce passage retire les clés, que le
     * format de réponse écrirait sinon à {@code null}.
     */
    private Object viewFor(RideReader reader, Object view) {
        return reader.hidesPassengerAccount() ? PassengerAccountMask.applyTo(mapper.valueToTree(view)) : view;
    }

    /** {@code createHailedRide} : 201 et la course créée au statut {@code EN_COURSE} (schéma {@code Ride}). */
    @PostMapping("/api/v1/driver/hailed-rides")
    @PreAuthorize(DRIVER_ROLE)
    public ResponseEntity<JsonNode> createHailedRide(
            @RequestHeader(name = IDEMPOTENCY_KEY) UUID idempotencyKey,
            @RequestBody HailedRideRequest request,
            HttpServletRequest http) {
        UUID driverId = RideCaller.requiredUserId();
        CallingTablet tablet = CallingTablet.required();
        GeoPoint pickup = RideRules.point("pickup", request.pickup());
        Place dropoff = RideRules.dropoff(request.dropoff());
        // Information seulement, jamais un motif de refus (ADR 0015, point 6) : seul son format a été contrôlé.
        Instant occurredAt = RideRules.truncated(request.occurredAt());
        return idempotency.execute(
                new RideIdempotency.Call(
                        driverId,
                        idempotencyKey,
                        "createHailedRide",
                        RideRules.fingerprint(pickup, dropoff, occurredAt),
                        HttpStatus.CREATED.value(),
                        http.getRequestURI()),
                () -> rides.createHailedRide(driverId, tablet, pickup, dropoff, occurredAt));
    }

    /**
     * {@code createPassengerRide} : 201 et la course d'origine {@code APP}, passée aussitôt de {@code DEMANDEE} à
     * {@code RECHERCHE} (schéma {@code Ride}). Le corps est contrôlé avant la clé d'idempotence, comme pour les autres
     * créations ; l'en-tête {@code Idempotency-Key} est obligatoire (paramètre {@code IdempotencyKeyRequired}). Un refus
     * métier, destination hors zone comprise (ADR 0061, décision 4), est mémorisé avec la clé.
     */
    @PostMapping("/api/v1/rides")
    @PreAuthorize(PASSENGER_ROLE)
    public ResponseEntity<JsonNode> createPassengerRide(
            @RequestHeader(name = IDEMPOTENCY_KEY) UUID idempotencyKey,
            @RequestBody PassengerRideRequest request,
            HttpServletRequest http) {
        RideReader reader = RideCaller.reader();
        PassengerRideOrder order = RideRules.passengerOrder(request);
        return idempotency.execute(
                new RideIdempotency.Call(
                        reader.userId(),
                        idempotencyKey,
                        "createPassengerRide",
                        RideRules.fingerprint(order),
                        HttpStatus.CREATED.value(),
                        http.getRequestURI()),
                () -> rides.createPassengerRide(reader.userId(), reader, order));
    }

    /**
     * {@code createOperatorRide} : 201 et la course créée, passée aussitôt de {@code DEMANDEE} à {@code RECHERCHE}
     * (schéma {@code Ride}).
     */
    @PostMapping("/api/v1/operator/rides")
    @PreAuthorize(OPERATOR_ROLE)
    public ResponseEntity<JsonNode> createOperatorRide(
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) UUID idempotencyKey,
            @RequestBody OperatorRideRequest request,
            HttpServletRequest http) {
        RideReader reader = RideCaller.reader();
        OperatorRideOrder order = RideRules.operatorOrder(request);
        int created = HttpStatus.CREATED.value();
        if (idempotencyKey == null) {
            return idempotency.executeWithoutKey(
                    created, http.getRequestURI(), () -> rides.createOperatorRide(reader.userId(), reader, order));
        }
        return idempotency.execute(
                new RideIdempotency.Call(
                        reader.userId(),
                        idempotencyKey,
                        "createOperatorRide",
                        RideRules.fingerprint(order),
                        created,
                        http.getRequestURI()),
                () -> rides.createOperatorRide(reader.userId(), reader, order));
    }

    /**
     * {@code cancelRide} : 200 et la course au statut {@code ANNULEE} (schéma {@code Ride}), avec son annulation
     * ({@code cancellation}). Course inconnue ou hors du périmètre d'annulation de l'appelant :
     * {@code 404 RESOURCE_NOT_FOUND} ; statut non annulable : {@code 409 RIDE_NOT_CANCELLABLE}. Le corps est contrôlé
     * avant la clé d'idempotence ; l'empreinte mémorisée avec la clé comprend la course visée et tout le corps (motif,
     * position, heure du geste).
     */
    @PostMapping("/api/v1/rides/{rideId}/cancel")
    @PreAuthorize(CANCEL_ROLES)
    public ResponseEntity<JsonNode> cancelRide(
            @PathVariable("rideId") UUID rideId,
            @RequestHeader(name = IDEMPOTENCY_KEY) UUID idempotencyKey,
            @RequestBody RideCancellationRequest request,
            HttpServletRequest http) {
        RideReader reader = RideCaller.reader();
        RideCancellationOrder order = RideRules.cancellation(request);
        return idempotency.execute(
                new RideIdempotency.Call(
                        reader.userId(),
                        idempotencyKey,
                        "cancelRide",
                        RideRules.fingerprint(rideId, order),
                        HttpStatus.OK.value(),
                        http.getRequestURI(),
                        replayed -> reader.hidesPassengerAccount() ? PassengerAccountMask.applyTo(replayed) : replayed),
                () -> viewFor(reader, rides.cancel(rideId, reader, order)));
    }

    /**
     * {@code markRideArrived} : 200 et la course au statut {@code SUR_PLACE} (schéma {@code Ride}). Course inconnue, d'un
     * autre chauffeur ou d'un autre véhicule que celui de la tablette appelante : {@code 404 RESOURCE_NOT_FOUND} ; statut
     * autre que {@code ACCEPTEE} : {@code 409 INVALID_RIDE_TRANSITION}. Corps {@code RideTransition} facultatif, contrôlé
     * avant la clé d'idempotence ; l'empreinte mémorisée avec la clé comprend la course visée et tout le corps.
     */
    @PostMapping("/api/v1/rides/{rideId}/arrive")
    @PreAuthorize(DRIVER_ROLE)
    public ResponseEntity<JsonNode> markRideArrived(
            @PathVariable("rideId") UUID rideId,
            @RequestHeader(name = IDEMPOTENCY_KEY) UUID idempotencyKey,
            @RequestBody(required = false) RideTransitionRequest request,
            HttpServletRequest http) {
        RideReader reader = RideCaller.reader();
        RideTransitionOrder order = RideRules.transition(request);
        return idempotency.execute(
                driverTransitionCall(
                        reader, idempotencyKey, "markRideArrived", rideId, transitionFingerprint(rideId, order), http),
                () -> viewFor(reader, rides.markArrived(rideId, reader, order)));
    }

    /**
     * {@code startRide} : 200 et la course au statut {@code EN_COURSE} (schéma {@code Ride}), sans le numéro du passager
     * (ADR 0019). Mêmes refus que {@link #markRideArrived}, statut attendu {@code SUR_PLACE}.
     */
    @PostMapping("/api/v1/rides/{rideId}/start")
    @PreAuthorize(DRIVER_ROLE)
    public ResponseEntity<JsonNode> startRide(
            @PathVariable("rideId") UUID rideId,
            @RequestHeader(name = IDEMPOTENCY_KEY) UUID idempotencyKey,
            @RequestBody(required = false) RideTransitionRequest request,
            HttpServletRequest http) {
        RideReader reader = RideCaller.reader();
        RideTransitionOrder order = RideRules.transition(request);
        return idempotency.execute(
                driverTransitionCall(
                        reader, idempotencyKey, "startRide", rideId, transitionFingerprint(rideId, order), http),
                () -> viewFor(reader, rides.start(rideId, reader, order)));
    }

    /**
     * {@code completeRide} : 200 et la course au statut {@code TERMINEE}, ou {@code PAYEE} si son montant dû est nul
     * (schéma {@code Ride}). Mêmes refus que {@link #markRideArrived}, statut attendu {@code EN_COURSE} ; course hélée
     * sans destination et corps sans {@code dropoff} : {@code 422 DROPOFF_REQUIRED}. Corps {@code RideCompletion}
     * facultatif, contrôlé avant la clé d'idempotence ; l'empreinte mémorisée avec la clé comprend la course visée, la
     * tablette appelante et tout le corps.
     */
    @PostMapping("/api/v1/rides/{rideId}/complete")
    @PreAuthorize(DRIVER_ROLE)
    public ResponseEntity<JsonNode> completeRide(
            @PathVariable("rideId") UUID rideId,
            @RequestHeader(name = IDEMPOTENCY_KEY) UUID idempotencyKey,
            @RequestBody(required = false) RideCompletionRequest request,
            HttpServletRequest http) {
        RideReader reader = RideCaller.reader();
        RideCompletionOrder order = RideRules.completion(request);
        String fingerprint = RideRules.fingerprint(rideId, callingTabletId(), order);
        return idempotency.execute(
                driverTransitionCall(reader, idempotencyKey, "completeRide", rideId, fingerprint, http),
                () -> viewFor(reader, rides.complete(rideId, reader, order)));
    }

    /**
     * {@code setRideDropoff} : 200 et la course avec sa destination (schéma {@code Ride}). Course inconnue, d'un autre
     * chauffeur ou d'un autre véhicule que celui de la tablette appelante : {@code 404 RESOURCE_NOT_FOUND} ; course non
     * hélée ou hors du statut {@code EN_COURSE} : {@code 409 DROPOFF_NOT_EDITABLE} ; destination hors de la zone de
     * service : {@code 422 OUTSIDE_SERVICE_AREA}. Ordre : en-tête {@code Idempotency-Key} obligatoire
     * ({@code 400 IDEMPOTENCY_KEY_MISSING}), puis corps {@code RideDropoffUpdate} obligatoire et contrôlé
     * ({@code 400 VALIDATION_ERROR}), l'un et l'autre avant toute mémorisation par {@link RideIdempotency} ; l'empreinte mémorisée avec la clé comprend la course visée, la tablette appelante et tout le
     * corps.
     */
    @PutMapping("/api/v1/rides/{rideId}/dropoff")
    @PreAuthorize(DRIVER_ROLE)
    public ResponseEntity<JsonNode> setRideDropoff(
            @PathVariable("rideId") UUID rideId,
            @RequestHeader(name = IDEMPOTENCY_KEY) UUID idempotencyKey,
            @RequestBody RideDropoffRequest request,
            HttpServletRequest http) {
        RideReader reader = RideCaller.reader();
        RideDropoffOrder order = RideRules.dropoffUpdate(request);
        String fingerprint = RideRules.fingerprint(rideId, callingTabletId(), order);
        return idempotency.execute(
                driverTransitionCall(reader, idempotencyKey, "setRideDropoff", rideId, fingerprint, http),
                () -> viewFor(reader, rides.setDropoff(rideId, reader, order)));
    }

    /** Empreinte d'un corps {@code RideTransition}, tablette appelante comprise. */
    private static String transitionFingerprint(UUID rideId, RideTransitionOrder order) {
        return RideRules.fingerprint(rideId, callingTabletId(), order);
    }

    /** Tablette appelante, ou {@code null} si aucune n'est résolue. */
    private static UUID callingTabletId() {
        return CallingTablet.current().map(CallingTablet::tabletId).orElse(null);
    }

    /**
     * Requête idempotente d'une transition du chauffeur (constat B1 de la revue de conformité) :
     *
     * <ul>
     *   <li>l'empreinte comprend la tablette appelante ({@link RideRules#fingerprint(UUID, UUID, RideTransitionOrder)}
     *       et {@link RideRules#fingerprint(UUID, UUID, RideCompletionOrder)} et
     *       {@link RideRules#fingerprint(UUID, UUID, RideDropoffOrder)}) : la même clé depuis une autre tablette
     *       reçoit {@code 422 IDEMPOTENCY_KEY_REUSED}, jamais la réponse mémorisée (ADR 0040, point 5) ;
     *   <li>au rejeu d'une réponse de succès, le statut actuel de la course est relu : s'il n'est plus {@code ACCEPTEE}
     *       ou {@code SUR_PLACE} ({@link RideRules#driverSeesCustomerPhone}), {@code passenger.phoneNumber} est rendu
     *       nul (ADR 0019). Le reste de la réponse mémorisée est rejoué tel quel.
     * </ul>
     */
    private RideIdempotency.Call driverTransitionCall(
            RideReader reader,
            UUID idempotencyKey,
            String operation,
            UUID rideId,
            String fingerprint,
            HttpServletRequest http) {
        return new RideIdempotency.Call(
                reader.userId(),
                idempotencyKey,
                operation,
                fingerprint,
                HttpStatus.OK.value(),
                http.getRequestURI(),
                replayed -> withoutStaleCustomerPhone(rideId, reader, replayed));
    }

    /**
     * Réponse rejouée selon le périmètre et le statut actuels de la course : si l'appelant n'est plus le chauffeur
     * attribué sur le véhicule de sa tablette appelante (service fermé puis tablette dissociée ou réaffectée, par
     * exemple), le rejeu reçoit {@code 404 RESOURCE_NOT_FOUND}, comme {@code getRide} (règle « Tablette appelante » du
     * contrat, ADR 0040 point 5) ; sinon le numéro du client est retiré si la course n'est plus {@code ACCEPTEE} ni
     * {@code SUR_PLACE} (ADR 0019).
     *
     * @throws RideException {@code 404 RESOURCE_NOT_FOUND}
     */
    private JsonNode withoutStaleCustomerPhone(UUID rideId, RideReader reader, JsonNode replayed) {
        RideStatus current = rides.currentStatusFor(rideId, reader).orElseThrow(RideException::notFound);
        // Vue du chauffeur : l'identifiant du compte passager est retiré à la restitution, y compris d'une réponse
        // mémorisée avant le contrat 3.15.0 (ADR 0069, décision 3), selon la même règle que la première réponse.
        if (reader.hidesPassengerAccount()) {
            PassengerAccountMask.applyTo(replayed);
        }
        if (!RideRules.driverSeesCustomerPhone(current)
                && replayed.path("passenger") instanceof ObjectNode passenger
                && passenger.has(PHONE_NUMBER)) {
            passenger.putNull(PHONE_NUMBER);
        }
        return replayed;
    }

    /**
     * {@code getRide} : 200 et la course (schéma {@code Ride}). Course inconnue ou hors du périmètre de l'appelant :
     * même réponse {@code 404 RESOURCE_NOT_FOUND}, qui ne révèle pas son existence.
     */
    @GetMapping("/api/v1/rides/{rideId}")
    @PreAuthorize(READ_ROLES)
    public Object getRide(@PathVariable("rideId") UUID rideId) {
        RideReader reader = RideCaller.reader();
        return viewFor(reader, rides.find(rideId, reader).orElseThrow(RideException::notFound));
    }

    /**
     * {@code listRideEvents} : 200 et une page du journal des transitions de la course (schéma {@code RideEventPage}),
     * par {@code sequence} croissant. {@code limit} ou {@code cursor} invalide (curseur d'une autre course compris) :
     * {@code 400 VALIDATION_ERROR}. Course inconnue ou hors du périmètre de l'appelant : même réponse
     * {@code 404 RESOURCE_NOT_FOUND} que {@code getRide}.
     */
    @GetMapping("/api/v1/rides/{rideId}/events")
    @PreAuthorize(READ_ROLES)
    public Object listRideEvents(
            @PathVariable("rideId") UUID rideId,
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", required = false) Integer limit) {
        RideReader reader = RideCaller.reader();
        return viewFor(reader, rides.listEvents(rideId, reader, cursor, limit).orElseThrow(RideException::notFound));
    }

    /** {@code listRides} : 200 et une page de courses (schéma {@code RidePage}), par création décroissante. */
    @GetMapping("/api/v1/rides")
    @PreAuthorize(READ_ROLES)
    public Object listRides(
            @RequestParam(name = "cursor", required = false) String cursor,
            @RequestParam(name = "limit", required = false) Integer limit,
            @RequestParam(name = "status", required = false) List<RideStatus> status,
            @RequestParam(name = "origin", required = false) RideOrigin origin,
            @RequestParam(name = "driverId", required = false) UUID driverId,
            @RequestParam(name = "vehicleId", required = false) UUID vehicleId,
            @RequestParam(name = "shiftId", required = false) UUID shiftId,
            @RequestParam(name = "customerPhone", required = false) String customerPhone,
            @RequestParam(name = "from", required = false) Instant from,
            @RequestParam(name = "to", required = false) Instant to) {
        RideReader reader = RideCaller.reader();
        RideFilter filter = new RideFilter(
                // Un statut vide (« status= ») n'est pas un filtre.
                status == null
                        ? Set.of()
                        : status.stream().filter(Objects::nonNull).collect(Collectors.toUnmodifiableSet()),
                origin,
                driverId,
                vehicleId,
                shiftId,
                RideRules.customerPhoneFilter(customerPhone),
                RideRules.truncated(from),
                RideRules.truncated(to));
        return viewFor(reader, rides.list(reader, filter, cursor, limit));
    }
}
