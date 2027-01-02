package sn.fidju.account.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.client.RestTemplateBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import sn.fidju.account.OtpService;
import sn.fidju.account.PassengerLoginAvailability;
import sn.fidju.account.Role;
import sn.fidju.account.UserDirectory;
import sn.fidju.fleet.TabletDirectory;

/**
 * Serveur de ressources OAuth2 : vérification des jetons Keycloak et des rôles sur l'API (L1-ACC-02, issue #50).
 *
 * <ul>
 *   <li>{@code /api/**} : jeton Bearer obligatoire et au moins un des sept rôles du contrat ; chaque route précise
 *       ses rôles par {@code @PreAuthorize("hasAnyRole(...)")}, conformément à son extension {@code x-roles} ;
 *   <li>{@code /api/v1/vehicles/**} et {@code /api/v1/tablets/**} : en plus, l'un des rôles {@code OPERATOR},
 *       {@code FLEET_MANAGER}, {@code SUPPORT} ou {@code ADMIN}, vérifié par le filtre avant la lecture de la requête
 *       (C57) ;
 *   <li>{@code /api/v1/maintenance-plans/**} et {@code /api/v1/maintenance-records/**} : en plus, l'un des rôles
 *       {@code FLEET_MANAGER} ou {@code ADMIN}, vérifié par le filtre de la même façon ;
 *   <li>{@code /api/v1/admin/account-deletion-requests/**} et {@code /api/v1/admin/passenger-accounts/lookup} : en plus,
 *       le rôle {@code SUPPORT} ou {@code ADMIN} ;
 *   <li>{@code /api/v1/admin/pricing/**}, {@code /api/v1/admin/promo-codes/**} et {@code /api/v1/admin/users/**} : en plus, le rôle {@code ADMIN}, vérifié par
 *       le filtre de la même façon ;
 *   <li>{@code /api/v1/pricing/estimates/**} : en plus, l'un des rôles {@code PASSENGER}, {@code OPERATOR} ou
 *       {@code DRIVER}, vérifié par le filtre de la même façon ; {@code POST /api/v1/pricing/estimates}
 *       ({@code createPriceEstimate}) et {@code GET /api/v1/places/landmarks} ({@code listLandmarks}) sont en plus
 *       ouverts <strong>sans jeton</strong> (ADR 0061, décision 3), à ces seuls chemins exacts, sous la limite de débit
 *       de {@link AnonymousAccessFilter} ; une autre route reste refusée sans jeton (ADR 0063, décision 8) ;
 *   <li>{@code POST /api/v1/auth/otp/requests} ({@code requestOtp}, route publique) : ouverte sans jeton, à ce seul
 *       chemin exact, sous la limite par adresse IP de {@link OtpRequestAccessFilter} ; fermée ({@code 401}) tant que
 *       cette limite et la limite globale de SMS ne sont pas configurées ;
 *   <li>{@code POST /api/v1/auth/otp/verifications} ({@code verifyOtp}, route publique) : ouverte sans jeton, à ce seul
 *       chemin exact, sous sa propre limite par adresse IP ({@link PassengerLoginAccessFilter}, indépendante de celle de
 *       {@code requestOtp}) ; fermée ({@code 401}, code non consommé) tant que cette limite n'est pas configurée ou
 *       qu'aucune clé de signature du ticket n'est réglée (aucun émetteur de jetons du passager) ;
 *   <li>{@code GET /api/v1/shared-rides/{shareToken}} ({@code getSharedRide}, route publique, L1-RID-04) : ouverte sans
 *       jeton, en {@code GET} sur un seul segment, sous la limite par adresse IP de {@link SharedRideAccessFilter} ;
 *       fermée ({@code 429}) tant que cette limite n'est pas configurée ; toute autre méthode sur ce chemin est refusée ;
 *   <li>{@code /api/v1/zones/**} : en plus, en {@code GET}, l'un des rôles de lecture des zones (tous sauf
 *       {@code TABLET}) ; avec toute autre méthode, {@code FLEET_MANAGER} ou {@code ADMIN} ; vérifiés par le filtre de la
 *       même façon ;
 *   <li>{@code /api/v1/tracking/positions/**} : en plus, le rôle {@code DRIVER}, vérifié par le filtre de la même façon
 *       ({@code TABLET}, prévu par le contrat, n'est pas encore réalisé : l'envoi hors service viendra avec la suite de
 *       L1-TRK-01) ;
 *   <li>{@code /api/v1/tracking/reporting-config} ({@code getTabletReportingConfig}, tag {@code tracking}, L1-TRK-01) :
 *       en plus, l'un des rôles {@code DRIVER} ou {@code TABLET}, vérifié par le filtre de la même façon (tout autre
 *       rôle refusé) ;
 *   <li>{@code /api/v1/tracking/vehicles/**} (vue « Flotte en direct ») : en plus, l'un des rôles {@code OPERATOR},
 *       {@code FLEET_MANAGER}, {@code SUPPORT} ou {@code ADMIN}, vérifié par le filtre de la même façon ;
 *   <li>{@code /api/v1/alerts/**} (alertes) : en plus, quelle que soit la méthode, l'un des rôles {@code OPERATOR},
 *       {@code FLEET_MANAGER}, {@code SUPPORT} ou {@code ADMIN}, vérifié par le filtre de la même façon ;
 *   <li>{@code /api/v1/driver/hailed-rides/**} : en plus, le rôle {@code DRIVER} ; {@code /api/v1/operator/rides/**} :
 *       en plus, le rôle {@code OPERATOR} ; {@code POST /api/v1/rides} : en plus, le rôle {@code PASSENGER} ;
 *       {@code GET /api/v1/rides}, {@code GET /api/v1/rides/{rideId}} et
 *       {@code GET /api/v1/rides/{rideId}/events} : en plus, l'un des rôles {@code PASSENGER}, {@code DRIVER},
 *       {@code OPERATOR}, {@code FLEET_MANAGER} ou {@code SUPPORT} ;
 *       {@code POST /api/v1/rides/{rideId}/cancel} : en plus, l'un des rôles {@code PASSENGER}, {@code DRIVER} ou
 *       {@code OPERATOR} ; {@code POST /api/v1/rides/{rideId}/arrive}, {@code POST /api/v1/rides/{rideId}/start} et
 *       {@code POST /api/v1/rides/{rideId}/complete} et {@code PUT /api/v1/rides/{rideId}/dropoff} : en plus, le rôle
 *       {@code DRIVER} ; vérifiés par le filtre de la même façon ;
 *   <li>{@code GET /api/v1/dispatch/offers/current}, {@code POST /api/v1/dispatch/offers/{offerId}/accept} et
 *       {@code POST /api/v1/dispatch/offers/{offerId}/decline} : en plus, le rôle {@code DRIVER}, vérifié par le filtre
 *       de la même façon ;
 *   <li>{@code GET /api/v1/dispatch/unassigned-rides} et {@code PUT /api/v1/dispatch/rides/{rideId}/assignment} : en
 *       plus, le rôle {@code OPERATOR}, vérifié par le filtre de la même façon ;
 *   <li>{@code GET /api/v1/admin/dispatch/settings} : en plus, l'un des rôles {@code OPERATOR} ou {@code ADMIN} ;
 *       toute autre méthode sur ce chemin ({@code updateDispatchSettings}) : le rôle {@code ADMIN} ; vérifiés par le
 *       filtre de la même façon ;
 *   <li>{@code GET /api/v1/admin/safety/settings} ({@code getSafetySettings}, tag {@code safety}, L1-SAF-01) : en
 *       plus, l'un des rôles {@code OPERATOR} ou {@code ADMIN} ; toute autre méthode sur ce chemin
 *       ({@code updateSafetySettings}) : le rôle {@code ADMIN} ; vérifiés par le filtre de la même façon ;
 *   <li>{@code GET /api/v1/admin/tracking/settings} ({@code getTrackingSettings}, tag {@code tracking}, L1-TRK-01) : en
 *       plus, l'un des rôles {@code FLEET_MANAGER} ou {@code ADMIN} ; toute autre méthode sur ce chemin
 *       ({@code updateTrackingSettings}) : le rôle {@code ADMIN} ; vérifiés par le filtre de la même façon ;
 *   <li>{@code GET /api/v1/admin/driver/settings} ({@code getDriverSettings}, tag {@code driver}) : en plus, l'un des
 *       rôles {@code FLEET_MANAGER} ou {@code ADMIN} ; toute autre méthode sur ce chemin
 *       ({@code updateDriverSettings}) : le rôle {@code ADMIN} ; vérifiés par le filtre de la même façon ;
 *   <li>{@code GET /api/v1/admin/payment/settings} ({@code getPaymentSettings}, tag {@code payment}, L1-PAY-02) : en
 *       plus, l'un des rôles {@code OPERATOR}, {@code FLEET_MANAGER}, {@code SUPPORT} ou {@code ADMIN} ; toute autre
 *       méthode sur ce chemin ({@code updatePaymentSettings}) : le rôle {@code ADMIN} ; vérifiés par le filtre de la
 *       même façon ;
 *   <li>{@code /api/v1/payments/{paymentId}/refunds} et {@code /api/v1/refunds} ({@code createRefund},
 *       {@code listRefunds}, L1-PAY-03) : en plus, quelle que soit la méthode, l'un des rôles {@code SUPPORT} ou
 *       {@code ADMIN}, vérifié par le filtre de la même façon ;
 *   <li>{@code /api/v1/places/landmarks} : en plus, quelle que soit la méthode, l'un des rôles {@code PASSENGER},
 *       {@code DRIVER} ou {@code OPERATOR}, vérifié par le filtre de la même façon ;
 *   <li>{@code /api/v1/safety/alerts} ({@code triggerSafetyAlert}, tag {@code safety}, L1-SAF-01) : en plus, quelle que
 *       soit la méthode, l'un des rôles {@code PASSENGER} ou {@code DRIVER}, vérifié par le filtre de la même façon ;
 *   <li>{@code /api/v1/safety/ratings} ({@code rateRide}, tag {@code safety}, L1-SAF-02) : même règle que le bouton
 *       d'alerte ;
 *   <li>{@code /api/v1/safety/reports} ({@code reportRideIssue}, tag {@code safety}, L1-SAF-02) : même règle ;
 *   <li>{@code /api/v1/notifications/devices/**} ({@code registerPushDevice} et {@code unregisterPushDevice}, tag
 *       {@code notification}, L1-NOT-01) : en plus, quelle que soit la méthode, l'un des rôles {@code PASSENGER} ou
 *       {@code DRIVER}, vérifié par le filtre de la même façon ; {@code /api/v1/notifications/preferences} n'en relève
 *       pas ;
 *   <li>{@code /api/v1/drivers} ({@code listDrivers}, tag {@code driver}, L1-DSP-02) : en plus, quelle que soit la
 *       méthode, l'un des rôles {@code OPERATOR}, {@code FLEET_MANAGER}, {@code SUPPORT} ou {@code ADMIN}, vérifié par
 *       le filtre de la même façon ; les sous-chemins ({@code /api/v1/drivers/{driverId}/...}) n'en relèvent pas ;
 *   <li>{@code /api/v1/payments/cash} ({@code recordCashPayment}, tag {@code payment}, L1-PAY-01) : en plus, quelle que
 *       soit la méthode, le rôle {@code DRIVER}, vérifié par le filtre de la même façon ;
 *   <li>{@code POST /api/v1/rides/{rideId}/payments/wave-qr} ({@code declareWaveQrPayment}, tag {@code payment},
 *       L1-RID-03) : en plus, le rôle {@code DRIVER}, vérifié par le filtre de la même façon ;
 *   <li>{@code /api/v1/payments/unpaid-rides} ({@code listUnpaidRides}, tag {@code payment}, L1-PAY-02) : en plus,
 *       quelle que soit la méthode, l'un des rôles {@code OPERATOR}, {@code FLEET_MANAGER}, {@code SUPPORT} ou
 *       {@code ADMIN}, vérifié par le filtre de la même façon ;
 *   <li>{@code GET /api/v1/payments/{paymentId}} ({@code getPayment}) et {@code GET /api/v1/rides/{rideId}/payments}
 *       ({@code listRidePayments}, tag {@code payment}, L1-PAY-01) : en plus, l'un des rôles {@code PASSENGER},
 *       {@code DRIVER}, {@code OPERATOR}, {@code FLEET_MANAGER}, {@code SUPPORT} ou {@code ADMIN}, vérifié par le filtre de
 *       la même façon ({@code TABLET} refusé) ;
 *   <li>{@code GET /api/v1/rides/{rideId}/receipt} ({@code getRideReceipt}, tag {@code payment}, L1-PAY-04) : en plus,
 *       l'un des rôles {@code PASSENGER}, {@code OPERATOR} ou {@code SUPPORT}, vérifié par le filtre de la même façon ;
 *       de même {@code POST /api/v1/rides/{rideId}/receipt/sms} ({@code sendRideReceiptSms}) ;
 *   <li>{@code /api/v1/cash-handovers/**} ({@code listCashHandovers}, {@code getCashHandover},
 *       {@code listCashHandoverPayments} et {@code validateCashHandover}, tag {@code driver}, L1-DRV-02) : en plus, quelle
 *       que soit la méthode, l'un des rôles {@code DRIVER}, {@code FLEET_MANAGER} ou {@code ADMIN}, vérifié par le filtre
 *       de la même façon ; {@code FLEET_MANAGER} ou {@code ADMIN} seulement sous
 *       {@code /api/v1/cash-handovers/*}{@code /cash-payments}, {@code FLEET_MANAGER} seul sous
 *       {@code /api/v1/cash-handovers/*}{@code /validate} ;
 *   <li>{@code /api/v1/shifts/{shiftId}/close} ({@code closeShiftByManager}, tag {@code driver}, ADR 0021) : en plus,
 *       quelle que soit la méthode, le rôle {@code FLEET_MANAGER} seul, vérifié par le filtre de la même façon ;
 *   <li>{@code GET /api/v1/me} ({@code getMyProfile}, L1-DRV-04) : en plus, l'un des rôles {@code DRIVER},
 *       {@code OPERATOR}, {@code FLEET_MANAGER}, {@code SUPPORT} ou {@code ADMIN} ({@code PASSENGER}, admis par le
 *       contrat, attend la question 92 de {@code docs/api/README.md}), vérifié par le filtre de la même façon ;
 *   <li>{@code /actuator/health/**} : public (sondes des conteneurs) ;
 *   <li>{@code GET /ws} : public, poignée de main du point de connexion STOMP, jamais authentifiée (un en-tête
 *       {@code Authorization} y est ignoré) ; le jeton est vérifié à la trame {@code CONNECT} par
 *       {@link StompAccessInterceptor} ({@code docs/api/websocket.md}, section 1) ;
 *   <li>tout le reste : refusé.
 * </ul>
 *
 * <p><strong>Compte désactivé</strong> ({@code deactivateUser}) : juste après l'authentification du jeton,
 * {@link DisabledAccountFilter} refuse le jeton d'un compte inactif dans l'annuaire du module
 * ({@code 403 ACCOUNT_DISABLED}), même si le jeton n'a pas expiré.
 *
 * <p><strong>Jetons {@code DRIVER} et {@code TABLET}</strong> (contrat 3.2.0, section « Sécurité et rôles » ; ADR
 * 0040) : avant le contrôle des rôles de la route, {@link CallingTabletFilter} vérifie le rôle selon le flux, la
 * tablette identifiée par le client émetteur et sa révocation, et pose la tablette appelante sur la requête.
 *
 * <p><strong>Refus par défaut de {@code TABLET}</strong> (ADR 0040, point 5 ; C11) : la règle générale de
 * {@code /api/**} ne l'admet pas. Seules {@code submitPositions}, {@code getTabletReportingConfig} et
 * {@code reportHeldDriverActions} (ADR 0092) peuvent l'admettre, par une règle explicite ; aujourd'hui les deux dernières
 * l'admettent ({@code submitPositions} n'est réalisée que pour {@code DRIVER}). Une route ajoutée plus tard le refuse donc
 * d'elle-même ; l'ajouter à une autre route demande une nouvelle décision.
 *
 * <p>Sans état : aucune session HTTP, CSRF désactivé (l'API n'accepte que des jetons Bearer, jamais de cookie).
 *
 * <p>Hors du profil {@code dev}, l'émetteur attendu est vide (tous les jetons refusés) ou une adresse {@code https://} ;
 * toute autre valeur empêche le démarrage. L'adresse des clés ({@code jwk-set-uri}) peut rester une adresse interne en
 * {@code http://}.
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSecurity
@EnableMethodSecurity
@EnableConfigurationProperties({
    FidjuSecurityProperties.class,
    AnonymousAccessProperties.class,
    OtpRequestAccessProperties.class,
    PassengerLoginAccessProperties.class,
    SharedRideAccessProperties.class
})
class SecurityConfiguration {

    static final String DEV_PROFILE = "dev";

    /** Claim posé par Keycloak sur ses jetons d'accès ; distingue un jeton d'accès d'un jeton d'identité. */
    static final String TOKEN_TYPE_CLAIM = "typ";

    static final String ACCESS_TOKEN_TYPE = "Bearer";

    /** Point de connexion STOMP ({@code docs/api/websocket.md}, section 1). */
    static final String WEBSOCKET_ENDPOINT = "/ws";

    private static final String KEYCLOAK_CERTS_PATH = "/protocol/openid-connect/certs";

    /** Routes du tag {@code fleet} : aucune n'est ouverte à {@code PASSENGER}, {@code DRIVER} ni {@code TABLET}. */
    static final String[] FLEET_PATHS = {
        "/api/v1/vehicles", "/api/v1/vehicles/**", "/api/v1/tablets", "/api/v1/tablets/**"
    };

    /** Union des {@code x-roles} des routes de {@link #FLEET_PATHS} dans le contrat. */
    static final String[] FLEET_ROLES = {
        Role.OPERATOR.name(), Role.FLEET_MANAGER.name(), Role.SUPPORT.name(), Role.ADMIN.name()
    };

    /** Plans d'entretien (tag {@code fleet}, L1-FLT-02) : {@code x-roles: [FLEET_MANAGER, ADMIN]} pour chacune. */
    static final String[] MAINTENANCE_PLAN_PATHS = {"/api/v1/maintenance-plans", "/api/v1/maintenance-plans/**"};

    /** Union des {@code x-roles} des routes de {@link #MAINTENANCE_PLAN_PATHS} dans le contrat. */
    static final String[] MAINTENANCE_PLAN_ROLES = {Role.FLEET_MANAGER.name(), Role.ADMIN.name()};

    /**
     * Entretiens réalisés (tag {@code fleet}, L1-FLT-02) : {@code listMaintenanceRecords} et {@code recordMaintenance},
     * {@code x-roles: [FLEET_MANAGER, ADMIN]} pour chacune, comme {@link #MAINTENANCE_PLAN_ROLES}.
     */
    static final String[] MAINTENANCE_RECORD_PATHS = {"/api/v1/maintenance-records", "/api/v1/maintenance-records/**"};

    /** Routes d'administration du tag {@code pricing} : {@code x-roles: [ADMIN]} pour chacune. */
    static final String[] PRICING_ADMIN_PATHS = {
        "/api/v1/admin/pricing", "/api/v1/admin/pricing/**", "/api/v1/admin/promo-codes", "/api/v1/admin/promo-codes/**"
    };

    /**
     * Comptes chauffeurs et back-office (tag {@code account}, L1-ACC-02) : {@code listUsers}, {@code createUser},
     * {@code getUser} et les opérations à venir sous ce chemin, {@code x-roles: [ADMIN]} pour chacune.
     */
    static final String[] USER_ADMIN_PATHS = {"/api/v1/admin/users", "/api/v1/admin/users/**"};

    /** Demandes de suppression de compte au back-office (L1-ACC-03) : {@code x-roles: [SUPPORT, ADMIN]}. */
    static final String[] ACCOUNT_DELETION_ADMIN_PATHS = {
        "/api/v1/admin/account-deletion-requests", "/api/v1/admin/account-deletion-requests/**",
        "/api/v1/admin/passenger-accounts/lookup"
    };

    /** Estimation du prix (tag {@code pricing}) : {@code createPriceEstimate}. */
    static final String[] PRICE_ESTIMATE_PATHS = {"/api/v1/pricing/estimates", "/api/v1/pricing/estimates/**"};

    /** {@code x-roles} de {@code createPriceEstimate}. */
    static final String[] PRICE_ESTIMATE_ROLES = {Role.PASSENGER.name(), Role.OPERATOR.name(), Role.DRIVER.name()};

    /** Routes des zones (tag {@code tracking}) : {@code listZones}, {@code getZone}, {@code createZone}, etc. */
    static final String[] ZONE_PATHS = {"/api/v1/zones", "/api/v1/zones/**"};

    /** {@code x-roles} de {@code listZones} et {@code getZone} : tous les rôles du contrat sauf {@code TABLET}. */
    static final String[] ZONE_READ_ROLES = {
        Role.PASSENGER.name(), Role.DRIVER.name(), Role.OPERATOR.name(), Role.FLEET_MANAGER.name(),
        Role.SUPPORT.name(), Role.ADMIN.name()
    };

    /** {@code x-roles} de {@code createZone} et {@code updateZone}. */
    static final String[] ZONE_WRITE_ROLES = {Role.FLEET_MANAGER.name(), Role.ADMIN.name()};

    /** Envoi des positions ({@code submitPositions}, tag {@code tracking}, L1-TRK-01). */
    static final String[] POSITION_SUBMIT_PATHS = {"/api/v1/tracking/positions", "/api/v1/tracking/positions/**"};

    /**
     * Rôles réalisés de {@code submitPositions} : {@code DRIVER} seulement. Le contrat ouvre aussi la route à
     * {@code TABLET} (positions hors service, ADR 0011, ADR 0040) ; l'identité de la tablette est réalisée
     * ({@link CallingTabletFilter}), mais l'envoi hors service ne l'est pas encore : {@code TABLET} reste refusé en
     * {@code 403 FORBIDDEN} jusqu'à la suite de L1-TRK-01, après les contrôles d'entrée.
     */
    static final String[] POSITION_SUBMIT_ROLES = {Role.DRIVER.name()};

    /** Signalement des actions gardées ({@code reportHeldDriverActions}, ADR 0092) : {@code TABLET} seul. */
    static final String HELD_DRIVER_ACTIONS_PATH = "/api/v1/tracking/held-driver-actions";

    /** Configuration de la tablette ({@code getTabletReportingConfig}, tag {@code tracking}, L1-TRK-01). */
    static final String[] TABLET_REPORTING_CONFIG_PATHS = {"/api/v1/tracking/reporting-config"};

    /** {@code x-roles} de {@code getTabletReportingConfig} : une des trois opérations de {@code TABLET}. */
    static final String[] TABLET_REPORTING_CONFIG_ROLES = {Role.DRIVER.name(), Role.TABLET.name()};

    /**
     * Vue « Flotte en direct » (tag {@code tracking}, L1-TRK-01, partie 2a) : {@code listLatestVehiclePositions}
     * ({@code /api/v1/tracking/vehicles/positions/latest}) et {@code getLatestVehiclePosition}
     * ({@code /api/v1/tracking/vehicles/{vehicleId}/positions/latest}), seules routes sous ce chemin.
     */
    static final String[] VEHICLE_LIVE_STATUS_PATHS = {"/api/v1/tracking/vehicles", "/api/v1/tracking/vehicles/**"};

    /** {@code x-roles} des deux opérations de la vue « Flotte en direct » : rôles du back-office. */
    static final String[] VEHICLE_LIVE_STATUS_ROLES = {
        Role.OPERATOR.name(), Role.FLEET_MANAGER.name(), Role.SUPPORT.name(), Role.ADMIN.name()
    };

    /**
     * Alertes (tag {@code tracking}, L1-TRK-02) : {@code listAlerts} ({@code /api/v1/alerts}) et {@code getAlert}
     * ({@code /api/v1/alerts/{alertId}}). L'accusé de réception a sa propre règle ({@link #ALERT_ACKNOWLEDGE_PATH}),
     * placée avant celle-ci.
     */
    static final String[] ALERT_PATHS = {"/api/v1/alerts", "/api/v1/alerts/**"};

    /** {@code x-roles} de {@code listAlerts} et {@code getAlert} : rôles du back-office. */
    static final String[] ALERT_READ_ROLES = {
        Role.OPERATOR.name(), Role.FLEET_MANAGER.name(), Role.SUPPORT.name(), Role.ADMIN.name()
    };

    /** Accusé de réception d'une alerte ({@code acknowledgeAlert}, L1-TRK-02) : un seul segment pour l'alerte. */
    static final String ALERT_ACKNOWLEDGE_PATH = "/api/v1/alerts/*/acknowledge";

    /** {@code x-roles} de {@code acknowledgeAlert} : rôles du back-office sauf {@code SUPPORT}. */
    static final String[] ALERT_ACKNOWLEDGE_ROLES = {Role.OPERATOR.name(), Role.FLEET_MANAGER.name(), Role.ADMIN.name()};

    /** Course hélée ({@code createHailedRide}, tag {@code ride}, L1-RID-03) : {@code x-roles: [DRIVER]}. */
    static final String[] HAILED_RIDE_PATHS = {"/api/v1/driver/hailed-rides", "/api/v1/driver/hailed-rides/**"};

    /** Course saisie par l'opérateur ({@code createOperatorRide}, tag {@code ride}, L1-RID-02) : {@code x-roles: [OPERATOR]}. */
    static final String[] OPERATOR_RIDE_PATHS = {"/api/v1/operator/rides", "/api/v1/operator/rides/**"};

    /** Consultation d'une course ({@code getRide}) : un seul segment après {@code /api/v1/rides/}. */
    static final String RIDE_PATH = "/api/v1/rides/*";

    /** Journal des transitions d'une course ({@code listRideEvents}, L1-RID-04) : mêmes {@code x-roles} que getRide. */
    static final String RIDE_EVENTS_PATH = "/api/v1/rides/*/events";

    /** Liste des courses ({@code listRides}). */
    static final String RIDES_PATH = "/api/v1/rides";

    /** Annulation d'une course ({@code cancelRide}). */
    static final String RIDE_CANCEL_PATH = "/api/v1/rides/*/cancel";

    /** Lien de partage du trajet ({@code createRideShareLink}, L1-RID-04) : {@code x-roles: [PASSENGER]}. */
    static final String RIDE_SHARE_LINK_PATH = "/api/v1/rides/*/share-links";

    /**
     * Transitions du chauffeur ({@code markRideArrived}, {@code startRide} et {@code completeRide}, L1-RID-04) :
     * {@code x-roles: [DRIVER]}.
     */
    static final String[] RIDE_DRIVER_TRANSITION_PATHS = {
        "/api/v1/rides/*/arrive", "/api/v1/rides/*/start", "/api/v1/rides/*/complete"
    };

    /**
     * Propositions de course au chauffeur ({@code getCurrentDispatchOffer}, {@code acceptDispatchOffer} et
     * {@code declineDispatchOffer}, tag {@code dispatch}, L1-DSP-01, partie 4b) : {@code x-roles: [DRIVER]}.
     */
    static final String[] DISPATCH_OFFER_PATHS = {
        "/api/v1/dispatch/offers/current", "/api/v1/dispatch/offers/*/accept", "/api/v1/dispatch/offers/*/decline"
    };

    /** Destination d'une course hélée ({@code setRideDropoff}, L1-RID-03) : {@code x-roles: [DRIVER]}. */
    static final String RIDE_DROPOFF_PATH = "/api/v1/rides/*/dropoff";

    /** {@code x-roles} de {@code cancelRide}. */
    static final String[] RIDE_CANCEL_ROLES = {Role.PASSENGER.name(), Role.DRIVER.name(), Role.OPERATOR.name()};

    /** File des demandes sans chauffeur ({@code listUnassignedRides}, tag {@code dispatch}, L1-DSP-02). */
    static final String UNASSIGNED_RIDES_PATH = "/api/v1/dispatch/unassigned-rides";

    /** Attribution manuelle d'une course ({@code assignRideManually}, tag {@code dispatch}, L1-DSP-02). */
    static final String RIDE_ASSIGNMENT_PATH = "/api/v1/dispatch/rides/*/assignment";

    /** Paramètres d'attribution ({@code getDispatchSettings} et {@code updateDispatchSettings}, L1-DSP-01). */
    static final String DISPATCH_SETTINGS_PATH = "/api/v1/admin/dispatch/settings";

    /** {@code x-roles} de {@code getDispatchSettings} ; {@code updateDispatchSettings} est réservée à {@code ADMIN}. */
    static final String[] DISPATCH_SETTINGS_READ_ROLES = {Role.OPERATOR.name(), Role.ADMIN.name()};

    /** Paramètres d'escalade des alertes ({@code getSafetySettings} et {@code updateSafetySettings}, L1-SAF-01). */
    static final String SAFETY_SETTINGS_PATH = "/api/v1/admin/safety/settings";

    /** {@code x-roles} de {@code getSafetySettings} ; {@code updateSafetySettings} est réservée à {@code ADMIN}. */
    static final String[] SAFETY_SETTINGS_READ_ROLES = {Role.OPERATOR.name(), Role.ADMIN.name()};

    /** Paramètres de suivi ({@code getTrackingSettings} et {@code updateTrackingSettings}, L1-TRK-01). */
    static final String TRACKING_SETTINGS_PATH = "/api/v1/admin/tracking/settings";

    /** {@code x-roles} de {@code getTrackingSettings} ; {@code updateTrackingSettings} est réservée à {@code ADMIN}. */
    static final String[] TRACKING_SETTINGS_READ_ROLES = {Role.FLEET_MANAGER.name(), Role.ADMIN.name()};

    /** Paramètres du module chauffeurs ({@code getDriverSettings} et {@code updateDriverSettings}). */
    static final String DRIVER_SETTINGS_PATH = "/api/v1/admin/driver/settings";

    /** {@code x-roles} de {@code getDriverSettings} ; {@code updateDriverSettings} est réservée à {@code ADMIN}. */
    static final String[] DRIVER_SETTINGS_READ_ROLES = {Role.FLEET_MANAGER.name(), Role.ADMIN.name()};

    /** Paramètres de paiement ({@code getPaymentSettings} et {@code updatePaymentSettings}, L1-PAY-02). */
    static final String PAYMENT_SETTINGS_PATH = "/api/v1/admin/payment/settings";

    /** {@code x-roles} de {@code getPaymentSettings} ; {@code updatePaymentSettings} est réservée à {@code ADMIN}. */
    static final String[] PAYMENT_SETTINGS_READ_ROLES = {
        Role.OPERATOR.name(), Role.FLEET_MANAGER.name(), Role.SUPPORT.name(), Role.ADMIN.name()
    };

    /** Repères locaux ({@code listLandmarks}, tag {@code ride}, L1-RID-02) : seule route sous ce chemin. */
    static final String[] LANDMARK_PATHS = {"/api/v1/places/landmarks", "/api/v1/places/landmarks/**"};

    /**
     * {@code x-roles} de {@code listLandmarks} : ni {@code FLEET_MANAGER}, ni {@code SUPPORT}, ni {@code ADMIN}, ni
     * {@code TABLET}.
     */
    static final String[] LANDMARK_READ_ROLES = {Role.PASSENGER.name(), Role.DRIVER.name(), Role.OPERATOR.name()};

    /** {@code x-roles} de {@code getRide} et de {@code listRides} : ni {@code ADMIN} ni {@code TABLET}. */
    static final String[] RIDE_READ_ROLES = {
        Role.PASSENGER.name(), Role.DRIVER.name(), Role.OPERATOR.name(), Role.FLEET_MANAGER.name(),
        Role.SUPPORT.name()
    };

    /**
     * Jetons push ({@code registerPushDevice} et {@code unregisterPushDevice}, tag {@code notification}, L1-NOT-01) :
     * {@code /api/v1/notifications/devices/{installationId}}. Les autres routes du tag
     * ({@code /api/v1/notifications/preferences}) ont leurs propres rôles et ne sont pas couvertes ici.
     */
    static final String[] PUSH_DEVICE_PATHS = {"/api/v1/notifications/devices", "/api/v1/notifications/devices/**"};

    /** {@code x-roles} de {@code registerPushDevice} et {@code unregisterPushDevice} : ni le back-office, ni {@code TABLET}. */
    static final String[] PUSH_DEVICE_ROLES = {Role.PASSENGER.name(), Role.DRIVER.name()};

    /**
     * Bouton d'alerte ({@code triggerSafetyAlert}, tag {@code safety}, L1-SAF-01) : seule route sous ce chemin. Les
     * autres routes du tag ({@code /api/v1/safety/ratings}, {@code /api/v1/safety/settings}…) ont leurs propres rôles et
     * ne sont pas couvertes ici.
     */
    static final String[] SAFETY_ALERT_PATHS = {"/api/v1/safety/alerts", "/api/v1/safety/alerts/**"};

    /** {@code x-roles} de {@code triggerSafetyAlert} : ni le back-office, ni {@code TABLET}. */
    static final String[] SAFETY_ALERT_ROLES = {Role.PASSENGER.name(), Role.DRIVER.name()};

    /** Notation d'une course ({@code rateRide}, tag {@code safety}, L1-SAF-02) : chemin exact, seule opération dessus. */
    static final String[] SAFETY_RATING_PATHS = {"/api/v1/safety/ratings", "/api/v1/safety/ratings/**"};

    /** {@code x-roles} de {@code rateRide} : ni le back-office, ni {@code TABLET}. */
    static final String[] SAFETY_RATING_ROLES = {Role.PASSENGER.name(), Role.DRIVER.name()};

    /** Signalement après la course ({@code reportRideIssue}, tag {@code safety}, L1-SAF-02) : chemin exact. */
    static final String[] SAFETY_REPORT_PATHS = {"/api/v1/safety/reports", "/api/v1/safety/reports/**"};

    /** {@code x-roles} de {@code reportRideIssue} : ni le back-office, ni {@code TABLET}. */
    static final String[] SAFETY_REPORT_ROLES = {Role.PASSENGER.name(), Role.DRIVER.name()};

    /**
     * Liste des chauffeurs ({@code listDrivers}, tag {@code driver}, L1-DSP-02) : chemin exact, seule opération sur ce
     * chemin. Les sous-chemins du dossier chauffeur ({@code /api/v1/drivers/{driverId}/documents}) ont leurs propres
     * rôles et ne sont pas couverts ici.
     */
    static final String DRIVER_LIST_PATH = "/api/v1/drivers";

    /**
     * {@code x-roles} de {@code listDrivers} : rôles du back-office ; ni {@code DRIVER}, ni {@code TABLET}, ni
     * {@code PASSENGER}.
     */
    static final String[] DRIVER_LIST_ROLES = {
        Role.OPERATOR.name(), Role.FLEET_MANAGER.name(), Role.SUPPORT.name(), Role.ADMIN.name()
    };

    /**
     * Dossier chauffeur ({@code uploadDriverDocument}, {@code listDriverDocuments}, {@code getDriverDocument},
     * {@code updateDriverDocument}, {@code deleteDriverDocument} et {@code downloadDriverDocumentFile}, L1-DRV-03) :
     * {@code x-roles: [FLEET_MANAGER, ADMIN]}.
     */
    static final String[] DRIVER_DOCUMENT_PATHS = {
        "/api/v1/drivers/*/documents", "/api/v1/drivers/*/documents/**"
    };

    /** {@code x-roles} des routes du dossier chauffeur. */
    static final String[] DRIVER_DOCUMENT_ROLES = {Role.FLEET_MANAGER.name(), Role.ADMIN.name()};

    /**
     * Encaissement en espèces ({@code recordCashPayment}, tag {@code payment}, L1-PAY-01) : {@code x-roles: [DRIVER]}.
     * Les autres routes du tag ({@code /api/v1/payments/{paymentId}}, {@code /api/v1/payments/mobile-money}…) ont leurs
     * propres rôles et ne sont pas couvertes ici.
     */
    static final String[] CASH_PAYMENT_PATHS = {"/api/v1/payments/cash", "/api/v1/payments/cash/**"};

    /**
     * Déclaration « payé par Wave » par le QR fixe du marchand ({@code declareWaveQrPayment}, tag {@code payment},
     * L1-RID-03) : {@code x-roles: [DRIVER]}, en {@code POST} seulement.
     */
    static final String RIDE_WAVE_QR_PATH = "/api/v1/rides/*/payments/wave-qr";

    /**
     * Notification serveur de Wave ({@code receiveWaveWebhook}, {@code x-roles} vide) : sans jeton, en {@code POST} au
     * chemin exact ; la signature du corps est vérifiée par le module {@code payment}. Un appel portant un jeton, quel
     * que soit son rôle, est refusé ({@code 403}).
     */
    static final String WAVE_WEBHOOK_PATH = "/api/v1/payments/webhooks/wave";

    /** Paiement mobile lancé par le passager ({@code initiateMobileMoneyPayment}) : {@code x-roles: [PASSENGER]}. */
    static final String MOBILE_MONEY_PATH = "/api/v1/payments/mobile-money";

    /**
     * Remboursements ({@code createRefund} et {@code listRefunds}, tag {@code payment}, L1-PAY-03) : {@code x-roles:
     * [SUPPORT, ADMIN]}.
     */
    static final String[] REFUND_PATHS = {"/api/v1/payments/*/refunds", "/api/v1/refunds", "/api/v1/refunds/**"};

    /** Issue d'un remboursement ({@code recordRefundOutcome}) : {@code x-roles: [SUPPORT]}. */
    static final String REFUND_OUTCOME_PATH = "/api/v1/refunds/*/outcome";

    /** Courses non payées ({@code listUnpaidRides}, tag {@code payment}, L1-PAY-02) : seule route sous ce chemin. */
    static final String[] UNPAID_RIDES_PATHS = {"/api/v1/payments/unpaid-rides", "/api/v1/payments/unpaid-rides/**"};

    /**
     * {@code x-roles} de {@code listUnpaidRides} : rôles du back-office ; ni {@code DRIVER}, ni {@code TABLET}, ni
     * {@code PASSENGER}.
     */
    static final String[] UNPAID_RIDES_ROLES = {
        Role.OPERATOR.name(), Role.FLEET_MANAGER.name(), Role.SUPPORT.name(), Role.ADMIN.name()
    };

    /**
     * Consultation d'un paiement ({@code getPayment}, tag {@code payment}, L1-PAY-01) : un seul segment après
     * {@code /api/v1/payments/}, en {@code GET}. Les chemins littéraux ({@code cash}, {@code unpaid-rides}) sont
     * déclarés avant ; les autres routes du tag sont en {@code POST} ou sur plus d'un segment.
     */
    static final String PAYMENT_PATH = "/api/v1/payments/*";

    /** Paiements d'une course ({@code listRidePayments}, tag {@code payment}, L1-PAY-01) : mêmes {@code x-roles}. */
    static final String RIDE_PAYMENTS_PATH = "/api/v1/rides/*/payments";

    /** {@code x-roles} de {@code getPayment} et de {@code listRidePayments} : tous les rôles du contrat sauf {@code TABLET}. */
    static final String[] PAYMENT_READ_ROLES = {
        Role.PASSENGER.name(), Role.DRIVER.name(), Role.OPERATOR.name(), Role.FLEET_MANAGER.name(),
        Role.SUPPORT.name(), Role.ADMIN.name()
    };

    /** Reçu d'une course payée ({@code getRideReceipt}, tag {@code payment}, L1-PAY-04). */
    static final String RIDE_RECEIPT_PATH = "/api/v1/rides/*/receipt";

    /** Envoi du reçu par SMS ({@code sendRideReceiptSms}, L1-PAY-04), mêmes rôles que {@code getRideReceipt}. */
    static final String RIDE_RECEIPT_SMS_PATH = "/api/v1/rides/*/receipt/sms";

    /** {@code x-roles} de {@code getRideReceipt} et de {@code sendRideReceiptSms}. */
    static final String[] RECEIPT_READ_ROLES = {Role.PASSENGER.name(), Role.OPERATOR.name(), Role.SUPPORT.name()};

    /**
     * Fermeture d'un service par le gestionnaire ({@code closeShiftByManager}, ADR 0021, contrat 3.27.0) :
     * {@code x-roles: [FLEET_MANAGER]}, {@code ADMIN} non admis. Les autres routes sous {@code /api/v1/shifts/{shiftId}}
     * ({@code getShiftSummary}) gardent leurs rôles.
     */
    static final String[] SHIFT_CLOSE_PATHS = {"/api/v1/shifts/*/close", "/api/v1/shifts/*/close/**"};

    /**
     * Remises de caisse (tag {@code driver}, L1-DRV-02) : {@code listCashHandovers}, {@code getCashHandover},
     * {@code listCashHandoverPayments} et {@code validateCashHandover}, seules routes sous ce chemin.
     */
    static final String[] CASH_HANDOVER_PATHS = {"/api/v1/cash-handovers", "/api/v1/cash-handovers/**"};

    /**
     * Validation d'une remise de caisse ({@code validateCashHandover}, L1-DRV-02, partie 2) : {@code x-roles:
     * [FLEET_MANAGER]}, plus étroit que {@link #CASH_HANDOVER_ROLES}. Placé avant {@link #CASH_HANDOVER_PATHS}.
     */
    static final String[] CASH_HANDOVER_VALIDATE_PATHS = {
        "/api/v1/cash-handovers/*/validate", "/api/v1/cash-handovers/*/validate/**"
    };

    /**
     * Encaissements en espèces d'une remise de caisse ({@code listCashHandoverPayments}, L1-DRV-02, partie 4a) :
     * {@code x-roles: [FLEET_MANAGER, ADMIN]}, plus étroit que {@link #CASH_HANDOVER_ROLES} (le chauffeur n'y a pas
     * accès). Placé avant {@link #CASH_HANDOVER_PATHS}.
     */
    static final String[] CASH_HANDOVER_PAYMENTS_PATHS = {
        "/api/v1/cash-handovers/*/cash-payments", "/api/v1/cash-handovers/*/cash-payments/**"
    };

    /** {@code x-roles} de {@code listCashHandoverPayments}. */
    static final String[] CASH_HANDOVER_PAYMENTS_ROLES = {Role.FLEET_MANAGER.name(), Role.ADMIN.name()};

    /**
     * Union des {@code x-roles} des routes de {@link #CASH_HANDOVER_PATHS} dans le contrat : {@code [DRIVER,
     * FLEET_MANAGER, ADMIN]} pour les lectures, {@code [FLEET_MANAGER, ADMIN]} pour les encaissements d'une remise,
     * {@code [FLEET_MANAGER]} pour la validation ; ni {@code PASSENGER}, ni
     * {@code OPERATOR}, ni {@code SUPPORT}, ni {@code TABLET}.
     */
    static final String[] CASH_HANDOVER_ROLES = {Role.DRIVER.name(), Role.FLEET_MANAGER.name(), Role.ADMIN.name()};

    /** Profil de l'appelant ({@code getMyProfile}, L1-DRV-04), en {@code GET} au chemin exact. */
    static final String MY_PROFILE_PATH = "/api/v1/me";

    /** Rôles réalisés de {@code getMyProfile} : les {@code x-roles} du contrat sauf {@code PASSENGER} (question 92). */
    static final String[] MY_PROFILE_ROLES = {
        Role.DRIVER.name(), Role.OPERATOR.name(), Role.FLEET_MANAGER.name(), Role.SUPPORT.name(), Role.ADMIN.name()
    };

    private static final Logger LOG = LoggerFactory.getLogger(SecurityConfiguration.class);

    @Bean
    SecurityFilterChain apiSecurityFilterChain(
            HttpSecurity http,
            ProblemResponses problemResponses,
            ClientRolePolicy policy,
            TabletEntryControls tabletEntryControls,
            UserDirectory userDirectory,
            DeletionReplayAccess deletionReplays,
            AnonymousAccess anonymousAccess,
            OtpRequestAccess otpRequestAccess,
            PassengerLoginAccess passengerLoginAccess,
            SharedRideAccessProperties sharedRideAccess,
            Clock clock)
            throws Exception {
        // Refus par défaut de TABLET : la règle générale de /api/** ne l'admet pas (voir la classe).
        String[] contractRolesExceptTablet = Arrays.stream(Role.values())
                .filter(role -> role != Role.TABLET)
                .map(Role::name)
                .toArray(String[]::new);
        http.authorizeHttpRequests(authorize -> authorize
                        // Une erreur déjà décidée par un filtre ou un contrôleur garde son statut.
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers("/actuator/health", "/actuator/health/**").permitAll()
                        // Poignée de main du point de connexion STOMP : le jeton est vérifié à la trame CONNECT
                        // (StompAccessInterceptor), un navigateur ne pouvant pas poser l'en-tête Authorization ici.
                        .requestMatchers(HttpMethod.GET, WEBSOCKET_ENDPOINT).permitAll()
                        // Flotte (C57) : refus au filtre, avant toute lecture du corps ou des paramètres, pour les
                        // rôles qui n'ont aucune route sous ces chemins ; @PreAuthorize précise ensuite chaque route.
                        .requestMatchers(FLEET_PATHS).hasAnyRole(FLEET_ROLES)
                        .requestMatchers(MAINTENANCE_PLAN_PATHS).hasAnyRole(MAINTENANCE_PLAN_ROLES)
                        .requestMatchers(MAINTENANCE_RECORD_PATHS).hasAnyRole(MAINTENANCE_PLAN_ROLES)
                        .requestMatchers(PRICING_ADMIN_PATHS).hasRole(Role.ADMIN.name())
                        // Comptes : refus au filtre, avant toute lecture de l'en-tête Idempotency-Key ou du corps
                        // (même principe que C57).
                        .requestMatchers(USER_ADMIN_PATHS).hasRole(Role.ADMIN.name())
                        .requestMatchers(ACCOUNT_DELETION_ADMIN_PATHS)
                        .hasAnyRole(Role.SUPPORT.name(), Role.ADMIN.name())
                        // requestOtp (x-roles [], security [] : route publique, tag account) : chemin exact et méthode du
                        // contrat seulement, sous la limite par adresse de OtpRequestAccessFilter (fermée sans valeur
                        // configurée).
                        .requestMatchers(HttpMethod.POST, OtpRequestAccessFilter.PATH)
                        .access(anonymousAdmittedBy(OtpRequestAccessFilter.ADMITTED))
                        // verifyOtp (x-roles [], security [] : route publique, tag account) : chemin exact et méthode du
                        // contrat seulement, sous sa propre limite par adresse de PassengerLoginAccessFilter (fermée sans
                        // valeur configurée, et sans clé de signature du ticket).
                        .requestMatchers(HttpMethod.POST, PassengerLoginAccessFilter.PATH)
                        .access(anonymousAdmittedBy(PassengerLoginAccessFilter.ADMITTED))
                        // getSharedRide (x-roles [], security [] : route publique, tag ride) : en GET, un seul segment,
                        // sous la limite par adresse de SharedRideAccessFilter ; toute autre méthode est refusée.
                        .requestMatchers(HttpMethod.GET, SharedRideAccessFilter.PATH)
                        .access(anonymousAdmittedBy(SharedRideAccessFilter.ADMITTED))
                        .requestMatchers(SharedRideAccessFilter.PATH)
                        .denyAll()
                        // Notification de Wave : Wave n'a pas de jeton, la signature HMAC fait foi.
                        .requestMatchers(HttpMethod.POST, WAVE_WEBHOOK_PATH).access(withoutTokenOnly())
                        // Estimation du prix : refus au filtre des rôles hors x-roles, avant toute lecture de l'en-tête
                        // Idempotency-Key ou du corps (même principe que C57).
                        // createPriceEstimate (ADR 0061, décision 3) : aussi sans jeton, au chemin exact seulement,
                        // sous la limite de débit de AnonymousAccessFilter ; avec un jeton, mêmes rôles qu'avant.
                        .requestMatchers(HttpMethod.POST, AnonymousOperation.PRICE_ESTIMATE.path())
                        .access(anonymousOrRoles(PRICE_ESTIMATE_ROLES))
                        .requestMatchers(PRICE_ESTIMATE_PATHS).hasAnyRole(PRICE_ESTIMATE_ROLES)
                        // Zones : lecture ouverte à tous les rôles sauf TABLET ; toute autre méthode réservée aux rôles
                        // d'écriture, avant toute lecture du corps (même principe que C57).
                        .requestMatchers(HttpMethod.GET, ZONE_PATHS).hasAnyRole(ZONE_READ_ROLES)
                        .requestMatchers(ZONE_PATHS).hasAnyRole(ZONE_WRITE_ROLES)
                        // Positions : refus au filtre, avant toute lecture du corps, pour tout rôle sauf DRIVER (même
                        // principe que C57) ; TABLET n'est pas encore réalisé.
                        .requestMatchers(POSITION_SUBMIT_PATHS).hasAnyRole(POSITION_SUBMIT_ROLES)
                        // Actions gardées : TABLET seul, avant toute lecture du corps ou de la clé.
                        .requestMatchers(HttpMethod.PUT, HELD_DRIVER_ACTIONS_PATH).hasRole(Role.TABLET.name())
                        // Configuration de la tablette : DRIVER et TABLET seulement (ADR 0040, point 5), les autres
                        // rôles refusés au filtre ; les contrôles d'entrée de la tablette ont eu lieu avant.
                        .requestMatchers(HttpMethod.GET, TABLET_REPORTING_CONFIG_PATHS).hasAnyRole(TABLET_REPORTING_CONFIG_ROLES)
                        // Flotte en direct : refus au filtre des rôles hors x-roles (DRIVER, TABLET, PASSENGER), avant
                        // toute lecture des paramètres (même principe que C57).
                        .requestMatchers(VEHICLE_LIVE_STATUS_PATHS).hasAnyRole(VEHICLE_LIVE_STATUS_ROLES)
                        // Alertes : refus au filtre des rôles hors x-roles (DRIVER, TABLET, PASSENGER), avant toute
                        // lecture des paramètres (même principe que C57). L'accusé de réception d'abord : SUPPORT en
                        // est exclu, avant toute lecture de l'en-tête Idempotency-Key ou du corps.
                        .requestMatchers(ALERT_ACKNOWLEDGE_PATH).hasAnyRole(ALERT_ACKNOWLEDGE_ROLES)
                        .requestMatchers(ALERT_PATHS).hasAnyRole(ALERT_READ_ROLES)
                        // Courses : refus au filtre, avant toute lecture du corps, pour les rôles qui n'ont pas accès
                        // à la route (même principe que C57) ; TABLET n'a accès à aucune course (ADR 0011).
                        .requestMatchers(HAILED_RIDE_PATHS).hasRole(Role.DRIVER.name())
                        .requestMatchers(OPERATOR_RIDE_PATHS).hasRole(Role.OPERATOR.name())
                        .requestMatchers(HttpMethod.POST, RIDES_PATH).hasRole(Role.PASSENGER.name())
                        .requestMatchers(HttpMethod.GET, RIDE_PATH).hasAnyRole(RIDE_READ_ROLES)
                        .requestMatchers(HttpMethod.GET, RIDES_PATH).hasAnyRole(RIDE_READ_ROLES)
                        .requestMatchers(HttpMethod.GET, RIDE_EVENTS_PATH).hasAnyRole(RIDE_READ_ROLES)
                        .requestMatchers(HttpMethod.POST, RIDE_CANCEL_PATH).hasAnyRole(RIDE_CANCEL_ROLES)
                        .requestMatchers(HttpMethod.POST, RIDE_DRIVER_TRANSITION_PATHS).hasRole(Role.DRIVER.name())
                        .requestMatchers(HttpMethod.PUT, RIDE_DROPOFF_PATH).hasRole(Role.DRIVER.name())
                        .requestMatchers(HttpMethod.POST, RIDE_SHARE_LINK_PATH).hasRole(Role.PASSENGER.name())
                        // Propositions de course au chauffeur (x-roles [DRIVER]) : refus au filtre des autres rôles, avant
                        // toute lecture de l'en-tête Idempotency-Key ou du corps (même principe que C57).
                        .requestMatchers(DISPATCH_OFFER_PATHS).hasRole(Role.DRIVER.name())
                        // listUnassignedRides et assignRideManually : x-roles [OPERATOR].
                        .requestMatchers(HttpMethod.GET, UNASSIGNED_RIDES_PATH).hasRole(Role.OPERATOR.name())
                        .requestMatchers(HttpMethod.PUT, RIDE_ASSIGNMENT_PATH).hasRole(Role.OPERATOR.name())
                        // Paramètres d'attribution (x-roles [OPERATOR, ADMIN] en lecture, [ADMIN] en écriture) : refus
                        // au filtre des autres rôles, avant toute lecture de l'en-tête Idempotency-Key ou du corps
                        // (même principe que C57).
                        .requestMatchers(HttpMethod.GET, DISPATCH_SETTINGS_PATH).hasAnyRole(DISPATCH_SETTINGS_READ_ROLES)
                        .requestMatchers(DISPATCH_SETTINGS_PATH).hasRole(Role.ADMIN.name())
                        // Paramètres d'escalade des alertes (x-roles [OPERATOR, ADMIN] en lecture, [ADMIN] en
                        // écriture) : même principe, avant toute lecture de l'en-tête Idempotency-Key ou du corps.
                        .requestMatchers(HttpMethod.GET, SAFETY_SETTINGS_PATH).hasAnyRole(SAFETY_SETTINGS_READ_ROLES)
                        .requestMatchers(SAFETY_SETTINGS_PATH).hasRole(Role.ADMIN.name())
                        // Paramètres de suivi (x-roles [FLEET_MANAGER, ADMIN] en lecture, [ADMIN] en écriture) : même
                        // principe, avant toute lecture de l'en-tête Idempotency-Key ou du corps.
                        .requestMatchers(HttpMethod.GET, TRACKING_SETTINGS_PATH).hasAnyRole(TRACKING_SETTINGS_READ_ROLES)
                        .requestMatchers(TRACKING_SETTINGS_PATH).hasRole(Role.ADMIN.name())
                        // Paramètres du module chauffeurs (x-roles [FLEET_MANAGER, ADMIN] en lecture, [ADMIN] en
                        // écriture) : même principe, avant toute lecture de l'en-tête Idempotency-Key ou du corps.
                        .requestMatchers(HttpMethod.GET, DRIVER_SETTINGS_PATH).hasAnyRole(DRIVER_SETTINGS_READ_ROLES)
                        .requestMatchers(DRIVER_SETTINGS_PATH).hasRole(Role.ADMIN.name())
                        // Paramètres de paiement (x-roles [OPERATOR, FLEET_MANAGER, SUPPORT, ADMIN] en lecture, [ADMIN]
                        // en écriture) : même principe, avant toute lecture de l'en-tête Idempotency-Key ou du corps.
                        .requestMatchers(HttpMethod.GET, PAYMENT_SETTINGS_PATH).hasAnyRole(PAYMENT_SETTINGS_READ_ROLES)
                        .requestMatchers(PAYMENT_SETTINGS_PATH).hasRole(Role.ADMIN.name())
                        // Repères locaux (listLandmarks, x-roles [PASSENGER, DRIVER, OPERATOR]) : refus au filtre des
                        // autres rôles, TABLET compris, avant toute lecture des paramètres et quelle que soit la
                        // méthode (même principe que C57).
                        // listLandmarks (ADR 0061, décision 3) : aussi sans jeton, en GET au chemin exact seulement,
                        // sous la limite de débit de AnonymousAccessFilter ; toute autre méthode ou sous-chemin
                        // reste refusé sans jeton.
                        .requestMatchers(HttpMethod.GET, AnonymousOperation.LANDMARKS.path())
                        .access(anonymousOrRoles(LANDMARK_READ_ROLES))
                        .requestMatchers(LANDMARK_PATHS).hasAnyRole(LANDMARK_READ_ROLES)
                        // Bouton d'alerte (triggerSafetyAlert, x-roles [PASSENGER, DRIVER]) : refus au filtre des rôles
                        // du back-office et de TABLET, avant toute lecture de l'en-tête Idempotency-Key ou du corps.
                        .requestMatchers(SAFETY_ALERT_PATHS).hasAnyRole(SAFETY_ALERT_ROLES)
                        // Notation d'une course (rateRide, x-roles [PASSENGER, DRIVER]) : même refus au filtre, avant
                        // toute lecture de l'en-tête Idempotency-Key ou du corps.
                        .requestMatchers(SAFETY_RATING_PATHS).hasAnyRole(SAFETY_RATING_ROLES)
                        // Signalement après la course (reportRideIssue, x-roles [PASSENGER, DRIVER]) : même refus au
                        // filtre, avant toute lecture de l'en-tête Idempotency-Key ou du corps.
                        .requestMatchers(SAFETY_REPORT_PATHS).hasAnyRole(SAFETY_REPORT_ROLES)
                        // Jetons push (registerPushDevice et unregisterPushDevice, x-roles [PASSENGER, DRIVER]) : refus
                        // au filtre des rôles du back-office et de TABLET, avant toute lecture de l'en-tête
                        // Idempotency-Key ou du corps, quelle que soit la méthode (même principe que C57).
                        .requestMatchers(PUSH_DEVICE_PATHS).hasAnyRole(PUSH_DEVICE_ROLES)
                        // Liste des chauffeurs (listDrivers, x-roles [OPERATOR, FLEET_MANAGER, SUPPORT, ADMIN]) : refus
                        // au filtre de DRIVER, TABLET et PASSENGER, avant toute lecture des paramètres et quelle que
                        // soit la méthode (même principe que C57).
                        .requestMatchers(DRIVER_LIST_PATH).hasAnyRole(DRIVER_LIST_ROLES)
                        // Dossier chauffeur (x-roles [FLEET_MANAGER, ADMIN]) : refus au filtre de PASSENGER, DRIVER,
                        // OPERATOR, SUPPORT et TABLET, avant toute lecture du fichier envoyé (multipart gardé en
                        // mémoire), de l'en-tête Idempotency-Key ou des paramètres (même principe que C57).
                        .requestMatchers(DRIVER_DOCUMENT_PATHS).hasAnyRole(DRIVER_DOCUMENT_ROLES)
                        // Encaissement en espèces (recordCashPayment, x-roles [DRIVER]) : refus au filtre des autres
                        // rôles, TABLET compris, avant toute lecture de l'en-tête Idempotency-Key ou du corps (même
                        // principe que C57).
                        .requestMatchers(CASH_PAYMENT_PATHS).hasRole(Role.DRIVER.name())
                        // Déclaration par le QR fixe du marchand (declareWaveQrPayment, x-roles [DRIVER]) : même refus au
                        // filtre, avant toute lecture de l'en-tête Idempotency-Key ou du corps.
                        .requestMatchers(HttpMethod.POST, RIDE_WAVE_QR_PATH).hasRole(Role.DRIVER.name())
                        // Courses non payées (listUnpaidRides, x-roles [OPERATOR, FLEET_MANAGER, SUPPORT, ADMIN]) :
                        // refus au filtre de DRIVER, TABLET et PASSENGER, avant toute lecture des paramètres et quelle
                        // que soit la méthode (même principe que C57).
                        .requestMatchers(HttpMethod.POST, MOBILE_MONEY_PATH).hasRole(Role.PASSENGER.name())
                        .requestMatchers(UNPAID_RIDES_PATHS).hasAnyRole(UNPAID_RIDES_ROLES)
                        // Issue d'un remboursement (x-roles [SUPPORT]) : avant la règle générale des remboursements.
                        .requestMatchers(HttpMethod.POST, REFUND_OUTCOME_PATH).hasRole(Role.SUPPORT.name())
                        // Remboursements (x-roles [SUPPORT, ADMIN]) : refus au filtre avant toute lecture.
                        .requestMatchers(REFUND_PATHS).hasAnyRole(Role.SUPPORT.name(), Role.ADMIN.name())
                        // Consultation des paiements (getPayment et listRidePayments, x-roles [PASSENGER, DRIVER,
                        // OPERATOR, FLEET_MANAGER, SUPPORT, ADMIN]) : refus au filtre de TABLET, avant toute lecture
                        // des paramètres ; placé après les chemins littéraux du tag.
                        .requestMatchers(HttpMethod.GET, PAYMENT_PATH).hasAnyRole(PAYMENT_READ_ROLES)
                        .requestMatchers(HttpMethod.GET, RIDE_PAYMENTS_PATH).hasAnyRole(PAYMENT_READ_ROLES)
                        // Reçu (getRideReceipt, x-roles [PASSENGER, OPERATOR, SUPPORT]) : refus au filtre de DRIVER,
                        // FLEET_MANAGER, ADMIN et TABLET.
                        .requestMatchers(HttpMethod.GET, RIDE_RECEIPT_PATH).hasAnyRole(RECEIPT_READ_ROLES)
                        .requestMatchers(HttpMethod.POST, RIDE_RECEIPT_SMS_PATH).hasAnyRole(RECEIPT_READ_ROLES)
                        // Remises de caisse (x-roles [DRIVER, FLEET_MANAGER, ADMIN], [FLEET_MANAGER] pour la
                        // validation) : refus au filtre de PASSENGER, OPERATOR, SUPPORT et TABLET, avant toute lecture
                        // des paramètres et quelle que soit la méthode (même principe que C57) ; @PreAuthorize précise
                        // ensuite chaque route. Validation (validateCashHandover, x-roles [FLEET_MANAGER]) : DRIVER et
                        // ADMIN aussi refusés au filtre, avant toute lecture de l'en-tête Idempotency-Key ou du corps.
                        .requestMatchers(CASH_HANDOVER_VALIDATE_PATHS).hasRole(Role.FLEET_MANAGER.name())
                        // Fermeture d'un service oublié (closeShiftByManager, x-roles [FLEET_MANAGER]) : tout autre rôle,
                        // ADMIN et TABLET compris, refusé au filtre, avant toute lecture de l'en-tête Idempotency-Key ou
                        // du corps et quelle que soit la méthode (même principe que C57).
                        .requestMatchers(SHIFT_CLOSE_PATHS).hasRole(Role.FLEET_MANAGER.name())
                        .requestMatchers(CASH_HANDOVER_PAYMENTS_PATHS).hasAnyRole(CASH_HANDOVER_PAYMENTS_ROLES)
                        .requestMatchers(CASH_HANDOVER_PATHS).hasAnyRole(CASH_HANDOVER_ROLES)
                        // Suppression de son compte (x-roles [PASSENGER]) : refus au filtre des autres rôles.
                        .requestMatchers(DeletionReplayAccess.TERMS_PATH, DeletionReplayAccess.REQUEST_PATH)
                        .hasRole(Role.PASSENGER.name())
                        .requestMatchers(HttpMethod.GET, MY_PROFILE_PATH).hasAnyRole(MY_PROFILE_ROLES)
                        .requestMatchers("/api/**").hasAnyRole(contractRolesExceptTablet)
                        .anyRequest().denyAll())
                .oauth2ResourceServer(oauth2 -> oauth2
                        // La poignée de main de /ws n'est jamais authentifiée, même si elle porte un en-tête
                        // Authorization : seule la trame CONNECT authentifie une session STOMP.
                        .bearerTokenResolver(bearerTokenResolverIgnoringWebSocketHandshake())
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter(policy)))
                        .authenticationEntryPoint(problemResponses)
                        .accessDeniedHandler(problemResponses))
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(problemResponses)
                        .accessDeniedHandler(problemResponses))
                // Contrôles d'entrée des jetons DRIVER et TABLET, après l'authentification du jeton et avant les rôles de
                // la route. Construit ici, pas déclaré comme bean : il ne doit pas être enregistré une seconde fois
                // comme filtre de servlet hors de la chaîne de sécurité.
                // Compte désactivé (403 ACCOUNT_DISABLED) d'abord, juste après l'authentification du jeton : les
                // contrôles d'accès « suivent le contrôle du compte désactivé » (contrat, « Sécurité et rôles »).
                .addFilterAfter(
                        new DisabledAccountFilter(userDirectory, problemResponses, deletionReplays),
                        BearerTokenAuthenticationFilter.class)
                .addFilterAfter(
                        new CallingTabletFilter(tabletEntryControls, problemResponses),
                        DisabledAccountFilter.class)
                // Appels sans compte à createPriceEstimate et listLandmarks : après tous les contrôles d'un jeton, car
                // il ne s'applique qu'à une requête restée sans authentification.
                .addFilterAfter(
                        new AnonymousAccessFilter(anonymousAccess, problemResponses), CallingTabletFilter.class)
                // requestOtp : limite par adresse IP, route fermée tant que ses limites ne sont pas configurées.
                .addFilterAfter(
                        new OtpRequestAccessFilter(otpRequestAccess, problemResponses), AnonymousAccessFilter.class)
                // verifyOtp : limite par adresse IP propre, route fermée sans valeur ni émetteur de jetons.
                .addFilterAfter(
                        new PassengerLoginAccessFilter(passengerLoginAccess, problemResponses),
                        OtpRequestAccessFilter.class)
                // getSharedRide : limite par adresse IP propre, route fermée tant qu'elle n'est pas configurée.
                .addFilterAfter(
                        new SharedRideAccessFilter(sharedRideAccess, clock, problemResponses),
                        PassengerLoginAccessFilter.class)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .anonymous(anonymous -> {});
        return http.build();
    }

    /**
     * Contrôles d'entrée des jetons {@code DRIVER} et {@code TABLET}, communs à l'API REST ({@link CallingTabletFilter})
     * et à la connexion STOMP ({@link StompAccessInterceptor}).
     */
    @Bean
    TabletEntryControls tabletEntryControls(TabletDirectory tabletDirectory, FidjuSecurityProperties properties) {
        return new TabletEntryControls(
                tabletDirectory, new ServiceAccountTokens(properties.serviceAccountClientClaim()));
    }

    /** Limite de débit des appels sans compte ({@link AnonymousAccessProperties}) ; vide, l'accès reste fermé. */
    @Bean
    AnonymousAccess anonymousAccess(AnonymousAccessProperties properties, Clock clock) {
        return new AnonymousAccess(properties, clock);
    }

    /**
     * Limite par adresse IP de {@code requestOtp} ; la limite globale de SMS est celle du service du code SMS
     * ({@link OtpService#missingLimitSettings}). Route fermée si l'une des deux n'est pas configurée.
     */
    @Bean
    OtpRequestAccess otpRequestAccess(OtpRequestAccessProperties properties, Clock clock, OtpService otp) {
        return new OtpRequestAccess(properties, clock, otp::missingLimitSettings);
    }

    /**
     * Limite par adresse IP de {@code verifyOtp}, distincte de celle de {@code requestOtp}. Route fermée si cette limite
     * n'est pas configurée ou si aucune clé de signature du ticket n'est réglée.
     */
    @Bean
    PassengerLoginAccess passengerLoginAccess(
            PassengerLoginAccessProperties properties, Clock clock, PassengerLoginAvailability availability) {
        return new PassengerLoginAccess(properties, clock, availability::isTokenIssuerConfigured);
    }

    /**
     * Règle d'une opération ouverte sans compte : un appel sans authentification n'est admis que si
     * {@link AnonymousAccessFilter} l'a admis (limite de débit comprise) ; un appel authentifié doit porter l'un des
     * {@code roles} ({@code 403} sinon). Un appel sans authentification refusé reçoit {@code 401}.
     */
    static AuthorizationManager<RequestAuthorizationContext> anonymousOrRoles(String... roles) {
        List<String> authorities = Arrays.stream(roles).map(role -> "ROLE_" + role).toList();
        return (authentication, context) -> {
            Authentication current = authentication.get();
            if (current == null || current instanceof AnonymousAuthenticationToken) {
                return new AuthorizationDecision(
                        Boolean.TRUE.equals(context.getRequest().getAttribute(AnonymousAccessFilter.ADMITTED)));
            }
            return new AuthorizationDecision(current.isAuthenticated()
                    && current.getAuthorities().stream().anyMatch(a -> authorities.contains(a.getAuthority())));
        };
    }

    /**
     * Règle de {@code requestOtp} et de {@code verifyOtp} ({@code x-roles} vide) : un appel sans authentification n'est
     * admis que si le filtre de la route l'a admis, c'est-à-dire a posé son attribut {@code admittedAttribute} (route
     * ouverte, limite par adresse respectée) ; sinon {@code 401}. Le filtre compare le chemin brut, cette règle s'applique
     * au chemin décodé : sans cet attribut, un chemin écrit autrement ({@code /verificat%69ons}) passerait la règle sans
     * jamais traverser la limite ni la fermeture. L'attribut est propre à chaque route : celui de l'une n'ouvre pas
     * l'autre. Un appel authentifié, quel que soit son rôle, est refusé ({@code 403}), en complément du refus du filtre.
     */
    static AuthorizationManager<RequestAuthorizationContext> anonymousAdmittedBy(String admittedAttribute) {
        return (authentication, context) -> {
            Authentication current = authentication.get();
            boolean withoutAccount = current == null || current instanceof AnonymousAuthenticationToken;
            return new AuthorizationDecision(withoutAccount
                    && Boolean.TRUE.equals(context.getRequest().getAttribute(admittedAttribute)));
        };
    }

    /** Règle d'une route appelée par un serveur sans compte : tout appel authentifié est refusé. */
    static AuthorizationManager<RequestAuthorizationContext> withoutTokenOnly() {
        return (authentication, context) -> {
            Authentication current = authentication.get();
            return new AuthorizationDecision(current == null || current instanceof AnonymousAuthenticationToken);
        };
    }

    @Bean
    ProblemResponses problemResponses(ObjectMapper objectMapper) {
        return new ProblemResponses(objectMapper);
    }

    @Bean
    ClientRolePolicy clientRolePolicy(FidjuSecurityProperties properties, Environment environment) {
        boolean dev = environment.acceptsProfiles(Profiles.of(DEV_PROFILE));
        return new ClientRolePolicy(properties.clients(), properties.tabletClientPattern(), dev);
    }

    /**
     * Contrôles d'un jeton dont la signature est valide : dates, émetteur, audience, type de jeton d'accès et client
     * émetteur. Exposé à part pour que les tests vérifient les mêmes règles avec une clé de test.
     *
     * @throws IllegalStateException hors du profil {@code dev}, si l'émetteur n'est ni vide ni en {@code https://}
     */
    @Bean
    OAuth2TokenValidator<Jwt> fidjuJwtValidator(
            FidjuSecurityProperties properties, ClientRolePolicy policy, Environment environment) {
        FidjuSecurityProperties.Oidc oidc = properties.oidc();
        requireHttpsIssuerOutsideDev(oidc.issuerUri(), environment.acceptsProfiles(Profiles.of(DEV_PROFILE)));
        if (isBlank(oidc.issuerUri()) || isBlank(oidc.audience())) {
            return jwt -> OAuth2TokenValidatorResult.failure(new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN));
        }
        String audience = oidc.audience();
        return new DelegatingOAuth2TokenValidator<>(List.of(
                JwtValidators.createDefaultWithIssuer(oidc.issuerUri()),
                new JwtClaimValidator<Instant>(JwtClaimNames.EXP, Objects::nonNull),
                new JwtClaimValidator<List<String>>(JwtClaimNames.AUD, aud -> aud != null && aud.contains(audience)),
                new JwtClaimValidator<String>(TOKEN_TYPE_CLAIM, ACCESS_TOKEN_TYPE::equals),
                new AuthorizedPartyValidator(policy)));
    }

    /**
     * Décodeur des jetons : clés publiques du royaume lues à la première requête authentifiée, puis mises en cache.
     * Le démarrage ne contacte pas Keycloak. Sans émetteur ou sans audience configurés, tous les jetons sont refusés
     * (le cœur démarre quand même, et ses sondes de santé répondent).
     */
    @Bean
    JwtDecoder jwtDecoder(
            FidjuSecurityProperties properties,
            OAuth2TokenValidator<Jwt> fidjuJwtValidator,
            RestTemplateBuilder restTemplateBuilder) {
        FidjuSecurityProperties.Oidc oidc = properties.oidc();
        if (isBlank(oidc.issuerUri()) || isBlank(oidc.audience())) {
            LOG.warn("Émetteur ou audience des jetons non configurés (FIDJU_OIDC_ISSUER_URI, FIDJU_OIDC_AUDIENCE) :"
                    + " tous les jetons sont refusés");
            return token -> {
                throw new BadJwtException("Vérification des jetons non configurée");
            };
        }
        String jwkSetUri = isBlank(oidc.jwkSetUri())
                ? stripTrailingSlash(oidc.issuerUri()) + KEYCLOAK_CERTS_PATH
                : oidc.jwkSetUri();
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri)
                .restOperations(restTemplateBuilder
                        .connectTimeout(Duration.ofSeconds(2))
                        .readTimeout(Duration.ofSeconds(5))
                        .build())
                .build();
        decoder.setJwtValidator(fidjuJwtValidator);
        return decoder;
    }

    /**
     * Hors du profil {@code dev}, refuse un émetteur non vide qui n'est pas une adresse {@code https://} avec un hôte :
     * le démarrage échoue plutôt que d'accepter des jetons dont l'émetteur annoncé circule en clair (C41).
     */
    static void requireHttpsIssuerOutsideDev(String issuerUri, boolean devProfileActive) {
        if (devProfileActive || isBlank(issuerUri) || isHttpsUrl(issuerUri)) {
            return;
        }
        throw new IllegalStateException("Émetteur des jetons refusé : hors du profil dev, FIDJU_OIDC_ISSUER_URI"
                + " (fidju.security.oidc.issuer-uri) doit être une adresse https:// ; valeur reçue : « " + issuerUri
                + " ». Laisser la variable vide pour démarrer en refusant tous les jetons.");
    }

    private static boolean isHttpsUrl(String value) {
        try {
            URI uri = new URI(value);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null;
        } catch (URISyntaxException e) {
            return false;
        }
    }

    /**
     * Lecture du jeton {@code Authorization: Bearer} de l'API REST, sauf sur la poignée de main de {@code /ws} : aucun
     * jeton n'y est lu, la requête reste anonyme, et aucun principal HTTP n'est attaché à la session WebSocket. La
     * session STOMP n'est authentifiée que par sa trame {@code CONNECT} ({@link StompAccessInterceptor}).
     */
    static BearerTokenResolver bearerTokenResolverIgnoringWebSocketHandshake() {
        DefaultBearerTokenResolver standard = new DefaultBearerTokenResolver();
        return request -> isWebSocketHandshake(request) ? null : standard.resolve(request);
    }

    static boolean isWebSocketHandshake(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        String path = contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)
                ? uri.substring(contextPath.length())
                : uri;
        return WEBSOCKET_ENDPOINT.equals(path) || (WEBSOCKET_ENDPOINT + "/").equals(path);
    }

    static JwtAuthenticationConverter jwtAuthenticationConverter(ClientRolePolicy policy) {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(new KeycloakRoleConverter(policy));
        return converter;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String stripTrailingSlash(String value) {
        return value.endsWith("/") ? value.substring(0, value.length() - 1) : value;
    }
}
