-- L1-RID-04, partie 1 (issue #151) : annulation d'une course avec motif (cancelRide).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent
-- des droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici. Le numéro V12 est réservé
-- par une autre pull request encore ouverte.
--
-- Colonnes ajoutées : celles du schéma RideCancellationInfo du contrat (auteur et son rôle, motif, statut de départ,
-- heure d'annulation par le serveur). Le motif n'est pas recopié dans le journal ride_events : une course n'est annulée
-- qu'une fois, et RideEvent.reason de l'événement vers ANNULEE se relira ici (listRideEvents, pas encore réalisée).
-- La position facultative du corps RideCancellation n'a aucune colonne (minimisation : aucun consommateur), mais elle
-- entre dans l'empreinte SHA-256 non salée de ride_idempotent_requests.request_hash : la position n'est conservée
-- qu'au travers de l'empreinte d'idempotence ; c'est une pseudonymisation, pas une anonymisation, supprimée avec la
-- clé (#115).
--
-- Données personnelles : le motif est un texte libre, qui peut en contenir ; jamais journalisé par le cœur. Sa durée
-- de conservation suit celle de la course (registre des traitements, ADR 0030), à appliquer par une story dédiée.

ALTER TABLE rides
    ADD COLUMN cancelled_at          timestamptz,
    ADD COLUMN cancelled_by_user_id  uuid,
    ADD COLUMN cancelled_by_role     varchar(20),
    ADD COLUMN cancellation_reason   varchar(500),
    ADD COLUMN cancelled_from_status varchar(20);

ALTER TABLE rides
    -- Annulation renseignée si et seulement si la course est ANNULEE, et alors complète : heure, auteur, rôle, motif et
    -- statut de départ (RideCancellationInfo : cancelledBy, reason et cancelledAt obligatoires).
    ADD CONSTRAINT rides_cancellation_ck CHECK (
        (status = 'ANNULEE'
            AND cancelled_at IS NOT NULL
            AND cancelled_by_user_id IS NOT NULL
            AND cancelled_by_role IS NOT NULL
            AND cancellation_reason IS NOT NULL
            AND cancelled_from_status IS NOT NULL)
        OR (status <> 'ANNULEE'
            AND cancelled_at IS NULL
            AND cancelled_by_user_id IS NULL
            AND cancelled_by_role IS NULL
            AND cancellation_reason IS NULL
            AND cancelled_from_status IS NULL)),
    -- Auteurs de cancelRide (x-roles : PASSENGER, DRIVER, OPERATOR) ; toujours un compte, jamais le système.
    ADD CONSTRAINT rides_cancelled_by_role_ck CHECK (
        cancelled_by_role IS NULL OR cancelled_by_role IN ('PASSENGER', 'DRIVER', 'OPERATOR')),
    -- Statuts annulables du contrat : jusqu'à la prise en charge.
    ADD CONSTRAINT rides_cancelled_from_status_ck CHECK (
        cancelled_from_status IS NULL
        OR cancelled_from_status IN ('DEMANDEE', 'RECHERCHE', 'DISPATCH_OPERATEUR', 'ACCEPTEE', 'SUR_PLACE')),
    -- RideCancellation.reason : de 1 à 500 caractères (la longueur de varchar(500) est déjà comptée en caractères).
    ADD CONSTRAINT rides_cancellation_reason_ck CHECK (
        cancellation_reason IS NULL OR char_length(cancellation_reason) >= 1);

COMMENT ON COLUMN rides.cancelled_at IS 'Heure de réception de l''annulation par le serveur (RideCancellationInfo.cancelledAt).';
COMMENT ON COLUMN rides.cancelled_by_user_id IS 'Auteur de l''annulation : identifiant du compte Keycloak (sub du jeton).';
COMMENT ON COLUMN rides.cancelled_by_role IS 'Rôle du contrat sous lequel l''auteur a annulé (PASSENGER, DRIVER ou OPERATOR).';
COMMENT ON COLUMN rides.cancellation_reason IS 'Motif d''annulation, texte libre (donnée personnelle possible : jamais journalisée).';
COMMENT ON COLUMN rides.cancelled_from_status IS 'Statut de la course au moment de l''annulation.';
