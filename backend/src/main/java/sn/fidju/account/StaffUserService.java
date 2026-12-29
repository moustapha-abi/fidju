package sn.fidju.account;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import sn.fidju.account.KeycloakAdmin.ExistingKeycloakUser;
import sn.fidju.account.StaffUserRepository.StoredUser;
import sn.fidju.account.StaffUserViews.User;
import sn.fidju.account.StaffUserViews.UserPage;
import sn.fidju.account.security.AccountSessions;

/**
 * Comptes chauffeurs et back-office (L1-ACC-02, partie 2a) : création dans Keycloak et dans la table locale, lecture,
 * liste, désactivation et réactivation ({@link #deactivate}, {@link #activate}), et annuaire public
 * {@link UserDirectory}. Chaque lecture d'un compte par {@code getUser} est journalisée
 * ({@link #get}, {@link StaffUserAccessTrace} ; ADR 0041, point 7) ; les lectures de l'annuaire par les autres modules
 * ne le sont pas.
 *
 * <p><b>Création</b> ({@link #create}), dans une transaction :
 *
 * <ol>
 *   <li>verrou consultatif de l'annuaire : les créations passent l'une après l'autre ; puis verrou du numéro, le même
 *       que celui de la première connexion d'un passager ({@link PassengerAccounts}) : une création et une première
 *       connexion du même numéro passent l'une après l'autre : une connexion qui aboutit ou est refusée ne laisse aucun
 *       compte Keycloak {@code PASSENGER} sans ligne locale (reste : un échec de la connexion après la création dans
 *       Keycloak, voir {@link PassengerAccounts}) (ordre des verrous : {@link StaffUserRepository#lockPhoneNumber}) ;
 *   <li>unicité vérifiée dans la table locale, avant tout appel à Keycloak : matricule
 *       ({@code 409 EMPLOYEE_NUMBER_ALREADY_EXISTS}), puis numéro et courriel ({@code 409 USER_ALREADY_EXISTS}) ;
 *   <li>création du compte dans Keycloak ; un nom d'utilisateur ou un courriel déjà pris dans Keycloak donne les mêmes
 *       refus ; une issue inconnue (réponse perdue) est réconciliée, voir plus bas ;
 *   <li>attribution des rôles de royaume, puis écriture locale du compte et du profil chauffeur.
 * </ol>
 *
 * <p><b>Création à l'issue inconnue</b> (réserve R7 de la conformité) : si Keycloak a pu créer le compte sans que sa
 * réponse soit lue ({@link KeycloakAdminException#outcomeUnknown()}), le compte est cherché par son nom d'utilisateur
 * exact. Retrouvé et reconnu comme créé par cette requête ({@link StaffUserRules#isLostCreation}), il est repris : la
 * création se poursuit avec lui, compensation comprise. On reprend plutôt que de supprimer, parce que la reprise ne
 * touche qu'à un compte qui remplit toutes les conditions de la règle et laisse intact, au pire, un compte non reconnu,
 * alors qu'une suppression sur une identification erronée détruirait un compte réel. Sinon (aucun compte, compte non
 * reconnu, recherche en échec) l'échec d'origine est remonté, sans compte local : un renvoi, même avec la même clé
 * d'idempotence, est traité de nouveau. Un {@code 409} de Keycloak n'est jamais réconcilié : c'est un vrai conflit.
 *
 * <p><b>Compensation</b> : dès que Keycloak a créé le compte, une synchronisation de transaction le supprime si la
 * transaction n'est pas validée, quelle qu'en soit la cause (échec de l'attribution des rôles, de l'écriture locale ou
 * de la validation elle-même). Il ne reste donc ni compte local sans compte Keycloak, ni compte Keycloak sans compte
 * local. Les refus métier ({@link AccountException}) sont tous décidés avant la création dans Keycloak : ils valident
 * la transaction (pour la mémorisation par clé d'idempotence) sans laisser de compte derrière eux.
 *
 * <p>Aucun mot de passe : le mot de passe initial ne transite pas par le cœur (contrat ; ADR 0010). Aucun événement
 * {@code UserCreated} n'est publié : son seul consommateur prévu (le module {@code driver}) n'existe pas encore
 * ({@code evenements-modules.md}, « un événement sans consommateur au lot 1 n'est pas publié »).
 */
