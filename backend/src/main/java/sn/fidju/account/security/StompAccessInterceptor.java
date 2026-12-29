package sn.fidju.account.security;

import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.HttpHeaders;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import sn.fidju.account.DirectoryUser;
import sn.fidju.account.RideRealtimeAccess;
import sn.fidju.account.Role;
import sn.fidju.account.UserDirectory;
import sn.fidju.account.security.ProblemResponses.TabletRefusal;
import sn.fidju.fleet.TabletIdentity;
import sn.fidju.shared.CallingTablet;
import sn.fidju.shared.RealtimeAudience;
import sn.fidju.shared.RealtimeRefusal;
import sn.fidju.shared.RealtimeRefusal.Code;

/**
 * Contrôle d'accès du canal entrant STOMP ({@code docs/api/websocket.md}, sections 1 et 4), pour chaque trame reçue
 * d'un client. Un refus lève {@link RealtimeRefusal} : le client reçoit une trame {@code ERROR} dont l'en-tête
 * {@code message} porte le code, puis la session est fermée.
 *
 * <p><strong>{@code CONNECT}</strong>, contrôles dans cet ordre :
 *
 * <ol>
 *   <li>session déjà authentifiée par un {@code CONNECT} : {@code FORBIDDEN} (aucun renouvellement de jeton sur une
 *       session ouverte) ;
 *   <li>jeton de l'en-tête {@code Authorization: Bearer} absent, ou refusé par le même décodeur que l'API REST
 *       (signature, émetteur, audience, expiration, type de jeton, client émetteur) : {@code UNAUTHENTICATED} ;
 *   <li>sujet ({@code sub}) qui n'est pas un UUID : {@code FORBIDDEN}, comme l'API REST ;
 *   <li>compte connu de l'annuaire du cœur ({@link UserDirectory}) et désactivé : {@code ACCOUNT_DISABLED} ;
 *   <li>contrôles d'entrée des jetons {@code DRIVER} et {@code TABLET}, les mêmes que l'API REST
 *       ({@link TabletEntryControls}) : {@code FORBIDDEN}, {@code TABLET_IDENTITY_REQUIRED} ou {@code TABLET_REVOKED} ;
 *   <li>rôle {@code TABLET} (identité de la tablette hors service), ou aucun rôle du contrat : {@code FORBIDDEN}, la
 *       tablette n'ouvre aucune session ;
 *   <li>jeton déjà expiré (dans la tolérance d'horloge du décodeur) : {@code TOKEN_EXPIRED}.
 * </ol>
 *
 * <p>La session admise porte l'authentification du jeton dans ses attributs ({@link #AUTHENTICATION_ATTRIBUTE}) : c'est
 * la seule source de l'appelant pour les trames suivantes, jamais le principal de la poignée de main HTTP (que la
 * sécurité HTTP n'authentifie d'ailleurs pas sur {@code /ws}). Toute trame autre que {@code CONNECT},
 * {@code DISCONNECT} et battement de cœur, sur une session sans {@code CONNECT} admis : {@code UNAUTHENTICATED}. En
 * pratique, Spring refuse déjà toute trame autre que {@code CONNECT} avant un {@code CONNECT} admis, ainsi qu'un second
 * {@code CONNECT}, avant que la trame n'atteigne cet intercepteur ; le code du document est alors posé par le
 * gestionnaire d'erreur du paquet partagé ({@code sn.fidju.shared.RealtimeErrorHandler}). Les branches de cet
 * intercepteur restent la défense si ce comportement de Spring change. Pour
 * {@code DRIVER}, la session porte aussi la tablette
 * appelante dans ses attributs ({@link CallingTablet#REQUEST_ATTRIBUTE}). À l'heure d'expiration du jeton, le serveur
 * envoie une trame {@code ERROR} {@code TOKEN_EXPIRED} et ferme la session ; aucun renouvellement n'a lieu sur une
 * session ouverte.
 *
 * <p><strong>{@code SUBSCRIBE}</strong> : contrôlé à chaque trame. L'état actif du compte est relu dans l'annuaire, sans
 * cache : compte désactivé, {@code ACCOUNT_DISABLED}. Puis d'après les rôles du jeton. Destinations servies
 * ({@link #SUBSCRIBERS}) : {@code /topic/fleet/rides}, pour {@code OPERATOR}, {@code FLEET_MANAGER} et {@code SUPPORT}
 * ({@code ADMIN} refusé) ; {@code /topic/fleet/positions}, pour {@code OPERATOR}, {@code FLEET_MANAGER},
 * {@code SUPPORT} et {@code ADMIN} ; {@code /topic/alerts}, pour les mêmes quatre rôles ;
 * {@code /topic/alerts/driver-activity}, pour {@code FLEET_MANAGER} seul ; {@code /topic/alerts/driver-records}, pour
 * {@code FLEET_MANAGER} et {@code ADMIN}. Toute autre destination, y
 * compris celles du document pas encore servies, est refusée ({@code FORBIDDEN}). L'abonnement du support est
 * journalisé (section 4).
 *
 * <p>Destination d'une course, {@code /topic/rides/{rideId}/driver-position} (section 3.5) : l'autorisation dépend de
 * la course en base, lue à chaque {@code SUBSCRIBE} par la SPI {@link RideRealtimeAccess} (module {@code ride}, jamais
 * ses classes internes). {@code PASSENGER} : seulement le passager de la course, et seulement tant qu'elle est
 * {@code ACCEPTEE}, {@code SUR_PLACE} ou {@code EN_COURSE} ; {@code OPERATOR}, {@code FLEET_MANAGER} et
 * {@code SUPPORT} : toute course existante ; {@code DRIVER} et {@code ADMIN} : jamais. Course inconnue, identifiant mal
 * formé, course d'autrui ou hors statut : le même refus {@code FORBIDDEN}, qui ne dit rien de l'existence de la course.
 *
 * <p>Destination {@code /topic/rides/{rideId}/status} (section 3.4), vues du back-office, du passager et du chauffeur :
 * {@code OPERATOR}, {@code FLEET_MANAGER} et {@code SUPPORT} sur toute course existante ; {@code PASSENGER} sur sa
 * course seulement, à tout statut ; {@code DRIVER} sur la course attribuée à ce chauffeur sur le véhicule de la
 * tablette de la session, à tout statut ; {@code ADMIN} : jamais. Course inconnue, non attribuée, d'un autre chauffeur
 * ou d'un autre véhicule, course d'un autre passager ou identifiant mal formé : {@code FORBIDDEN}. La catégorie de
 * l'abonnement (back-office, passager ou chauffeur) est fixée à l'abonnement et gardée par {@link RideStatusAudiences},
 * qui filtre le canal sortant. L'abonnement du support est journalisé (compte et course).
 *
 * <p><strong>{@code SEND}</strong> et toute autre trame d'un client ({@code ACK}, {@code NACK}, transactions) :
 * {@code FORBIDDEN}. {@code UNSUBSCRIBE}, {@code DISCONNECT} et battements de cœur passent.
 *
 * <p>Journal : code du refus, motif fixe, session et, s'il est connu, compte ; jamais le jeton, ses autres
 * revendications ni la destination demandée.
 */
