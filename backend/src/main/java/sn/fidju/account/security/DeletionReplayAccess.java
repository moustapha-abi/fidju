package sn.fidju.account.security;

import java.util.UUID;

/**
 * Seule exception au refus d'un compte désactivé (contrat, {@code requestMyAccountDeletion}, « Idempotence et réponse
 * perdue ») : le renvoi, avec la même clé, de la demande de suppression qui a désactivé le compte. Implémentée par le
 * module Comptes.
 */
public interface DeletionReplayAccess {

    String TERMS_PATH = "/api/v1/me/deletion-terms";

    String REQUEST_PATH = "/api/v1/me/deletion-request";

    /** Vrai si la demande en cours de ce compte a été faite avec cette clé. */
    boolean isReplayOfDeletion(UUID userId, UUID idempotencyKey);
}
