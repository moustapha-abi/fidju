package sn.fidju.account;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import sn.fidju.account.StaffUserRepository.StoredUser;
import sn.fidju.account.StaffUserViews.User;
import sn.fidju.account.security.AccountSessions;

/**
 * Modification d'un compte chauffeur ou back-office ({@code updateUser}, L1-ACC-02) : identité, rôles et profil
 * chauffeur, dans la table locale et dans Keycloak. Seuls les champs présents dans le corps sont modifiés (contrat).
 *
 * <p>Dans une transaction :
 *
 * <ol>
 *   <li>verrou consultatif de l'annuaire (le même que {@code createUser}) : les contrôles d'unicité restent vrais
 *       jusqu'à l'écriture ; puis ligne du compte verrouillée ({@code 404 RESOURCE_NOT_FOUND} si le compte est inconnu
 *       ou n'est qu'un passager, comme {@code getUser}) ; si le numéro change, verrou de l'ancien et du nouveau numéro
 *       (ceux de la première connexion d'un passager, {@link PassengerAccounts}), dans l'ordre croissant de leur clé :
 *       le changement et une première connexion du nouveau numéro passent l'un après l'autre : une connexion qui aboutit
 *       ou est refusée ne laisse aucun compte Keycloak {@code PASSENGER} sans ligne locale (reste : un échec de la
 *       connexion après la création dans Keycloak, voir {@link PassengerAccounts}) (ordre des verrous : {@link StaffUserRepository#lockPhoneNumber}) ;
 *   <li>règles qui dépendent du compte ({@link StaffUserUpdate#applyTo}) : {@code 400} pour un profil chauffeur sans le
 *       rôle {@code DRIVER}, {@code 422 DRIVER_PROFILE_REQUIRED} pour le rôle {@code DRIVER} sans profil ;
 *   <li>unicité dans la table locale, hors du compte lui-même, des seules valeurs qui changent : matricule
 *       ({@code 409 EMPLOYEE_NUMBER_ALREADY_EXISTS}, sans tenir compte de la casse), puis numéro et courriel
 *       ({@code 409 USER_ALREADY_EXISTS}) ;
 *   <li>appels à Keycloak, chacun inscrit au journal d'audit ({@link KeycloakAdminJournal}), et seulement s'il y a
 *       quelque chose à changer : nom d'utilisateur, prénom, nom, courriel ({@code UPDATE_USER}) ; rôles retirés
 *       ({@code REMOVE_REALM_ROLES}) ; si un rôle du back-office ({@link #BACK_OFFICE_ROLES}) va être ajouté,
 *       sessions Keycloak révoquées ({@code LOGOUT_USER}) <em>avant</em> l'ajout ; rôles ajoutés
 *       ({@code ASSIGN_REALM_ROLES}) ; puis, à tout changement de rôles (ajout ou retrait), sessions révoquées
 *       (après l'ajout, ce qui ferme aussi une session ouverte entre les deux appels pour un rôle du back-office). Un
 *       rôle du back-office n'est ainsi obtenu qu'à une nouvelle connexion avec le double facteur (ADR 0020), et un
 *       rôle retiré disparaît à la prochaine connexion. Un nom d'utilisateur ou un courriel déjà pris dans Keycloak seul donne les mêmes refus {@code 409}
 *       que la table locale ;
 *   <li>écriture locale (auteur et heure dans {@code updated_by_id} et {@code updated_at}), puis une ligne du journal des
 *       modifications ({@link StaffUserChangeTrace} : compte, auteur, heure, noms des champs changés).
 * </ol>
 *
 * <p><b>Nom d'utilisateur Keycloak</b> ({@link StaffUserUpdate#username}) : le matricule d'un compte qui a un profil
 * chauffeur (ADR 0010), le numéro sinon (choix provisoire de {@code createUser}). Il change avec le matricule, avec le
 * numéro d'un compte sans profil chauffeur, ou quand un profil chauffeur est donné à un compte qui n'en avait pas.
 *
 * <p><b>Échec de Keycloak</b> (même raisonnement que {@link StaffUserService#deactivate} : la table locale ne doit
 * jamais annoncer un état plus sûr que celui que le cœur applique réellement). Les rôles d'un jeton viennent de Keycloak,
 * pas de la table locale : si la table locale était validée alors que Keycloak a échoué, un rôle retiré pourrait
 * paraître retiré au back-office tout en restant dans les jetons. Toute exception pendant les appels à Keycloak annule
 * donc la transaction : rien n'est écrit dans la table locale ni dans le journal des modifications, la requête échoue
 * en erreur serveur, jamais mémorisée par la clé d'idempotence, et le renvoi (même clé ou sans clé) refait tous les
 * appels, qui sont sans effet s'ils ont déjà été faits. Les appels sont ordonnés pour que l'état laissé dans Keycloak
 * par un échec en cours de route n'accorde jamais plus de droits que l'ancien ou le nouvel état : identité d'abord (le
 * seul appel qui peut être refusé en {@code 409}, avant tout changement de rôle), puis retraits, puis révocation des
 * sessions (avant un ajout de rôle du back-office), puis ajouts, puis révocation finale. Avant l'ajout, au pire,
 * Keycloak a déjà la nouvelle identité ou moins de rôles que la table locale jusqu'au renvoi, sans compensation (le
 * renvoi converge). Un échec de la révocation d'un simple retrait (ou de l'ajout de {@code DRIVER} seul) laisse
 * Keycloak avec moins de rôles, ou avec un rôle qui n'est pas du back-office : aucune compensation (un rôle retiré
 * n'est jamais rétabli), la requête échoue et le renvoi converge. Un échec de l'ajout ou de la révocation finale
 * d'un rôle du back-office déclenche une compensation en meilleur effort : les rôles du back-office ajoutés sont
 * retirés dans Keycloak ({@code REMOVE_REALM_ROLES}), pour qu'une session ouverte sans double facteur ne les garde
 * pas ; si elle échoue aussi, un journal {@code ERROR} signale le compte à reprendre à la main.
 *
 * <p><b>Sessions STOMP</b> : dès qu'un appel de modification des rôles va être tenté dans Keycloak (retrait, ajout ou
 * révocation des sessions), les sessions {@code /ws} ouvertes du compte sont fermées à la fin de la transaction
 * ({@code ERROR} {@code TOKEN_EXPIRED}, {@link AccountSessions}), validée ou annulée : un échec en cours de route peut
 * laisser dans Keycloak des rôles déjà changés. Aucune fermeture sans changement de rôles, ni sur un refus décidé avant
 * (identité comprise).
 *
 * <p>Un refus métier ({@link AccountException}) est toujours décidé avant toute écriture, locale ou dans Keycloak :
 * la transaction est validée (pour la mémorisation par clé d'idempotence) sans rien laisser derrière elle.
 */
