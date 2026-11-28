package sn.fidju.fleet;

import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tablette d'un client émetteur de jeton (ADR 0040, point 3 ; {@code docs/conception/evenements-modules.md}, section
 * 3.2, « tablette d'un client émetteur ») : API publique du module, lue par la sécurité du cœur à chaque requête qui
 * fait valoir {@code DRIVER} ou {@code TABLET}.
 *
 * <p>Le client Keycloak d'une tablette se nomme {@code fidju-tablette-<tabletId>}, où {@code <tabletId>} est
 * l'identifiant de sa fiche en forme canonique (UUID en minuscules, 36 caractères). Aucune donnée envoyée par l'app
 * n'entre dans la résolution : seul l'identifiant du client émetteur, signé par Keycloak.
 *
 * <p>La fiche est relue en base à chaque appel, sans cache, pour que la révocation soit immédiate, y compris pour un
 * jeton déjà émis (contrat 3.2.0, section « Sécurité et rôles », point 3).
 */
@Service
public class TabletDirectory {

    /** Préfixe des clients de tablette (contrat 3.2.0, « Identité de la tablette »). */
    public static final String CLIENT_PREFIX = "fidju-tablette-";

    private static final Pattern TABLET_CLIENT = Pattern.compile(
            Pattern.quote(CLIENT_PREFIX) + "([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})");

    private final TabletRepository tablets;

    TabletDirectory(TabletRepository tablets) {
        this.tablets = tablets;
    }

    /**
     * Tablette dont le client émetteur est {@code clientId}.
     *
     * @return la tablette, révoquée ou non ; vide si {@code clientId} n'est pas un client de tablette (absent, autre
     *     client, identifiant mal formé ou pas en forme canonique) ou si aucune fiche ne porte cet identifiant
     */
    @Transactional(readOnly = true)
    public Optional<TabletIdentity> findByClientId(String clientId) {
        return tabletIdOf(clientId)
                .flatMap(tablets::findById)
                .map(tablet -> new TabletIdentity(
                        tablet.getId(), tablet.vehicleId(), tablet.associatedAt(), tablet.revokedAt()));
    }

    /** Identifiant de fiche porté par un identifiant de client de tablette ; vide pour tout autre client. */
    static Optional<UUID> tabletIdOf(String clientId) {
        if (clientId == null) {
            return Optional.empty();
        }
        Matcher matcher = TABLET_CLIENT.matcher(clientId);
        return matcher.matches() ? Optional.of(UUID.fromString(matcher.group(1))) : Optional.empty();
    }
}
