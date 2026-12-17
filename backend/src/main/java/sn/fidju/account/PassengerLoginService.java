package sn.fidju.account;

import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.PassengerAccounts.Account;

/**
 * Connexion du passager par code SMS (L1-ACC-01 ; opération {@code verifyOtp} du contrat) : vérification du code, compte
 * passager, jetons.
 *
 * <ol>
 *   <li>{@link OtpService#verify} : code vérifié et consommé, dans sa propre transaction, <b>validée avant l'étape
 *       suivante</b> : les essais erronés et le blocage sont enregistrés, le code est consommé une seule fois, et le
 *       verrou du numéro ({@code otp_phone_states}) est rendu. Ses refus ({@link OtpException}) remontent tels quels,
 *       sans compte ni jeton ;
 *   <li>{@link PassengerAccounts#findOrCreate} : compte retrouvé ou créé, dans une transaction à part, <b>sans le verrou
 *       du numéro</b> (les appels à Keycloak, lents, ne bloquent ni demande ni vérification de ce numéro) ;
 *   <li>{@link PassengerTokenIssuer#issueFor} : jetons, hors de toute transaction.
 * </ol>
 *
 * <p>La méthode suspend donc toute transaction de l'appelant ({@link Propagation#NOT_SUPPORTED}) : sans cela, le verrou
 * du numéro serait tenu pendant les appels à Keycloak.
 *
 * <p><b>Échec après la consommation du code</b> (Keycloak, ou l'émetteur de jetons) : le code est consommé, aucun jeton
 * n'est rendu ; l'app redemande un code, comme le contrat le prévoit pour un renvoi après une réponse perdue. Un compte
 * déjà créé reste et sera retrouvé ({@link PassengerAccounts}).
 *
 * <p><b>Sans émetteur de jetons</b> (aucun bean {@link PassengerTokenIssuer} : la clé de signature du ticket n'est pas
 * réglée, {@link PassengerTicketConfiguration}) : la connexion est refusée par une {@link IllegalStateException}
 * <b>avant</b> de vérifier le code, qui n'est donc pas consommé.
 *
 * <p>Appelé par {@link VerifyOtpController} (route {@code verifyOtp}, partie 2 de L1-ACC-01, issue #671), dont la
 * sécurité garde la route fermée sans émetteur de jetons ({@link PassengerLoginAvailability}) ou sans limite par
 * adresse IP configurée. <b>Connexions</b> : la vérification du code se valide avant tout appel à Keycloak, et
 * l'émission des jetons (le ticket et son échange) se fait hors de toute transaction. La création d'un compte à la
 * première connexion tient en revanche, pendant ses appels d'administration à Keycloak ({@link PassengerAccounts}), une
 * connexion PostgreSQL, sa transaction et le verrou consultatif du numéro ; et {@code PassengerUsernames.reserve} puis
 * chaque ligne de {@code KeycloakAdminJournal} demandent une <b>seconde</b> connexion ({@code REQUIRES_NEW}) pendant que
 * la première est tenue. Chaque première connexion en cours occupe donc jusqu'à deux connexions : un afflux de premières
 * connexions peut épuiser le pool ({@code HikariCP}) et faire attendre, voire échouer, les autres routes. À traiter hors
 * de cette route avant l'ouverture au public ; un passager déjà connu ne fait aucun appel à Keycloak.
 *
 * <p>Journaux : identifiants seulement ; jamais le code, ni un jeton, ni le numéro complet.
 */
@Service
class PassengerLoginService {

    private static final Logger log = LoggerFactory.getLogger(PassengerLoginService.class);

    private final OtpService otp;
    private final PassengerAccounts accounts;
    private final ObjectProvider<PassengerTokenIssuer> issuers;

    PassengerLoginService(OtpService otp, PassengerAccounts accounts, ObjectProvider<PassengerTokenIssuer> issuers) {
        this.otp = otp;
        this.accounts = accounts;
        this.issuers = issuers;
    }

    /**
     * Vérifie le code et rend les jetons du compte passager du numéro, créé s'il n'existait pas.
     *
     * @param otpRequestId demande renvoyée par {@code requestOtp}
     * @param phoneNumber numéro de la demande, au format {@code PhoneNumber} du contrat
     * @param code chiffres reçus par SMS
     * @throws OtpException {@code VALIDATION_ERROR}, {@code OTP_LOCKED}, {@code OTP_EXPIRED}, {@code OTP_INVALID}
     * @throws PassengerLoginException {@code 403} : compte désactivé, ou compte d'un autre rôle (code consommé, aucun
     *     jeton), constaté par le cœur ou refusé par Keycloak à l'échange du ticket
     * @throws KeycloakAdminException échec de Keycloak : compte, ou échange du ticket (code consommé, aucun jeton)
     * @throws IllegalStateException aucun {@link PassengerTokenIssuer} (code non consommé)
     */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public PassengerLogin login(UUID otpRequestId, String phoneNumber, String code) {
        PassengerTokenIssuer issuer = issuers.getIfAvailable();
        if (issuer == null) {
            throw new IllegalStateException("Aucun émetteur de jetons du passager : connexion par code impossible.");
        }
        VerifiedPhoneNumber verified = otp.verify(otpRequestId, phoneNumber, code);
        Account account = accounts.findOrCreate(verified.phoneNumber());
        PassengerTokens tokens = issuer.issueFor(account.id());
        log.info("Passager {} connecté (compte créé : {}).", account.id(), account.created());
        return new PassengerLogin(tokens, account.id(), account.created());
    }
}
