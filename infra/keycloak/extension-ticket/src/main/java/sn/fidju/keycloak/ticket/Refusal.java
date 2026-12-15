package sn.fidju.keycloak.ticket;

/**
 * Motifs de refus d'un ticket. Le motif précis ne va qu'aux événements de Keycloak (champ « error »,
 * jamais le ticket) ; le cœur reçoit toujours {@link #CODE_TICKET_REFUSED}, quel que soit le motif,
 * pour qu'un ticket refusé ne renseigne ni sur la clé, ni sur le compte.
 */
public enum Refusal {
    NO_PARAMETER,
    AMBIGUOUS_PARAMETER,
    TOO_LONG,
    MALFORMED,
    BAD_ALGORITHM,
    UNKNOWN_KEY,
    BAD_SIGNATURE,
    NO_VALID_KEY,
    BAD_CONFIGURATION,
    MISSING_CLAIM,
    BAD_CLAIM,
    BAD_ISSUER,
    BAD_AUDIENCE,
    BAD_LIFETIME,
    EXPIRED,
    NOT_YET_VALID,
    ISSUED_BEFORE_START,
    REPLAYED,
    STORE_FAILURE,
    WRONG_CLIENT,
    UNKNOWN_SUBJECT;

    /** Code rendu au cœur pour tout refus portant sur le ticket (champ error_description). */
    public static final String CODE_TICKET_REFUSED = "fidju_ticket_refused";

    /** Valeur du champ « error » de l'événement Keycloak (motif seulement, aucune donnée du ticket). */
    public String eventError() {
        return "fidju_ticket_" + name().toLowerCase(java.util.Locale.ROOT);
    }
}
