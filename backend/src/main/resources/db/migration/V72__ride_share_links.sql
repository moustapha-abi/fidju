-- L1-RID-04 (issue #822, contrat 3.36.0, createRideShareLink) : liens de partage du trajet.
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent des
-- droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici. afterMigrate.sql retire UPDATE et
-- TRUNCATE : un lien ne se réécrit pas (l'échéance n'est jamais modifiée).
--
-- La table ne porte ni le jeton (seul son condensat SHA-256 est gardé), ni le numéro du proche, ni une copie du compte du
-- passager (lu sur la course), ni position. L'arrêt anticipé après la fin de la course se calcule à la lecture, d'après la
-- course : il n'est pas écrit ici. Les liens suivent la course : supprimés avec elle (ON DELETE CASCADE).

CREATE TABLE ride_share_links (
    id         uuid        NOT NULL,
    ride_id    uuid        NOT NULL,
    token_hash bytea       NOT NULL,
    created_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL,
    CONSTRAINT ride_share_links_pk PRIMARY KEY (id),
    CONSTRAINT ride_share_links_ride_fk FOREIGN KEY (ride_id) REFERENCES rides (id) ON DELETE CASCADE,
    CONSTRAINT ride_share_links_token_hash_uk UNIQUE (token_hash),
    CONSTRAINT ride_share_links_token_hash_ck CHECK (octet_length(token_hash) = 32),
    CONSTRAINT ride_share_links_expiry_ck CHECK (expires_at > created_at)
);

-- Limite de débit : liens récents d'une course, puis des courses d'un passager.
CREATE INDEX ride_share_links_ride_created_at_idx ON ride_share_links (ride_id, created_at DESC);

COMMENT ON TABLE ride_share_links IS
    'Liens de partage du trajet : condensat du jeton, course, création et échéance. Ni jeton, ni numéro du proche.';
