package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.PassengerAccounts.Account;
import sn.fidju.account.PassengerLoginException.Reason;
import sn.fidju.shared.PhoneNumber;

/**
 * Enchaînement vérification du code, compte, jetons (L1-ACC-01, partie 2a), sans base : ordre, refus sans jeton, erreurs
 * du code propagées, échecs après la consommation du code, absence d'émetteur de jetons. Les transactions réelles sont
 * couvertes par {@link PassengerLoginIntegrationTests}.
 *
 * <p><strong>Données de test fictives</strong> : numéro, code et jetons inventés.
 */
class PassengerLoginServiceTests {

    private static final String PHONE = "+221770000101";
    private static final String CODE = "123456";
    private static final UUID REQUEST = UUID.fromString("5d1f0a8e-0000-4000-8000-00000000e201");
    private static final UUID ACCOUNT = UUID.fromString("5d1f0a8e-0000-4000-8000-00000000e202");
    private static final PassengerTokens TOKENS = new PassengerTokens("acces-fictif", "renouvellement-fictif", null, 300, 1800);

    private OtpService otp;
    private PassengerAccounts accounts;
    private PassengerTokenIssuer issuer;
    private PassengerLoginService service;

    @BeforeEach
    void service() {
        otp = mock(OtpService.class);
        accounts = mock(PassengerAccounts.class);
        issuer = mock(PassengerTokenIssuer.class);
        service = serviceWith(issuer);
    }

    private PassengerLoginService serviceWith(PassengerTokenIssuer tokenIssuer) {
        StaticListableBeanFactory beans = tokenIssuer == null
                ? new StaticListableBeanFactory()
                : new StaticListableBeanFactory(Map.<String, Object>of("issuer", tokenIssuer));
        return new PassengerLoginService(otp, accounts, beans.getBeanProvider(PassengerTokenIssuer.class));
    }

    // ---------------------------------------------------------------- réussite

    /** Code vérifié, puis compte, puis jetons de ce compte ; la réponse porte l'identifiant et {@code newAccount}. */
    @Test
    void aVerifiedCodeGivesTheAccountThenItsTokens() {
        when(otp.verify(REQUEST, PHONE, CODE)).thenReturn(new VerifiedPhoneNumber(PhoneNumber.of(PHONE), REQUEST));
        when(accounts.findOrCreate(PhoneNumber.of(PHONE))).thenReturn(new Account(ACCOUNT, true));
        when(issuer.issueFor(ACCOUNT)).thenReturn(TOKENS);

        PassengerLogin login = service.login(REQUEST, PHONE, CODE);

        assertThat(login.tokens()).isSameAs(TOKENS);
        assertThat(login.userId()).isEqualTo(ACCOUNT);
        assertThat(login.newAccount()).isTrue();
        InOrder order = inOrder(otp, accounts, issuer);
        order.verify(otp).verify(REQUEST, PHONE, CODE);
        order.verify(accounts).findOrCreate(PhoneNumber.of(PHONE));
        order.verify(issuer).issueFor(ACCOUNT);
    }

    @Test
    void aKnownPassengerIsNotANewAccount() {
        when(otp.verify(REQUEST, PHONE, CODE)).thenReturn(new VerifiedPhoneNumber(PhoneNumber.of(PHONE), REQUEST));
        when(accounts.findOrCreate(PhoneNumber.of(PHONE))).thenReturn(new Account(ACCOUNT, false));
        when(issuer.issueFor(ACCOUNT)).thenReturn(TOKENS);

        assertThat(service.login(REQUEST, PHONE, CODE).newAccount()).isFalse();
    }

    // ---------------------------------------------------------------- erreurs du code

    /** Toute erreur du code ({@link OtpException}) remonte telle quelle ; ni compte, ni Keycloak, ni jeton. */
    @Test
    void everyOtpErrorIsPropagatedWithoutAccountOrToken() {
        for (OtpErrorCode code : OtpErrorCode.values()) {
            OtpException refusal = code == OtpErrorCode.VALIDATION_ERROR
                    ? OtpException.invalidField("code", "Code attendu.")
                    : OtpException.of(code, "Refus.");
            doThrow(refusal).when(otp).verify(any(), any(), any());

            assertThatThrownBy(() -> service.login(REQUEST, PHONE, CODE)).as("code %s", code).isSameAs(refusal);
        }
        verifyNoInteractions(accounts, issuer);
    }

