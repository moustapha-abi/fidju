-- L1-PAY-01 (issue #199) : trace des lectures du motif d'écart d'un encaissement en espèces hors de la vue de caisse
-- (getPayment, listRidePayments, lastPayment de listUnpaidRides ; contrat 3.12.0, schéma Payment ; ADR 0063, décision
-- 18, sur le modèle de V27 : ADR 0046 et 0048).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent
-- des droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici. Les droits plus étroits sur
-- payment_discrepancy_read_traces sont posés par le rappel afterMigrate.sql (SELECT, INSERT et DELETE pour la purge ;
-- ni UPDATE ni TRUNCATE).
--
-- Une ligne par réponse 200 qui rend au moins un motif non nul à un gestionnaire de flotte ou à un administrateur (page
-- suivante d'une liste comprise), écrite dans la transaction de la lecture : qui a lu (sub du jeton), quand (heure du
-- cœur, UTC), quelle opération et les identifiants des paiements dont un motif non nul est rendu. Rien d'autre
-- (minimisation) : jamais le motif, ni montant, ni nom, ni curseur. Une ligne n'est jamais modifiée ; elle est supprimée
-- 3 mois après la lecture (PaymentDiscrepancyReadTracePurge).
--
-- Pas de clé étrangère vers payments : la trace d'une lecture doit survivre au paiement lu pendant toute sa durée de
-- conservation. Identifiants UUID v7 générés par le cœur, sans valeur par défaut.

CREATE TABLE payment_discrepancy_read_traces (
    id                  uuid        NOT NULL,
    accessed_by_user_id uuid        NOT NULL,
    accessed_at         timestamptz NOT NULL,
    operation           text        NOT NULL,
    payment_ids         uuid[]      NOT NULL,
    CONSTRAINT payment_discrepancy_read_traces_pk PRIMARY KEY (id),
    CONSTRAINT payment_discrepancy_read_traces_operation_ck
        CHECK (operation IN ('getPayment', 'listRidePayments', 'listUnpaidRides')),
    CONSTRAINT payment_discrepancy_read_traces_payment_ids_ck CHECK (cardinality(payment_ids) >= 1)
);

-- Purge des lignes échues (accessed_at < limite de conservation).
CREATE INDEX payment_discrepancy_read_traces_accessed_at_idx ON payment_discrepancy_read_traces (accessed_at);

COMMENT ON TABLE payment_discrepancy_read_traces IS
    'Trace des lectures du motif d''écart hors de la vue de caisse (getPayment, listRidePayments, listUnpaidRides,'
    ' ADR 0063 décision 18) : qui, quand, quelle opération, quels paiements ; jamais le motif ; conservée 3 mois.';
COMMENT ON COLUMN payment_discrepancy_read_traces.accessed_by_user_id IS
    'Lecteur : identifiant du compte Keycloak (sub du jeton), jamais son nom ni son téléphone.';
COMMENT ON COLUMN payment_discrepancy_read_traces.accessed_at IS 'Heure de la lecture, horloge du cœur (UTC).';
COMMENT ON COLUMN payment_discrepancy_read_traces.operation IS 'operationId du contrat qui a rendu le motif.';
COMMENT ON COLUMN payment_discrepancy_read_traces.payment_ids IS
    'Identifiants des paiements dont un motif non nul a été rendu par la réponse.';