final class StompAccessInterceptor implements ChannelInterceptor {

    private static final Logger LOG = LoggerFactory.getLogger(StompAccessInterceptor.class);

    /** Courses en direct du back-office ({@code websocket.md}, section 3.2). */
    static final String FLEET_RIDES = "/topic/fleet/rides";

    /** Positions de la flotte pour la carte « Flotte en direct » ({@code websocket.md}, section 3.1). */
    static final String FLEET_POSITIONS = "/topic/fleet/positions";

    /** Alertes du back-office ({@code websocket.md}, section 3.3). */
    static final String ALERTS = "/topic/alerts";

    /** Alertes sur l'activité des chauffeurs salariés ({@code websocket.md}, section 3.8). */
    static final String DRIVER_ACTIVITY_ALERTS = "/topic/alerts/driver-activity";

    /** Alertes du dossier chauffeur ({@code websocket.md}, section 3.7). */
    static final String DRIVER_RECORDS_ALERTS = "/topic/alerts/driver-records";

    /**
     * Propositions de course au chauffeur ({@code websocket.md}, section 3.6) : destination personnelle, résolue par le
     * nom du principal de la session (identifiant du compte, posé au {@code CONNECT}), si bien qu'un client ne reçoit
     * que ses propres messages. Réservée à {@code DRIVER}, depuis une tablette de la flotte non révoquée : le
     * {@code CONNECT} refuse une tablette révoquée et la révocation ferme les sessions de la tablette.
     */
    static final String DISPATCH_OFFERS = "/user/queue/dispatch/offers";