@Service
class StaffUserService implements UserDirectory {

    private static final Logger log = LoggerFactory.getLogger(StaffUserService.class);

    private final StaffUserRepository users;
    private final KeycloakAdminJournal keycloak;
    private final StaffUserAccessTrace accessTrace;
    private final ObjectProvider<AccountDeactivationGuard> deactivationGuards;
    private final AccountSessions sessions;
    private final AccountDeletionRepository deletions;
    private final Clock clock;

    StaffUserService(
            StaffUserRepository users,
            KeycloakAdminJournal keycloak,
            StaffUserAccessTrace accessTrace,
            ObjectProvider<AccountDeactivationGuard> deactivationGuards,
            AccountSessions sessions,
            AccountDeletionRepository deletions,
            Clock clock) {
        this.users = users;
        this.keycloak = keycloak;
        this.accessTrace = accessTrace;
        this.deactivationGuards = deactivationGuards;
        this.sessions = sessions;
        this.deletions = deletions;
        this.clock = clock;
    }

    /**
     * {@code createUser}.
     *
     * @throws AccountException {@code 409 EMPLOYEE_NUMBER_ALREADY_EXISTS} ou {@code 409 USER_ALREADY_EXISTS}
     * @throws KeycloakAdminException tout autre échec de Keycloak (erreur serveur ; transaction annulée, compte
     *     Keycloak supprimé s'il avait été créé)
     */
    @Transactional(noRollbackFor = AccountException.class)
    public User create(NewStaffUser user, UUID authorId) {
        users.lockDirectory();
        // Même verrou de numéro que la première connexion d'un passager (PassengerAccounts) : les deux passent l'une après
        // l'autre, si bien qu'un compte Keycloak PASSENGER créé pour ce numéro a sa ligne locale avant que cette
        // vérification d'unicité ne la voie, ou n'est jamais créé.
        users.lockPhoneNumber(user.phoneNumber());
        if (user.driver() && users.employeeNumberExists(user.employeeNumber())) {
            throw employeeNumberTaken();
        }
        if (users.phoneNumberExists(user.phoneNumber()) || (user.email() != null && users.emailExists(user.email()))) {
            throw userTaken();
        }

        Instant requestedAt = clock.instant();
        UUID id;
        try {
            id = keycloak.createUser(authorId, user.keycloakUser());
        } catch (KeycloakAdminException e) {
            if (e.conflict() == KeycloakAdminException.Conflict.USERNAME) {
                throw user.driver() ? employeeNumberTaken() : userTaken();
            }
            if (e.conflict() == KeycloakAdminException.Conflict.EMAIL) {
                throw userTaken();
            }
            if (!e.outcomeUnknown()) {
                throw e;
            }
            id = recoverLostCreation(authorId, user, requestedAt, e);
        }
        deleteFromKeycloakUnlessCommitted(authorId, id);

        keycloak.assignRealmRoles(authorId, id, user.roles());
        users.insert(id, user, authorId, clock.instant().truncatedTo(ChronoUnit.MILLIS));
        return view(users.findById(id).orElseThrow());
    }

    /**
     * {@code getUser} : compte chauffeur ou back-office ; un compte passager seul est inconnu ici. Le contrôle du rôle
     * ({@code ADMIN}) est fait avant, par la sécurité.
     *
     * <p>Journal des consultations (ADR 0041, point 7) : un compte rendu écrit une ligne ({@link StaffUserAccessTrace})
     * dans la même transaction, après la lecture ; un compte inconnu ({@code 404}) n'en écrit aucune. Si l'écriture ou
     * la validation de la transaction échoue, l'exception remonte avant que la réponse soit écrite : la lecture échoue
     * en erreur serveur, sans compte rendu. Transaction en écriture pour cette raison.
     *
     * @param readerId auteur de la consultation ({@code sub} du jeton), seul inscrit dans le journal avec le compte
     *     consulté et l'heure
     * @throws AccountException {@code 404 RESOURCE_NOT_FOUND} si le compte est inconnu ou n'est qu'un passager
     */
    @Transactional
    public User get(UUID userId, UUID readerId) {
        User user = users.findStaffById(userId).map(StaffUserService::view).orElseThrow(AccountException::notFound);
        accessTrace.record(userId, readerId, clock.instant().truncatedTo(ChronoUnit.MILLIS));
        return user;
    }

