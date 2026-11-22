package sn.fidju.notification;

import java.time.Instant;
import java.util.UUID;

/**
 * Schéma {@code PushDevice} du contrat : l'installation enregistrée. Ne porte jamais le jeton FCM.
 *
 * @param appVersion version de l'app, ou {@code null}
 * @param updatedAt dernier enregistrement du jeton (UTC)
 */
record PushDeviceView(UUID installationId, PushPlatform platform, PushApp app, String appVersion, Instant updatedAt) {}
