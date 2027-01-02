package sn.fidju.notification;

import java.sql.Types;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import sn.fidju.account.ActivePassengerLock;

/**
 * Installations push (L1-NOT-01, partie 1) : enregistrement ou renouvellement du jeton d'une installation pour le compte
 * connecté, et retrait. S'exécute dans la transaction ouverte par {@link PushDeviceIdempotency}, avec l'écriture de la
 * réponse mémorisée.
 *
 * <p>Le jeton FCM n'est ni journalisé ni renvoyé : il ne sort de la table que pour l'envoi des notifications
 * (partie suivante). Aucun journal applicatif n'est écrit ici.
 */
@Service
class PushDeviceService {

    /**
     * Enregistrement atomique : l'installation est créée, ou son jeton renouvelé par le même compte (libre), ou elle est
     * réattribuée au compte connecté si elle était rattachée à un autre, mais seulement avec le jeton déjà enregistré
     * (même appareil, téléphone partagé des chauffeurs, ADR 0056 ; registre T6, mesure R4). Autre compte et autre jeton :
     * la clause {@code WHERE} écarte la mise à jour, aucune ligne n'est rendue, la ligne reste inchangée (409). Une seule
     * ligne par installation. La date de rattachement ({@code created_at}) n'est conservée que si le compte ne change
     * pas.
     */
    private static final String UPSERT = "INSERT INTO fidju.push_devices AS d"
            + " (installation_id, user_id, platform, app, push_token, app_version, created_at, updated_at)"
            + " VALUES (:installationId, :userId, :platform, :app, :pushToken, :appVersion, :now, :now)"
            + " ON CONFLICT (installation_id) DO UPDATE SET"
            + " user_id = EXCLUDED.user_id, platform = EXCLUDED.platform, app = EXCLUDED.app,"
            + " push_token = EXCLUDED.push_token, app_version = EXCLUDED.app_version,"
            + " created_at = CASE WHEN d.user_id = EXCLUDED.user_id"
            + " THEN d.created_at ELSE EXCLUDED.created_at END,"
            + " updated_at = EXCLUDED.updated_at"
            + " WHERE d.user_id = EXCLUDED.user_id OR d.push_token = EXCLUDED.push_token"
            + " RETURNING installation_id, platform, app, app_version, updated_at";

    private static final String DELETE =
            "DELETE FROM fidju.push_devices WHERE installation_id = :installationId AND user_id = :userId";

    private final NamedParameterJdbcTemplate jdbc;
    private final Clock clock;
    private final ActivePassengerLock passengers;

    PushDeviceService(NamedParameterJdbcTemplate jdbc, Clock clock, ActivePassengerLock passengers) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.passengers = passengers;
    }

    /**
     * Enregistre ou renouvelle l'installation pour le compte de l'appelant ; rend l'installation sans son jeton.
     *
     * @throws PushDeviceException {@code 409 PUSH_DEVICE_OWNED_BY_ANOTHER_ACCOUNT} si l'installation est à un autre compte
     *     et que le jeton reçu diffère du jeton enregistré
     * @throws sn.fidju.account.PassengerAccountDisabledException compte passager désactivé (suppression demandée)
     */
    PushDeviceView register(PushDeviceCaller caller, PushDeviceOrder order) {
        // Sérialisé avec la suppression du compte (L1-ACC-03) : un enregistrement accepté par la sécurité juste avant la
        // demande ne recrée pas un jeton après la suppression de ceux du compte.
        if (caller.roles().contains("PASSENGER")) {
            passengers.lockActive(caller.userId());
        }
        OffsetDateTime now = clock.instant().truncatedTo(ChronoUnit.MILLIS).atOffset(ZoneOffset.UTC);
        MapSqlParameterSource parameters = new MapSqlParameterSource()
                .addValue("installationId", order.installationId())
                .addValue("userId", caller.userId())
                .addValue("platform", order.platform().name())
                .addValue("app", order.app().name())
                .addValue("pushToken", order.pushToken())
                .addValue("appVersion", order.appVersion(), Types.VARCHAR)
                .addValue("now", now, Types.TIMESTAMP_WITH_TIMEZONE);
        List<PushDeviceView> written = jdbc.query(UPSERT, parameters, (rs, row) -> new PushDeviceView(
                rs.getObject("installation_id", UUID.class),
                PushPlatform.valueOf(rs.getString("platform")),
                PushApp.valueOf(rs.getString("app")),
                rs.getString("app_version"),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant()));
        if (written.isEmpty()) {
            // Aucune ligne rendue : l'installation est à un autre compte et le jeton reçu n'est pas le sien. Ligne inchangée.
            throw PushDeviceException.ownedByAnotherAccount();
        }
        return written.get(0);
    }

    /**
     * Retire l'installation du compte de l'appelant, et d'elle seule : une installation absente, ou rattachée à un autre
     * compte, n'est pas touchée et le retrait réussit tout de même (le contrat répond {@code 204} dans tous les cas, sans
     * révéler l'existence de l'installation d'autrui).
     */
    void unregister(PushDeviceCaller caller, UUID installationId) {
        jdbc.update(
                DELETE,
                new MapSqlParameterSource()
                        .addValue("installationId", installationId)
                        .addValue("userId", caller.userId()));
    }
}
