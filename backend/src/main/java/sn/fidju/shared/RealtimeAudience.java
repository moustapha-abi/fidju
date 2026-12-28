package sn.fidju.shared;

/**
 * Catégorie d'abonné d'une destination partagée entre plusieurs vues ({@code docs/api/websocket.md}, section 3.4,
 * « Filtrage de la destination partagée »). Un message publié pour une catégorie ne doit être remis qu'aux sessions de
 * cette catégorie : le filtre est fait par le serveur, jamais par le client.
 *
 * <p>Le module qui publie pose la catégorie du message dans l'en-tête interne {@link #HEADER} (en-tête de message
 * Spring, jamais un en-tête STOMP natif : il n'est pas écrit dans la trame envoyée au client) ; le contrôle d'accès
 * STOMP fixe la catégorie de chaque abonnement à l'abonnement et ne laisse passer, au canal sortant, que la vue de cette
 * catégorie.
 */
public enum RealtimeAudience {

    /** {@code OPERATOR}, {@code FLEET_MANAGER} et {@code SUPPORT}. */
    BACK_OFFICE,

    /** Le passager de la course. */
    PASSENGER,

    /**
     * Le chauffeur attribué à la course, sur le véhicule de sa tablette : vue dont l'identifiant du compte passager est
     * masqué (ADR 0069, décision 3).
     */
    DRIVER;

    /** En-tête interne du message qui porte la catégorie à laquelle il est destiné. */
    public static final String HEADER = "fidjuAudience";

    /**
     * En-tête interne du message adressé à un chauffeur sur sa file personnelle, qui porte l'identifiant du véhicule
     * auquel il est destiné ({@code websocket.md}, section 3.6 ; règle « Tablette appelante » du contrat). Comme
     * {@link #HEADER}, c'est un en-tête de message Spring, jamais un en-tête STOMP natif : il n'est pas écrit dans la
     * trame envoyée au client. Le contrôle d'accès STOMP ne remet le message qu'aux sessions dont la tablette est
     * associée à ce véhicule.
     */
    public static final String VEHICLE_HEADER = "fidjuVehicle";
}
