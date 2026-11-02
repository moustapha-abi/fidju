package sn.fidju.account;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import sn.fidju.account.StaffUserRepository.StoredUser;
import sn.fidju.account.StaffUserViews.User;
import sn.fidju.account.StaffUserViews.UserPage;

/**
 * Comptes chauffeurs et back-office (L1-ACC-02, partie 2a) : création dans Keycloak et dans la table locale, lecture,
 * liste, et annuaire public {@link UserDirectory}.
 *
 * <p><b>Création</b> ({@link #create}), dans une transaction :
 *
 * <ol>
 *   <li>verrou consultatif de l'annuaire : les créations passent l'une après l'autre ;
 *   <li>unicité vérifiée dans la table locale, avant tout appel à Keycloak : matricule
 *       ({@code 409 EMPLOYEE_NUMBER_ALREADY_EXISTS}), puis numéro et courriel ({@code 409 USER_ALREADY_EXISTS}) ;
 *   <li>création du compte dans Keycloak ; un nom d'utilisateur ou un courriel déjà pris dans Keycloak donne les mêmes
 *       refus ;
 *   <li>attribution des rôles de royaume, puis écriture locale du compte et du profil chauffeur.
 * </ol>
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

    private final StaffUserRepository users;
    private final KeycloakAdminJournal keycloak;
    private final Clock clock;

    StaffUserService(StaffUserRepository users, KeycloakAdminJournal keycloak, Clock clock) {
        this.users = users;
        this.keycloak = keycloak;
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
        if (user.driver() && users.employeeNumberExists(user.employeeNumber())) {
            throw employeeNumberTaken();
        }
        if (users.phoneNumberExists(user.phoneNumber()) || (user.email() != null && users.emailExists(user.email()))) {
            throw userTaken();
        }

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
            throw e;
        }
        deleteFromKeycloakUnlessCommitted(authorId, id);

        keycloak.assignRealmRoles(authorId, id, user.roles());
        users.insert(id, user, authorId, clock.instant().truncatedTo(ChronoUnit.MILLIS));
        return view(users.findById(id).orElseThrow());
    }

    /** {@code getUser} : compte chauffeur ou back-office ; un compte passager seul est inconnu ici. */
    @Transactional(readOnly = true)
    public User get(UUID userId) {
        return users.findStaffById(userId).map(StaffUserService::view).orElseThrow(AccountException::notFound);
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
        return users.findById(userId)
                .map(user -> new DirectoryUser(
                        user.id(),
                        user.phoneNumber(),
                        user.firstName(),
                        user.lastName(),
                        user.language(),
                        user.roles(),
                        user.enabled(),
                        user.employeeNumber()));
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
