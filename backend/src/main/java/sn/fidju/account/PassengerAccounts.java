package sn.fidju.account;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.KeycloakAdmin.ExistingKeycloakUser;
import sn.fidju.account.KeycloakAdmin.NewKeycloakUser;
import sn.fidju.account.StaffUserRepository.StoredUser;
import sn.fidju.shared.PhoneNumber;

/**
 * Compte passager d'un numéro vérifié : retrouvé, ou créé dans Keycloak puis dans la table locale {@code users}
 * (L1-ACC-01 ; contrat, description du tag {@code account} : « un seul compte par numéro de téléphone, même en cas de
 * vérifications concurrentes »). Seul passage du module vers Keycloak pour un passager, par
 * {@link KeycloakAdminJournal} : chaque appel est inscrit au journal d'audit.
 *
 * <p><b>Un compte passager</b> a exactement le rôle {@code PASSENGER} (ADR 0010, ADR 0077) et pour nom d'utilisateur
 * Keycloak son numéro, comme les comptes du personnel qui n'ont pas de matricule. Il est créé sans nom, ni courriel, ni
 * langue : il les renseigne ensuite ({@code updateMyProfile}), le contrat les laissant facultatifs. Dans la table locale,
 * il est son propre auteur.
 *
 * <p>Dans une transaction, sous un verrou consultatif propre au numéro ({@link StaffUserRepository#lockPhoneNumber}) :
 * deux connexions du même numéro passent l'une après l'autre, celles des autres numéros ne s'attendent pas :
 *
 * <ol>
 *   <li>compte local de ce numéro, s'il existe : seul son état compte, <b>sans appel à Keycloak</b> ; rôles autres que
 *       {@code PASSENGER} seul : {@code 403 FORBIDDEN} ; compte inactif : {@code 403 ACCOUNT_DISABLED} ;
 *   <li>sinon, compte Keycloak de ce nom d'utilisateur, cherché, puis créé s'il n'existe pas ; mêmes contrôles sur ses
 *       rôles et son état actif ;
 *   <li>rôle {@code PASSENGER} attribué s'il manque (création interrompue avant l'attribution) ;
 *   <li>ligne locale écrite.
 * </ol>
 *
 * <p><b>Reprises, sans compte perdu ni doublon</b> :
 *
 * <ul>
 *   <li><b>création concurrente</b> : un conflit de nom d'utilisateur ({@code 409}) relit le compte, créé entre-temps
 *       par un autre appelant, et poursuit avec lui ;
 *   <li><b>issue inconnue</b> (réponse de création perdue) : le compte est cherché par son nom d'utilisateur ; trouvé, il
 *       est repris ; sinon (rien, ou recherche en échec) l'échec d'origine remonte ;
 *   <li><b>création interrompue avant l'attribution du rôle</b>, ou avant l'écriture locale : le compte Keycloak reste,
 *       sans rôle ou sans ligne locale ; la prochaine connexion du même numéro le reprend (rôle attribué, ligne écrite).
 *       Aucune compensation : supprimer un compte dont l'issue est incertaine risquerait de détruire un compte réel.
 * </ul>
 *
 * <p>Un compte Keycloak sans rôle du contrat, de ce nom d'utilisateur et sans ligne locale est donc repris comme compte
 * passager : le numéro vient d'être prouvé par le code SMS. Un compte qui porte un rôle du contrat autre que
 * {@code PASSENGER} n'est jamais repris. Limite connue : si une création de compte du personnel pour ce même numéro est
 * en cours au même instant (compte Keycloak créé, rôles pas encore attribués), son compte peut être repris à tort ; la
 * création du personnel échoue alors sur l'unicité du numéro ({@code users_phone_number_uk}) et sa compensation supprime
 * ce compte Keycloak. Le verrou de l'annuaire, qui l'exclurait, n'est pas pris ici : ses attentes tiendraient chacune
 * une connexion pendant les appels à Keycloak. Le cas suppose un numéro de passager que l'administrateur s'apprête à
 * enregistrer comme personnel au même instant.
 *
 * <p>L'appelant ne tient aucun verrou de {@code otp_phone_states} pendant ces appels ({@link PassengerLoginService}).
 *
 * <p>Journaux : identifiants seulement, jamais le numéro.
 */
@Component
class PassengerAccounts {

    private static final Logger log = LoggerFactory.getLogger(PassengerAccounts.class);

    /**
     * Auteur inscrit au journal d'audit Keycloak pour une connexion de passager : aucun administrateur n'agit. Valeur
     * fixe (UUID nul), distincte de tout compte réel.
     */
    static final UUID LOGIN_ACTOR = new UUID(0L, 0L);

