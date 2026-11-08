package sn.fidju.account;

import java.time.Clock;
import java.time.Instant;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Faux fournisseur d'administration Keycloak, en mémoire, actif par défaut en développement et en recette
 * ({@code fidju.account.keycloak-admin.provider=fake}) : aucun compte n'est créé dans Keycloak, le compte créé ne peut
 * donc pas se connecter. Il tient, comme Keycloak, l'unicité du nom d'utilisateur et du courriel sans tenir compte de
 * la casse. Ses comptes sont perdus au redémarrage. Il ne journalise que des identifiants.
 */
class FakeKeycloakAdmin implements KeycloakAdmin {

    private static final Logger log = LoggerFactory.getLogger(FakeKeycloakAdmin.class);

    private record Account(
            String username, String firstName, String lastName, String email, Instant createdAt, Set<Role> roles) {}

    private final Map<UUID, Account> accounts = new HashMap<>();
    private final Set<UUID> disabled = new HashSet<>();
    private final Map<UUID, Integer> logouts = new HashMap<>();
    private final Clock clock;

    /** @param clock heure de création des comptes, comme le {@code createdTimestamp} de Keycloak */
    FakeKeycloakAdmin(Clock clock) {
        this.clock = clock;
    }

    @Override
    public synchronized UUID createUser(NewKeycloakUser user) {
        String username = user.username().toLowerCase(Locale.ROOT);
        String email = user.email() == null ? null : user.email().toLowerCase(Locale.ROOT);
        for (Account account : accounts.values()) {
            if (account.username().equals(username)) {
                throw KeycloakAdminException.conflict(KeycloakAdminException.Conflict.USERNAME);
            }
            if (email != null && email.equals(account.email())) {
                throw KeycloakAdminException.conflict(KeycloakAdminException.Conflict.EMAIL);
            }
        }
        UUID id = UUID.randomUUID();
        accounts.put(id, new Account(
                username, user.firstName(), user.lastName(), email, clock.instant(), EnumSet.noneOf(Role.class)));
        log.info("Faux Keycloak : compte {} créé (aucun compte réel).", id);
        return id;
    }

    @Override
    public synchronized void assignRealmRoles(UUID userId, Set<Role> roles) {
        Account account = accounts.get(userId);
        if (account == null) {
            throw new KeycloakAdminException("Faux Keycloak : compte inconnu.", 404);
        }
        account.roles().addAll(roles);
    }

    @Override
    public synchronized Optional<ExistingKeycloakUser> findUserByUsername(String username) {
        String wanted = username.toLowerCase(Locale.ROOT);
        return accounts.entrySet().stream()
                .filter(entry -> entry.getValue().username().equals(wanted))
                .findFirst()
                .map(entry -> new ExistingKeycloakUser(
                        entry.getKey(),
                        entry.getValue().createdAt(),
                        entry.getValue().firstName(),
                        entry.getValue().lastName(),
                        entry.getValue().email(),
                        entry.getValue().roles()));
    }

    /**
     * Retient l'état demandé, que le compte soit connu ou non du faux fournisseur : ses comptes étant perdus au
     * redémarrage, un compte de l'annuaire local peut lui être inconnu en développement.
     */
    @Override
    public synchronized void setEnabled(UUID userId, boolean enabled) {
        if (enabled) {
            disabled.remove(userId);
        } else {
            disabled.add(userId);
        }
        log.info("Faux Keycloak : compte {} {} (aucun compte réel).", userId, enabled ? "réactivé" : "désactivé");
    }

    /** Compte les déconnexions demandées, que le compte soit connu ou non (voir {@link #setEnabled}). */
    @Override
    public synchronized void logout(UUID userId) {
        logouts.merge(userId, 1, Integer::sum);
        log.info("Faux Keycloak : sessions du compte {} révoquées (aucune session réelle).", userId);
    }

    @Override
    public synchronized void deleteUser(UUID userId) {
        accounts.remove(userId);
        disabled.remove(userId);
        logouts.remove(userId);
    }

    /** Faux si le compte a été désactivé et pas réactivé depuis (pour les tests). */
    synchronized boolean isEnabled(UUID userId) {
        return !disabled.contains(userId);
    }

    /** Nombre de déconnexions demandées pour ce compte (pour les tests). */
    synchronized int logoutsOf(UUID userId) {
        return logouts.getOrDefault(userId, 0);
    }

    /** Compte présent (pour les tests). */
    synchronized boolean exists(UUID userId) {
        return accounts.containsKey(userId);
    }

    /** Rôles attribués au compte, vide s'il est inconnu (pour les tests). */
    synchronized Set<Role> rolesOf(UUID userId) {
        Account account = accounts.get(userId);
        return account == null ? Set.of() : Set.copyOf(account.roles());
    }

    /** Nombre de comptes (pour les tests). */
    synchronized int size() {
        return accounts.size();
    }

    /** Oublie tous les comptes (pour les tests). */
    synchronized void clear() {
        accounts.clear();
        disabled.clear();
        logouts.clear();
    }
}
