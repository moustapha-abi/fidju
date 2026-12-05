package sn.fidju.account;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.shared.IdGenerator;
import sn.fidju.shared.Language;
import sn.fidju.shared.PhoneNumber;

/**
 * Code SMS de connexion du passager (L1-ACC-01, partie 2 ; opérations {@code requestOtp} et {@code verifyOtp} du
 * contrat, description du tag {@code account} ; paramètres : ADR 0031 et {@link OtpProperties}).
 *
 * <p>Règles :
 *
 * <ul>
 *   <li><b>Un seul code actif par numéro</b> : une demande servie remplace la précédente du même numéro, même non
 *       expirée ({@code otp_requests_active_phone_number_uk}).
 *   <li><b>Essais erronés et blocage par numéro</b>, pas par demande : une nouvelle demande ne remet pas le compteur
 *       à zéro ; une vérification réussie le remet à zéro ; au {@code maxFailedAttempts}-ième essai erroné, le numéro
 *       est bloqué pour {@code lockDuration} (durée fixe) et cet essai reçoit déjà {@code OTP_LOCKED} ; à la fin du
 *       blocage, le compteur repart de zéro (ADR 0031). Pendant le blocage, demande et vérification reçoivent
 *       {@code OTP_LOCKED}, même avec le bon code, sans générer de code ni envoyer de SMS.
 *   <li><b>Demande invalide</b> (inconnue, expirée, consommée, remplacée, émise pour un autre numéro) :
 *       {@code OTP_EXPIRED}, sans comparer le code ni compter d'essai.
 *   <li><b>Limite par numéro</b> : au plus {@code maxRequestsPerWindow} demandes servies sur une fenêtre glissante
 *       de {@code requestWindow} ({@code RATE_LIMITED}, avec le temps avant la sortie de fenêtre de la plus ancienne
 *       demande qui compte). Les demandes refusées ne comptent pas.
 *   <li><b>Délai avant renvoi</b>, s'il est paramétré : {@code OTP_RESEND_TOO_SOON}. Ordre des refus d'une demande :
 *       blocage, limite par numéro, délai avant renvoi.
 * </ul>
 *
 * <p><b>Concurrence</b> : demandes et vérifications d'un même numéro verrouillent la ligne {@code otp_phone_states}
 * du numéro et passent l'une après l'autre. La consommation du code est en plus une mise à jour conditionnelle
 * ({@link OtpRequestRepository#consume}) : de deux vérifications concurrentes du même code, une seule réussit,
 * l'autre reçoit {@code OTP_EXPIRED}. L'heure qui fonde les décisions et les horodatages est relevée après
 * l'acquisition de ce verrou : une attente du verrou ne fait ni accepter un code expiré ni antidater une demande.
 *
 * <p><b>Transactions</b> : un refus ({@link OtpException}) valide quand même la transaction, pour que l'essai
 * erroné et le blocage soient enregistrés. Toute autre exception l'annule, contrôlée comme non contrôlée ({@code
 * rollbackFor = Exception.class}) : la demande n'est pas enregistrée et rien n'est envoyé.
 *
 * <p><b>Envoi asynchrone</b> (ADR 0076, décision 1) : le service ne parle jamais au fournisseur SMS. Il enregistre la
 * demande, calcule la réponse ({@link OtpRequestCreated} : horodatages relevés ici, avant tout envoi) et demande à
 * {@link OtpSendDispatcher#enqueueAfterCommit} de mettre l'envoi en file <b>après la validation</b> de la transaction
 * (annulée, rien ne part ; appel direct, pas d'événement). L'échec du fournisseur, le refus de la politique d'envoi et
 * un envoi abandonné (file pleine) ne changent donc jamais la réponse ni l'état du numéro : {@code 202} signifie « envoi
 * demandé », pour un passager comme pour un numéro du personnel.
 *
 * <p><b>Journaux</b> : jamais le code ni son empreinte ; le numéro seulement masqué.
 *
 * <p><b>Numéro de chauffeur ou du back-office</b> (ADR 0010) : la demande est enregistrée comme une vraie (code
 * généré et haché, essais, expiration, délai avant renvoi, remplacement, blocage) mais aucun SMS ne part ; la limite
 * globale de SMS la compte comme un envoi, pour que rien ne révèle le rôle du numéro.
 *
 * <p>Limite globale de SMS : {@link OtpSmsBudget}, paramètres {@code global-sms-*} ({@link OtpProperties}).
 *
 * <p>Hors du service : la route {@code requestOtp}, son idempotence et la limite par adresse IP (contrôleur et
 * sécurité) ; la création du compte Keycloak et les jetons de {@code verifyOtp} (partie 3).
 */
@Service
@Transactional(rollbackFor = Exception.class, noRollbackFor = OtpException.class)
public class OtpService {

    private static final Logger log = LoggerFactory.getLogger(OtpService.class);

    /** Motif de {@code OtpVerification.code} du contrat. */
    private static final Pattern CODE_FORMAT = Pattern.compile("[0-9]{4,8}");

