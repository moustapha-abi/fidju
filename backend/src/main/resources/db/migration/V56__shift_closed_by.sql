-- L1-DRV-01 et L1-TRK-01, fermeture d'un service oublié par le gestionnaire (issue #735, ADR 0021, contrat 3.27.0 ;
-- suit V55__passenger_keycloak_usernames.sql).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent des
-- droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici.
--
-- Deux colonnes sur le service, écrites dans la transaction de la fermeture (docs/conception/evenements-modules.md,
-- « Fermeture par le gestionnaire ») :
--   - closed_by_role : rôle de l'auteur de la fermeture, DRIVER (closeShift) ou FLEET_MANAGER (closeShiftByManager) ;
--     vide tant que le service est ouvert. Alimente Shift.closedByRole, rendu par toutes les lectures du service ;
--   - closed_by_user_id : identifiant du compte du gestionnaire (sub du jeton), vide pour une fermeture par le
--     chauffeur. Donnée personnelle du gestionnaire, rendue par aucune lecture du service : avec l'identifiant du
--     service et son heure de fin (ended_at), elle forme le journal de la fermeture.

ALTER TABLE shifts
    ADD COLUMN closed_by_role    varchar(20),
    ADD COLUMN closed_by_user_id uuid;

-- Les services déjà fermés l'ont été par leur chauffeur : seule route de fermeture avant cette migration.
UPDATE shifts SET closed_by_role = 'DRIVER' WHERE status = 'CLOSED';

ALTER TABLE shifts
    -- Rôles du contrat (Shift.closedByRole).
    ADD CONSTRAINT shifts_closed_by_role_ck CHECK (closed_by_role IS NULL OR closed_by_role IN ('DRIVER', 'FLEET_MANAGER')),
    -- Un service fermé a l'auteur de sa fermeture ; un service ouvert n'en a pas.
    ADD CONSTRAINT shifts_closed_by_status_ck CHECK ((status = 'CLOSED') = (closed_by_role IS NOT NULL)),
    -- Le compte du gestionnaire est connu si et seulement si la fermeture est celle d'un gestionnaire.
    ADD CONSTRAINT shifts_closed_by_user_ck CHECK (
        COALESCE(closed_by_role = 'FLEET_MANAGER', false) = (closed_by_user_id IS NOT NULL));

COMMENT ON COLUMN shifts.closed_by_role IS
    'Rôle de l''auteur de la fermeture : DRIVER ou FLEET_MANAGER ; vide si le service est ouvert (Shift.closedByRole).';
COMMENT ON COLUMN shifts.closed_by_user_id IS
    'Gestionnaire qui a fermé le service (sub du jeton) ; vide pour une fermeture par le chauffeur. Jamais rendu par l''API.';
