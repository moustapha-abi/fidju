-- L1-DSP-02, partie 1 (issue #154) : bascule en dispatch opérateur, file des demandes sans chauffeur
-- (listUnassignedRides) et attribution manuelle (assignRideManually).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent
-- des droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici.
--
-- Colonne ajoutée : l'heure d'attribution (Ride.acceptedAt du contrat), heure de réception par le serveur. Le chauffeur,
-- le véhicule et le service attribués reprennent les colonnes driver_id, vehicle_id et shift_id de V10 ; l'index unique
-- rides_active_driver_uk (V10) empêche déjà d'attribuer une seconde course active au même chauffeur, même entre
-- requêtes concurrentes. La note du chauffeur n'est pas enregistrée sur la course (ADR 0033).

ALTER TABLE rides
    ADD COLUMN accepted_at timestamptz;

ALTER TABLE rides
    -- Une course attribuée ou prise en charge a toujours son chauffeur, son véhicule et son service : course hélée dès
    -- sa création (rides_hailed_ck), course attribuée par l'opérateur à partir de ACCEPTEE.
    ADD CONSTRAINT rides_assigned_ck CHECK (
        status NOT IN ('ACCEPTEE', 'SUR_PLACE', 'EN_COURSE')
        OR (driver_id IS NOT NULL AND vehicle_id IS NOT NULL AND shift_id IS NOT NULL));

-- File des demandes sans chauffeur (listUnassignedRides) : courses DISPATCH_OPERATEUR, des plus anciennes aux plus
-- récentes.
CREATE INDEX rides_awaiting_operator_idx ON rides (created_at, id) WHERE status = 'DISPATCH_OPERATEUR';

COMMENT ON COLUMN rides.accepted_at IS 'Heure de réception de l''attribution (passage à ACCEPTEE) par le serveur.';
