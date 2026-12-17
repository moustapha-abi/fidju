package sn.fidju.account;

import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import sn.fidju.shared.PhoneNumber;

/**
 * {@code verifyOtp} du contrat ({@code POST /api/v1/auth/otp/verifications}, tag {@code account}, L1-ACC-01) : route
 * publique ({@code security: []}, {@code x-roles: []}), sans {@code @PreAuthorize} (voir
 * {@code ApiRoutesDeclareRolesTests.PUBLIC_API_ROUTES}). Elle rend les jetons Keycloak du client
 * {@code fidju-passenger-app} ({@code TokenResponse}) après un code SMS correct.
 *
 * <p><b>Ordre</b> : limite par adresse IP et fermeture de la route (filtre de sécurité, avant tout : avant la lecture du
 * corps et de la base ; sans clé de signature du ticket ou sans limite configurée, {@code 401 UNAUTHENTICATED}, code non
 * consommé) ; corps ({@code 400 VALIDATION_ERROR}, sans rien lire en base ni compter d'essai) ; puis
 * {@link PassengerLoginService#login} : refus du code ({@code 422 OTP_INVALID} ou {@code OTP_EXPIRED}, {@code 429
 * OTP_LOCKED}), compte, jetons.
 *
 * <p><b>Refus et échecs après un code correct</b> (le code est consommé, aucun jeton) : {@link PassengerLoginException}
 * ({@code 403 FORBIDDEN} ou {@code 403 ACCOUNT_DISABLED}) et {@link KeycloakAdminException} ({@code 502
 * IDENTITY_PROVIDER_ERROR}, texte fixe : rien de la réponse de Keycloak ne sort, et aucun essai erroné n'est compté). Les
 * erreurs sont rendues par {@link AccountProblemHandler}.
 *
 * <p><b>Pas d'idempotence, choix du contrat</b> : l'en-tête {@code Idempotency-Key} n'est pas lu, donc ignoré s'il est
 * envoyé, et rien n'est mémorisé : la réponse de succès porte les jetons, qui ne sont jamais écrits au repos. Le rejeu
 * est sans effet parce que le code est à usage unique : une vérification rejouée après un succès reçoit
 * {@code 422 OTP_EXPIRED}. Aucune transaction n'est ouverte ici : {@link PassengerLoginService} tient la sienne pour
 * le code seulement, jamais pendant les appels à Keycloak de l'émission des jetons.
 *
 * <p>La réponse de succès porte {@code Cache-Control: no-store} (et {@code Pragma: no-cache}, RFC 6749, 5.1). Jamais le
 * code, un jeton ou le numéro complet dans un journal, un message d'erreur ou un {@code toString}.
 */
@RestController
class VerifyOtpController {

    private static final Logger log = LoggerFactory.getLogger(VerifyOtpController.class);

    static final String VERIFICATIONS = "/api/v1/auth/otp/verifications";

    /** Texte fixe du {@code 502} : jamais un élément de la réponse de Keycloak. */
    static final String IDENTITY_PROVIDER_DETAIL =
            "Le service de connexion est momentanément indisponible : demander un nouveau code dans un instant.";

    private static final Pattern UUID_FORM =
            Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern CODE_FORM = Pattern.compile("[0-9]{4,8}");

    private final PassengerLoginService login;

    VerifyOtpController(PassengerLoginService login) {
        this.login = login;
    }

    /** {@code verifyOtp} : {@code 200} et {@link TokenResponse}. */
    @PostMapping(VERIFICATIONS)
    public ResponseEntity<TokenResponse> verifyOtp(@RequestBody OtpVerificationBody body) {
        UUID otpRequestId = body.requestId();
        PhoneNumber phone = body.phone();
        String code = body.validCode();
        PassengerLogin result;
        try {
            result = login.login(otpRequestId, phone.value(), code);
        } catch (KeycloakAdminException e) {
            // Texte fixe ; ni le message ni la cause de l'échec (déjà journalisés sans donnée sensible par l'appelé) ne
            // sortent.
            log.warn("Connexion du passager sans jeton : échec du service d'identité (code consommé).");
            throw new AccountException(AccountException.Code.IDENTITY_PROVIDER_ERROR, IDENTITY_PROVIDER_DETAIL);
        }
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(TokenResponse.of(result));
    }

    /** Corps {@code OtpVerification}. Les champs hors du schéma sont ignorés. */
    record OtpVerificationBody(String otpRequestId, String phoneNumber, String code) {

        UUID requestId() {
            if (otpRequestId == null || !UUID_FORM.matcher(otpRequestId).matches()) {
                throw OtpException.invalidField("otpRequestId", "Identifiant de la demande attendu au format UUID.");
            }
            return UUID.fromString(otpRequestId);
        }

        PhoneNumber phone() {
            if (!PhoneNumber.isValid(phoneNumber)) {
                throw OtpException.invalidField("phoneNumber", "Numéro attendu au format +221 suivi de 9 chiffres.");
            }
            return PhoneNumber.of(phoneNumber);
        }

        String validCode() {
            if (code == null || !CODE_FORM.matcher(code).matches()) {
                throw OtpException.invalidField("code", "Code attendu : de 4 à 8 chiffres.");
            }
            return code;
        }

        /** Sans code ni numéro. */
        @Override
        public String toString() {
            return "OtpVerificationBody[***]";
        }
    }

    /**
     * Schéma {@code TokenResponse} du contrat. {@code tokenType} vaut toujours {@code Bearer}. {@link #toString()} ne
     * montre aucun jeton.
     */
    record TokenResponse(
            String accessToken,
            String refreshToken,
            String idToken,
            String tokenType,
            int expiresIn,
            int refreshExpiresIn,
            UUID userId,
            boolean newAccount) {

        static TokenResponse of(PassengerLogin login) {
            PassengerTokens tokens = login.tokens();
            return new TokenResponse(
                    tokens.accessToken(),
                    tokens.refreshToken(),
                    tokens.idToken(),
                    "Bearer",
                    tokens.expiresIn(),
                    tokens.refreshExpiresIn(),
                    login.userId(),
                    login.newAccount());
        }

        @Override
        public String toString() {
            return "TokenResponse[userId=" + userId + ", newAccount=" + newAccount + "]";
        }
    }
}
