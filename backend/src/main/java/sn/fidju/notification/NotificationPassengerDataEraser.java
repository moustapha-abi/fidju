package sn.fidju.notification;

import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import sn.fidju.account.PassengerDataEraser;

/**
 * Effacement à l'échéance des données d'un compte passager tenues par le module Notifications (L1-ACC-03).
 *
 * <p>Tables du module :
 *
 * <ul>
 *   <li>{@code push_devices} (compte, jeton FCM) : lignes du compte supprimées (déjà fait à la demande, refait ici) ;
 *   <li>{@code notification_idempotent_requests} (compte, réponse mémorisée) : lignes du compte supprimées ;
 *   <li>{@code ride_push_notifications}, {@code ride_sms_notifications}, {@code receipt_sms_notifications} : gardées.
 *       Elles ne portent que des identifiants de course ou de demande d'envoi et des dates : ni compte, ni numéro, ni
 *       nom, ni texte.
 * </ul>
 *
 * <p>Idempotent. Un échec remonte à l'appelant, dont la transaction est annulée.
 */
@Component
class NotificationPassengerDataEraser implements PassengerDataEraser {

    private final PushDeviceStore devices;
    private final NamedParameterJdbcTemplate jdbc;

    NotificationPassengerDataEraser(PushDeviceStore devices, NamedParameterJdbcTemplate jdbc) {
        this.devices = devices;
        this.jdbc = jdbc;
    }

    @Override
    public OwningModule module() {
        return OwningModule.NOTIFICATION;
    }

    @Override
    @Transactional
    public void erase(UUID passengerId) {
        devices.removeAllOfAccount(passengerId);
        jdbc.update(
                "DELETE FROM fidju.notification_idempotent_requests WHERE caller_id = :callerId",
                new MapSqlParameterSource("callerId", passengerId));
    }
}
