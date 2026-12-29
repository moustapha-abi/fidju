package sn.fidju.account.security;

import java.util.UUID;

/**
 * Ce que le filtre des comptes désactivés lit des demandes de suppression : sa seule exception (contrat,
 * {@code requestMyAccountDeletion}, « Idempotence et réponse perdue » : le renvoi, avec la même clé, de la demande qui a
 * désactivé le compte) et les comptes effacés, qui n'ont plus de ligne dans l'annuaire. Implémentée par le module
 * Comptes.
 */
public interface DeletionReplayAccess {

    String TERMS_PATH = "/api/v1/me/deletion-terms";

    String REQUEST_PATH = "/api/v1/me/deletion-request";

    /** Vrai si la demande en cours de ce compte a été faite avec cette clé. */
    boolean isReplayOfDeletion(UUID userId, UUID idempotencyKey);

    /** Vrai si les données de ce compte ont été effacées à la suite d'une demande. */
    boolean isErasedAccount(UUID userId);
}