    /**
     * {@code deactivateUser} : compte chauffeur ou back-office désactivé dans la table locale et dans Keycloak, puis ses
     * sessions Keycloak révoquées. Ses jetons d'accès déjà émis sont ensuite refusés par le cœur
     * ({@code 403 ACCOUNT_DISABLED}, {@code sn.fidju.account.security}), qui lit l'état actif dans la table locale.
     *
     * <p>Dans une transaction :
     *
     * <ol>
     *   <li>ligne du compte verrouillée ({@code 404 RESOURCE_NOT_FOUND} si le compte est inconnu ou n'est qu'un
     *       passager, comme {@code getUser}) ;
     *   <li>chauffeur en course ({@link AccountDeactivationGuard}) : {@code 409 RIDE_IN_PROGRESS}, rien n'est changé ;
     *   <li>compte local marqué inactif (s'il ne l'était pas déjà), avec l'auteur et l'heure ;
     *   <li>compte désactivé dans Keycloak, puis sessions révoquées, chaque appel inscrit au journal d'audit
     *       ({@link KeycloakAdminJournal}), réussi ou non.
     * </ol>
     *
     * <p><b>Échec de Keycloak</b> (désactivation ou révocation des sessions : erreur, délai, réponse perdue, ou toute
     * autre {@link RuntimeException} levée pendant ces deux appels, pas seulement {@link KeycloakAdminException}) : le
     * refus local ne dépend jamais de Keycloak. La transaction est validée avec le compte local inactif, et les jetons
     * déjà émis sont refusés dès cette validation ; la requête échoue en erreur serveur
     * ({@link IncompleteOperationException}), réponse jamais mémorisée par la clé d'idempotence. On garde le compte
     * inactif même quand c'est la désactivation dans Keycloak qui échoue : sa réponse a pu être perdue après son
     * traitement, et un compte actif dans la table locale mais désactivé dans Keycloak laisserait passer ses jetons. Au
     * pire, le compte reste actif dans Keycloak avec ses sessions jusqu'au renvoi : il peut encore s'y connecter, mais
     * le cœur refuse tous ses jetons.
     *
     * <p><b>Sessions STOMP</b> : les sessions {@code /ws} ouvertes du compte sont fermées ({@code ERROR}
     * {@code ACCOUNT_DISABLED}, {@link AccountSessions}) après la validation de la transaction, y compris sur
     * {@link IncompleteOperationException} ; aucune sur {@code 404} ni {@code 409 RIDE_IN_PROGRESS}.
     *
     * <p><b>Renvoi</b> (avec ou sans la même clé) sur un compte déjà inactif : la ligne locale n'est pas réécrite (auteur
     * et heure de la désactivation gardés), les deux appels à Keycloak sont refaits (sans effet s'ils l'ont déjà été),
     * puis {@code 200}. Aucun chemin ne rend le compte actif : seul {@link #activate} le fait.
     *
     * @param authorId administrateur ({@code sub} du jeton)
     * @throws AccountException {@code 404 RESOURCE_NOT_FOUND} ou {@code 409 RIDE_IN_PROGRESS} (rien n'est changé)
     * @throws IncompleteOperationException échec pendant les appels à Keycloak, compte local inactif validé ; cause :
     *     l'échec d'origine ({@link KeycloakAdminException} ou autre {@link RuntimeException})
     */
    @Transactional(noRollbackFor = {AccountException.class, IncompleteOperationException.class})
    public User deactivate(UUID userId, UUID authorId) {
        StoredUser user = users.lockStaffById(userId).orElseThrow(AccountException::notFound);
        if (user.roles().contains(Role.DRIVER) && hasRideInProgress(userId)) {
            log.info("Désactivation refusée (RIDE_IN_PROGRESS) : compte {}, auteur {}.", userId, authorId);
            throw new AccountException(
                    AccountException.Code.RIDE_IN_PROGRESS,
                    "Ce chauffeur a une course en cours : il ne peut pas être désactivé avant la fin de la course.");
        }
        // Sessions STOMP du compte fermées après la validation de la transaction, qu'elle se termine par une réussite
        // ou par IncompleteOperationException (le compte local inactif est alors validé) ; rien avant, et rien sur les
        // refus ci-dessus. Enregistré avant l'écriture : un échec de l'écriture annule la transaction, donc ne ferme rien.
        closeSessionsAfterCommit(userId);
        if (user.enabled()) {
            users.updateEnabled(userId, false, authorId, clock.instant().truncatedTo(ChronoUnit.MILLIS));
        }
        try {
            // Seuls les appels à Keycloak, chacun journalisé : tout échec (KeycloakAdminException ou autre
            // RuntimeException, du client HTTP par exemple) garde le compte local inactif.
            keycloak.setEnabled(authorId, userId, false);
            keycloak.logout(authorId, userId);
        } catch (RuntimeException e) {
            log.error("Désactivation du compte {} par {} inachevée dans Keycloak : compte inactif dans le cœur (jetons"
                    + " refusés), désactivation ou révocation des sessions à reprendre par un renvoi.", userId, authorId);
            throw new IncompleteOperationException(
                    "Désactivation inachevée dans Keycloak : compte inactif dans le cœur, à renvoyer.", e);
        }
        log.info("Compte {} désactivé par {}.", userId, authorId);
        return view(users.findById(userId).orElseThrow());
    }

