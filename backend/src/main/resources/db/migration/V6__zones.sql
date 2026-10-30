-- L1-TRK-03, partie 1 : zones de service et zones interdites (issue #111 ; ADR 0007 : pas de zone de tarif).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent des
-- droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici (backend/README.md). La version 5
-- est réservée par une autre pull request (#109).
--
-- Colonnes : champs du schéma Zone du contrat (docs/api/openapi.yaml). Identifiant UUID v7 généré par le cœur, sans
-- valeur par défaut ; instants en timestamptz (ADR 0015). Le polygone est un geography(Polygon, 4326) de PostGIS
-- (extension créée par le superutilisateur à l'initialisation de la base, jamais par une migration ; types et fonctions
-- dans le schéma public, trouvés par le search_path des rôles du cœur).
--
-- Aucune zone n'est insérée ici : le polygone de la zone de service est tracé au back-office (issue #111).

CREATE TABLE zones (
    id         uuid                      NOT NULL,
    name       varchar(100)              NOT NULL,
    type       varchar(20)               NOT NULL,
    geometry   geography(Polygon, 4326)  NOT NULL,
    created_at timestamptz               NOT NULL,
    updated_at timestamptz               NOT NULL,
    CONSTRAINT zones_pk PRIMARY KEY (id),
    CONSTRAINT zones_name_not_blank_ck CHECK (btrim(name) <> ''),
    -- ZoneType du contrat : SERVICE (géofence) ou FORBIDDEN (modélisée, aucun traitement au lot 1).
    CONSTRAINT zones_type_ck CHECK (type IN ('SERVICE', 'FORBIDDEN')),
    -- Polygone valide au sens de PostGIS (pas d'auto-intersection, trous à l'intérieur de l'enveloppe…). Le cœur le
    -- vérifie avant d'écrire (422 ZONE_GEOMETRY_INVALID) ; la contrainte le garantit en dernier recours.
    CONSTRAINT zones_geometry_valid_ck CHECK (ST_IsValid(geometry::geometry)),
    CONSTRAINT zones_updated_at_ck CHECK (updated_at >= created_at)
);

-- Appartenance d'un point à la zone de service (ST_Covers), plus tard sortie de zone.
CREATE INDEX zones_geometry_gist ON zones USING gist (geometry);

-- listZones : tri par nom, filtre facultatif par type, pagination par clé (nom, identifiant).
CREATE INDEX zones_name_id_idx ON zones (name, id);
CREATE INDEX zones_type_name_id_idx ON zones (type, name, id);

COMMENT ON TABLE zones IS 'Zones de service et zones interdites, polygones tracés au back-office (L1-TRK-03).';
COMMENT ON COLUMN zones.type IS 'SERVICE ou FORBIDDEN ; ne change pas après la création (opération updateZone).';
COMMENT ON COLUMN zones.geometry IS 'Polygone WGS84 (SRID 4326), anneaux fermés, valide selon PostGIS.';
COMMENT ON COLUMN zones.updated_at IS 'Dernière modification du nom ou du polygone (Zone.updatedAt) ; date de création à défaut.';
