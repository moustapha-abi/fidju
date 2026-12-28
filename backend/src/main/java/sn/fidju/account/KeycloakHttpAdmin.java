package sn.fidju.account;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.util.UriUtils;

/**
 * Administration des comptes par l'API d'administration REST de Keycloak, sous le compte de service du client
 * confidentiel {@code fidju-backend} (jeton obtenu par {@code client_credentials}).
 *
 * <p>Droits nécessaires au compte de service (rôles du client {@code realm-management}) : {@code manage-users} (création,
 * modification, attribution et retrait des rôles, suppression, désactivation et réactivation, révocation des sessions)
 * et {@code view-users}
 * (recherche d'un compte par nom d'utilisateur, lecture d'un compte et de ses rôles et des rôles de royaume qui lui sont
 * attribuables, {@code role-mappings/realm/available}, qui évite le droit {@code view-realm}).
 *
 * <p><b>Secrets</b> (C22) : le secret du client n'est envoyé qu'au point de jeton, dans le corps du formulaire ; ni lui,
 * ni le jeton d'accès, ni le corps d'une réponse de Keycloak ne sont journalisés ni recopiés dans un message d'erreur.
 * Aucun mot de passe n'est jamais envoyé (ADR 0010).
 *
 * <p><b>Numéros de téléphone</b> : le cœur n'envoie jamais le numéro d'un passager à Keycloak. Le nom d'utilisateur d'un
 * passager est un nom opaque, sans lien avec son numéro ({@link PassengerUsernames}) : c'est lui qui voyage dans
 * l'adresse de la recherche et dans le corps de la création. Le nom d'utilisateur d'un compte du personnel sans matricule
 * reste son numéro (choix provisoire de {@code createUser}) : il voyage dans le corps de la création et dans l'adresse de
 * la recherche d'une création à l'issue inconnue. Aucune ligne de journal du cœur ne reprend un nom d'utilisateur, même
 * au niveau {@code DEBUG} : le client de Spring ({@code org.springframework.web.client}, qui écrit le corps des requêtes)
 * est fixé à {@code INFO} dans {@code application.yml} et {@code application-recette.yml} (contrôle :
 * {@code RealtimeLogLevelsTests}) ; le client du JDK ({@code sun.net.www.protocol.http.HttpURLConnection}, qui écrit
 * l'adresse complète à {@code FINE}) est fixé à {@code INFO} par {@link KeycloakAdminConfiguration} ; la cause d'un échec
 * sans réponse est réduite à des noms de classes ({@link #failure}). Contrôle de bout en bout :
 * {@code KeycloakLogRedactionTests} (numéro d'un compte du personnel) et
 * {@code PassengerKeycloakRequestsTests} (numéro et nom opaque d'un passager, racine à {@code DEBUG}).
 */
final class KeycloakHttpAdmin implements KeycloakAdmin {

    /** Marge technique : le jeton est renouvelé un peu avant son expiration annoncée. */
    private static final Duration TOKEN_RENEWAL_MARGIN = Duration.ofSeconds(30);

    private static final ParameterizedTypeReference<List<RealmRole>> ROLE_LIST = new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<List<UserRepresentation>> USER_LIST =
            new ParameterizedTypeReference<>() {};
    private static final ParameterizedTypeReference<LinkedHashMap<String, Object>> REPRESENTATION =
            new ParameterizedTypeReference<>() {};

    private final RestClient rest;
    private final Clock clock;
    private final String clientId;
    private final String clientSecret;
    private final URI tokenUri;
    private final String adminRealmUrl;

    private String accessToken;
    private Instant accessTokenRenewAt = Instant.MIN;

    /**
     * @throws IllegalStateException sans adresse de Keycloak ou sans secret (le message nomme la propriété)
     */
    KeycloakHttpAdmin(RestClient rest, KeycloakAdminProperties properties, Clock clock) {
        if (KeycloakAdminProperties.isBlank(properties.serverUrl())) {
            throw new IllegalStateException("fidju.account.keycloak-admin.server-url (FIDJU_KC_ADMIN_SERVER_URL) est"
                    + " obligatoire avec le fournisseur « keycloak ».");
        }
        if (KeycloakAdminProperties.isBlank(properties.clientSecret())) {
            throw new IllegalStateException("fidju.account.keycloak-admin.client-secret (FIDJU_KC_BACKEND_CLIENT_SECRET)"
                    + " est obligatoire avec le fournisseur « keycloak ».");
        }
        this.rest = rest;
        this.clock = clock;
        this.clientId = properties.clientId();
        this.clientSecret = properties.clientSecret();
        String server = properties.serverUrl().endsWith("/")
                ? properties.serverUrl().substring(0, properties.serverUrl().length() - 1)
                : properties.serverUrl();
        String realm = UriUtils.encodePathSegment(properties.realm(), StandardCharsets.UTF_8);
        this.tokenUri = URI.create(server + "/realms/" + realm + "/protocol/openid-connect/token");
        this.adminRealmUrl = server + "/admin/realms/" + realm;
    }

