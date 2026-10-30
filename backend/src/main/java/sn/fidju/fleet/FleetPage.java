package sn.fidju.fleet;

import java.util.List;

/**
 * Page d'une liste paginée par curseur (schémas {@code VehiclePage} et {@code TabletPage} du contrat).
 *
 * @param items éléments de la page, dans l'ordre de tri de l'opération
 * @param nextCursor curseur opaque de la page suivante, {@code null} sur la dernière page
 */
public record FleetPage<T>(List<T> items, String nextCursor) {

    public FleetPage {
        items = List.copyOf(items);
    }
}