    /**
     * {@code activateUser} : compte chauffeur ou back-office réactivé dans la table locale et dans Keycloak. L'appel à
     * Keycloak est refait même pour un compte déjà actif. Un échec de Keycloak annule la transaction : le compte local
     * reste inactif, et ses jetons restent refusés.
     *
     * @param authorId administrateur ({@code sub} du jeton)
     * @throws AccountException {@code 404 RESOURCE_NOT_FOUND} si le compte est inconnu ou n'est qu'un passager ;
     *     {@code 409 ACCOUNT_DELETION_IN_PROGRESS} si sa suppression est demandée (L1-ACC-03 : aucun retour)
     * @throws KeycloakAdminException échec de Keycloak
     */
    @Transactional(noRollbackFor = AccountException.class)
    public User activate(UUID userId, UUID authorId) {
        if (deletions.hasPending(userId)) {
            throw new AccountException(
                    AccountException.Code.ACCOUNT_DELETION_IN_PROGRESS,
                    "La suppression de ce compte est demandée : il ne peut pas être réactivé.");
        }
        StoredUser user = users.lockStaffById(userId).orElseThrow(AccountException::notFound);
        if (!user.enabled()) {
            users.updateEnabled(userId, true, authorId, clock.instant().truncatedTo(ChronoUnit.MILLIS));
        }
        keycloak.setEnabled(authorId, userId, true);
        log.info("Compte {} réactivé par {}.", userId, authorId);
        return view(users.findById(userId).orElseThrow());
    }