    @Override
    public UUID createUser(NewKeycloakUser user) {
        Map<String, Object> representation = new LinkedHashMap<>();
        representation.put("username", user.username());
        if (user.firstName() != null) {
            representation.put("firstName", user.firstName());
        }
        if (user.lastName() != null) {
            representation.put("lastName", user.lastName());
        }
        if (user.email() != null) {
            representation.put("email", user.email());
            representation.put("emailVerified", false);
        }
        representation.put("enabled", true);
        ResponseEntity<Void> response;
        try {
            response = rest.post()
                    .uri(URI.create(adminRealmUrl + "/users"))
                    .headers(bearer())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(representation)
                    .retrieve()
                    .toBodilessEntity();
        } catch (HttpClientErrorException.Conflict e) {
            // Keycloak : « User exists with same username » ou « User exists with same email ».
            boolean email = e.getResponseBodyAsString().toLowerCase(Locale.ROOT).contains("email");
            throw KeycloakAdminException.conflict(
                    email ? KeycloakAdminException.Conflict.EMAIL : KeycloakAdminException.Conflict.USERNAME);
        } catch (RestClientException e) {
            KeycloakAdminException failure = failure("création du compte", e);
            // Un refus 4xx (hors 409, traité plus haut) est sûr : rien n'a été créé. Sans réponse lue (délai, connexion
            // coupée) ou sur une erreur 5xx, Keycloak a pu créer le compte : l'appelant réconcilie
            // (StaffUserService).
            if (e instanceof RestClientResponseException answered && answered.getStatusCode().is4xxClientError()) {
                throw failure;
            }
            throw KeycloakAdminException.creationOutcomeUnknown(
                    failure.getMessage(), failure.httpStatus(), failure.getCause());
        }
        URI location = response.getHeaders().getLocation();
        String path = location == null ? null : location.getPath();
        try {
            return UUID.fromString(path.substring(path.lastIndexOf('/') + 1));
        } catch (RuntimeException e) {
            // Compte créé (2xx) mais identifiant illisible : issue inconnue, l'appelant réconcilie.
            throw KeycloakAdminException.creationOutcomeUnknown(
                    "Keycloak n'a pas renvoyé l'identifiant du compte créé.", response.getStatusCode().value(), null);
        }
    }

    @Override
    public Optional<ExistingKeycloakUser> findUserByUsername(String username) {
        // UriUtils.encode encode tout sauf les caractères non réservés : le « + » d'un numéro devient %2B.
        URI search = URI.create(adminRealmUrl + "/users?exact=true&username="
                + UriUtils.encode(username, StandardCharsets.UTF_8));
        try {
            List<UserRepresentation> found = rest.get()
                    .uri(search)
                    .headers(bearer())
                    .retrieve()
                    .body(USER_LIST);
            UserRepresentation match = found == null
                    ? null
                    : found.stream()
                            .filter(candidate -> candidate.username() != null
                                    && candidate.username().equalsIgnoreCase(username))
                            .findFirst()
                            .orElse(null);
            if (match == null) {
                return Optional.empty();
            }
            UUID id;
            try {
                id = UUID.fromString(match.id());
            } catch (RuntimeException e) {
                throw new KeycloakAdminException("Keycloak a renvoyé un compte sans identifiant lisible.", (Integer) null);
            }
            // Rôles effectifs (composites compris) : un rôle du contrat porté par le compte, même indirectement, se voit.
            List<RealmRole> mapped = rest.get()
                    .uri(URI.create(adminRealmUrl + "/users/" + id + "/role-mappings/realm/composite"))
                    .headers(bearer())
                    .retrieve()
                    .body(ROLE_LIST);
            Set<Role> roles = EnumSet.noneOf(Role.class);
            Set<TechnicalRole> technicalRoles = EnumSet.noneOf(TechnicalRole.class);
            if (mapped != null) {
                mapped.forEach(role -> {
                    Role.fromName(role.name()).ifPresent(roles::add);
                    TechnicalRole.fromName(role.name()).ifPresent(technicalRoles::add);
                });
            }
            return Optional.of(new ExistingKeycloakUser(
                    id,
                    match.createdTimestamp() == null ? null : Instant.ofEpochMilli(match.createdTimestamp()),
                    match.firstName(),
                    match.lastName(),
                    match.email(),
                    roles,
                    technicalRoles,
                    Boolean.TRUE.equals(match.enabled())));
        } catch (RestClientException e) {
            throw failure("recherche du compte", e);
        }
    }

