package sn.fidju.account.security;

import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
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
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import sn.fidju.account.DirectoryUser;
import sn.fidju.account.Role;
import sn.fidju.account.UserDirectory;
import sn.fidju.account.security.ProblemResponses.TabletRefusal;
import sn.fidju.fleet.TabletIdentity;
import sn.fidju.shared.CallingTablet;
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
 * <p><strong>{@code SUBSCRIBE}</strong> : contrôlé à chaque trame d'après les rôles du jeton. Destinations servies
 * ({@link #SUBSCRIBERS}) : {@code /topic/fleet/rides}, pour {@code OPERATOR}, {@code FLEET_MANAGER} et {@code SUPPORT}
 * ({@code ADMIN} refusé) ; {@code /topic/fleet/positions}, pour {@code OPERATOR}, {@code FLEET_MANAGER},
 * {@code SUPPORT} et {@code ADMIN} ; {@code /topic/alerts}, pour les mêmes quatre rôles. Toute autre destination, y
 * compris celles du document pas encore servies, est refusée ({@code FORBIDDEN}). L'abonnement du support est
 * journalisé (section 4).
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
     * {@code listAlerts} et {@code getAlert}. Seules y passent les alertes que ces quatre rôles voient par REST ; les
     * destinations réservées {@code /topic/alerts/driver-records} et {@code /topic/alerts/driver-activity} (sections 3.7
     * et 3.8) ne sont pas encore servies, donc refusées. La correspondance est exacte : une destination voisine
     * ({@code /topic/alerts/...}) n'hérite pas des rôles de {@code /topic/alerts}.
     */
    static final Map<String, Set<Role>> SUBSCRIBERS = Map.of(
            FLEET_RIDES, EnumSet.of(Role.OPERATOR, Role.FLEET_MANAGER, Role.SUPPORT),
            FLEET_POSITIONS, EnumSet.of(Role.OPERATOR, Role.FLEET_MANAGER, Role.SUPPORT, Role.ADMIN),
            ALERTS, EnumSet.of(Role.OPERATOR, Role.FLEET_MANAGER, Role.SUPPORT, Role.ADMIN));

    /** Attribut de session posé au {@code CONNECT} admis : l'authentification du jeton. */
    static final String AUTHENTICATION_ATTRIBUTE = StompAccessInterceptor.class.getName() + ".authentication";

    private static final String BEARER_PREFIX = "Bearer ";

    private static final Pattern UUID_FORM =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    private static final byte[] EMPTY = new byte[0];

    private final JwtDecoder decoder;
    private final Converter<Jwt, ? extends AbstractAuthenticationToken> authentications;
    private final TabletEntryControls tablets;
    private final UserDirectory users;
    private final Clock clock;
    private final TaskScheduler scheduler;
    private final MessageChannel clientOutbound;

    /**
     * Fermeture programmée de chaque session ouverte, à l'expiration de son jeton. L'entrée est posée avant la
     * programmation de la tâche : une tâche qui se déclenche aussitôt (jeton expiré entre le contrôle et la
     * programmation) trouve déjà sa session.
     */
    private final Map<String, Expiry> expiries = new ConcurrentHashMap<>();

    /** Expiration d'une session : la tâche est posée après l'enregistrement de l'entrée dans {@link #expiries}. */
    private static final class Expiry {
        private volatile ScheduledFuture<?> task;

        void cancel() {
            ScheduledFuture<?> current = task;
            if (current != null) {
                current.cancel(false);
            }
        }
    }

    StompAccessInterceptor(
            JwtDecoder decoder,
            Converter<Jwt, ? extends AbstractAuthenticationToken> authentications,
            TabletEntryControls tablets,
            UserDirectory users,
            Clock clock,
            TaskScheduler scheduler,
            MessageChannel clientOutbound) {
        this.decoder = decoder;
        this.authentications = authentications;
        this.tablets = tablets;
        this.users = users;
        this.clock = clock;
        this.scheduler = scheduler;
        this.clientOutbound = clientOutbound;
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
            case DISCONNECT -> forget(SimpMessageHeaderAccessor.getSessionId(headers));
            default -> {
                // Toute autre trame exige une session authentifiée par CONNECT, jamais par la poignée de main HTTP.
                Authentication authentication = connectedAuthentication(headers);
                switch (type) {
                    case SUBSCRIBE -> subscribe(headers, authentication);
                    case UNSUBSCRIBE -> {
                        // Admis : un client ne fait que s'abonner et se désabonner.
                    }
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
        // Marque de la session authentifiée par CONNECT : seule source de l'appelant pour les trames suivantes.
        attributes.put(AUTHENTICATION_ATTRIBUTE, authentication);
        accessor.setUser(authentication);
        scheduleExpiry(accessor.getSessionId(), expiresAt);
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

    // ---------------------------------------------------------------- expiration du jeton

    private void scheduleExpiry(String sessionId, Instant expiresAt) {
        if (sessionId == null) {
            return;
        }
        // Entrée enregistrée avant la programmation : la tâche peut se déclencher pendant schedule(...).
        Expiry expiry = new Expiry();
        Expiry previous = expiries.put(sessionId, expiry);
        if (previous != null) {
            previous.cancel();
        }
        expiry.task = scheduler.schedule(() -> expire(sessionId, expiry), expiresAt);
    }

    /**
     * Trame {@code ERROR} {@code TOKEN_EXPIRED} à la session ; Spring la ferme après l'envoi. Sans effet si l'entrée de
     * cette expiration a déjà été retirée (session fermée, ou expiration remplacée).
     */
    private void expire(String sessionId, Expiry expiry) {
        if (!expiries.remove(sessionId, expiry)) {
            return;
        }
        StompHeaderAccessor error = StompHeaderAccessor.create(StompCommand.ERROR);
        error.setMessage(Code.TOKEN_EXPIRED.name());
        error.setSessionId(sessionId);
        error.setLeaveMutable(true);
        try {
            clientOutbound.send(MessageBuilder.createMessage(EMPTY, error.getMessageHeaders()));
            LOG.info("Session STOMP {} fermée : jeton expiré.", sessionId);
        } catch (RuntimeException e) {
            LOG.warn("Session STOMP {} : fermeture à l'expiration du jeton impossible ({}).", sessionId,
                    e.getClass().getSimpleName());
        }
    }

    /**
     * Retire l'expiration de la session et annule sa tâche si elle est déjà posée ; une tâche posée ensuite ne trouve
     * plus son entrée et ne fait rien.
     */
    private void forget(String sessionId) {
        if (sessionId == null) {
            return;
        }
        Expiry expiry = expiries.remove(sessionId);
        if (expiry != null) {
            expiry.cancel();
        }
    }

    /** Nombre d'expirations en attente, pour les tests. */
    int pendingExpiries() {
        return expiries.size();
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
        String destination = SimpMessageHeaderAccessor.getDestination(headers);
        Set<Role> allowed = destination == null ? null : SUBSCRIBERS.get(destination);
        Set<Role> roles = roles(authentication);
        if (allowed == null || roles.stream().noneMatch(allowed::contains)) {
            throw refusal(Code.FORBIDDEN, "abonnement non autorisé", headers, userId);
        }
        if (roles.contains(Role.SUPPORT)) {
            // Accès du support aux trajets des passagers, journalisé y compris par abonnement (section 4).
            LOG.info("Abonnement du support {} à {}.", userId, destination);
        }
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