    private final OtpRequestRepository requests;
    private final OtpPhoneStateRepository states;
    private final IdGenerator ids;
    private final Clock clock;
    private final OtpProperties properties;
    private final OtpSendDispatcher dispatcher;
    private final StaffUserRepository staff;
    private final OtpSmsBudget smsBudget;
    private final OtpCodes codes = new OtpCodes(new SecureRandom());

    OtpService(
            OtpRequestRepository requests,
            OtpPhoneStateRepository states,
            IdGenerator ids,
            Clock clock,
            OtpProperties properties,
            OtpSendDispatcher dispatcher,
            StaffUserRepository staff,
            OtpSmsBudget smsBudget) {
        this.requests = requests;
        this.states = states;
        this.ids = ids;
        this.clock = clock;
        this.properties = properties;
        this.dispatcher = dispatcher;
        this.staff = staff;
        this.smsBudget = smsBudget;
    }

    /**
     * Propriétés qui manquent à la route {@code requestOtp} (noms complets) : limite globale de SMS et temps de réponse
     * minimal ; vide si tout est configuré. La route reste fermée tant que la liste n'est pas vide.
     */
    public List<String> missingLimitSettings() {
        return properties.missingRouteSettings();
    }

    /**
     * Génère un code pour le numéro, en garde l'empreinte et demande son envoi par SMS (asynchrone, après la validation
     * de la transaction : voir la description de la classe).
     *
     * @param phoneNumber numéro au format {@code PhoneNumber} du contrat
     * @param language langue du SMS, {@code null} si l'app ne l'a pas précisée
     * @throws OtpException {@code VALIDATION_ERROR}, {@code OTP_LOCKED}, {@code RATE_LIMITED},
     *     {@code OTP_RESEND_TOO_SOON}
     */
    public OtpRequestCreated request(String phoneNumber, Language language) {
        PhoneNumber phone = parsePhoneNumber(phoneNumber);
        states.insertIfAbsent(ids.newId(), phone.value(), now());
        OtpPhoneStateEntity state = states.findByPhoneNumberForUpdate(phone.value())
                .orElseThrow(() -> new IllegalStateException("État du numéro introuvable après sa création."));
        // Heure relevée une fois le verrou acquis : l'attente d'une transaction concurrente n'antidate rien.
        Instant now = now();
        state.releaseExpiredLock(now);
        rejectIfLocked(state, now);
        rejectIfTooManyRequests(phone, now);
        rejectIfTooSoon(phone, now);
        // Limite globale de SMS de la plateforme (contrat, tag account) : après les refus propres au numéro. Comptée
        // aussi pour un numéro de chauffeur ou du back-office, dont aucun SMS ne part : l'épuisement de la limite ne doit
        // pas révéler le rôle du numéro.
        smsBudget.tryAcquire().ifPresent(remaining -> {
            throw OtpException.retryLater(
                    OtpErrorCode.RATE_LIMITED, "Trop de demandes de code : réessayer plus tard.", remaining);
        });
        // Numéro de chauffeur ou du back-office (ADR 0010) : la demande est enregistrée comme une vraie, sans SMS. La
        // lecture se fait pour tout numéro, au même endroit, pour que le travail ne dépende pas du résultat.
        boolean smsRecipient = !staff.staffPhoneNumberExists(phone);

        requests.supersedeActive(phone.value(), now);
        String code = codes.newCode(properties.codeLength());
        byte[] salt = codes.newSalt();
        OtpRequestEntity created = OtpRequestEntity.create(
                ids.newId(),
                phone.value(),
                salt,
                OtpCodes.hash(salt, code),
                language,
                now,
                truncate(now.plus(properties.validity())));
        requests.saveAndFlush(created);

        // Réponse et horodatages calculés ICI, avant tout envoi : l'envoi (ADR 0076, décision 1) n'a lieu qu'après la
        // validation de la transaction, hors du fil de la requête, et ne change jamais la réponse.
        Instant resendAvailableAt =
                properties.resendDelay() == null ? now : truncate(now.plus(properties.resendDelay()));
        OtpRequestCreated response = new OtpRequestCreated(created.getId(), created.expiresAt(), resendAvailableAt);

        // Même chemin pour tout numéro (travail vide à l'envoi pour le personnel). Mise en file après la validation de la
        // transaction (appel direct, jamais un événement : le code ne doit pas entrer au registre des publications) ;
        // transaction annulée, rien ne part.
        dispatcher.enqueueAfterCommit(
                new OtpSendDispatcher.Task(created.getId(), phone, new LoginCode(code), language, smsRecipient));
        // Identifiant de la demande seul : un numéro masqué révèle le préfixe d'opérateur (ADR 0062, décision 4).
        log.info("Code de connexion généré (demande {}) ; envoi demandé.", created.getId());
        return response;
    }