    /**
     * Ferme les sessions STOMP du compte ({@code ACCOUNT_DISABLED}) après la validation de la transaction en cours :
     * c'est cette validation qui fait refuser les jetons du compte par le cœur. Hors transaction, il n'y a aucune
     * validation à attendre : fermeture immédiate. La fermeture ne lève jamais d'exception.
     */
    private void closeSessionsAfterCommit(UUID userId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            sessions.close(userId, AccountSessions.Closure.ACCOUNT_DISABLED);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                sessions.close(userId, AccountSessions.Closure.ACCOUNT_DISABLED);
            }
        });
    }

    private boolean hasRideInProgress(UUID driverId) {
        return deactivationGuards.orderedStream().anyMatch(guard -> guard.hasRideInProgress(driverId));
    }

    /**
     * {@code listUsers} : comptes chauffeurs et back-office, du plus récent au plus ancien.
     *
     * @throws AccountException {@code 400 VALIDATION_ERROR} sur un curseur ou une taille de page invalides
     */
    @Transactional(readOnly = true)
    public UserPage list(Role role, Boolean enabled, String cursor, Integer limit) {
        int size = StaffUserRules.pageLimit(limit);
        UserCursor.Key after = UserCursor.read(cursor);
        List<StoredUser> rows = users.list(new StaffUserRepository.Filter(role, enabled), after, size + 1);
        boolean more = rows.size() > size;
        List<StoredUser> page = more ? rows.subList(0, size) : rows;
        String next = null;
        if (more) {
            StoredUser last = page.get(page.size() - 1);
            next = UserCursor.of(last.createdAt(), last.id());
        }
        return new UserPage(page.stream().map(StaffUserService::view).toList(), next);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<DirectoryUser> findById(UUID userId) {
        return users.findById(userId).map(StaffUserService::directoryUser);
    }

    @Override
    @Transactional(readOnly = true)
    public List<DirectoryUser> findAllById(Collection<UUID> userIds) {
        if (userIds.isEmpty()) {
            return List.of();
        }
        return users.findAllById(Set.copyOf(userIds)).stream()
                .map(StaffUserService::directoryUser)
                .toList();
    }

    private static DirectoryUser directoryUser(StoredUser user) {
        return new DirectoryUser(
                user.id(),
                user.phoneNumber(),
                user.firstName(),
                user.lastName(),
                user.language(),
                user.roles(),
                user.enabled(),
                user.employeeNumber());
    }

    @Override
    @Transactional(readOnly = true)
    public List<DirectoryUser> findDriversByName(DriverSelection selection, UUID after, int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("limit doit être au moins 1");
        }
        if (selection.selectsNothing()) {
            return List.of();
        }
        return users.listDriversByName(selection, after, limit);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean isDriverAccount(UUID userId) {
        return users.isDriverAccount(userId);
    }

    /**
     * Réconciliation d'une création à l'issue inconnue : identifiant du compte retrouvé et reconnu comme créé par cette
     * requête, sinon {@code lost} est levée (avec l'éventuel échec de la recherche en exception supprimée). Les journaux
     * ne portent que des identifiants, jamais le nom d'utilisateur (matricule ou numéro).
     */
    private UUID recoverLostCreation(
            UUID authorId, NewStaffUser user, Instant requestedAt, KeycloakAdminException lost) {
        Optional<ExistingKeycloakUser> found;
        try {
            found = keycloak.findUserByUsername(authorId, user.keycloakUser().username());
        } catch (KeycloakAdminException searchFailure) {
            lost.addSuppressed(searchFailure);
            log.error("Création Keycloak à l'issue inconnue et recherche impossible (auteur {}) : un compte peut rester"
                    + " dans Keycloak sans compte local ; à vérifier à la main (backend/README.md, « Annuaire des"
                    + " comptes »).", authorId);
            throw lost;
        }
        if (found.isEmpty()) {
            log.warn("Création Keycloak à l'issue inconnue (auteur {}) : aucun compte créé.", authorId);
            throw lost;
        }
        ExistingKeycloakUser account = found.get();
        boolean inDirectory = users.findById(account.id()).isPresent();
        if (!StaffUserRules.isLostCreation(account, user.keycloakUser(), requestedAt, inDirectory)) {
            log.warn("Création Keycloak à l'issue inconnue (auteur {}) : le compte Keycloak {} du même nom"
                    + " d'utilisateur n'a pas été créé par cette requête ; il n'est pas repris.", authorId, account.id());
            throw lost;
        }
        log.warn("Création Keycloak à l'issue inconnue (auteur {}) : compte Keycloak {} retrouvé et repris.",
                authorId, account.id());
        return account.id();
    }

    /**
     * Supprime de Keycloak le compte {@code userId} si la transaction en cours n'est pas validée. La suppression a lieu
     * après la fin de la transaction et passe par le journal d'audit (dans sa propre transaction).
     */
    private void deleteFromKeycloakUnlessCommitted(UUID authorId, UUID userId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            throw new IllegalStateException("Création d'un compte hors transaction : compensation impossible.");
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) {
                    keycloak.compensate(authorId, userId);
                }
            }
        });
    }

    static User view(StoredUser user) {
        EnumSet<Role> staffRoles = EnumSet.noneOf(Role.class);
        user.roles().stream().filter(StaffUserRules.STAFF_ROLES::contains).forEach(staffRoles::add);
        return new User(
                user.id(),
                user.phoneNumber().value(),
                user.email(),
                user.firstName(),
                user.lastName(),
                user.language() == null ? null : user.language().code(),
                staffRoles.stream().map(Role::name).toList(),
                user.enabled(),
                user.employeeNumber() == null
                        ? null
                        : new StaffUserViews.DriverProfile(user.employeeNumber(), user.licenseNumber()),
                user.createdAt());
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
