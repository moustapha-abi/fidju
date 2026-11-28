-- L1-DRV-02, partie 6 (issue #208) : trace d'accès aux encaissements d'une remise de caisse (listCashHandoverPayments,
-- contrat 3.5.1 ; ADR 0046, points 5 et 6).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent
-- des droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici. Les droits plus étroits sur
-- cash_handover_access_traces sont posés par le rappel afterMigrate.sql (SELECT, INSERT et DELETE pour la purge ;
-- ni UPDATE ni TRUNCATE).
--
-- Une ligne par réponse 200 de listCashHandoverPayments, page suivante comprise, écrite dans la transaction de la
-- lecture : qui a consulté (sub du jeton), quelle remise, quand (heure du cœur, UTC). Rien d'autre (minimisation) :
-- ni nom, ni téléphone, ni motif d'écart, ni montant, ni identifiant de paiement ou de course, ni curseur. Une ligne
-- n'est jamais modifiée ; elle est supprimée 3 mois après la consultation (CashHandoverAccessTracePurge).
--
-- Pas de clé étrangère vers cash_handovers : la trace d'une consultation doit survivre à la remise consultée pendant
-- toute sa durée de conservation, quelle que soit la règle de conservation des remises fixée plus tard (non fixée au
-- lot 1). Identifiants UUID v7 générés par le cœur, sans valeur par défaut.

CREATE TABLE cash_handover_access_traces (
    id                  uuid        NOT NULL,
    cash_handover_id    uuid        NOT NULL,
    accessed_by_user_id uuid        NOT NULL,
    accessed_at         timestamptz NOT NULL,
    CONSTRAINT cash_handover_access_traces_pk PRIMARY KEY (id)
);

-- Purge des lignes échues (accessed_at < limite de conservation).
CREATE INDEX cash_handover_access_traces_accessed_at_idx ON cash_handover_access_traces (accessed_at);
-- Lecture d'audit : consultations d'une remise, de la plus récente à la plus ancienne.
CREATE INDEX cash_handover_access_traces_handover_idx
    ON cash_handover_access_traces (cash_handover_id, accessed_at DESC);

COMMENT ON TABLE cash_handover_access_traces IS
    'Trace d''accès aux encaissements d''une remise de caisse (listCashHandoverPayments, L1-DRV-02, ADR 0046) :'
    ' qui, quelle remise, quand ; conservée 3 mois.';
COMMENT ON COLUMN cash_handover_access_traces.cash_handover_id IS 'Remise consultée (cashHandoverId).';
COMMENT ON COLUMN cash_handover_access_traces.accessed_by_user_id IS
    'Appelant : identifiant du compte Keycloak (sub du jeton), jamais son nom ni son téléphone.';
COMMENT ON COLUMN cash_handover_access_traces.accessed_at IS 'Heure de la consultation, horloge du cœur (UTC).';
