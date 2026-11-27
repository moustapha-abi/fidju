package sn.fidju.tracking;

/**
 * Interface fournisseur (SPI) du module Suivi : prévenue de la position en service d'un véhicule après chaque lot de
 * positions qui apporte un point en service plus récent que le dernier connu ({@code docs/conception/evenements-modules.md},
 * section 3.4). Implémentée par le module {@code ride}, qui en tire {@code DRIVER_POSITION} et le temps d'arrivée
 * estimé du passager ; le module Suivi ne dépend pas du module Courses.
 *
 * <p>Appel par {@code tracking}, <strong>après validation</strong> de la transaction qui enregistre le lot, hors de
 * toute transaction, sur le fil de la requête, et hors registre de publications : un observateur qui échoue ne remet
 * en cause ni le lot enregistré ni les autres observateurs (l'échec est journalisé par sa classe seulement). Un
 * observateur ne doit rien journaliser de la position.
 */
public interface VehiclePositionObserver {

    /** Position en service du véhicule, jamais {@code null}. */
    void onVehiclePosition(VehiclePositionUpdate update);
}
