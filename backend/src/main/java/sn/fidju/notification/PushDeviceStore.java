package sn.fidju.notification;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Lecture des installations push d'un compte pour l'envoi, retrait d'une installation dont le jeton est déclaré
 * invalide et retrait de toutes celles d'un compte supprimé (table {@code push_devices}, V35). Le jeton ne sort de la table que pour l'envoi ; il n'est jamais journalisé.
 */
@Repository
class PushDeviceStore {

    /** Installation de l'app passager à notifier. {@link #toString()} masque le jeton. */
    record Installation(UUID installationId, String pushToken) {

        @Override
        public String toString() {
            return "Installation[" + installationId + "]";
        }
    }

    private final NamedParameterJdbcTemplate jdbc;

    PushDeviceStore(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Installations de l'app passager du compte, dans un ordre stable. */
    List<Installation> passengerInstallations(UUID userId) {
        return jdbc.query(
                "SELECT installation_id, push_token FROM fidju.push_devices"
                        + " WHERE user_id = :userId AND app = 'PASSENGER' ORDER BY created_at, installation_id",
                new MapSqlParameterSource("userId", userId),
                (rs, row) -> new Installation(rs.getObject("installation_id", UUID.class), rs.getString("push_token")));
    }

    /** Supprime toutes les installations du compte ; rend leur nombre. */
    int removeAllOfAccount(UUID userId) {
        return jdbc.update(
                "DELETE FROM fidju.push_devices WHERE user_id = :userId", new MapSqlParameterSource("userId", userId));
    }

    /**
     * Supprime l'installation si elle porte encore ce jeton : un jeton renouvelé entre-temps par l'app n'est pas
     * supprimé.
     */
    boolean removeIfToken(UUID installationId, String pushToken) {
        return jdbc.update(
                        "DELETE FROM fidju.push_devices WHERE installation_id = :installationId AND push_token = :token",
                        new MapSqlParameterSource()
                                .addValue("installationId", installationId)
                                .addValue("token", pushToken))
                > 0;
    }
}