    // ---------------------------------------------------------------- refus sans jeton

    /** Compte désactivé ou d'un autre rôle : le refus remonte, aucun jeton n'est demandé à l'émetteur. */
    @Test
    void aRefusedAccountGetsNoToken() {
        when(otp.verify(REQUEST, PHONE, CODE)).thenReturn(new VerifiedPhoneNumber(PhoneNumber.of(PHONE), REQUEST));
        for (Reason reason : Reason.values()) {
            PassengerLoginException refusal = new PassengerLoginException(reason);
            doThrow(refusal).when(accounts).findOrCreate(any());

            assertThatThrownBy(() -> service.login(REQUEST, PHONE, CODE)).as("motif %s", reason).isSameAs(refusal);
        }
        verifyNoInteractions(issuer);
    }

    // ---------------------------------------------------------------- échecs après la consommation du code

    /** Échec de Keycloak : le code est consommé, l'échec remonte, aucun jeton. */
    @Test
    void aKeycloakFailureAfterTheCodeWasConsumedGivesNoToken() {
        KeycloakAdminException failure = new KeycloakAdminException("Keycloak", 503);
        when(otp.verify(REQUEST, PHONE, CODE)).thenReturn(new VerifiedPhoneNumber(PhoneNumber.of(PHONE), REQUEST));
        when(accounts.findOrCreate(any())).thenThrow(failure);

        assertThatThrownBy(() -> service.login(REQUEST, PHONE, CODE)).isSameAs(failure);
        verify(otp).verify(REQUEST, PHONE, CODE);
        verifyNoInteractions(issuer);
    }

    /** Échec de l'émetteur : l'échec remonte tel quel, sans jeton partiel. */
    @Test
    void anIssuerFailureIsPropagated() {
        IllegalStateException failure = new IllegalStateException("émetteur");
        when(otp.verify(REQUEST, PHONE, CODE)).thenReturn(new VerifiedPhoneNumber(PhoneNumber.of(PHONE), REQUEST));
        when(accounts.findOrCreate(any())).thenReturn(new Account(ACCOUNT, false));
        when(issuer.issueFor(ACCOUNT)).thenThrow(failure);

        assertThatThrownBy(() -> service.login(REQUEST, PHONE, CODE)).isSameAs(failure);
    }

    // ---------------------------------------------------------------- sans émetteur de jetons

    /** Aucun émetteur : refus avant de toucher au code, qui n'est pas consommé. */
    @Test
    void withoutATokenIssuerTheCodeIsNotEvenChecked() {
        PassengerLoginService withoutIssuer = serviceWith(null);

        assertThatThrownBy(() -> withoutIssuer.login(REQUEST, PHONE, CODE)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(otp, accounts);
    }

    // ---------------------------------------------------------------- transactions et données personnelles

    /** L'appelant ne doit pas garder le verrou du numéro pendant les appels à Keycloak : sa transaction est suspendue. */
    @Test
    void theLoginSuspendsAnyCallerTransaction() throws NoSuchMethodException {
        Method login = PassengerLoginService.class.getMethod("login", UUID.class, String.class, String.class);

        Transactional transactional = login.getAnnotation(Transactional.class);

        assertThat(transactional).isNotNull();
        assertThat(transactional.propagation()).isEqualTo(Propagation.NOT_SUPPORTED);
        assertThat(PassengerLoginService.class.isAnnotationPresent(Transactional.class)).isFalse();
    }

    @Test
    void textualFormsShowNoTokenNorPersonalData() {
        PassengerLogin login = new PassengerLogin(TOKENS, ACCOUNT, true);

        assertThat(TOKENS.toString()).doesNotContain("acces-fictif").doesNotContain("renouvellement-fictif");
        assertThat(login.toString()).doesNotContain("acces-fictif").doesNotContain(PHONE).contains(ACCOUNT.toString());
    }
}
