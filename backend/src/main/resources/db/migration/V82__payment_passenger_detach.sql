-- L1-ACC-03 (issue #93) : à l'échéance de la suppression d'un compte passager, ses paiements ne sont plus rattachés à ce
-- compte (PaymentPassengerDataEraser, module payment). La pièce comptable reste : course, mode, statut, montants, dates.
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Aucun GRANT ici : fidju_app a déjà
-- UPDATE sur payments (droits par défaut). Aucune donnée n'est modifiée par cette migration.
--
-- Réponses mémorisées du compte supprimées et autres tables du module (remboursements, reçus, envois, notifications Wave,
-- traces, paramètres) : aucun changement de schéma pour elles.

ALTER TABLE payments ADD COLUMN passenger_detached_at timestamptz;

COMMENT ON COLUMN payments.passenger_detached_at IS
    'Heure à laquelle le paiement a été détaché du compte passager supprimé (L1-ACC-03) ; NULL sinon.';
COMMENT ON COLUMN payments.recorded_by_user_id IS
    'Auteur : identifiant du compte Keycloak (sub du jeton) ; NULL aussi pour un auteur passager détaché.';

-- Auteur (V21). Nom gardé. Sans la marque, rien ne change : compte et rôle ensemble, ou aucun. Avec la marque : auteur
-- passager, sans compte.
ALTER TABLE payments DROP CONSTRAINT payments_recorded_by_ck;
ALTER TABLE payments ADD CONSTRAINT payments_recorded_by_ck CHECK (
    (passenger_detached_at IS NULL AND (recorded_by_user_id IS NULL) = (recorded_by_role IS NULL))
    OR (passenger_detached_at IS NOT NULL
        AND recorded_by_role IS NOT DISTINCT FROM 'PASSENGER'
        AND recorded_by_user_id IS NULL));
