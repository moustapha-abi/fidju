-- L1-RID-02, partie 2 (issue #117) : course saisie par l'opérateur (createOperatorRide) et liste des courses
-- (listRides).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent
-- des droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici.
--
-- Colonnes ajoutées : seulement celles qu'une course saisie par l'opérateur renseigne (schémas OperatorRideCreate et
-- Ride du contrat) : libellé et repère du départ (Place), client qui appelle (numéro, nom, langue des SMS),
-- estimation reprise et indication pour le chauffeur. Pas de code promotionnel (L1-PRC-02 non réalisé : aucune
-- estimation n'en porte), ni de lien vers un compte passager (createPassengerRide, L1-RID-01, pas encore réalisée).
--
-- Données personnelles : numéro et nom du client, indication libre pour le chauffeur ; jamais journalisés par le cœur.
-- Leur durée de conservation suit le registre des traitements (T2), à appliquer par une story dédiée.

ALTER TABLE rides
    ADD COLUMN pickup_label       varchar(200),
    ADD COLUMN pickup_landmark_id uuid,
    ADD COLUMN customer_phone     varchar(13),
    ADD COLUMN customer_name      varchar(100),
    ADD COLUMN customer_language  varchar(2),
    ADD COLUMN price_estimate_id  uuid,
    ADD COLUMN driver_note        varchar(500);

ALTER TABLE rides
    -- Numéro du client au format du contrat (PhoneNumber).
    ADD CONSTRAINT rides_customer_phone_ck CHECK (customer_phone IS NULL OR customer_phone ~ '^\+221[0-9]{9}$'),
    -- Language du contrat.
    ADD CONSTRAINT rides_customer_language_ck CHECK (customer_language IS NULL OR customer_language IN ('fr', 'wo')),
    -- Client saisi seulement par l'opérateur : nom, langue et indication n'existent qu'avec un numéro de client.
    ADD CONSTRAINT rides_customer_ck CHECK (
        customer_phone IS NOT NULL
        OR (customer_name IS NULL AND customer_language IS NULL AND driver_note IS NULL)),
    -- Course saisie par l'opérateur : numéro du client, estimation reprise et arrivée toujours connus (contrat :
    -- customerPhone, priceEstimateId et dropoff obligatoires dans OperatorRideCreate).
    ADD CONSTRAINT rides_operator_ck CHECK (
        origin <> 'OPERATEUR'
        OR (customer_phone IS NOT NULL AND price_estimate_id IS NOT NULL AND dropoff_point IS NOT NULL));

-- Pas de clé étrangère vers price_estimates : les estimations échues seront purgées (durée de conservation encore à
-- fixer) alors que la course garde l'identifiant de l'estimation reprise (Ride.priceEstimateId).

-- Liste des courses (listRides) : tri par création décroissante, filtre par numéro du client au back-office.
CREATE INDEX rides_created_at_idx ON rides (created_at DESC, id DESC);
CREATE INDEX rides_customer_phone_created_at_idx ON rides (customer_phone, created_at DESC, id DESC)
    WHERE customer_phone IS NOT NULL;

COMMENT ON COLUMN rides.pickup_label IS 'Libellé du départ (Place.label), tel que reçu (donnée de position : jamais journalisée).';
COMMENT ON COLUMN rides.pickup_landmark_id IS 'Repère choisi pour le départ (Place.landmarkId), tel que reçu.';
COMMENT ON COLUMN rides.customer_phone IS 'Numéro du client saisi par l''opérateur (donnée personnelle : jamais journalisée).';
COMMENT ON COLUMN rides.customer_name IS 'Nom du client saisi par l''opérateur (donnée personnelle : jamais journalisée).';
COMMENT ON COLUMN rides.customer_language IS 'Langue des SMS de la course saisie par l''opérateur (fr ou wo).';
COMMENT ON COLUMN rides.price_estimate_id IS 'Estimation dont le prix annoncé, la réduction et le montant dû sont repris.';
COMMENT ON COLUMN rides.driver_note IS 'Indication pour le chauffeur saisie par l''opérateur (OperatorRideCreate.note).';
