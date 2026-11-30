-- L1-RID-01, partie « cœur » (issue #287) : course commandée depuis l'app passager (createPassengerRide).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent
-- des droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici.
--
-- Colonne ajoutée : le compte du passager qui a commandé la course (Ride.passenger.id, RideStatusChanged.passengerId,
-- RideQueries.findParties). Identifiant du compte Keycloak (sub du jeton, ADR 0015), sans clé étrangère : comme
-- driver_id, il désigne un compte du fournisseur d'identité, pas une ligne de ce schéma. Les courses hélées et saisies
-- par l'opérateur n'ont pas de compte passager : NULL.
--
-- Anonymisation à 12 mois (V37, V38, L1-RID-05) : elle n'efface pas cette colonne. Le contrat garde passenger.id
-- (schéma Ride : « passenger.id est gardé », la course reste pseudonymisée) : ni rides_anonymized_ck ni
-- rides_anonymized_guard ne la citent, et aucune ligne n'est à y changer.
--
-- Donnée personnelle (pseudonyme du compte) : elle suit la durée de conservation de la course.

ALTER TABLE rides ADD COLUMN passenger_id uuid;

-- Course commandée depuis l'app : compte passager toujours connu. PostgreSQL évalue les contraintes CHECK dans l'ordre
-- alphabétique de leurs noms : ce nom les laisse après rides_amounts_ck et rides_customer_ck, que les tests de schéma
-- des autres règles attendent d'être les premières refusées.
ALTER TABLE rides ADD CONSTRAINT rides_passenger_app_ck CHECK (origin <> 'APP' OR passenger_id IS NOT NULL);

-- Courses d'un passager (lecture et liste du passager : tri par création décroissante, comme rides_created_at_idx) ;
-- partiel : seules les courses de l'app ont un compte passager.
CREATE INDEX rides_passenger_created_at_idx ON rides (passenger_id, created_at DESC, id DESC)
    WHERE passenger_id IS NOT NULL;

COMMENT ON COLUMN rides.passenger_id IS
    'Compte du passager qui a commandé la course (sub du jeton, Ride.passenger.id) ; NULL pour une course hélée ou saisie par l''opérateur. Gardé à l''anonymisation (contrat, schéma Ride).';
