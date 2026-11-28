-- L1-ACC-02 (issue #83) : désactivation et réactivation d'un compte chauffeur ou back-office (deactivateUser,
-- activateUser). Le journal d'audit des appels d'administration Keycloak (V17 ; constat C22, issue #52) reçoit trois
-- nouvelles actions :
--
-- - DISABLE_USER : compte désactivé dans Keycloak (deactivateUser) ;
-- - ENABLE_USER  : compte réactivé dans Keycloak (activateUser) ;
-- - LOGOUT_USER  : sessions Keycloak du compte révoquées (deactivateUser).
--
-- Ce journal garde, pour chaque appel, l'auteur (sub du jeton de l'administrateur), l'heure du serveur (UTC), le compte
-- visé, l'action et le résultat : il tient lieu de journal de l'action d'administration (qui, quand, compte visé,
-- action). Il ne contient ni mot de passe, ni jeton, ni donnée personnelle (seulement des identifiants). Les droits de
-- fidju_app sur la table ne changent pas (afterMigrate.sql : ajout seul).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju : aucun GRANT ici.

ALTER TABLE keycloak_admin_calls DROP CONSTRAINT keycloak_admin_calls_action_ck;

ALTER TABLE keycloak_admin_calls ADD CONSTRAINT keycloak_admin_calls_action_ck CHECK (
    action IN ('CREATE_USER', 'FIND_USER', 'ASSIGN_REALM_ROLES', 'DELETE_USER', 'DISABLE_USER', 'ENABLE_USER',
               'LOGOUT_USER'));
