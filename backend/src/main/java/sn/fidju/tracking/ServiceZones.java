package sn.fidju.tracking;

import sn.fidju.shared.GeoPoint;

/**
 * API publique du module Suivi : appartenance d'un point à la zone de service
 * ({@code docs/conception/evenements-modules.md}, section 3.4). Sert à l'estimation du prix
 * ({@code createPriceEstimate}, {@code 422 OUTSIDE_SERVICE_AREA}) et à la destination d'une course hélée.
 *
 * <p>La zone de service est la réunion des zones de type {@code SERVICE}. Le contrat ne dit pas s'il peut y en avoir
 * plusieurs ; il n'en limite pas le nombre.
 */
public interface ServiceZones {

    /**
     * Vrai si le point est à l'intérieur d'une zone {@code SERVICE} ou sur son bord ({@code ST_Covers} de PostGIS).
     *
     * <p>Sans aucune zone {@code SERVICE} enregistrée, renvoie {@code false} : tout point est hors zone, et toute
     * estimation est refusée tant que la zone n'est pas tracée au back-office. Le contrat ne fixe pas ce cas ; c'est le
     * choix le plus prudent. Le point n'est jamais journalisé.
     */
    boolean isInServiceArea(GeoPoint point);
}