    /**
     * Destinations servies et rôles admis à s'y abonner (section 4) ; toute autre destination est refusée.
     *
     * <p>{@code ADMIN} ne reçoit pas {@code /topic/fleet/rides} (contrat 3.7.0, {@code websocket.md} sections 3.2 et
     * 4) : les messages portent l'objet {@code Ride} complet de {@code getRide}, motif d'annulation compris, et
     * l'administrateur ne lit pas {@code getRide} (ADR 0048, point 4 : « l'administrateur ne voit pas le motif
     * d'annulation d'une course » ; {@code RideController.READ_ROLES} exclut {@code ADMIN}).
     *
     * <p>{@code /topic/fleet/positions} : les quatre rôles du back-office, comme {@code listLatestVehiclePositions}
     * (ADR 0043, point 2, et ADR 0044, point 2 : la réponse C5 vaut aussi pour ce sujet). {@code PASSENGER} et
     * {@code DRIVER} sont refusés ; {@code TABLET} n'ouvre aucune session.
     *
     * <p>{@code /topic/alerts} : les quatre rôles du back-office (sections 3.3 et 4), les rôles de lecture de
     * {@code listAlerts} et {@code getAlert}. Seules y passent les alertes que ces quatre rôles voient par REST.
     *
     * <p>{@code /topic/alerts/driver-activity} (section 3.8) : {@code FLEET_MANAGER} seul, comme la visibilité de ces
     * alertes par REST.
     *
     * <p>{@code /topic/alerts/driver-records} (section 3.7, dossier chauffeur) : {@code FLEET_MANAGER} et
     * {@code ADMIN}. La correspondance est exacte : une destination voisine ({@code /topic/alerts/...}) n'hérite
     * pas des rôles de {@code /topic/alerts}.
     */
    static final Map<String, Set<Role>> SUBSCRIBERS = Map.of(
            FLEET_RIDES, EnumSet.of(Role.OPERATOR, Role.FLEET_MANAGER, Role.SUPPORT),
            FLEET_POSITIONS, EnumSet.of(Role.OPERATOR, Role.FLEET_MANAGER, Role.SUPPORT, Role.ADMIN),
            ALERTS, EnumSet.of(Role.OPERATOR, Role.FLEET_MANAGER, Role.SUPPORT, Role.ADMIN),
            DRIVER_ACTIVITY_ALERTS, EnumSet.of(Role.FLEET_MANAGER),
            DRIVER_RECORDS_ALERTS, EnumSet.of(Role.FLEET_MANAGER, Role.ADMIN),
            DISPATCH_OFFERS, EnumSet.of(Role.DRIVER));

    /**
     * Position du chauffeur d'une course pour le passager et le back-office ({@code websocket.md}, section 3.5) : seule
     * destination dont l'autorisation dépend du statut de la course. Correspondance exacte, identifiant en UUID.
     */
    private static final Pattern DRIVER_POSITION = Pattern.compile(
            "/topic/rides/([0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12})/driver-position");

    /**
     * Statut d'une course ({@code websocket.md}, section 3.4). Correspondance exacte, identifiant en UUID minuscule
     * (forme rendue par {@code getRide}) : une forme en majuscules est refusée, car le courtier ne la rattacherait pas
     * à la destination publiée. Voir {@link #subscribeToRideStatus}.
     */
    private static final Pattern RIDE_STATUS = Pattern.compile(
            "/topic/rides/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})/status");

    /** Rôles du back-office qui suivent toute course sur les destinations de course (section 4). */
    private static final Set<Role> DRIVER_POSITION_STAFF =
            EnumSet.of(Role.OPERATOR, Role.FLEET_MANAGER, Role.SUPPORT);

