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
 * <p><b>Un compte passager</b> a exactement le rôle {@code PASSENGER} (ADR 0010, ADR 0077) <b>et</b> le rôle technique
 * {@code offline_access} ({@link TechnicalRole}, ADR 0086 : session hors ligne, réservée aux comptes passagers), attribués
 * <b>ensemble</b>, en un seul appel. Son nom d'utilisateur Keycloak est un <b>nom opaque</b>, tiré au hasard et retenu pour
 * son numéro ({@link PassengerUsernames}) : jamais le numéro, que Keycloak écrirait dans ses journaux. Il est créé sans
 * nom, ni courriel, ni langue : il les renseigne ensuite ({@code updateMyProfile}), le contrat les laissant facultatifs.
 * Dans la table locale, il est son propre auteur.
 *
 * <p>Dans une transaction, sous un verrou consultatif propre au numéro ({@link StaffUserRepository#lockPhoneNumber}) :
 * deux connexions du même numéro passent l'une après l'autre, celles des autres numéros ne s'attendent pas :
 *
 * <ol>
 *   <li>compte local de ce numéro, s'il existe : seul son état compte, <b>sans appel à Keycloak</b> (et sans vérifier
 *       {@code offline_access}, qu'une ligne locale n'enregistre pas) ; rôles autres que {@code PASSENGER} seul :
 *       {@code 403 FORBIDDEN} ; compte inactif : {@code 403 ACCOUNT_DISABLED} ;
 *   <li>sinon, <b>nom d'utilisateur retenu pour ce numéro</b> (relu, ou tiré puis validé dans une transaction séparée
 *       avant tout appel à Keycloak) ;
 *   <li>compte Keycloak de ce nom d'utilisateur, cherché, puis créé s'il n'existe pas ; mêmes contrôles sur ses rôles et
 *       son état actif ;
 *   <li>rôles {@code PASSENGER} et {@code offline_access} attribués ensemble, ou celui des deux qui manque (création
 *       interrompue avant l'attribution, ou compte repris qui ne porte que l'un d'eux) ;
 *   <li>ligne locale écrite, et nom retenu supprimé, dans la même transaction.
 * </ol>
 *
 * <p><b>Reprises, sans compte perdu ni doublon</b> :
 *
 * <ul>
 *   <li><b>création concurrente</b> : un conflit de nom d'utilisateur ({@code 409}) relit le compte, créé entre-temps
 *       par un autre appelant, et poursuit avec lui ;
 *   <li><b>issue inconnue</b> (réponse de création perdue) : le compte est cherché par son nom d'utilisateur ; trouvé, il
 *       est repris ; sinon (rien, ou recherche en échec) l'échec d'origine remonte ;
 *   <li><b>création interrompue avant l'attribution des rôles</b>, ou avant l'écriture locale : le compte Keycloak reste,
 *       sans rôle, avec un seul des deux, ou sans ligne locale ; le nom retenu aussi, puisqu'il a été validé avant la
 *       création. La prochaine connexion du même numéro retrouve le même nom, donc le même compte (rôle manquant
 *       attribué, ligne écrite). Aucune compensation : supprimer un compte dont l'issue est incertaine risquerait de
 *       détruire un compte réel ;
 *   <li><b>rôle {@code offline_access} absent du royaume</b> : l'attribution est refusée en bloc ({@link
 *       KeycloakAdminException}, aucun des deux rôles n'est attribué), aucune ligne locale n'est écrite ; le compte et le
 *       nom retenu restent, la reprise est possible dès que le royaume est corrigé.
 * </ul>
 *
 * <p>Un compte Keycloak sans ligne locale pour ce numéro n'est repris que s'il est sûr que c'est un compte passager :
 * rôles exactement {@code PASSENGER}, ou aucun rôle et ni prénom, ni nom, ni courriel ; et son identifiant n'est pas déjà
 * dans {@code users} (ligne d'un autre numéro). Un nom d'utilisateur opaque n'est celui d'aucun compte du personnel (leur
 * nom est un matricule ou un numéro) : ces contrôles ne servent plus qu'en défense, par exemple contre un matricule saisi
 * à la main au format d'un UUID. Un compte du personnel laissé sans rôle par une modification interrompue
 * ({@code StaffUserUpdateService}) porte un nom : il est refusé ({@code 403 FORBIDDEN}), sans écriture ni rôle attribué,
 * comme tout compte qui porte un rôle du contrat autre que {@code PASSENGER}.
 *
 * <p><b>Même verrou de numéro que le personnel</b> : la création d'un compte du personnel ({@code StaffUserService}) et
 * le changement de numéro d'un compte du personnel ({@code StaffUserUpdateService}, ancien et nouveau numéros) prennent
 * ce même verrou. Une première connexion et l'une de ces opérations sur le même numéro passent donc l'une après l'autre :
 * soit la connexion écrit sa ligne locale d'abord, et l'opération du personnel est refusée ({@code 409}) ; soit
 * l'opération du personnel est validée d'abord, et la connexion trouve la ligne locale du compte du personnel et est
 * refusée sans appel à Keycloak. Le conflit de nom d'utilisateur de Keycloak ne protège plus ce cas : le nom du passager
 * est opaque, aucun nom de compte du personnel ne peut le heurter ; seuls le verrou et la table locale l'arrêtent. Avec lui, une
 * connexion qui aboutit ou qui est refusée ne laisse aucun compte Keycloak {@code PASSENGER} sans ligne locale. <b>Ce qui
 * reste</b> : si la connexion échoue après la création dans Keycloak (attribution des rôles, écriture locale,
 * validation), le compte reste sans compensation. Tant qu'aucun compte du personnel n'a pris ce numéro, la connexion
 * suivante le reprend. Si un chauffeur est créé ou prend ce numéro entre temps, le compte reste sans ligne locale et la
 * connexion suivante est refusée : à supprimer à la main. Le nom retenu pour ce numéro ({@code
 * passenger_keycloak_usernames}) donne alors le nom d'utilisateur du compte à chercher, sans autre trace du numéro dans
 * Keycloak ; cette ligne n'est pas touchée par le personnel (aucune cascade : elle reste, voir {@link
 * PassengerUsernames}), mais {@link PassengerUsernamePurge} la supprime 30 jours après sa création : passé ce délai, le
 * compte Keycloak sans ligne locale n'est plus rattachable à un numéro. Le verrou ne couvre pas cette suite d'un échec. Ordre réel des verrous du module : annuaire, puis
 * ligne du compte du personnel, puis numéros (clé croissante), voir {@link StaffUserRepository#lockPhoneNumber} ; cette
 * méthode ne prend que le verrou de son numéro, donc ne peut fermer aucun cycle. L'annuaire n'est pas pris ici : ses
 * attentes tiendraient chacune une connexion pendant les appels à Keycloak. Contrepartie : une création du personnel,
 * qui tient l'annuaire, attend la fin d'une première connexion du même numéro (appels à Keycloak bornés par leurs délais).
 *
 * <p>L'appelant ne tient aucun verrou de {@code otp_phone_states} pendant ces appels ({@link PassengerLoginService}).
 *
 * <p>Journaux : identifiants seulement, jamais le numéro ni le nom d'utilisateur retenu.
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

    private static final Set<TechnicalRole> OFFLINE_ACCESS = Set.of(TechnicalRole.OFFLINE_ACCESS);

    /**
     * Compte passager d'un numéro.
     *
     * @param id identifiant du compte (identifiant Keycloak)
     * @param created vrai si cet appel a écrit la ligne locale (premier compte de ce numéro)
     */
    record Account(UUID id, boolean created) {}

    private final StaffUserRepository users;
    private final PassengerUsernames usernames;
    private final KeycloakAdminJournal keycloak;
    private final Clock clock;

    PassengerAccounts(
            StaffUserRepository users, PassengerUsernames usernames, KeycloakAdminJournal keycloak, Clock clock) {
        this.users = users;
        this.usernames = usernames;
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

        // Nom d'utilisateur retenu et validé avant tout appel qui crée le compte dans Keycloak : une reprise cherche le
        // même compte. Le verrou du numéro, tenu jusqu'à la fin, empêche PassengerUsernamePurge de supprimer ce nom
        // pendant la connexion.
        String username = usernames.reserve(phoneNumber);
        ExistingKeycloakUser remote = findOrCreateInKeycloak(username);
        requireResumable(remote);
        assignMissingRoles(remote);
        Instant now = clock.instant().truncatedTo(ChronoUnit.MILLIS);
        if (users.insertPassenger(remote.id(), phoneNumber, now)) {
            // Même transaction que la ligne locale : validées ensemble, ou annulées ensemble (la réservation validée
            // avant reste alors pour la reprise).
            usernames.release(phoneNumber);
            log.info("Compte passager {} créé.", remote.id());
            return new Account(remote.id(), true);
        }
        // Ligne écrite entre-temps par un appelant qui n'a pas pris le verrou : relecture, sans doublon.
        // Aucune ligne pour ce numéro : l'identifiant est pris par une ligne d'un autre numéro, jamais repris.
        StoredUser written = users.findByPhoneNumber(phoneNumber)
                .orElseThrow(() -> refuse(remote.id(), PassengerLoginException.Reason.NOT_A_PASSENGER_ACCOUNT));
        usernames.release(phoneNumber);
        return known(written);
    }

    private Account known(StoredUser user) {
        requireUsable(user.id(), user.roles(), user.enabled());
        return new Account(user.id(), false);
    }

    /**
     * Compte Keycloak sans ligne locale pour ce numéro, repris seulement s'il est sûr que c'est un compte passager :
     * rôles exactement {@code PASSENGER}, ou aucun rôle <b>et</b> ni prénom, ni nom, ni courriel (un compte du personnel
     * laissé sans rôle par une modification interrompue en porte au moins un) ; et dans les deux cas identifiant absent
     * de {@code users} (sinon il appartient à une ligne d'un autre numéro). Tout autre cas : refus, aucune écriture ni
     * attribution de rôle. L'état actif n'est contrôlé qu'ensuite, pour ne pas distinguer un compte du personnel.
     */
    private void requireResumable(ExistingKeycloakUser remote) {
        Set<Role> roles = remote.realmRoles();
        if (!roles.isEmpty() && !roles.equals(PASSENGER_ONLY)) {
            throw refuse(remote.id(), PassengerLoginException.Reason.NOT_A_PASSENGER_ACCOUNT);
        }
        boolean identified = remote.firstName() != null || remote.lastName() != null || remote.email() != null;
        if ((roles.isEmpty() && identified) || users.findById(remote.id()).isPresent()) {
            throw refuse(remote.id(), PassengerLoginException.Reason.NOT_A_PASSENGER_ACCOUNT);
        }
        if (!remote.enabled()) {
            throw refuse(remote.id(), PassengerLoginException.Reason.ACCOUNT_DISABLED);
        }
    }

    private static PassengerLoginException refuse(UUID id, PassengerLoginException.Reason reason) {
        log.warn("Connexion par code refusée ({}) : compte {}.", reason, id);
        return new PassengerLoginException(reason);
    }

    /** Rôles exactement {@code PASSENGER} et compte actif (ligne locale). */
    private static void requireUsable(UUID id, Set<Role> roles, boolean enabled) {
        if (!roles.equals(PASSENGER_ONLY)) {
            throw refuse(id, PassengerLoginException.Reason.NOT_A_PASSENGER_ACCOUNT);
        }
        if (!enabled) {
            throw refuse(id, PassengerLoginException.Reason.ACCOUNT_DISABLED);
        }
    }

    /**
     * Attribue ce qui manque au compte : {@code PASSENGER} et {@code offline_access} ensemble quand ni l'un ni l'autre
     * n'y est (compte créé ou repris sans rôle), sinon le seul qui manque (y compris {@code offline_access} sur un compte
     * qui a déjà {@code PASSENGER}) ; aucun appel quand le compte a les deux.
     */
    private void assignMissingRoles(ExistingKeycloakUser remote) {
        Set<Role> missingRoles = remote.realmRoles().isEmpty() ? PASSENGER_ONLY : Set.of();
        Set<TechnicalRole> missingTechnical =
                remote.technicalRoles().contains(TechnicalRole.OFFLINE_ACCESS) ? Set.of() : OFFLINE_ACCESS;
        if (!missingRoles.isEmpty() || !missingTechnical.isEmpty()) {
            keycloak.assignRealmRoles(LOGIN_ACTOR, remote.id(), missingRoles, missingTechnical);
        }
    }

    private ExistingKeycloakUser findOrCreateInKeycloak(String username) {
        Optional<ExistingKeycloakUser> found = keycloak.findUserByUsername(LOGIN_ACTOR, username);
        if (found.isPresent()) {
            return found.get();
        }
        try {
            UUID id = keycloak.createUser(LOGIN_ACTOR, new NewKeycloakUser(username, null, null, null));
            return new ExistingKeycloakUser(id, clock.instant(), null, null, null, Set.of(), Set.of(), true);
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