    /**
     * Vérifie le code d'une demande et le consomme s'il est correct.
     *
     * @param otpRequestId demande renvoyée par {@link #request}
     * @param phoneNumber numéro de la demande, au format {@code PhoneNumber} du contrat
     * @param code chiffres reçus par SMS
     * @return le numéro vérifié
     * @throws OtpException {@code VALIDATION_ERROR}, {@code OTP_LOCKED}, {@code OTP_EXPIRED}, {@code OTP_INVALID}
     */
    public VerifiedPhoneNumber verify(UUID otpRequestId, String phoneNumber, String code) {
        PhoneNumber phone = parsePhoneNumber(phoneNumber);
        if (otpRequestId == null) {
            throw OtpException.invalidField("otpRequestId", "Identifiant de la demande de code absent.");
        }
        if (code == null || !CODE_FORMAT.matcher(code).matches()) {
            throw OtpException.invalidField("code", "Code attendu : de 4 à 8 chiffres.");
        }

        // Aucun état : aucune demande n'a jamais été servie pour ce numéro, donc aucune demande valide.
        OtpPhoneStateEntity state = states.findByPhoneNumberForUpdate(phone.value()).orElseThrow(OtpService::expired);
        // Heure relevée une fois le verrou acquis : un code expiré pendant l'attente n'est ni accepté ni compté.
        Instant now = now();
        state.releaseExpiredLock(now);
        rejectIfLocked(state, now);

        OtpRequestEntity request = requests.findById(otpRequestId)
                .filter(candidate -> candidate.isVerifiableFor(phone.value(), now))
                .orElseThrow(OtpService::expired);

        if (!request.codeMatches(code)) {
            if (state.recordFailure(now, properties.maxFailedAttempts(), properties.lockDuration())) {
                log.warn(
                        "Numéro {} bloqué jusqu'à {} après {} essais erronés de code de connexion.",
                        phone.masked(),
                        state.lockedUntil(),
                        state.failedAttempts());
                throw locked(Duration.between(now, state.lockedUntil()));
            }
            throw OtpException.of(OtpErrorCode.OTP_INVALID, "Code incorrect.");
        }

        if (requests.consume(otpRequestId, now) != 1) {
            throw expired();
        }
        state.recordSuccess(now);
        log.info("Numéro {} vérifié par code de connexion (demande {}).", phone.masked(), otpRequestId);
        return new VerifiedPhoneNumber(phone, otpRequestId);
    }

    // ---------------------------------------------------------------- refus

    private static void rejectIfLocked(OtpPhoneStateEntity state, Instant now) {
        Optional<Duration> remaining = state.remainingLock(now);
        if (remaining.isPresent()) {
            throw locked(remaining.get());
        }
    }

    private void rejectIfTooManyRequests(PhoneNumber phone, Instant now) {
        List<OtpRequestEntity> inWindow = requests.findByPhoneNumberAndCreatedAtAfterOrderByCreatedAtAsc(
                phone.value(), now.minus(properties.requestWindow()));
        int max = properties.maxRequestsPerWindow();
        if (inWindow.size() >= max) {
            // Une demande redevient possible quand assez de demandes sont sorties de la fenêtre glissante.
            Instant leavesWindow = inWindow.get(inWindow.size() - max).createdAt().plus(properties.requestWindow());
            throw OtpException.retryLater(
                    OtpErrorCode.RATE_LIMITED,
                    "Trop de demandes de code pour ce numéro : réessayer plus tard.",
                    Duration.between(now, leavesWindow));
        }
    }

    private void rejectIfTooSoon(PhoneNumber phone, Instant now) {
        Duration delay = properties.resendDelay();
        if (delay == null) {
            return;
        }
        Optional<Instant> availableAt = requests.findFirstByPhoneNumberOrderByCreatedAtDescIdDesc(phone.value())
                .map(last -> last.createdAt().plus(delay))
                .filter(now::isBefore);
        if (availableAt.isPresent()) {
            throw OtpException.retryLater(
                    OtpErrorCode.OTP_RESEND_TOO_SOON,
                    "Nouveau code demandé trop tôt : patienter avant de redemander.",
                    Duration.between(now, availableAt.get()));
        }
    }

    private static OtpException locked(Duration remaining) {
        return OtpException.retryLater(
                OtpErrorCode.OTP_LOCKED, "Trop d'essais erronés : numéro bloqué temporairement.", remaining);
    }

    private static OtpException expired() {
        return OtpException.of(OtpErrorCode.OTP_EXPIRED, "Code expiré ou remplacé : demander un nouveau code.");
    }

    // ---------------------------------------------------------------- outils

    private static PhoneNumber parsePhoneNumber(String phoneNumber) {
        if (!PhoneNumber.isValid(phoneNumber)) {
            throw OtpException.invalidField("phoneNumber", "Numéro attendu au format +221 suivi de 9 chiffres.");
        }
        return PhoneNumber.of(phoneNumber);
    }

    private Instant now() {
        return truncate(clock.instant());
    }

    private static Instant truncate(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MILLIS);
    }
}
