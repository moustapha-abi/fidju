package sn.fidju.notification;

import java.util.UUID;

/**
 * Enregistrement contrôlé d'une installation, prêt à être écrit.
 *
 * <p>Porte le jeton FCM, donnée personnelle : aucun {@code toString()} ne le montre.
 */
record PushDeviceOrder(UUID installationId, PushPlatform platform, PushApp app, String pushToken, String appVersion) {

    @Override
    public String toString() {
        return "PushDeviceOrder[installationId=" + installationId + ", platform=" + platform + ", app=" + app
                + ", pushToken masqué, appVersion=" + appVersion + "]";
    }
}
