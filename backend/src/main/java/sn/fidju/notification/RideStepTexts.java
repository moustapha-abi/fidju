package sn.fidju.notification;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.PropertyResourceBundle;
import java.util.ResourceBundle;
import sn.fidju.ride.RideStatus;

/**
 * Textes des notifications push des étapes d'une course, lus dans {@code notification/push-messages.properties} (UTF-8,
 * français seul, ADR 0057). Trois étapes seulement : {@code ACCEPTEE}, {@code SUR_PLACE} et {@code TERMINEE} (L1-NOT-01).
 * Aucun texte ne porte de donnée personnelle.
 */
@org.springframework.stereotype.Component
final class RideStepTexts {

    static final String RESOURCE = "/notification/push-messages.properties";

    /** Titre et corps d'une notification. */
    record Text(String title, String body) {}

    private final ResourceBundle bundle;

    RideStepTexts() {
        try (InputStream stream = RideStepTexts.class.getResourceAsStream(RESOURCE)) {
            if (stream == null) {
                throw new IllegalStateException("Textes des notifications push introuvables.");
            }
            bundle = new PropertyResourceBundle(new InputStreamReader(stream, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new IllegalStateException("Textes des notifications push illisibles.");
        }
    }

    /** Vrai si le passage dans ce statut notifie le passager. */
    static boolean notifies(RideStatus status) {
        return status == RideStatus.ACCEPTEE || status == RideStatus.SUR_PLACE || status == RideStatus.TERMINEE;
    }

    /** Texte du statut, vide pour un statut qui ne notifie pas. */
    Optional<Text> forStatus(RideStatus status) {
        if (!notifies(status)) {
            return Optional.empty();
        }
        return Optional.of(
                new Text(bundle.getString("ride." + status.name() + ".title"), bundle.getString("ride." + status.name() + ".body")));
    }
}
