-- Rappel Flyway « afterMigrate », joué sous fidju_migration après chaque migration, donc à chaque démarrage
-- du cœur, même sans migration en attente (constat C44 de la revue conformité de #86).
--
-- infra/recette/postgres/roles-coeur.sh accorde à fidju_app SELECT, INSERT, UPDATE et DELETE sur toutes les
-- tables du schéma fidju (droits par défaut et « GRANT ... ON ALL TABLES » rejoué à chaque déploiement, avant
-- le démarrage du cœur). L'historique de Flyway en hériterait : le rôle d'exécution pourrait modifier ou
-- supprimer versions et sommes de contrôle, et provoquer un refus de démarrage ou la réexécution d'une
-- migration. Le cœur n'en a pas besoin : seul Flyway le lit, sous fidju_migration. Les droits de fidju_app
-- sur l'historique sont donc retirés ici, au premier démarrage comme après chaque déploiement.
REVOKE ALL ON TABLE "${flyway:defaultSchema}"."${flyway:table}" FROM fidju_app;
