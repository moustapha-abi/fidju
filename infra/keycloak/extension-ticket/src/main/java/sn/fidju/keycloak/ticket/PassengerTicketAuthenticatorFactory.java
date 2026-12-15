package sn.fidju.keycloak.ticket;

import java.time.Instant;
import java.util.List;
import org.keycloak.Config;
import org.keycloak.authentication.Authenticator;
import org.keycloak.authentication.AuthenticatorFactory;
import org.keycloak.models.AuthenticationExecutionModel.Requirement;
import org.keycloak.models.KeycloakSession;
import org.keycloak.models.KeycloakSessionFactory;
import org.keycloak.provider.ProviderConfigProperty;

/** Déclare l'authentificateur « Ticket passager FIDJU » et ses réglages. */
public final class PassengerTicketAuthenticatorFactory implements AuthenticatorFactory {

    public static final String PROVIDER_ID = "fidju-passenger-ticket";

    static final String ISSUER = "issuer";
    static final String AUDIENCE = "audience";
    static final String CLIENT_ID = "client_id";
    static final String PUBLIC_KEYS = "public_keys";

    private static final List<ProviderConfigProperty> CONFIG = List.of(
            new ProviderConfigProperty(ISSUER, "Émetteur (iss)", "Valeur exacte de iss attendue dans le ticket.",
                    ProviderConfigProperty.STRING_TYPE, null),
            new ProviderConfigProperty(AUDIENCE, "Audience (aud)", "Valeur exacte, unique, de aud : propre à ce flux.",
                    ProviderConfigProperty.STRING_TYPE, null),
            new ProviderConfigProperty(CLIENT_ID, "Client", "Seul client qui peut présenter un ticket (fidju-passenger-app).",
                    ProviderConfigProperty.STRING_TYPE, null),
            new ProviderConfigProperty(PUBLIC_KEYS, "Clés publiques ES256",
                    "Clés publiques P-256 (X.509 SubjectPublicKeyInfo DER en Base64), au moins deux pendant une rotation. "
                            + "Aucune clé ou une clé invalide : tout ticket est refusé.",
                    ProviderConfigProperty.MULTIVALUED_STRING_TYPE, null));

    // Instant de démarrage du serveur : la fabrique est créée une fois, au lancement de Keycloak.
    private final long startedAtSeconds = Instant.now().getEpochSecond();

    @Override
    public void init(Config.Scope config) {
        // Rien.
    }

    @Override
    public void postInit(KeycloakSessionFactory factory) {
        // Rien.
    }

    @Override
    public Authenticator create(KeycloakSession session) {
        return new PassengerTicketAuthenticator(startedAtSeconds);
    }

    @Override
    public void close() {
        // Rien.
    }

    @Override
    public String getId() {
        return PROVIDER_ID;
    }

    @Override
    public String getDisplayType() {
        return "Ticket passager FIDJU";
    }

    @Override
    public String getReferenceCategory() {
        return "fidju-passenger-ticket";
    }

    @Override
    public boolean isConfigurable() {
        return true;
    }

    @Override
    public Requirement[] getRequirementChoices() {
        return new Requirement[] {Requirement.REQUIRED};
    }

    @Override
    public boolean isUserSetupAllowed() {
        return false;
    }

    @Override
    public String getHelpText() {
        return "Direct grant du client de l'app passager : échange un ticket signé par le cœur (ES256, usage unique, 60 s) "
                + "contre les jetons du passager. Ne lit ni identifiant ni mot de passe.";
    }

    @Override
    public List<ProviderConfigProperty> getConfigProperties() {
        return CONFIG;
    }
}
