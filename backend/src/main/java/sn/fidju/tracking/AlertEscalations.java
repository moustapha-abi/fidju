package sn.fidju.tracking;

import java.util.UUID;

/**
 * Escalade par SMS des alertes {@code SAFETY}, API publique du module Suivi (L1-SAF-01, partie 2b-2b) : le module
 * {@code tracking} tient le registre des alertes, donc leur statut et l'heure d'envoi du SMS ({@code escalatedBySmsAt}) ;
 * le module {@code safety} décide de l'échéance, des destinataires et de l'envoi.
 *
 * <p>Les deux méthodes s'appellent <b>dans une transaction de l'appelant</b> (elles la exigent) : {@link #claim} prend
 * un verrou de ligne sur l'alerte, tenu jusqu'à la fin de cette transaction, si bien que l'envoi du SMS puis la pose de
 * {@link #markEscalatedBySms} se font sous un même verrou, sans qu'un autre processus ne traite la même alerte entre-temps.
 */
public interface AlertEscalations {

    /** Ce que l'appelant peut faire d'une alerte à l'échéance de son escalade. */
    enum Claim {
        /** Alerte {@code OPEN} dont le SMS n'est pas parti : verrouillée, à escalader. */
        AWAITING,
        /** Alerte accusée, fermée ou déjà escaladée : rien à envoyer. */
        CLOSED,
        /** Alerte inconnue, d'un autre type, ou verrouillée par une autre transaction : ne pas l'attendre. */
        UNAVAILABLE
    }

    /**
     * Verrouille l'alerte {@code SAFETY} sans attendre ({@code SKIP LOCKED}) et dit si elle attend encore son SMS
     * d'escalade : {@code OPEN} (ni accusée ni fermée) et sans heure d'envoi.
     *
     * @throws org.springframework.transaction.IllegalTransactionStateException hors transaction
     */
    Claim claim(UUID alertId);

    /**
     * Numéro de flotte du véhicule de l'alerte {@code SAFETY}, lu au moment de l'envoi (saisie du gestionnaire, donc
     * à contrôler par l'appelant avant de l'écrire dans un SMS). Vide si l'alerte n'a pas de véhicule, si le véhicule
     * n'existe plus ou si son numéro de flotte est absent ou vide. Lecture seule ; ne lève rien pour un véhicule absent.
     */
    java.util.Optional<String> fleetNumber(UUID alertId);

    /**
     * Pose l'heure d'envoi du SMS d'escalade (heure du serveur, UTC) sur l'alerte verrouillée par {@link #claim}. Ne
     * publie rien : l'appelant appelle {@link #publishEscalated} une fois sa transaction validée.
     *
     * @throws IllegalStateException si l'alerte n'est pas une alerte {@code SAFETY} ou si son heure d'envoi est déjà posée
     * @throws org.springframework.transaction.IllegalTransactionStateException hors transaction
     */
    void markEscalatedBySms(UUID alertId);

    /**
     * Publie {@code ALERT_UPDATED} sur {@code /topic/alerts} pour l'alerte escaladée, avec la même vue que {@code getAlert}
     * (dont {@code escalatedBySmsAt}). À appeler <b>hors</b> de la transaction de l'escalade, après sa validation : la
     * méthode relit l'alerte dans sa propre transaction en lecture et le message part à la validation de cette lecture.
     * Une panne de la lecture (véhicule, chauffeur) n'a d'effet que sur ce message ; l'appelant la journalise sans
     * réessayer.
     */
    void publishEscalated(UUID alertId);
}
