-- L1-TRK-02, partie 1 : registre des alertes du module tracking (issue #202 ; schéma Alert du contrat ; ADR 0015).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent des
-- droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici. La version 21 est réservée par
-- une autre pull request (#200), d'où le numéro 22.
--
-- Une ligne par alerte, tous types du contrat (AlertType) : seul TABLET_SILENT est produit pour l'instant, mais le
-- registre et ses contrôles couvrent déjà les autres types, que les stories suivantes produiront (evenements-modules.md,
-- section 3.4 : tracking tient le registre de toutes les alertes). Identifiant UUID v7 généré par le cœur, sans valeur
-- par défaut (ADR 0015) ; instants en timestamptz ; position en geography(Point, 4326). Aucune valeur métier ici (ni
-- délai, ni durée de conservation).

CREATE TABLE alerts (
    id                      uuid                   NOT NULL,
    type                    varchar(32)            NOT NULL,
    status                  varchar(16)            NOT NULL,
    vehicle_id              uuid,
    driver_id               uuid,
    shift_id                uuid,
    ride_id                 uuid,
    position                geography(Point, 4326),
    position_recorded_at    timestamptz,
    created_at              timestamptz            NOT NULL,
    acknowledged_at         timestamptz,
    acknowledged_by_id      uuid,
    acknowledged_by_role    varchar(20),
    acknowledgement_comment varchar(1000),
    resolved_at             timestamptz,
    CONSTRAINT alerts_pk PRIMARY KEY (id),
    -- Véhicule et service connus ; ni l'un ni l'autre ne sont supprimés par le cœur. La course et le chauffeur ne sont
    -- pas liés par une clé étrangère : la course appartient au module ride, qui dépend de tracking, et le chauffeur est
    -- un compte Keycloak repris tel quel (ADR 0015).
    CONSTRAINT alerts_vehicle_fk FOREIGN KEY (vehicle_id) REFERENCES vehicles (id),
    CONSTRAINT alerts_shift_fk FOREIGN KEY (shift_id) REFERENCES shifts (id),
    -- AlertType et AlertStatus du contrat.
    CONSTRAINT alerts_type_ck CHECK (type IN ('TABLET_SILENT', 'OUT_OF_ZONE', 'OFF_DUTY_MOVEMENT', 'SAFETY',
        'MAINTENANCE_DUE', 'DRIVER_LICENSE_EXPIRING', 'OFF_SCHEDULE_SHIFT')),
    CONSTRAINT alerts_status_ck CHECK (status IN ('OPEN', 'ACKNOWLEDGED', 'RESOLVED')),
    -- Cycle de vie : OPEN sans accusé ni résolution ; ACKNOWLEDGED avec accusé, sans résolution ; RESOLVED avec sa
    -- résolution (accusée auparavant ou non).
    CONSTRAINT alerts_status_lifecycle_ck CHECK (
        (status = 'OPEN' AND acknowledged_at IS NULL AND resolved_at IS NULL)
        OR (status = 'ACKNOWLEDGED' AND acknowledged_at IS NOT NULL AND resolved_at IS NULL)
        OR (status = 'RESOLVED' AND resolved_at IS NOT NULL)),
    -- Un accusé de réception porte toujours son auteur et son rôle (acknowledgeAlert : x-roles OPERATOR, FLEET_MANAGER,
    -- ADMIN) ; un commentaire n'existe qu'avec un accusé.
    CONSTRAINT alerts_acknowledgement_ck CHECK (
        (acknowledged_at IS NULL AND acknowledged_by_id IS NULL AND acknowledged_by_role IS NULL
            AND acknowledgement_comment IS NULL)
        OR (acknowledged_at IS NOT NULL AND acknowledged_by_id IS NOT NULL AND acknowledged_by_role IS NOT NULL)),
    CONSTRAINT alerts_acknowledged_by_role_ck
        CHECK (acknowledged_by_role IS NULL OR acknowledged_by_role IN ('OPERATOR', 'FLEET_MANAGER', 'ADMIN')),
    CONSTRAINT alerts_acknowledged_at_ck CHECK (acknowledged_at IS NULL OR acknowledged_at >= created_at),
    CONSTRAINT alerts_resolved_at_ck CHECK (resolved_at IS NULL OR resolved_at >= created_at),
    -- Une position va toujours avec son heure de mesure ; une alerte sans position (ni heure) est admise, par exemple
    -- une tablette silencieuse dont le service en cours n'a encore reçu aucune position.
    CONSTRAINT alerts_position_ck CHECK ((position IS NULL) = (position_recorded_at IS NULL)),
    -- Tablette silencieuse : toujours pendant un service, donc véhicule, chauffeur et service connus.
    CONSTRAINT alerts_tablet_silent_shift_ck CHECK (
        type <> 'TABLET_SILENT' OR (vehicle_id IS NOT NULL AND driver_id IS NOT NULL AND shift_id IS NOT NULL))
);

-- Une seule alerte « tablette silencieuse » non résolue (OPEN ou ACKNOWLEDGED) par véhicule. La détection insère avec
-- ON CONFLICT DO NOTHING sur cet index : deux détections concurrentes ne créent jamais de doublon.
CREATE UNIQUE INDEX alerts_tablet_silent_unresolved_vehicle_uk
    ON alerts (vehicle_id) WHERE type = 'TABLET_SILENT' AND status <> 'RESOLVED';

-- listAlerts : tri par date de création décroissante, puis par identifiant ; filtre par véhicule.
CREATE INDEX alerts_created_at_id_idx ON alerts (created_at DESC, id DESC);
CREATE INDEX alerts_vehicle_created_at_id_idx ON alerts (vehicle_id, created_at DESC, id DESC);

COMMENT ON TABLE alerts IS
    'Registre des alertes (L1-TRK-02 et suivantes) ; la position est une donnée de localisation de salarié, jamais journalisée.';
COMMENT ON COLUMN alerts.position IS
    'Position WGS84 (SRID 4326) : pour une tablette silencieuse, dernière position du service en cours, jamais d''un service précédent ; nulle si ce service n''en a aucune.';
COMMENT ON COLUMN alerts.created_at IS 'Heure de création par le serveur (ADR 0015, point 6).';
COMMENT ON COLUMN alerts.acknowledged_by_id IS 'Auteur de l''accusé de réception : identifiant du compte Keycloak (sub).';
COMMENT ON COLUMN alerts.resolved_at IS 'Heure de la fermeture automatique par le serveur.';