@Service
class StaffUserUpdateService {

    private static final Logger log = LoggerFactory.getLogger(StaffUserUpdateService.class);

    /** Rôles du back-office, qui exigent le double facteur (ADR 0020). */
    static final Set<Role> BACK_OFFICE_ROLES =
            Set.copyOf(EnumSet.of(Role.OPERATOR, Role.FLEET_MANAGER, Role.SUPPORT, Role.ADMIN));

    private final StaffUserRepository users;
    private final KeycloakAdminJournal keycloak;
    private final StaffUserChangeTrace changeTrace;
    private final AccountSessions sessions;
    private final Clock clock;

    StaffUserUpdateService(
            StaffUserRepository users,
            KeycloakAdminJournal keycloak,
            StaffUserChangeTrace changeTrace,
            AccountSessions sessions,
            Clock clock) {
        this.users = users;
        this.keycloak = keycloak;
        this.changeTrace = changeTrace;
        this.sessions = sessions;
        this.clock = clock;
    }

    /**
     * {@code updateUser}.
     *
     * @param authorId administrateur ({@code sub} du jeton)
     * @throws AccountException {@code 404 RESOURCE_NOT_FOUND}, {@code 400 VALIDATION_ERROR} ({@code driverProfile}),
     *     {@code 422 DRIVER_PROFILE_REQUIRED}, {@code 409 EMPLOYEE_NUMBER_ALREADY_EXISTS} ou
     *     {@code 409 USER_ALREADY_EXISTS} (rien n'est changé)
     * @throws RuntimeException tout échec pendant les appels à Keycloak ({@link KeycloakAdminException} le plus
     *     souvent), transaction annulée
     */
    @Transactional(noRollbackFor = AccountException.class)
    public User update(UUID userId, StaffUserUpdate update, UUID authorId) {
        users.lockDirectory();
        StoredUser current = users.lockStaffById(userId).orElseThrow(AccountException::notFound);
        StaffUserUpdate.Result result = update.applyTo(current);
        if (result.changes(StaffUserUpdate.Field.PHONE_NUMBER)) {
            // Même verrou de numéro que la première connexion d'un passager (PassengerAccounts), pour l'ancien et le
            // nouveau numéro, pris dans l'ordre croissant de leur clé : le changement et une première connexion du
            // nouveau numéro passent l'un après l'autre (limite de la garantie : PassengerAccounts).
            users.lockPhoneNumbers(List.of(current.phoneNumber(), result.phoneNumber()));
        }

        if (result.changes(StaffUserUpdate.Field.EMPLOYEE_NUMBER)
                && users.employeeNumberTakenByOther(result.employeeNumber(), userId)) {
            throw employeeNumberTaken();
        }
        if ((result.changes(StaffUserUpdate.Field.PHONE_NUMBER)
                        && users.phoneNumberTakenByOther(result.phoneNumber(), userId))
                || (result.changes(StaffUserUpdate.Field.EMAIL)
                        && result.email() != null
                        && users.emailTakenByOther(result.email(), userId))) {
            throw userTaken();
        }

        if (!result.keycloakChange().isEmpty()) {
            try {
                keycloak.updateUser(authorId, userId, result.keycloakChange());
            } catch (KeycloakAdminException e) {
                if (e.conflict() == KeycloakAdminException.Conflict.USERNAME) {
                    // Le nom d'utilisateur demandé est le matricule (profil chauffeur) ou le numéro.
                    throw result.employeeNumber() != null ? employeeNumberTaken() : userTaken();
                }
                if (e.conflict() == KeycloakAdminException.Conflict.EMAIL) {
                    throw userTaken();
                }
                throw keycloakFailure(userId, authorId, e);
            } catch (RuntimeException e) {
                throw keycloakFailure(userId, authorId, e);
            }
        }
        Set<Role> backOfficeRolesAdded = backOfficeRoles(result.rolesAdded());
        boolean rolesChanged = !result.rolesRemoved().isEmpty() || !result.rolesAdded().isEmpty();
        if (rolesChanged) {
            // Au moins un appel de modification des rôles va être tenté dans Keycloak (retrait, ajout ou révocation des
            // sessions) : les sessions STOMP du compte seront fermées à la fin de la transaction, validée ou annulée,
            // car un échec en cours de route peut laisser dans Keycloak des rôles déjà changés. Aucune fermeture sans
            // changement de rôles, ni sur un refus décidé avant (404, 400, 422, 409, échec de l'identité).
            closeSessionsAfterCompletion(userId);
        }
        try {
            if (!result.rolesRemoved().isEmpty()) {
                keycloak.removeRealmRoles(authorId, userId, result.rolesRemoved());
            }
            if (!backOfficeRolesAdded.isEmpty()) {
                // Double facteur du back-office (ADR 0020) : une session ouverte sans lui (tablette du chauffeur) ne
                // doit pas obtenir, au renouvellement de ses jetons, un rôle du back-office. La révocation doit
                // réussir avant tout nouveau privilège : un échec ici arrête tout, aucun rôle n'est ajouté.
                keycloak.logout(authorId, userId);
            }
        } catch (RuntimeException e) {
            throw keycloakFailure(userId, authorId, e);
        }
        if (rolesChanged) {
            try {
                if (!result.rolesAdded().isEmpty()) {
                    keycloak.assignRealmRoles(authorId, userId, result.rolesAdded());
                }
                // Tout changement de rôles (ajout ou retrait, décision du product owner du 12 novembre 2026) révoque
                // les sessions : les rôles du compte suivent alors dès la prochaine connexion, sans attendre
                // l'expiration de la session. Pour un rôle du back-office ajouté, c'est aussi la seconde révocation
                // qui ferme une session ouverte entre la première révocation et l'ajout.
                keycloak.logout(authorId, userId);
            } catch (RuntimeException e) {
                // L'ajout a pu être appliqué (réponse perdue) ou l'a été (révocation en échec) : les rôles du
                // back-office ajoutés sont retirés, pour qu'aucune session ouverte sans double facteur ne les garde.
                // Rien à compenser pour un retrait ou pour DRIVER seul : le renvoi converge. Un rôle retiré n'est
                // jamais rétabli, ce qui rendrait un privilège.
                compensateBackOfficeRoles(userId, authorId, backOfficeRolesAdded);
                throw keycloakFailure(userId, authorId, e);
            }
        }

        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        if (!result.changed().isEmpty()) {
            users.update(userId, result, authorId, now);
        }
        changeTrace.record(userId, authorId, now, result.changed());
        log.info("Compte {} modifié par {} : champs changés {}.", userId, authorId,
                result.changed().stream().map(StaffUserUpdate.Field::contractName).toList());
        return StaffUserService.view(users.findById(userId).orElseThrow());
    }

