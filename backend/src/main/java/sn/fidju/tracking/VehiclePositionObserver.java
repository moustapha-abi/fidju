package sn.fidju.tracking;

/**
 * Interface fournisseur (SPI) du module Suivi : prévenue de la position en service d'un véhicule après chaque lot de
 * positions qui apporte un point en service plus récent que le dernier connu ({@code docs/conception/evenements-modules.md},
 * section 3.4). Implémentée par le module {@code ride}, qui en tire {@code DRIVER_POSITION} et le temps d'arrivée
 * estimé du passager ; le module Suivi ne dépend pas du module Courses.
 *
 * <p>Appel par {@code tracking}, <strong>après validation</strong> de la transaction qui enregistre le lot, hors de
 * toute transaction, <strong>sur un fil de l'exécuteur du module, jamais sur celui de la requête</strong> (dont la
 * connexion est déjà restituée), et hors registre de publications : un observateur qui échoue ne remet en cause ni le
 * lot enregistré ni les autres observateurs (l'échec est journalisé par sa classe seulement). Pour un même véhicule,
 * les appels se font l'un après l'autre, dans l'ordre des heures de mesure ; si l'observateur est plus lent que
 * l'arrivée des positions, seule la plus récente en attente est conservée, et si l'exécuteur est saturé une position
 * peut être abandonnée : l'observateur ne doit pas en dépendre pour un état cumulatif. Un observateur ne doit rien
 * journaliser de la position.
 */
public interface VehiclePositionObserver {

    /** Position en service du véhicule, jamais {@code null}. */
    void onVehiclePosition(VehiclePositionUpdate update);
}
