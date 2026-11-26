-- L1-PAY-02 (issue #268, partie 4) : échéance du paiement mobile, posée à la fin de la course (completeRide ;
-- Ride.mobilePaymentDeadlineAt, contrat 3.14.0).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent
-- des droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici. Cette migration ne dépend
-- d'aucune autre table que rides : elle est indépendante de V42.
--
-- Colonne ajoutée : l'échéance, heure de fin de course (heure du serveur) plus le délai d'attente du paiement mobile
-- en vigueur à cet instant (payment_settings.mobile_payment_timeout_seconds, V41). Elle est écrite une fois, au passage
-- à TERMINEE d'une course dont le mode de paiement prévu est mobile (WAVE ou ORANGE_MONEY) et dont le montant dû n'est
-- pas nul ; ensuite elle ne change plus (un changement du délai ne modifie pas une échéance posée).
--
-- NULL dans tous les autres cas : course en espèces, course réglée d'office (montant dû nul), course qui n'est pas
-- encore terminée, et course terminée avant la première saisie du délai (aucune valeur par défaut du délai, ADR 0009
-- et ADR 0061 ; la première saisie ne pose jamais d'échéance après coup). Aucun remplissage des courses existantes.
--
-- Donnée d'exploitation rattachée à la course (T2 et T5 du registre), pseudonymisée, sans position ni numéro.

ALTER TABLE rides ADD COLUMN mobile_payment_deadline_at timestamptz;

-- Une échéance n'existe que sur une course terminée (TERMINEE, ou PAYEE ensuite), prévue en paiement mobile et dont
-- le montant dû n'est pas nul (une course à montant dû nul est réglée d'office et n'attend aucun paiement).
ALTER TABLE rides ADD CONSTRAINT rides_mobile_payment_deadline_ck CHECK (
    mobile_payment_deadline_at IS NULL
    OR (status IN ('TERMINEE', 'PAYEE') AND payment_method <> 'CASH' AND amount_due_xof > 0));

COMMENT ON COLUMN rides.mobile_payment_deadline_at IS
    'Échéance du paiement mobile (Ride.mobilePaymentDeadlineAt) : fin de course + délai d''attente en vigueur à cet instant ; NULL pour une course en espèces, à montant dû nul, ou terminée sans délai saisi.';