    /**
     * Rôles choisis parmi les rôles attribuables au compte ({@code role-mappings/realm/available}). Un rôle absent de
     * cette liste est cherché parmi les rôles déjà attribués ({@code role-mappings/realm}) : déjà attribué, il est
     * ignoré (renvoi d'une modification interrompue) ; sinon, refus de l'ensemble, <b>avant toute écriture</b> (le
     * message nomme le rôle, jamais le compte). Les rôles retenus partent en une seule requête : tous ou aucun.
     */
    @Override
    public void assignRealmRoles(UUID userId, Set<Role> roles, Set<TechnicalRole> technicalRoles) {
        String mappings = adminRealmUrl + "/users/" + userId + "/role-mappings/realm";
        try {
            List<RealmRole> available = rest.get()
                    .uri(URI.create(mappings + "/available"))
                    .headers(bearer())
                    .retrieve()
                    .body(ROLE_LIST);
            List<RealmRole> selected = new ArrayList<>();
            List<RealmRole> assigned = null;
            List<String> wanted = Stream.concat(
                            roles.stream().map(Role::name),
                            technicalRoles.stream().map(TechnicalRole::realmRoleName))
                    .toList();
            for (String role : wanted) {
                RealmRole match = named(available, role);
                if (match == null) {
                    if (assigned == null) {
                        assigned = rest.get().uri(URI.create(mappings)).headers(bearer()).retrieve().body(ROLE_LIST);
                    }
                    if (named(assigned, role) != null) {
                        continue;
                    }
                    throw new KeycloakAdminException(
                            "Rôle de royaume " + role + " introuvable ou non attribuable dans Keycloak.", (Integer) null);
                }
                selected.add(match);
            }
            if (selected.isEmpty()) {
                return;
            }
            rest.post()
                    .uri(URI.create(mappings))
                    .headers(bearer())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(selected)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientException e) {
            throw failure("attribution des rôles", e);
        }
    }

    /**
     * Lit les rôles attribués directement au compte ({@code GET .../role-mappings/realm}), puis retire ceux de
     * {@code roles} qu'il porte ({@code DELETE .../role-mappings/realm}, avec leurs représentations telles que lues).
     * Aucun appel d'écriture si le compte n'en porte aucun.
     */
    @Override
    public void removeRealmRoles(UUID userId, Set<Role> roles) {
        URI mappings = URI.create(adminRealmUrl + "/users/" + userId + "/role-mappings/realm");
        try {
            List<RealmRole> assigned = rest.get().uri(mappings).headers(bearer()).retrieve().body(ROLE_LIST);
            List<RealmRole> selected = new ArrayList<>();
            for (Role role : roles) {
                RealmRole match = named(assigned, role.name());
                if (match != null) {
                    selected.add(match);
                }
            }
            if (selected.isEmpty()) {
                return;
            }
            rest.method(HttpMethod.DELETE)
                    .uri(mappings)
                    .headers(bearer())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(selected)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientException e) {
            throw failure("retrait des rôles", e);
        }
    }