    /**
     * Ferme les sessions STOMP du compte ({@code TOKEN_EXPIRED}, motif « rôles modifiés ») à la fin de la transaction en
     * cours, quelle qu'en soit l'issue : après la validation, donc après la révocation des sessions Keycloak, ou après
     * l'annulation. Hors transaction, fermeture immédiate. Une seule fermeture par transaction et par compte.
     */
    private void closeSessionsAfterCompletion(UUID userId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            sessions.close(userId, AccountSessions.Closure.ROLES_CHANGED);
            return;
        }
        for (TransactionSynchronization registered : TransactionSynchronizationManager.getSynchronizations()) {
            if (registered instanceof RolesChangedClosure closure && closure.userId.equals(userId)) {
                return;
            }
        }
        TransactionSynchronizationManager.registerSynchronization(new RolesChangedClosure(userId));
    }

    private final class RolesChangedClosure implements TransactionSynchronization {

        private final UUID userId;

        RolesChangedClosure(UUID userId) {
            this.userId = userId;
        }

        @Override
        public void afterCompletion(int status) {
            sessions.close(userId, AccountSessions.Closure.ROLES_CHANGED);
        }
    }

    private static Set<Role> backOfficeRoles(Set<Role> roles) {
        EnumSet<Role> backOffice = EnumSet.noneOf(Role.class);
        roles.stream().filter(BACK_OFFICE_ROLES::contains).forEach(backOffice::add);
        return backOffice;
    }

    /**
     * Compensation en meilleur effort : retire dans Keycloak les rôles du back-office que cette modification vient
     * d'ajouter ({@code REMOVE_REALM_ROLES}, au journal d'audit). Ne lève jamais d'exception : l'échec d'origine reste
     * celui que la requête renvoie. Un échec de la compensation est journalisé en {@code ERROR} (identifiants du compte
     * et de l'auteur, noms des rôles), à reprendre à la main.
     */
    private void compensateBackOfficeRoles(UUID userId, UUID authorId, Set<Role> backOfficeRolesAdded) {
        if (backOfficeRolesAdded.isEmpty()) {
            return;
        }
        try {
            keycloak.removeRealmRoles(authorId, userId, backOfficeRolesAdded);
        } catch (RuntimeException e) {
            log.error("Compensation impossible : le compte Keycloak {} (modification par {}) garde peut-être les rôles du"
                            + " back-office {} sans que ses sessions soient révoquées ; rôles à retirer ou sessions à"
                            + " révoquer à la main, ou modification à renvoyer ({}).",
                    userId, authorId, backOfficeRolesAdded.stream().map(Role::name).sorted().toList(),
                    e.getClass().getSimpleName());
        }
    }

    /** Journalise l'échec (identifiants seulement) et le renvoie tel quel : la transaction est annulée. */
    private static RuntimeException keycloakFailure(UUID userId, UUID authorId, RuntimeException e) {
        log.error("Modification du compte {} par {} inachevée dans Keycloak : rien n'est écrit dans le cœur, à renvoyer"
                + " ({}).", userId, authorId, e.getClass().getSimpleName());
        return e;
    }

    private static AccountException employeeNumberTaken() {
        return new AccountException(
                AccountException.Code.EMPLOYEE_NUMBER_ALREADY_EXISTS, "Ce matricule est déjà utilisé.");
    }

    private static AccountException userTaken() {
        return new AccountException(
                AccountException.Code.USER_ALREADY_EXISTS, "Ce numéro de téléphone ou ce courriel est déjà utilisé.");
    }
}
