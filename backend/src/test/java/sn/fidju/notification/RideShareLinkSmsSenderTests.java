package sn.fidju.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import sn.fidju.shared.PhoneNumber;

/** SMS du lien de partage : rien sans texte configuré, jamais d'exception. Données fictives. */
class RideShareLinkSmsSenderTests {

    private static final PhoneNumber RECIPIENT = PhoneNumber.of("+221700000042");
    private static final String URL = "https://suivi.example.test/jeton-fictif";

    private final RecordingSmsGateway gateway = new RecordingSmsGateway();

    private RideShareLinkSmsSender sender(String template) {
        return new RideShareLinkSmsSender(template, recipient -> {}, gateway);
    }

    @Test
    void theAddressReplacesThePlaceholder() {
        assertThat(sender("Texte de test : {url}").send(RECIPIENT, URL)).isTrue();
        assertThat(gateway.shareLinks())
                .containsExactly(new RecordingSmsGateway.Sent(RECIPIENT.value(), "Texte de test : " + URL));
    }

    @Test
    void withoutAConfiguredTextNothingIsSent() {
        assertThat(sender("").send(RECIPIENT, URL)).isFalse();
        assertThat(gateway.shareLinks()).isEmpty();
    }

    @Test
    void aTextTooLongWithTheAddressIsNotSent() {
        assertThat(sender("Texte de test : {url}").send(RECIPIENT, URL + "x".repeat(160))).isFalse();
        assertThat(gateway.shareLinks()).isEmpty();
    }

    @Test
    void aProviderFailureIsReportedNotThrown() {
        gateway.failFor(RECIPIENT.value());

        assertThat(sender("Texte de test : {url}").send(RECIPIENT, URL)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Sans emplacement", "Deux {url} {url}", "Accentué {url}"})
    void anInvalidTextStopsTheStartup(String template) {
        assertThatIllegalStateException().isThrownBy(() -> sender(template));
    }
}
