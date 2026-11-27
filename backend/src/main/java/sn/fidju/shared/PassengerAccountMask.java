package sn.fidju.shared;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Collection;
import java.util.Set;

/**
 * Vue du chauffeur : identifiant du compte passager masqué (ADR 0069, décision 3 ; contrat 3.15.0, section « Vue du
 * chauffeur : identifiant du compte passager masqué »). Retire d'un corps JSON déjà construit les champs qui portent
 * l'identifiant du compte d'un passager :
 *
 * <ul>
 *   <li>{@code passenger.id} (objet {@code Ride.passenger}, {@code Alert.passenger}) : clé retirée ;
 *   <li>{@code userId} d'un auteur de rôle {@code PASSENGER} ({@code actor}, {@code cancelledBy}, {@code recordedBy},
 *       {@code raisedBy}) : clé retirée, {@code role} reste ;
 *   <li>{@code targetUserId} d'une note ({@code Rating}) donnée par un chauffeur : la personne notée est le passager,
 *       la clé est écrite à {@code null} (champ requis et nullable).
 * </ul>
 *
 * <p>Sert au rejeu d'une réponse mémorisée par clé d'idempotence : le masquage est appliqué à la restitution, jamais au
 * corps stocké, qui peut avoir été mémorisé avant le contrat 3.15.0. Un champ masqué n'est jamais remplacé par une autre
 * valeur. Opération idempotente : masquer deux fois donne le même arbre.
 */
public final class PassengerAccountMask {

    private static final String PASSENGER_ROLE = "PASSENGER";
    private static final String DRIVER_ROLE = "DRIVER";

    /** Clés d'objets {@code Actor} qui peuvent avoir le passager pour auteur. */
    private static final Set<String> ACTOR_KEYS = Set.of("actor", "cancelledBy", "recordedBy", "raisedBy");

    private PassengerAccountMask() {}

    /**
     * Règle unique de décision : l'appelant reçoit-il la vue du chauffeur (identifiant du compte passager masqué) ?
     * Vrai pour un jeton qui porte {@code DRIVER} sans aucun des rôles du back-office qui ouvrent la lecture de la
     * ressource servie ({@code backOfficeReaders}) : le back-office l'emporte sur un jeton qui cumule les deux, mais
     * seulement par un rôle qui donne effectivement accès à la ressource (un {@code ADMIN} sans accès aux courses ne lève
     * pas le masquage d'une course). La décision sur le cumul de rôles est posée au product owner titulaire (option A :
     * {@code DRIVER} l'emporte ; option B : union des rôles) ; passer à l'option A se fait ici, en ne testant plus
     * {@code backOfficeReaders}. Tous les points de masquage des lectures partagées passent par cette méthode.
     *
     * @param roleNames noms des rôles du contrat ({@code DRIVER}, {@code OPERATOR}…), sans préfixe {@code ROLE_}
     * @param backOfficeReaders rôles du back-office qui lisent la ressource servie (ses {@code x-roles} hors
     *     {@code PASSENGER} et {@code DRIVER}), mêmes noms
     */
    public static boolean appliesTo(Collection<String> roleNames, Collection<String> backOfficeReaders) {
        return roleNames.contains(DRIVER_ROLE) && roleNames.stream().noneMatch(backOfficeReaders::contains);
    }

    /**
     * Masque {@code node} sur place et le rend (même instance).
     *
     * @param node corps JSON ; {@code null} est rendu tel quel
     */
    public static JsonNode applyTo(JsonNode node) {
        mask(node);
        return node;
    }

    private static void mask(JsonNode node) {
        if (node instanceof ObjectNode object) {
            if (object.path("passenger") instanceof ObjectNode passenger) {
                passenger.remove("id");
            }
            for (String key : ACTOR_KEYS) {
                if (object.path(key) instanceof ObjectNode actor
                        && PASSENGER_ROLE.equals(actor.path("role").asText(null))) {
                    actor.remove("userId");
                }
            }
            if (object.has("targetUserId") && DRIVER_ROLE.equals(object.path("rater").path("role").asText(null))) {
                object.putNull("targetUserId");
            }
            object.elements().forEachRemaining(PassengerAccountMask::mask);
        } else if (node instanceof ArrayNode array) {
            array.elements().forEachRemaining(PassengerAccountMask::mask);
        }
    }
}
