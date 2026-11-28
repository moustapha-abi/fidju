-- L1-ACC-02 (issue #83) : journal des consultations d'un compte chauffeur ou back-office (getUser,
-- GET /api/v1/admin/users/{userId} ; ADR 0041, point 7 ; dossier de conception, section 8).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent
-- des droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici. Les droits plus étroits sur
-- staff_user_access_traces sont posés par le rappel afterMigrate.sql (SELECT et INSERT seuls ; ni UPDATE, ni DELETE,
-- ni TRUNCATE, aucune purge n'étant prévue).
--
-- Une ligne par réponse 200 de getUser, écrite dans la transaction de la lecture : quel compte a été consulté (userId),
-- qui l'a consulté (sub du jeton), quand (heure du cœur, UTC). Rien d'autre (minimisation) : ni nom, ni matricule, ni
-- téléphone, ni courriel, ni numéro de permis, ni rôle, ni aucune des valeurs consultées. Une ligne n'est jamais
-- modifiée.
--
-- Durée de conservation NON FIXÉE : question ouverte de l'ADR 0041. Aucune purge n'existe et aucune durée n'est
-- supposée ici ; la purge et ses droits (DELETE pour fidju_app) viendront avec la décision qui fixera la durée.
--
-- Pas de clé étrangère vers users : la trace d'une consultation doit survivre au compte consulté comme au compte de
-- l'auteur. Identifiants UUID v7 générés par le cœur, sans valeur par défaut.

CREATE TABLE staff_user_access_traces (
    id                  uuid        NOT NULL,
    user_id             uuid        NOT NULL,
    accessed_by_user_id uuid        NOT NULL,
    accessed_at         timestamptz NOT NULL,
    CONSTRAINT staff_user_access_traces_pk PRIMARY KEY (id)
);

-- Lecture d'audit : consultations d'un compte, de la plus récente à la plus ancienne.
CREATE INDEX staff_user_access_traces_user_idx ON staff_user_access_traces (user_id, accessed_at DESC);

COMMENT ON TABLE staff_user_access_traces IS
    'Journal des consultations d''un compte chauffeur ou back-office (getUser, L1-ACC-02, ADR 0041, point 7) :'
    ' quel compte, qui, quand ; durée de conservation non fixée (question ouverte de l''ADR 0041), aucune purge.';
COMMENT ON COLUMN staff_user_access_traces.user_id IS
    'Compte consulté (userId), sans clé étrangère : la trace survit au compte.';
COMMENT ON COLUMN staff_user_access_traces.accessed_by_user_id IS
    'Auteur de la consultation : identifiant du compte Keycloak (sub du jeton), jamais son nom ni son téléphone.';
COMMENT ON COLUMN staff_user_access_traces.accessed_at IS 'Heure de la consultation, horloge du cœur (UTC).';
