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

-- Historique du tarif (constat C78 de la revue conformité de #102). roles-coeur.sh redonne aussi UPDATE et DELETE
-- sur fares à chaque déploiement. Le cœur n'y fait qu'insérer une version et clore la version en vigueur : fidju_app
-- garde SELECT et INSERT, perd UPDATE, DELETE et TRUNCATE sur la table, et ne reçoit que UPDATE de la colonne
-- effective_until. Ce droit de colonne suffit au verrou de la version en vigueur (SELECT ... FOR UPDATE demande UPDATE
-- sur au moins une colonne) et à sa clôture (seule colonne modifiable de FareEntity). Le déclencheur
-- fares_history_guard (V3) refuse en plus, à tous les rôles, suppression, réouverture et réécriture d'une version.
--
-- La table existe toujours ici : afterMigrate n'est joué qu'après une migration réussie, et toute base migrée l'est
-- au moins jusqu'à V3. Une migration qui supprimerait ou renommerait fares devra adapter ces lignes dans la même pull
-- request : sinon ce rappel échoue et le cœur ne démarre pas, plutôt que de laisser des droits trop larges.
REVOKE UPDATE, DELETE, TRUNCATE ON TABLE "${flyway:defaultSchema}".fares FROM fidju_app;
GRANT UPDATE (effective_until) ON TABLE "${flyway:defaultSchema}".fares TO fidju_app;

-- Demandes de code SMS (réserve R104 de la revue conformité de #97, défense en profondeur sur le modèle de C78). Le
-- cœur n'y modifie que la fin d'une demande : consommation (consumed_at) et remplacement (superseded_at). fidju_app
-- garde SELECT, INSERT et DELETE (purge des demandes anciennes), perd UPDATE et TRUNCATE sur la table, et ne reçoit
-- que UPDATE de ces deux colonnes : même avec les identifiants de fidju_app, le numéro, le sel, l'empreinte ou
-- l'expiration d'une demande ne se réécrivent pas.
--
-- Même règle que pour fares : toute base migrée l'est au moins jusqu'à V4 ; une migration qui supprimerait ou
-- renommerait otp_requests adapte ces lignes dans la même pull request.
REVOKE UPDATE, TRUNCATE ON TABLE "${flyway:defaultSchema}".otp_requests FROM fidju_app;
GRANT UPDATE (consumed_at, superseded_at) ON TABLE "${flyway:defaultSchema}".otp_requests TO fidju_app;

-- Estimations du prix (L1-RID-02, partie 1, V8). Une estimation est écrite une fois et jamais modifiée : fidju_app garde
-- SELECT, INSERT et DELETE (purge des estimations échues, durée de conservation encore à fixer), perd UPDATE et
-- TRUNCATE. Même avec les identifiants de fidju_app, le prix, le tarif, l'auteur, le numéro ou l'expiration d'une
-- estimation ne se réécrivent pas.
--
-- Même règle que pour fares : toute base migrée l'est au moins jusqu'à V8 ; une migration qui supprimerait ou
-- renommerait price_estimates adapte ces lignes dans la même pull request.
REVOKE UPDATE, TRUNCATE ON TABLE "${flyway:defaultSchema}".price_estimates FROM fidju_app;
