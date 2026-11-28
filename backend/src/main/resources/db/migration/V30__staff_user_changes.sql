-- L1-ACC-02 (issue #83) : modification d'un compte chauffeur ou back-office (updateUser,
-- PATCH /api/v1/admin/users/{userId} ; contrat : « Action journalisée »).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent
-- des droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici. Les droits plus étroits sur
-- staff_user_changes sont posés par le rappel afterMigrate.sql (SELECT et INSERT seuls).
--
-- 1. Journal des modifications d'un compte. Une ligne par réponse 200 de updateUser, écrite dans la transaction de la
--    modification : quel compte (user_id), qui (sub du jeton de l'administrateur), quand (heure du cœur, UTC) et quels
--    champs du schéma UserUpdate ont changé (noms seuls : phoneNumber, email, firstName, lastName, roles,
--    driverProfile.employeeNumber, driverProfile.licenseNumber). Aucune valeur, ni ancienne ni nouvelle
--    (minimisation) : ni numéro, ni courriel, ni nom, ni matricule, ni permis, ni rôle. Une ligne n'est jamais
--    modifiée. Liste vide possible : requête acceptée qui ne changeait rien.
--
--    Durée de conservation NON FIXÉE, comme pour staff_user_access_traces (question ouverte de l'ADR 0041) : aucune
--    purge, aucune durée supposée ici ; la purge et ses droits (DELETE pour fidju_app) viendront avec la décision.
--
--    Pas de clé étrangère vers users : la trace doit survivre au compte modifié comme au compte de l'auteur.
--    Identifiants UUID v7 générés par le cœur, sans valeur par défaut.
--
-- 2. Journal d'audit des appels d'administration Keycloak (V17, V29 ; constat C22, issue #52) : deux actions de plus.
--    - UPDATE_USER        : nom d'utilisateur (matricule ou numéro), prénom, nom ou courriel modifiés dans Keycloak ;
--    - REMOVE_REALM_ROLES : rôles de royaume retirés au compte, inscrits dans la colonne roles comme pour
--                           ASSIGN_REALM_ROLES.
--    Les droits de fidju_app sur la table ne changent pas (afterMigrate.sql : ajout seul).

CREATE TABLE staff_user_changes (
    id                 uuid          NOT NULL,
    user_id            uuid          NOT NULL,
    changed_by_user_id uuid          NOT NULL,
    changed_at         timestamptz   NOT NULL,
    changed_fields     varchar(40)[] NOT NULL,
    CONSTRAINT staff_user_changes_pk PRIMARY KEY (id),
    -- Noms des champs du schéma UserUpdate du contrat, et rien d'autre : aucune valeur ne peut s'y glisser.
    CONSTRAINT staff_user_changes_fields_ck CHECK (
        changed_fields <@ ARRAY['phoneNumber', 'email', 'firstName', 'lastName', 'roles',
                                'driverProfile.employeeNumber', 'driverProfile.licenseNumber']::varchar(40)[])
);

-- Lecture d'audit : modifications d'un compte, de la plus récente à la plus ancienne.
CREATE INDEX staff_user_changes_user_idx ON staff_user_changes (user_id, changed_at DESC);

COMMENT ON TABLE staff_user_changes IS
    'Journal des modifications d''un compte chauffeur ou back-office (updateUser, L1-ACC-02) : quel compte, qui, quand,'
    ' quels champs ; aucune valeur ; durée de conservation non fixée (question ouverte de l''ADR 0041), aucune purge.';
COMMENT ON COLUMN staff_user_changes.user_id IS 'Compte modifié (userId), sans clé étrangère : la trace survit au compte.';
COMMENT ON COLUMN staff_user_changes.changed_by_user_id IS
    'Auteur de la modification : identifiant du compte Keycloak de l''administrateur (sub du jeton).';
COMMENT ON COLUMN staff_user_changes.changed_at IS 'Heure de la modification, horloge du cœur (UTC).';
COMMENT ON COLUMN staff_user_changes.changed_fields IS
    'Noms des champs de UserUpdate dont la valeur a changé (jamais les valeurs) ; vide si rien n''a changé.';

ALTER TABLE keycloak_admin_calls DROP CONSTRAINT keycloak_admin_calls_action_ck;

ALTER TABLE keycloak_admin_calls ADD CONSTRAINT keycloak_admin_calls_action_ck CHECK (
    action IN ('CREATE_USER', 'FIND_USER', 'ASSIGN_REALM_ROLES', 'DELETE_USER', 'DISABLE_USER', 'ENABLE_USER',
               'LOGOUT_USER', 'UPDATE_USER', 'REMOVE_REALM_ROLES'));

-- Les rôles ne figurent que sur une attribution ou un retrait de rôles.
ALTER TABLE keycloak_admin_calls DROP CONSTRAINT keycloak_admin_calls_roles_ck;

ALTER TABLE keycloak_admin_calls ADD CONSTRAINT keycloak_admin_calls_roles_ck CHECK (
    (action IN ('ASSIGN_REALM_ROLES', 'REMOVE_REALM_ROLES')) = (roles IS NOT NULL));