    private static final Set<Role> PASSENGER_ONLY = Set.of(Role.PASSENGER);

    /**
     * Compte passager d'un numéro.
     *
     * @param id identifiant du compte (identifiant Keycloak)
     * @param created vrai si cet appel a écrit la ligne locale (premier compte de ce numéro)
     */
    record Account(UUID id, boolean created) {}

    private final StaffUserRepository users;
    private final KeycloakAdminJournal keycloak;
    private final Clock clock;

    PassengerAccounts(StaffUserRepository users, KeycloakAdminJournal keycloak, Clock clock) {
        this.users = users;
        this.keycloak = keycloak;
        this.clock = clock;
    }

    /**
     * Retrouve ou crée le compte passager du numéro.
     *
     * @throws PassengerLoginException compte désactivé, ou compte qui porte un autre rôle que {@code PASSENGER} ; aucune
     *     écriture locale
     * @throws KeycloakAdminException échec de Keycloak ; aucune écriture locale
     */
    @Transactional(rollbackFor = Exception.class)
    public Account findOrCreate(PhoneNumber phoneNumber) {
        users.lockPhoneNumber(phoneNumber);
        Optional<StoredUser> local = users.findByPhoneNumber(phoneNumber);
        if (local.isPresent()) {
            return known(local.get());
        }

        ExistingKeycloakUser remote = findOrCreateInKeycloak(phoneNumber);
        requireUsable(remote.id(), remote.realmRoles(), remote.enabled());
        if (remote.realmRoles().isEmpty()) {
            keycloak.assignRealmRoles(LOGIN_ACTOR, remote.id(), PASSENGER_ONLY);
        }
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        if (users.insertPassenger(remote.id(), phoneNumber, now)) {
            log.info("Compte passager {} créé.", remote.id());
            return new Account(remote.id(), true);
        }
        // Ligne écrite entre-temps par un appelant qui n'a pas pris le verrou : relecture, sans doublon.
        StoredUser written = users.findByPhoneNumber(phoneNumber)
                .orElseThrow(() -> new IllegalStateException("Compte passager ni écrit ni retrouvé."));
        return known(written);
    }

    private Account known(StoredUser user) {
        requireUsable(user.id(), user.roles(), user.enabled());
        return new Account(user.id(), false);
    }

    /** Rôles exactement {@code PASSENGER} (ou aucun, pour un compte Keycloak repris) et compte actif. */
    private static void requireUsable(UUID id, Set<Role> roles, boolean enabled) {
        if (!roles.isEmpty() && !roles.equals(PASSENGER_ONLY)) {
            log.warn("Connexion par code refusée : le compte {} n'est pas un compte passager seul.", id);
            throw new PassengerLoginException(PassengerLoginException.Reason.NOT_A_PASSENGER_ACCOUNT);
        }
        if (!enabled) {
            log.warn("Connexion par code refusée : le compte {} est désactivé.", id);
            throw new PassengerLoginException(PassengerLoginException.Reason.ACCOUNT_DISABLED);
        }
    }

    private ExistingKeycloakUser findOrCreateInKeycloak(PhoneNumber phoneNumber) {
        String username = phoneNumber.value();
        Optional<ExistingKeycloakUser> found = keycloak.findUserByUsername(LOGIN_ACTOR, username);
        if (found.isPresent()) {
            return found.get();
        }
        try {
            UUID id = keycloak.createUser(LOGIN_ACTOR, new NewKeycloakUser(username, null, null, null));
            return new ExistingKeycloakUser(id, clock.instant(), null, null, null, Set.of(), true);
        } catch (KeycloakAdminException e) {
            if (e.conflict() == KeycloakAdminException.Conflict.USERNAME || e.outcomeUnknown()) {
                return reread(username, e);
            }
            throw e;
        }
    }

    /**
     * Compte relu après un conflit de nom d'utilisateur ou une création à l'issue inconnue ; si la recherche échoue ou
     * ne trouve rien, c'est l'échec d'origine qui remonte (la recherche en exception supprimée).
     */
    private ExistingKeycloakUser reread(String username, KeycloakAdminException original) {
        Optional<ExistingKeycloakUser> found;
        try {
            found = keycloak.findUserByUsername(LOGIN_ACTOR, username);
        } catch (KeycloakAdminException searchFailure) {
            original.addSuppressed(searchFailure);
            throw original;
        }
        if (found.isEmpty()) {
            throw original;
        }
        log.warn("Création Keycloak d'un compte passager {} : compte retrouvé et repris.",
                original.conflict() != null ? "en conflit" : "à l'issue inconnue");
        return found.get();
    }
}
