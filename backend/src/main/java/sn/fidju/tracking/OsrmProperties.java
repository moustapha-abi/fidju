package sn.fidju.tracking;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Paramètres de l'adaptateur OSRM (préfixe {@code fidju.routing.osrm}). Lus seulement quand
 * {@code fidju.routing.provider=osrm} ; avec le faux fournisseur, aucun n'est requis.
 *
 * <p>Aucune valeur par défaut pour l'adresse : c'est celle du serveur OSRM auto-hébergé de l'environnement (service
 * {@code osrm} de {@code infra/docker-compose.yml}). Les délais sont des valeurs techniques, pas des règles métier : une
 * panne d'OSRM ne doit pas retenir l'attribution d'une course.
 *
 * @param baseUrl adresse de base du serveur OSRM (variable {@code FIDJU_ROUTING_OSRM_BASE_URL}), sans chemin d'API
 * @param connectTimeout délai de connexion
 * @param readTimeout délai de réponse
 */
@ConfigurationProperties("fidju.routing.osrm")
record OsrmProperties(
        String baseUrl,
        @DefaultValue("1s") Duration connectTimeout,
        @DefaultValue("3s") Duration readTimeout) {}