    /**
     * Lit le compte ({@code GET .../users/{id}}), change les seuls champs demandés, puis le renvoie entier
     * ({@code PUT .../users/{id}}), comme {@link #setEnabled}, pour n'effacer aucun autre champ. Un courriel effacé est
     * envoyé vide ({@code ""}), Keycloak ignorant un champ nul. Un courriel changé est marqué non vérifié.
     *
     * <p>Nom d'utilisateur changé : Keycloak ne l'accepte que si le royaume l'autorise ({@code editUsernameAllowed}),
     * et peut ignorer la demande sans erreur. Le compte est donc relu après l'écriture : si son nom d'utilisateur n'est
     * pas celui demandé (sans tenir compte de la casse), l'appel échoue, plutôt que de laisser le cœur et Keycloak en
     * désaccord sur l'identifiant de connexion.
     */
    @Override
    public void updateUser(UUID userId, UserChange change) {
        if (change.isEmpty()) {
            return;
        }
        URI user = URI.create(adminRealmUrl + "/users/" + userId);
        Map<String, Object> representation = readUser(user);
        if (change.username() != null) {
            representation.put("username", change.username());
        }
        if (change.firstName() != null) {
            representation.put("firstName", change.firstName());
        }
        if (change.lastName() != null) {
            representation.put("lastName", change.lastName());
        }
        if (change.emailChanged()) {
            representation.put("email", change.email() == null ? "" : change.email());
            representation.put("emailVerified", false);
        }
        try {
            rest.put()
                    .uri(user)
                    .headers(bearer())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(representation)
                    .retrieve()
                    .toBodilessEntity();
        } catch (HttpClientErrorException.Conflict e) {
            // Keycloak : « User exists with same username » ou « User exists with same email ».
            boolean email = e.getResponseBodyAsString().toLowerCase(Locale.ROOT).contains("email");
            throw KeycloakAdminException.conflict(
                    email ? KeycloakAdminException.Conflict.EMAIL : KeycloakAdminException.Conflict.USERNAME);
        } catch (RestClientException e) {
            throw failure("modification du compte", e);
        }
        if (change.username() != null) {
            Object stored = readUser(user).get("username");
            if (!(stored instanceof String username) || !username.equalsIgnoreCase(change.username())) {
                throw new KeycloakAdminException("Keycloak n'a pas changé le nom d'utilisateur : modification du nom"
                        + " d'utilisateur non autorisée dans le royaume (editUsernameAllowed).", (Integer) null);
            }
        }
    }

    private Map<String, Object> readUser(URI user) {
        Map<String, Object> representation;
        try {
            representation = rest.get().uri(user).headers(bearer()).retrieve().body(REPRESENTATION);
        } catch (RestClientException e) {
            throw failure("lecture du compte", e);
        }
        if (representation == null) {
            throw new KeycloakAdminException("Keycloak n'a pas renvoyé le compte.", (Integer) null);
        }
        return representation;
    }

    private static RealmRole named(List<RealmRole> roles, String name) {
        return roles == null
                ? null
                : roles.stream().filter(candidate -> name.equals(candidate.name())).findFirst().orElse(null);
    }

    /**
     * Lit le compte ({@code GET .../users/{id}}), puis le renvoie tel quel avec le seul champ {@code enabled} changé
     * ({@code PUT .../users/{id}}) : renvoyer la représentation entière évite qu'une mise à jour partielle efface un
     * champ du compte (nom, courriel, attributs). La représentation n'est gardée qu'en mémoire, le temps de l'appel ;
     * elle n'est ni journalisée ni recopiée dans un message d'erreur.
     */
    @Override
    public void setEnabled(UUID userId, boolean enabled) {
        URI user = URI.create(adminRealmUrl + "/users/" + userId);
        Map<String, Object> representation;
        try {
            representation = rest.get().uri(user).headers(bearer()).retrieve().body(REPRESENTATION);
        } catch (RestClientException e) {
            throw failure("lecture du compte", e);
        }
        if (representation == null) {
            throw new KeycloakAdminException("Keycloak n'a pas renvoyé le compte.", (Integer) null);
        }
        if (Boolean.valueOf(enabled).equals(representation.get("enabled"))) {
            return;
        }
        representation.put("enabled", enabled);
        try {
            rest.put()
                    .uri(user)
                    .headers(bearer())
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(representation)
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientException e) {
            throw failure(enabled ? "réactivation du compte" : "désactivation du compte", e);
        }
    }

    /** {@code POST .../users/{id}/logout} : supprime toutes les sessions du compte. */
    @Override
    public void logout(UUID userId) {
        try {
            rest.post()
                    .uri(URI.create(adminRealmUrl + "/users/" + userId + "/logout"))
                    .headers(bearer())
                    .retrieve()
                    .toBodilessEntity();
        } catch (RestClientException e) {
            throw failure("révocation des sessions", e);
        }
    }