    /** Attribut de session posé au {@code CONNECT} admis : l'authentification du jeton. */
    static final String AUTHENTICATION_ATTRIBUTE = StompAccessInterceptor.class.getName() + ".authentication";

    private static final String BEARER_PREFIX = "Bearer ";

    private static final Pattern UUID_FORM =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private final JwtDecoder decoder;
    private final Converter<Jwt, ? extends AbstractAuthenticationToken> authentications;
    private final TabletEntryControls tablets;
    private final UserDirectory users;
    private final Clock clock;
    private final StompSessions sessions;
    private final RideRealtimeAccess rides;
    private final RideStatusAudiences audiences;

    StompAccessInterceptor(
            JwtDecoder decoder,
            Converter<Jwt, ? extends AbstractAuthenticationToken> authentications,
            TabletEntryControls tablets,
            UserDirectory users,
            Clock clock,
            StompSessions sessions,
            RideRealtimeAccess rides,
            RideStatusAudiences audiences) {
        this.decoder = decoder;
        this.authentications = authentications;
        this.tablets = tablets;
        this.users = users;
        this.clock = clock;
        this.sessions = sessions;
        this.rides = rides;
        this.audiences = audiences;
    }

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        MessageHeaders headers = message.getHeaders();
        SimpMessageType type = SimpMessageHeaderAccessor.getMessageType(headers);
        if (type == null) {
            return message;
        }
        switch (type) {
            case CONNECT -> connect(message);
            case HEARTBEAT -> {
                // Battement de cœur : admis à tout moment.
            }
            case DISCONNECT -> {
                sessions.forget(SimpMessageHeaderAccessor.getSessionId(headers));
                audiences.forget(SimpMessageHeaderAccessor.getSessionId(headers));
            }
            default -> {
                // Toute autre trame exige une session authentifiée par CONNECT, jamais par la poignée de main HTTP.
                Authentication authentication = connectedAuthentication(headers);
                switch (type) {
                    case SUBSCRIBE -> subscribe(headers, authentication);
                    case UNSUBSCRIBE -> audiences.unregister(
                            SimpMessageHeaderAccessor.getSessionId(headers),
                            SimpMessageHeaderAccessor.getSubscriptionId(headers));
                    default -> throw refusal(
                            Code.FORBIDDEN, "trame " + type + " d'un client", headers, userId(authentication));
                }
            }
        }
        return message;
    }

    /**
     * Authentification posée par {@link #connect} dans les attributs de la session. Le principal que Spring associe à
     * la session (en-tête {@code simpUser}) n'est jamais lu : sans {@code CONNECT}, ce serait celui de la poignée de
     * main HTTP. Session sans {@code CONNECT} admis : {@code UNAUTHENTICATED}.
     */
    private static Authentication connectedAuthentication(MessageHeaders headers) {
        Map<String, Object> attributes = SimpMessageHeaderAccessor.getSessionAttributes(headers);
        Object authentication = attributes == null ? null : attributes.get(AUTHENTICATION_ATTRIBUTE);
        if (authentication instanceof JwtAuthenticationToken token && token.isAuthenticated()) {
            return token;
        }
        throw refusal(Code.UNAUTHENTICATED, "trame sans CONNECT authentifié", headers, null);
    }

    private static UUID userId(Authentication authentication) {
        return UUID.fromString(authentication.getName());
    }

    // ---------------------------------------------------------------- CONNECT

    private void connect(Message<?> message) {
        MessageHeaders headers = message.getHeaders();
        StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
        Map<String, Object> attributes = accessor == null ? null : accessor.getSessionAttributes();
        if (attributes == null) {
            throw refusal(Code.UNAUTHENTICATED, "trame CONNECT illisible", headers, null);
        }
        if (attributes.get(AUTHENTICATION_ATTRIBUTE) instanceof Authentication connected) {
            // Aucun renouvellement de jeton sur une session ouverte (section 1) : le client se reconnecte.
            throw refusal(Code.FORBIDDEN, "second CONNECT sur une session ouverte", headers, userId(connected));
        }
        String token = bearerToken(accessor);
        if (token == null) {
            throw refusal(Code.UNAUTHENTICATED, "jeton absent", headers, null);
        }
        Jwt jwt;
        try {
            jwt = decoder.decode(token);
        } catch (JwtException e) {
            // Ni le jeton ni le motif du décodeur : la cause n'est pas reprise.
            throw refusal(Code.UNAUTHENTICATED, "jeton refusé", headers, null);
        }
        String subject = jwt.getSubject();
        if (subject == null || !UUID_FORM.matcher(subject).matches()) {
            throw refusal(Code.FORBIDDEN, "sujet du jeton qui n'est pas un UUID", headers, null);
        }
        UUID userId = UUID.fromString(subject);
        Optional<DirectoryUser> account = users.findById(userId);
        if (account.isPresent() && !account.get().enabled()) {
            throw refusal(Code.ACCOUNT_DISABLED, "compte désactivé", headers, userId);
        }

        AbstractAuthenticationToken authentication = authentications.convert(jwt);
        if (authentication == null) {
            throw refusal(Code.UNAUTHENTICATED, "jeton sans authentification", headers, userId);
        }
        TabletEntryControls.Outcome outcome = tablets.check(jwt, authentication.getAuthorities());
        if (outcome.refused()) {
            throw refusal(code(outcome.refusal()), outcome.reason(), headers, userId);
        }
        if (TabletEntryControls.grants(authentication.getAuthorities(), Role.TABLET)) {
            throw refusal(Code.FORBIDDEN, "TABLET n'ouvre aucune session", headers, userId);
        }
        if (roles(authentication).isEmpty()) {
            throw refusal(Code.FORBIDDEN, "aucun rôle du contrat", headers, userId);
        }
        Instant expiresAt = jwt.getExpiresAt();
        if (expiresAt == null || !expiresAt.isAfter(clock.instant())) {
            throw refusal(Code.TOKEN_EXPIRED, "jeton expiré", headers, userId);
        }

        TabletIdentity tablet = outcome.tablet();
        if (tablet != null) {
            attributes.put(
                    CallingTablet.REQUEST_ATTRIBUTE,
                    new CallingTablet(tablet.tabletId(), tablet.vehicleId(), tablet.associatedAt()));
        }
        // Session inscrite au registre avant la relecture de l'annuaire : une désactivation validée après la première
        // lecture ferme cette session (déjà inscrite) ou est vue par la relecture, jamais ni l'une ni l'autre.
        sessions.open(accessor.getSessionId(), userId, expiresAt, tablet == null ? null : tablet.tabletId());
        Optional<DirectoryUser> reread = users.findById(userId);
        if (reread.isPresent() && !reread.get().enabled()) {
            sessions.forget(accessor.getSessionId());
            throw refusal(Code.ACCOUNT_DISABLED, "compte désactivé", headers, userId);
        }
        if (tablet != null) {
            // Même principe pour la tablette : une révocation validée après le premier contrôle ferme cette session
            // (déjà inscrite) ou est vue par cette relecture.
            TabletEntryControls.Outcome again = tablets.check(jwt, authentication.getAuthorities());
            if (again.refused()) {
                sessions.forget(accessor.getSessionId());
                throw refusal(code(again.refusal()), again.reason(), headers, userId);
            }
        }
        if (tablet != null) {
            // Véhicule de la tablette appelante : seules les sessions de ce véhicule reçoivent ses propositions.
            audiences.registerVehicle(accessor.getSessionId(), tablet.vehicleId());
        }
        // Marque de la session authentifiée par CONNECT : seule source de l'appelant pour les trames suivantes.
        attributes.put(AUTHENTICATION_ATTRIBUTE, authentication);
        accessor.setUser(authentication);
    }

    private static String bearerToken(StompHeaderAccessor accessor) {
        String value = accessor.getFirstNativeHeader(HttpHeaders.AUTHORIZATION);
        if (value == null) {
            value = accessor.getFirstNativeHeader("authorization");
        }
        if (value == null || !value.regionMatches(true, 0, BEARER_PREFIX, 0, BEARER_PREFIX.length())) {
            return null;
        }
        String token = value.substring(BEARER_PREFIX.length()).trim();
        return token.isEmpty() ? null : token;
    }

    private static Code code(TabletRefusal refusal) {
        return switch (refusal) {
            case FORBIDDEN -> Code.FORBIDDEN;
            case TABLET_IDENTITY_REQUIRED -> Code.TABLET_IDENTITY_REQUIRED;
            case TABLET_REVOKED -> Code.TABLET_REVOKED;
        };
    }

    /** Nombre de fermetures programmées en attente, pour les tests. */
    int pendingExpiries() {
        return sessions.pendingExpiries();
    }

    // ---------------------------------------------------------------- SUBSCRIBE

    private void subscribe(MessageHeaders headers, Authentication authentication) {
        UUID userId = userId(authentication);
        if (authentication instanceof JwtAuthenticationToken token) {
            Instant expiresAt = token.getToken().getExpiresAt();
            if (expiresAt == null || !expiresAt.isAfter(clock.instant())) {
                throw refusal(Code.TOKEN_EXPIRED, "jeton expiré", headers, userId);
            }
        }
        // État actif relu à chaque SUBSCRIBE, sans cache : un compte désactivé ne s'abonne plus, même si sa session
        // n'a pas encore été fermée (même règle que le CONNECT : un compte inconnu de l'annuaire n'est pas refusé ici).
        Optional<DirectoryUser> account = users.findById(userId);
        if (account.isPresent() && !account.get().enabled()) {
            throw refusal(Code.ACCOUNT_DISABLED, "compte désactivé", headers, userId);
        }
        String destination = SimpMessageHeaderAccessor.getDestination(headers);
        Set<Role> roles = roles(authentication);
        Matcher driverPosition = destination == null ? null : DRIVER_POSITION.matcher(destination);
        if (driverPosition != null && driverPosition.matches()) {
            subscribeToDriverPosition(headers, userId, roles, UUID.fromString(driverPosition.group(1)));
            return;
        }
        Matcher rideStatus = destination == null ? null : RIDE_STATUS.matcher(destination);
        if (rideStatus != null && rideStatus.matches()) {
            subscribeToRideStatus(headers, userId, roles, UUID.fromString(rideStatus.group(1)));
            return;
        }
        Set<Role> allowed = destination == null ? null : SUBSCRIBERS.get(destination);
        if (allowed == null || roles.stream().noneMatch(allowed::contains)) {
            throw refusal(Code.FORBIDDEN, "abonnement non autorisé", headers, userId);
        }
        if (roles.contains(Role.SUPPORT)) {
            // Accès du support aux trajets des passagers, journalisé y compris par abonnement (section 4).
            LOG.info("Abonnement du support {} à {}.", userId, destination);
        }
    }

    /**
     * Abonnement à {@code /topic/rides/{rideId}/driver-position} : l'état de la course est relu en base à chaque
     * trame. Le passager n'est admis que pour sa course et dans les statuts {@code ACCEPTEE}, {@code SUR_PLACE} et
     * {@code EN_COURSE} ; le personnel du back-office, pour toute course existante ; les autres rôles, jamais.
     */
    private void subscribeToDriverPosition(MessageHeaders headers, UUID userId, Set<Role> roles, UUID rideId) {
        boolean passenger = roles.contains(Role.PASSENGER) && rides.passengerMayFollowDriver(userId, rideId);
        boolean staff = roles.stream().anyMatch(DRIVER_POSITION_STAFF::contains) && rides.rideExists(rideId);
        if (!passenger && !staff) {
            throw refusal(Code.FORBIDDEN, "abonnement non autorisé", headers, userId);
        }
        if (roles.contains(Role.SUPPORT)) {
            // Accès du support aux trajets des passagers, journalisé y compris par abonnement (section 4).
            LOG.info("Abonnement du support {} à la position du chauffeur de la course {}.", userId, rideId);
        }
    }

    /**
     * Abonnement à {@code /topic/rides/{rideId}/status} ({@code websocket.md}, sections 3.4 et 4). La catégorie de la
     * session pour cette destination est fixée ici, d'après le jeton et la course en base (relue à chaque trame), et
     * gardée pour le filtrage du canal sortant ({@link RideStatusAudiences}) :
     *
     * <ul>
     *   <li>{@code OPERATOR}, {@code FLEET_MANAGER} et {@code SUPPORT} : toute course existante, vue du back-office ;
     *   <li>{@code PASSENGER} : sa course seulement, à tout statut, vue du passager ; un jeton qui porte aussi
     *       {@code DRIVER} n'est pas admis comme passager (comme {@code getRide}, le chauffeur l'emporte) ;
     *   <li>{@code DRIVER} : la course attribuée à ce chauffeur sur le véhicule de la tablette de la session (celle que le
     *       {@code CONNECT} a résolue), à tout statut, vue du chauffeur (identifiant du compte passager masqué) ; le
     *       rôle {@code DRIVER} l'emporte sur tout autre rôle du jeton (règle unique de {@link
     *       sn.fidju.shared.PassengerAccountMask#appliesTo}), qui n'ouvre alors que cette vue ;
     *   <li>{@code ADMIN} (il ne lit pas {@code getRide}, ADR 0048) : jamais.
     * </ul>
     *
     * Course inconnue, non attribuée, d'un autre chauffeur ou d'un autre véhicule, course d'un autre passager et
     * identifiant mal formé : le même refus {@code FORBIDDEN}.
     */
    private void subscribeToRideStatus(MessageHeaders headers, UUID userId, Set<Role> roles, UUID rideId) {
        String sessionId = SimpMessageHeaderAccessor.getSessionId(headers);
        String subscriptionId = SimpMessageHeaderAccessor.getSubscriptionId(headers);
        RealtimeAudience audience = null;
        if (roles.contains(Role.DRIVER)) {
            if (rides.driverMayFollowStatus(userId, callingVehicle(headers), rideId)) {
                audience = RealtimeAudience.DRIVER;
            }
        } else if (roles.stream().anyMatch(DRIVER_POSITION_STAFF::contains)) {
            if (rides.rideExists(rideId)) {
                audience = RealtimeAudience.BACK_OFFICE;
            }
        } else if (roles.contains(Role.PASSENGER) && rides.passengerMayFollowStatus(userId, rideId)) {
            audience = RealtimeAudience.PASSENGER;
        }
        if (audience == null || sessionId == null || subscriptionId == null) {
            throw refusal(Code.FORBIDDEN, "abonnement non autorisé", headers, userId);
        }
        audiences.register(sessionId, subscriptionId, audience);
        if (roles.contains(Role.SUPPORT)) {
            // Accès du support aux trajets des passagers, journalisé y compris par abonnement (section 4).
            LOG.info("Abonnement du support {} au statut de la course {}.", userId, rideId);
        }
    }

    /**
     * Véhicule de la tablette appelante de la session, résolue au {@code CONNECT} (la tablette reste attachée à la
     * session, {@code websocket.md}, section 1) ; {@code null} si la tablette est libre ou si la session n'en porte pas.
     */
    private static UUID callingVehicle(MessageHeaders headers) {
        Map<String, Object> attributes = SimpMessageHeaderAccessor.getSessionAttributes(headers);
        Object tablet = attributes == null ? null : attributes.get(CallingTablet.REQUEST_ATTRIBUTE);
        return tablet instanceof CallingTablet calling ? calling.vehicleId() : null;
    }

    // ---------------------------------------------------------------- outils

    /** Rôles du contrat accordés au jeton (autorités {@code ROLE_*} posées par {@link KeycloakRoleConverter}). */
    private static Set<Role> roles(Authentication authentication) {
        Set<Role> roles = EnumSet.noneOf(Role.class);
        for (GrantedAuthority authority : authentication.getAuthorities()) {
            for (Role role : Role.values()) {
                if (role.authority().equals(authority.getAuthority())) {
                    roles.add(role);
                }
            }
        }
        return roles;
    }

    private static RealtimeRefusal refusal(Code code, String reason, MessageHeaders headers, UUID userId) {
        String sessionId = SimpMessageHeaderAccessor.getSessionId(headers);
        if (userId == null) {
            LOG.warn("Trame STOMP refusée ({}) : {}, session {}.", code, reason, sessionId);
        } else {
            LOG.warn("Trame STOMP refusée ({}) : {}, session {}, compte {}.", code, reason, sessionId, userId);
        }
        return new RealtimeRefusal(code);
    }
}
