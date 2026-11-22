package sn.fidju.notification;

import java.util.Arrays;
import java.util.UUID;

/**
 * Règles de {@code registerPushDevice} (L1-NOT-01, partie 1) : contrôle du corps et empreinte d'idempotence. Sans
 * accès à la base. Aucun message d'erreur ne reprend une valeur reçue, le jeton encore moins.
 */
final class PushDeviceRules {

    /** {@code maxLength} de {@code pushToken} dans le contrat. */
    static final int MAX_TOKEN_LENGTH = 4096;

    /** {@code maxLength} de {@code appVersion} dans le contrat. */
    static final int MAX_APP_VERSION_LENGTH = 30;

    private PushDeviceRules() {}

    /**
     * Contrôle du corps : {@code platform} et {@code app} obligatoires et dans leur énumération ; {@code pushToken}
     * obligatoire, non vide (ni fait d'espaces seuls) et d'au plus 4096 caractères ; {@code appVersion} facultative,
     * d'au plus 30 caractères (une valeur vide est lue comme absente). L'app doit être celle du rôle de l'appelant : une
     * app passager ne peut pas enregistrer une installation de l'app chauffeur, et inversement.
     *
     * @throws PushDeviceException {@code 400 VALIDATION_ERROR} sur le champ en cause
     */
    static PushDeviceOrder order(UUID installationId, PushDeviceRegistrationBody body, PushDeviceCaller caller) {
        PushPlatform platform = enumValue(PushPlatform.class, "platform", body.platform());
        PushApp app = enumValue(PushApp.class, "app", body.app());
        String token = body.pushToken();
        if (token == null || token.isBlank()) {
            throw PushDeviceException.invalid("pushToken", "Le champ pushToken est obligatoire.");
        }
        if (token.codePointCount(0, token.length()) > MAX_TOKEN_LENGTH) {
            throw PushDeviceException.invalid(
                    "pushToken", "Le champ pushToken ne peut pas dépasser " + MAX_TOKEN_LENGTH + " caractères.");
        }
        String version = body.appVersion() == null || body.appVersion().isEmpty() ? null : body.appVersion();
        if (version != null && version.codePointCount(0, version.length()) > MAX_APP_VERSION_LENGTH) {
            throw PushDeviceException.invalid(
                    "appVersion",
                    "Le champ appVersion ne peut pas dépasser " + MAX_APP_VERSION_LENGTH + " caractères.");
        }
        if (!caller.roles().contains(app.name())) {
            throw PushDeviceException.invalid("app", "L'app indiquée ne correspond pas au rôle de l'appelant.");
        }
        return new PushDeviceOrder(installationId, platform, app, token, version);
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, String field, String value) {
        if (value == null) {
            throw PushDeviceException.invalid(field, "Le champ " + field + " est obligatoire.");
        }
        return Arrays.stream(type.getEnumConstants())
                .filter(constant -> constant.name().equals(value))
                .findFirst()
                .orElseThrow(() -> PushDeviceException.invalid(
                        field,
                        "Le champ " + field + " doit valoir "
                                + String.join(" ou ", Arrays.stream(type.getEnumConstants()).map(Enum::name).toList())
                                + "."));
    }

    /**
     * Forme canonique de l'enregistrement pour l'idempotence : installation, plateforme, app, version et jeton. Seule son
     * empreinte SHA-256 est conservée : le jeton n'est pas lisible dans la table.
     */
    static String fingerprint(PushDeviceOrder order) {
        return "installationId=" + order.installationId() + "|platform=" + order.platform() + "|app=" + order.app()
                + "|appVersion=" + (order.appVersion() == null ? "-" : order.appVersion()) + "|pushToken="
                + order.pushToken();
    }

    /** Forme canonique du retrait pour l'idempotence. */
    static String fingerprint(UUID installationId) {
        return "installationId=" + installationId;
    }
}