    @Override
    public void deleteUser(UUID userId) {
        try {
            rest.delete()
                    .uri(URI.create(adminRealmUrl + "/users/" + userId))
                    .headers(bearer())
                    .retrieve()
                    .toBodilessEntity();
        } catch (HttpClientErrorException.NotFound e) {
            // Déjà absent : rien à faire.
        } catch (RestClientException e) {
            throw failure("suppression du compte", e);
        }
    }

    private Consumer<HttpHeaders> bearer() {
        String token = accessToken();
        return headers -> headers.setBearerAuth(token);
    }

    /** Jeton du compte de service, gardé jusqu'à peu avant son expiration. */
    private synchronized String accessToken() {
        Instant now = clock.instant();
        if (accessToken != null && now.isBefore(accessTokenRenewAt)) {
            return accessToken;
        }
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "client_credentials");
        form.add("client_id", clientId);
        form.add("client_secret", clientSecret);
        TokenResponse token;
        try {
            token = rest.post()
                    .uri(tokenUri)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(TokenResponse.class);
        } catch (RestClientException e) {
            throw failure("obtention du jeton du compte de service", e);
        }
        if (token == null || token.accessToken() == null || token.accessToken().isBlank()) {
            throw new KeycloakAdminException("Keycloak n'a pas délivré de jeton au compte de service.", (Integer) null);
        }
        accessToken = token.accessToken();
        accessTokenRenewAt = now.plusSeconds(Math.max(0, token.expiresIn())).minus(TOKEN_RENEWAL_MARGIN);
        return accessToken;
    }

    /**
     * Échec d'un appel, sans le corps de la réponse ni l'exception d'origine quand Keycloak a répondu (son message
     * reprend le corps). Sans réponse (réseau, délai, réponse illisible), la cause gardée ne porte que les noms de
     * classes de l'exception d'origine et la trace de sa cause racine : le message de l'exception d'origine reprend
     * l'adresse appelée, donc le nom d'utilisateur cherché (un numéro de téléphone) ou un extrait de la réponse. Un
     * {@code 401} oublie le jeton gardé : l'appel suivant en demande un nouveau.
     */
    private KeycloakAdminException failure(String action, RestClientException e) {
        if (e instanceof RestClientResponseException response) {
            int status = response.getStatusCode().value();
            if (status == 401) {
                forgetAccessToken();
            }
            return new KeycloakAdminException("Échec de Keycloak : " + action + " (statut " + status + ").", status);
        }
        return new KeycloakAdminException("Keycloak injoignable : " + action + ".", withoutText(e));
    }

    /**
     * Cause réduite à ses seuls noms de classes (de l'exception d'origine à sa cause racine), avec la trace de la cause
     * racine : aucun message de l'exception d'origine, qui peut contenir l'adresse appelée ou un extrait de la réponse.
     */
    private static Throwable withoutText(Throwable original) {
        StringBuilder classes = new StringBuilder();
        Throwable root = original;
        for (int depth = 0; depth < 10 && root != null; depth++) {
            if (depth > 0) {
                classes.append(" > ");
            }
            classes.append(root.getClass().getName());
            if (root.getCause() == null || root.getCause() == root) {
                break;
            }
            root = root.getCause();
        }
        RuntimeException reduced = new RuntimeException(classes.toString());
        reduced.setStackTrace(root.getStackTrace());
        return reduced;
    }

    private synchronized void forgetAccessToken() {
        accessToken = null;
        accessTokenRenewAt = Instant.MIN;
    }

    /** Réponse du point de jeton ; seuls ces deux champs sont lus. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record TokenResponse(
            @JsonProperty("access_token") String accessToken, @JsonProperty("expires_in") long expiresIn) {

        @Override
        public String toString() {
            return "TokenResponse[expiresIn=" + expiresIn + "]";
        }
    }

    /**
     * Compte ({@code UserRepresentation} de Keycloak) ; seuls ces champs sont lus. Sans {@code toString} détaillé : il
     * porte le nom et le courriel.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record UserRepresentation(
            String id,
            String username,
            Long createdTimestamp,
            String firstName,
            String lastName,
            String email,
            Boolean enabled) {

        @Override
        public String toString() {
            return "UserRepresentation[id=" + id + "]";
        }
    }

    /** Rôle de royaume ({@code RoleRepresentation} de Keycloak), renvoyé tel que lu. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record RealmRole(String id, String name) {}
}
