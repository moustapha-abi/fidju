-- L1-ACC-03 (issue #93) : effacement du compte passager à l'échéance (contrat d'API 3.33.0,
-- AccountDeletionRequest.erasedAt). La ligne du compte est supprimée de users : aucune colonne de users ne change.
--
-- Exécutée par Flyway sous le rôle fidju_migration ; aucun GRANT ici.

ALTER TABLE account_deletion_requests
    ADD COLUMN erased_at timestamptz,
    ADD CONSTRAINT account_deletion_requests_erased_ck CHECK (erased_at IS NULL OR status = 'DATA_ERASED');

-- Lu à chaque requête d'un jeton sans compte local (refus 401 d'un compte effacé) : l'index des demandes en cours (V65)
-- ne couvre pas les demandes effacées.
CREATE INDEX account_deletion_requests_erased_idx ON account_deletion_requests (user_id)
    WHERE status = 'DATA_ERASED';
