package sn.fidju.account;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import sn.fidju.FidjuApplication;
import sn.fidju.TestDatabase;

/**
 * Démarrage du cœur avec le ticket du passager (L1-ACC-01, issue #671, ADR 0086) : sans clé, aucun émetteur de jetons et
 * le cœur démarre ; avec une clé valide et ses réglages, l'émetteur existe ; avec une clé invalide, ou un réglage voisin
 * manquant ou invalide, le démarrage est refusé par un message qui nomme la propriété et ne reprend jamais la clé (ni
 * dans le message, ni dans la trace, ni dans les journaux, ni dans {@code toString} des réglages).
 *
 * <p><strong>Données de test fictives</strong> : clés générées en mémoire, jamais dans le dépôt.
 */
@ExtendWith(OutputCaptureExtension.class)
class PassengerTicketStartupTests {

    private static final String PREFIX = "--fidju.account.passenger-ticket.";

    @Test
    void startsWithoutAnyIssuerWhenTheKeyIsAbsentEvenIfTheNeighbourSettingsAreSet() {
        try (ConfigurableApplicationContext context = run(PREFIX + "issuer=" + PassengerTicketTestKeys.ISSUER,
                PREFIX + "audience=" + PassengerTicketTestKeys.AUDIENCE, PREFIX + "server-url=http://keycloak.test/auth")) {
            assertThat(context.getBeanNamesForType(PassengerTokenIssuer.class)).isEmpty();
            assertThat(context.getBean(PassengerTicketProperties.class).toString()).contains("privateKey=absent");
        }
    }

    @Test
    void startsWithoutAnyIssuerWhenTheKeyIsBlank() {
        try (ConfigurableApplicationContext context = run(PREFIX + "private-key=   ")) {
            assertThat(context.getBeanNamesForType(PassengerTokenIssuer.class)).isEmpty();
        }
    }

    @Test
    void createsTheIssuerWhenTheKeyAndTheSettingsAreValidAndNeverShowsTheKey(CapturedOutput output) {
        String key = PassengerTicketTestKeys.encodedPrivateKey(PassengerTicketTestKeys.newPair());

        try (ConfigurableApplicationContext context = run(validSettings(key))) {
            assertThat(context.getBean(PassengerTokenIssuer.class)).isInstanceOf(KeycloakPassengerTokenIssuer.class);
            PassengerTicketProperties properties = context.getBean(PassengerTicketProperties.class);
            assertThat(properties.toString()).doesNotContain(key).contains("privateKey=***");
        }
        assertThat(output.getAll()).doesNotContain(key);
    }

    @Test
    void refusesToStartWithAnInvalidKeyWithoutRepeatingIt(CapturedOutput output) {
        String notBase64 = "cle-invalide-a-ne-jamais-recopier";
        String rsa = PassengerTicketTestKeys.rsaEncodedPrivateKey();
        String p384 = PassengerTicketTestKeys.encodedPrivateKey(PassengerTicketTestKeys.pair("secp384r1"));

        for (String key : List.of(notBase64, rsa, p384)) {
            Throwable failure = startupFailure(validSettings(key));

            assertThat(failure).hasRootCauseInstanceOf(IllegalStateException.class);
            assertThat(rootMessage(failure)).contains("fidju.account.passenger-ticket.private-key")
                    .contains("FIDJU_ACCOUNT_PASSENGER_TICKET_PRIVATE_KEY");
            assertThat(trace(failure)).doesNotContain(key);
        }
        assertThat(output.getAll()).doesNotContain(notBase64).doesNotContain(rsa).doesNotContain(p384);
    }

    @Test
    void refusesToStartWhenANeighbourSettingIsMissingWithAKeyPresent() {
        String key = PassengerTicketTestKeys.encodedPrivateKey(PassengerTicketTestKeys.newPair());

        assertMissing(key, "issuer", "fidju.account.passenger-ticket.issuer");
        assertMissing(key, "audience", "fidju.account.passenger-ticket.audience");
        assertMissing(key, "server-url", "fidju.account.passenger-ticket.server-url");
        assertMissing(key, "realm", "fidju.account.passenger-ticket.realm");
    }

    @Test
    void refusesToStartWithAnInvalidServerUrlOrTimeout() {
        String key = PassengerTicketTestKeys.encodedPrivateKey(PassengerTicketTestKeys.newPair());

        for (String url : List.of("keycloak:8080/auth", "ftp://keycloak/auth", "http://", "http://k/auth?x=1", "http://u:p@k/auth")) {
            Throwable failure = startupFailure(with(validSettings(key), "server-url=" + url));
            assertThat(rootMessage(failure)).contains("fidju.account.passenger-ticket.server-url");
            assertThat(trace(failure)).doesNotContain(key);
        }
        assertThat(rootMessage(startupFailure(with(validSettings(key), "read-timeout=0s"))))
                .contains("fidju.account.passenger-ticket.read-timeout");
        assertThat(rootMessage(startupFailure(with(validSettings(key), "connect-timeout=10m"))))
                .contains("fidju.account.passenger-ticket.connect-timeout");
    }

    private void assertMissing(String key, String name, String property) {
        String[] settings = validSettings(key);
        List<String> without = new ArrayList<>();
        for (String setting : settings) {
            if (!setting.startsWith(PREFIX + name + "=")) {
                without.add(setting);
            }
        }
        without.add(PREFIX + name + "=");
        Throwable failure = startupFailure(without.toArray(String[]::new));

        assertThat(rootMessage(failure)).contains(property);
        assertThat(trace(failure)).doesNotContain(key);
    }

    private static String[] validSettings(String key) {
        return new String[] {
            PREFIX + "private-key=" + key,
            PREFIX + "issuer=" + PassengerTicketTestKeys.ISSUER,
            PREFIX + "audience=" + PassengerTicketTestKeys.AUDIENCE,
            PREFIX + "server-url=http://keycloak.test/auth"
        };
    }

    /**
     * Réglages où {@code extra} (« nom=valeur ») remplace la valeur du même nom. L'ajouter en double ne la remplacerait pas :
     * Spring joint par une virgule les valeurs d'un argument répété, ce qui donne une adresse encore valide.
     */
    private static String[] with(String[] settings, String extra) {
        String name = PREFIX + extra.substring(0, extra.indexOf('=') + 1);
        List<String> all = new ArrayList<>();
        for (String setting : settings) {
            if (!setting.startsWith(name)) {
                all.add(setting);
            }
        }
        all.add(PREFIX + extra);
        return all.toArray(String[]::new);
    }

    private static Throwable startupFailure(String... arguments) {
        return org.assertj.core.api.Assertions.catchThrowable(() -> {
            try (ConfigurableApplicationContext context = run(arguments)) {
                // Ne doit pas démarrer.
            }
        });
    }

    private static String rootMessage(Throwable failure) {
        assertThat(failure).as("le démarrage devait échouer").isNotNull();
        Throwable root = failure;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getMessage();
    }

    /** Message, trace et causes, avec le message de chacune. */
    private static String trace(Throwable failure) {
        StringWriter text = new StringWriter();
        failure.printStackTrace(new PrintWriter(text));
        return text.toString();
    }

    /** Profil par défaut, base de test ; réglages en arguments de ligne de commande (prioritaires sur les fichiers). */
    private static ConfigurableApplicationContext run(String... arguments) {
        List<String> all = new ArrayList<>();
        all.add("--server.port=0");
        all.addAll(List.of(TestDatabase.commandLineArguments()));
        all.addAll(List.of(arguments));
        return new SpringApplicationBuilder(FidjuApplication.class).run(all.toArray(String[]::new));
    }
}
