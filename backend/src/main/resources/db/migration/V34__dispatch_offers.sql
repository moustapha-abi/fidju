-- L1-DSP-01 (issue #358, partie 4a) : propositions de course aux chauffeurs (attribution automatique).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent des
-- droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici. La version 33 est réservée par la
-- pull request #357 (alerte de sortie de zone, non fusionnée) ; la version 32 (paramètres d'attribution) est sur main.
--
-- dispatch_offers : une ligne par proposition faite à un chauffeur pour une course, du statut PENDING (en attente de
-- réponse) à l'un des statuts finaux EXPIRED (délai dépassé), WITHDRAWN (la course n'est plus en recherche : annulée,
-- attribuée à la main, basculée chez l'opérateur), ACCEPTED et DECLINED (réponses du chauffeur, routes de la partie
-- 4b), comme DispatchOfferStatus du contrat. La ligne est son propre journal : heure de la proposition, heure de la
-- clôture et statut final ; elle n'est jamais supprimée par le cœur.
--
-- Aucune valeur métier ici : ni rayon, ni délai, ni nombre de tentatives (paramètres d'administration, V32). L'échéance
-- expires_at est calculée par le cœur à la proposition à partir du délai en vigueur à cet instant.
--
-- Aucune coordonnée : la proposition ne garde que le temps d'arrivée et la distance d'itinéraire estimés (OSRM) ; le
-- départ de la course se relit dans rides (donnée de position, jamais journalisée).

CREATE TABLE dispatch_offers (
    id                     uuid        NOT NULL,
    ride_id                uuid        NOT NULL,
    driver_id              uuid        NOT NULL,
    vehicle_id             uuid        NOT NULL,
    shift_id               uuid        NOT NULL,
    attempt                integer     NOT NULL,
    status                 varchar(10) NOT NULL,
    pickup_eta_seconds     integer     NOT NULL,
    pickup_distance_meters integer     NOT NULL,
    offered_at             timestamptz NOT NULL,
    expires_at             timestamptz NOT NULL,
    closed_at              timestamptz,
    CONSTRAINT dispatch_offers_pk PRIMARY KEY (id),
    CONSTRAINT dispatch_offers_ride_fk FOREIGN KEY (ride_id) REFERENCES rides (id),
    CONSTRAINT dispatch_offers_vehicle_fk FOREIGN KEY (vehicle_id) REFERENCES vehicles (id),
    CONSTRAINT dispatch_offers_shift_fk FOREIGN KEY (shift_id) REFERENCES shifts (id),
    -- Rang de la proposition pour la course (DispatchOffer.attempt, minimum 1) : un seul par rang.
    CONSTRAINT dispatch_offers_ride_attempt_uk UNIQUE (ride_id, attempt),
    CONSTRAINT dispatch_offers_attempt_ck CHECK (attempt >= 1),
    CONSTRAINT dispatch_offers_status_ck CHECK (status IN ('PENDING', 'ACCEPTED', 'DECLINED', 'EXPIRED', 'WITHDRAWN')),
    CONSTRAINT dispatch_offers_eta_ck CHECK (pickup_eta_seconds >= 0 AND pickup_distance_meters >= 0),
    CONSTRAINT dispatch_offers_expiry_ck CHECK (expires_at > offered_at),
    -- Une proposition en attente n'a pas d'heure de clôture ; toute autre en a une.
    CONSTRAINT dispatch_offers_closed_ck CHECK ((status = 'PENDING') = (closed_at IS NULL))
);

-- Une seule proposition en attente par course, et une seule par chauffeur : la course n'est proposée qu'à un
-- chauffeur à la fois, et un chauffeur n'a qu'une carte « Nouvelle course » à la fois (websocket.md, section 3.6).
CREATE UNIQUE INDEX dispatch_offers_ride_pending_uk ON dispatch_offers (ride_id) WHERE status = 'PENDING';
CREATE UNIQUE INDEX dispatch_offers_driver_pending_uk ON dispatch_offers (driver_id) WHERE status = 'PENDING';

-- Propositions échues à clore (tâche d'expiration), de la plus ancienne échéance à la plus récente.
CREATE INDEX dispatch_offers_pending_expires_at_idx ON dispatch_offers (expires_at) WHERE status = 'PENDING';

COMMENT ON TABLE dispatch_offers IS
    'Propositions de course aux chauffeurs (L1-DSP-01) : une ligne par proposition, de PENDING à son statut final ; aucune coordonnée.';
COMMENT ON COLUMN dispatch_offers.driver_id IS 'Chauffeur : identifiant du compte Keycloak (sub du jeton, ADR 0015).';
COMMENT ON COLUMN dispatch_offers.attempt IS 'Rang de la proposition pour la course, à partir de 1 (DispatchOffer.attempt).';
COMMENT ON COLUMN dispatch_offers.status IS 'DispatchOfferStatus du contrat : PENDING, ACCEPTED, DECLINED, EXPIRED, WITHDRAWN.';
COMMENT ON COLUMN dispatch_offers.pickup_eta_seconds IS 'Temps d''arrivée estimé du chauffeur au départ (itinéraire OSRM), en secondes.';
COMMENT ON COLUMN dispatch_offers.pickup_distance_meters IS 'Distance d''itinéraire du chauffeur au départ (OSRM), en mètres.';
COMMENT ON COLUMN dispatch_offers.offered_at IS 'Heure de la proposition, horloge du cœur (UTC).';
COMMENT ON COLUMN dispatch_offers.expires_at IS 'Fin du délai de réponse (UTC) : heure de la proposition plus le délai en vigueur alors.';
COMMENT ON COLUMN dispatch_offers.closed_at IS 'Heure de la clôture (UTC), NULL tant que la proposition est en attente.';
