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

-- Positions GPS (L1-TRK-01, partie 1, V9). Une position est écrite une fois et jamais modifiée : fidju_app garde
-- SELECT, INSERT et DELETE (purge par catégorie, ADR 0022, partie 2), perd UPDATE et TRUNCATE. Même avec les
-- identifiants de fidju_app, l'heure, le point, la catégorie ou le service d'une position ne se réécrivent pas.
-- TimescaleDB reporte les droits de l'hypertable sur ses morceaux, existants et futurs.
--
-- Même règle que pour fares : toute base migrée l'est au moins jusqu'à V9 ; une migration qui supprimerait ou
-- renommerait vehicle_positions adapte ces lignes dans la même pull request.
REVOKE UPDATE, TRUNCATE ON TABLE "${flyway:defaultSchema}".vehicle_positions FROM fidju_app;
-- Défense en profondeur (revue conformité) : chaque morceau existant est une table à part, que fidju_app pourrait
-- modifier directement. Le retrait est rejoué explicitement sur chacun, sans compter sur le report de TimescaleDB.
-- fidju_migration, propriétaire de l'hypertable, l'est aussi de ses morceaux.
DO $$
DECLARE
    chunk regclass;
BEGIN
    FOR chunk IN SELECT show_chunks('"${flyway:defaultSchema}".vehicle_positions'::regclass) LOOP
        EXECUTE format('REVOKE UPDATE, TRUNCATE ON TABLE %s FROM fidju_app', chunk);
    END LOOP;
END
$$;

-- Journal des transitions de statut des courses (L1-RID-03, partie 1, V10). Un événement de course est écrit une fois
-- et jamais modifié : fidju_app garde SELECT, INSERT et DELETE (purge selon les durées de l'ADR 0030, à venir), perd
-- UPDATE et TRUNCATE. Même avec les identifiants de fidju_app, le statut, l'auteur ou l'heure d'une transition ne se
-- réécrivent pas.
--
-- Même règle que pour fares : toute base migrée l'est au moins jusqu'à V10 ; une migration qui supprimerait ou
-- renommerait ride_events adapte ces lignes dans la même pull request.
REVOKE UPDATE, TRUNCATE ON TABLE "${flyway:defaultSchema}".ride_events FROM fidju_app;

-- Seule exception (L1-ACC-03, V80) : le retrait du compte d'un passager auteur à l'effacement de son compte. fidju_app ne
-- reçoit que UPDATE des colonnes actor_user_id et actor_detached_at ; le déclencheur ride_events_actor_guard refuse,
-- à tous les rôles, toute autre écriture de ces colonnes. Droit conditionnel, pour une base migrée en deçà de V80.
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM information_schema.columns
               WHERE table_schema = '${flyway:defaultSchema}' AND table_name = 'ride_events'
                 AND column_name = 'actor_detached_at') THEN
        GRANT UPDATE (actor_user_id, actor_detached_at) ON TABLE "${flyway:defaultSchema}".ride_events TO fidju_app;
    END IF;
END
$$;

-- Journal des créneaux planifiés (L1-DRV-04, partie 1, V12). Une action sur un créneau (création, modification,
-- annulation) est écrite une fois et jamais modifiée : fidju_app garde SELECT, INSERT et DELETE (purge future, durée de
-- conservation à fixer), perd UPDATE et TRUNCATE. Même avec les identifiants de fidju_app, l'auteur, l'heure ou les
-- états avant et après d'une action ne se réécrivent pas.
--
-- Même règle que pour fares : toute base migrée l'est au moins jusqu'à V12 ; une migration qui supprimerait ou
-- renommerait planned_shift_changes adapte ces lignes dans la même pull request.
REVOKE UPDATE, TRUNCATE ON TABLE "${flyway:defaultSchema}".planned_shift_changes FROM fidju_app;

-- Historique des entretiens réalisés (L1-FLT-02, partie 3, V14 ; même règle que price_estimates et ride_events,
-- constats C78 et R104). Un entretien est écrit une fois et jamais modifié : le cœur n'écrit jamais deux fois un
-- entretien. fidju_app garde SELECT, INSERT et DELETE, perd UPDATE et TRUNCATE. Même avec les identifiants de
-- fidju_app, le véhicule, le plan, la date, le kilométrage, l'auteur ou la description d'un entretien ne se
-- réécrivent pas. Seule exception : la correction du relevé de kilométrage d'un entretien (correctOdometerReading,
-- L1-FLT-02, partie 5a, V25) met à jour son kilométrage ; fidju_app ne reçoit que UPDATE de la colonne odometer_km,
-- comme effective_until sur fares. L'ancienne valeur reste dans le relevé invalidé (odometer_readings).
--
-- Même règle que pour fares : toute base migrée l'est au moins jusqu'à V14 ; une migration qui supprimerait ou
-- renommerait maintenance_records adapte ces lignes dans la même pull request.
REVOKE UPDATE, TRUNCATE ON TABLE "${flyway:defaultSchema}".maintenance_records FROM fidju_app;
GRANT UPDATE (odometer_km) ON TABLE "${flyway:defaultSchema}".maintenance_records TO fidju_app;

-- Journal d'audit des appels d'administration Keycloak (L1-ACC-02, partie 2a, V17 ; constat C22, issue #52 ; même
-- règle que ride_events et planned_shift_changes). Un appel est écrit une fois et jamais modifié : fidju_app garde
-- SELECT, INSERT et DELETE (purge future, durée de conservation à fixer), perd UPDATE et TRUNCATE. Même avec les
-- identifiants de fidju_app, l'auteur, l'action, le compte visé, le résultat ou l'heure d'un appel ne se réécrivent pas.
--
-- Même règle que pour fares : toute base migrée l'est au moins jusqu'à V17 ; une migration qui supprimerait ou
-- renommerait keycloak_admin_calls adapte ces lignes dans la même pull request.
REVOKE UPDATE, TRUNCATE ON TABLE "${flyway:defaultSchema}".keycloak_admin_calls FROM fidju_app;

-- Repères locaux (L1-RID-02, partie 4a, V20). Leur contenu ne change que par migration : fidju_app garde SELECT seul,
-- perd INSERT, UPDATE, DELETE et TRUNCATE. Même avec les identifiants de fidju_app, aucun repère ne s'ajoute, ne se
-- réécrit (nom, quartier, point) ni ne s'efface.
--
-- Contrairement aux tables ci-dessus, le retrait dépend de l'existence de la table : une base migrée jusqu'à une
-- version antérieure à V20 (test de migration arrêté à une version cible, comme celui de V18) n'a pas encore la table,
-- et rien n'y est alors à protéger. Une migration qui renommerait landmarks adapte ces lignes dans la même pull request.
DO $$
BEGIN
    IF to_regclass('"${flyway:defaultSchema}".landmarks') IS NOT NULL THEN
        REVOKE INSERT, UPDATE, DELETE, TRUNCATE ON TABLE "${flyway:defaultSchema}".landmarks FROM fidju_app;
    END IF;
END
$$;

-- Remises de caisse (L1-DRV-02, partie 1, V23 ; défense en profondeur sur le modèle de fares et otp_requests). Le cœur
-- crée une remise à la fermeture du service ; ensuite, il ne modifie que son calcul (recalcul du montant attendu tant
-- qu'elle attend sa validation) et sa validation par le gestionnaire (partie 2). fidju_app garde SELECT, INSERT et
-- DELETE (la durée de conservation des remises n'est pas fixée), perd UPDATE et TRUNCATE sur la table, et ne reçoit que
-- UPDATE de ces colonnes : même avec les identifiants de fidju_app, le service, le chauffeur, l'identifiant ou l'heure
-- de création d'une remise ne se réécrivent pas.
--
-- Même règle que pour landmarks : le retrait dépend de l'existence de la table, absente d'une base migrée jusqu'à une
-- version antérieure à V23 (test de migration arrêté à une version cible). Une migration qui renommerait
-- cash_handovers ou l'une de ces colonnes adapte ces lignes dans la même pull request.
DO $$
BEGIN
    IF to_regclass('"${flyway:defaultSchema}".cash_handovers') IS NOT NULL THEN
        REVOKE UPDATE, TRUNCATE ON TABLE "${flyway:defaultSchema}".cash_handovers FROM fidju_app;
        GRANT UPDATE (status, cash_ride_count, expected_amount_xof, declared_amount_xof, received_amount_xof,
            discrepancy_xof, comment, validated_by_user_id, validated_by_role, validated_at)
            ON TABLE "${flyway:defaultSchema}".cash_handovers TO fidju_app;
    END IF;
END
$$;

-- Journal des validations des remises de caisse (L1-DRV-02, partie 2, V24 ; même règle que ride_events et
-- planned_shift_changes). Une validation est écrite une fois et jamais modifiée ni supprimée : fidju_app garde SELECT et
-- INSERT, perd UPDATE, DELETE et TRUNCATE (constat 9 de la revue conformité de #215, issue #216). DELETE n'est pas gardé :
-- la durée de conservation des remises n'est pas fixée et aucune purge n'existe ; la purge, quand sa durée sera décidée,
-- rendra DELETE dans la même pull request. Même avec les identifiants de fidju_app, le valideur, l'heure, les montants ou
-- le commentaire d'une validation ne se réécrivent pas et aucune ligne ne s'efface.
-- La remise elle-même ne se modifie plus une fois validée (déclencheur cash_handovers_validated_guard, V24, qui vaut
-- pour tous les rôles).
--
-- Même règle que pour cash_handovers : le retrait dépend de l'existence de la table, absente d'une base migrée jusqu'à
-- une version antérieure à V24 (test de migration arrêté à une version cible). Une migration qui renommerait
-- cash_handover_validations adapte ces lignes dans la même pull request.
DO $$
BEGIN
    IF to_regclass('"${flyway:defaultSchema}".cash_handover_validations') IS NOT NULL THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON TABLE "${flyway:defaultSchema}".cash_handover_validations FROM fidju_app;
    END IF;
END
$$;

-- Relevés de kilométrage (L1-FLT-02, partie 5a, V25 ; défense en profondeur sur le modèle de cash_handovers). Un relevé
-- est écrit une fois ; la seule modification admise est son invalidation par une correction, et aucun relevé ne se
-- supprime. fidju_app garde SELECT et INSERT, perd UPDATE, DELETE et TRUNCATE sur la table (DELETE : constat 9 de la
-- revue conformité de #215, issue #216 ; la durée de conservation n'est pas fixée et aucune purge n'existe, la purge,
-- quand sa durée sera décidée, rendra DELETE dans la même pull request), et ne reçoit que UPDATE des colonnes de
-- l'invalidation : même avec les identifiants de fidju_app, le véhicule, le kilométrage, l'origine, l'auteur ou l'heure
-- d'un relevé ne se réécrivent pas et aucune ligne ne s'efface. Le déclencheur odometer_readings_guard (V25) refuse en plus, à tous les rôles, toute autre
-- modification et une seconde invalidation.
--
-- Même règle que pour cash_handovers : le retrait dépend de l'existence de la table, absente d'une base migrée jusqu'à
-- une version antérieure à V25. Une migration qui renommerait odometer_readings ou l'une de ces colonnes adapte ces
-- lignes dans la même pull request.
DO $$
BEGIN
    IF to_regclass('"${flyway:defaultSchema}".odometer_readings') IS NOT NULL THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON TABLE "${flyway:defaultSchema}".odometer_readings FROM fidju_app;
        GRANT UPDATE (status, invalidation_reason, invalidated_by_user_id, invalidated_by_role, invalidated_at,
            replacement_reading_id)
            ON TABLE "${flyway:defaultSchema}".odometer_readings TO fidju_app;
    END IF;
END
$$;

-- Trace d'accès aux encaissements d'une remise de caisse (L1-DRV-02, partie 6, V27 ; même règle que
-- planned_shift_changes). Une consultation est écrite une fois et jamais modifiée : fidju_app garde SELECT, INSERT et
-- DELETE, perd UPDATE et TRUNCATE. DELETE est gardé parce que la purge des lignes de plus de 3 mois (ADR 0046, point 6 ;
-- CashHandoverAccessTracePurge) est faite par le cœur, sous fidju_app, comme celle du journal des créneaux. Même avec
-- les identifiants de fidju_app, l'appelant, la remise ou l'heure d'une consultation ne se réécrivent pas.
--
-- Même règle que pour cash_handovers : le retrait dépend de l'existence de la table, absente d'une base migrée jusqu'à
-- une version antérieure à V27 (test de migration arrêté à une version cible). Une migration qui renommerait
-- cash_handover_access_traces adapte ces lignes dans la même pull request.
DO $$
BEGIN
    IF to_regclass('"${flyway:defaultSchema}".cash_handover_access_traces') IS NOT NULL THEN
        REVOKE UPDATE, TRUNCATE ON TABLE "${flyway:defaultSchema}".cash_handover_access_traces FROM fidju_app;
    END IF;
END
$$;

-- Journal des consultations d'un compte (getUser, L1-ACC-02, V28 ; ADR 0041, point 7). Une consultation est écrite une
-- fois et jamais modifiée ni supprimée : fidju_app garde SELECT et INSERT, perd UPDATE, DELETE et TRUNCATE. DELETE
-- n'est pas gardé, contrairement à cash_handover_access_traces : la durée de conservation n'est pas fixée (question
-- ouverte de l'ADR 0041) et aucune purge n'existe. Même avec les identifiants de fidju_app, le compte consulté,
-- l'auteur ou l'heure d'une consultation ne se réécrivent pas et aucune ligne ne s'efface. La purge, quand sa durée sera
-- décidée, rendra DELETE dans la même pull request.
--
-- Même règle que pour cash_handovers : le retrait dépend de l'existence de la table, absente d'une base migrée jusqu'à
-- une version antérieure à V28 (test de migration arrêté à une version cible). Une migration qui renommerait
-- staff_user_access_traces adapte ces lignes dans la même pull request.
DO $$
BEGIN
    IF to_regclass('"${flyway:defaultSchema}".staff_user_access_traces') IS NOT NULL THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON TABLE "${flyway:defaultSchema}".staff_user_access_traces FROM fidju_app;
    END IF;
END
$$;

-- Journal des modifications d'un compte (updateUser, L1-ACC-02, V30). Même règle que staff_user_access_traces : une
-- modification est écrite une fois et jamais modifiée ni supprimée ; fidju_app garde SELECT et INSERT, perd UPDATE,
-- DELETE et TRUNCATE. La durée de conservation n'est pas fixée (question ouverte de l'ADR 0041) et aucune purge
-- n'existe ; la purge, quand sa durée sera décidée, rendra DELETE dans la même pull request.
--
-- Le retrait dépend de l'existence de la table, absente d'une base migrée jusqu'à une version antérieure à V30 (test de
-- migration arrêté à une version cible). Une migration qui renommerait staff_user_changes adapte ces lignes dans la
-- même pull request.
DO $$
BEGIN
    IF to_regclass('"${flyway:defaultSchema}".staff_user_changes') IS NOT NULL THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON TABLE "${flyway:defaultSchema}".staff_user_changes FROM fidju_app;
    END IF;
END
$$;

-- Journal des paramètres d'attribution (updateDispatchSettings, L1-DSP-01, V32). Même règle que staff_user_changes : une
-- modification est écrite une fois et jamais modifiée ni supprimée ; fidju_app garde SELECT et INSERT, perd UPDATE,
-- DELETE et TRUNCATE. La durée de conservation n'est pas fixée et aucune purge n'existe. dispatch_settings, elle, reste
-- modifiable par fidju_app : le cœur y remplace l'ensemble des paramètres en vigueur.
--
-- Le retrait dépend de l'existence de la table, absente d'une base migrée jusqu'à une version antérieure à V32 (test de
-- migration arrêté à une version cible). Une migration qui renommerait dispatch_settings_changes adapte ces lignes dans
-- la même pull request.
DO $$
BEGIN
    IF to_regclass('"${flyway:defaultSchema}".dispatch_settings_changes') IS NOT NULL THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON TABLE "${flyway:defaultSchema}".dispatch_settings_changes FROM fidju_app;
    END IF;
END
$$;

-- Journal des paramètres de paiement (updatePaymentSettings, L1-PAY-02, V41). Même règle que dispatch_settings_changes :
-- une modification est écrite une fois et jamais modifiée ni supprimée ; fidju_app garde SELECT et INSERT, perd UPDATE,
-- DELETE et TRUNCATE. La durée de conservation n'est pas fixée et aucune purge n'existe. payment_settings, elle, reste
-- modifiable par fidju_app : le cœur y remplace l'ensemble des paramètres en vigueur.
--
-- Le retrait dépend de l'existence de la table, absente d'une base migrée jusqu'à une version antérieure à V41 (test de
-- migration arrêté à une version cible). Une migration qui renommerait payment_settings_changes adapte ces lignes dans
-- la même pull request.
DO $$
BEGIN
    IF to_regclass('"${flyway:defaultSchema}".payment_settings_changes') IS NOT NULL THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON TABLE "${flyway:defaultSchema}".payment_settings_changes FROM fidju_app;
    END IF;
    -- La ligne des paramètres : fidju_app garde SELECT, INSERT et UPDATE, perd DELETE et TRUNCATE. Supprimer la ligne
    -- remettrait le délai d'attente à null sans trace au journal.
    IF to_regclass('"${flyway:defaultSchema}".payment_settings') IS NOT NULL THEN
        REVOKE DELETE, TRUNCATE ON TABLE "${flyway:defaultSchema}".payment_settings FROM fidju_app;
    END IF;
END
$$;

-- Trace des lectures du motif d'écart hors de la vue de caisse (L1-PAY-01, V36 ; ADR 0063, décision 18). Même règle que
-- cash_handover_access_traces : une ligne est écrite une fois et jamais modifiée ; fidju_app garde SELECT, INSERT et
-- DELETE (purge à 3 mois), perd UPDATE et TRUNCATE.
--
-- Le retrait dépend de l'existence de la table, absente d'une base migrée jusqu'à une version antérieure à V36 (test de
-- migration arrêté à une version cible). Une migration qui renommerait payment_discrepancy_read_traces adapte ces
-- lignes dans la même pull request.
DO $$
BEGIN
    IF to_regclass('"${flyway:defaultSchema}".payment_discrepancy_read_traces') IS NOT NULL THEN
        REVOKE UPDATE, TRUNCATE ON TABLE "${flyway:defaultSchema}".payment_discrepancy_read_traces FROM fidju_app;
    END IF;
END
$$;

-- Notes de course (L1-SAF-02, V42). Une note est écrite une fois et jamais modifiée : fidju_app garde SELECT, INSERT et
-- DELETE (purge à 12 mois), perd UPDATE et TRUNCATE. Même avec les identifiants de fidju_app, la note, son auteur, sa
-- cible, son commentaire ou son horodatage ne se réécrivent pas : la fenêtre de la note du chauffeur ne peut pas être
-- falsifiée en rajeunissant une note.
--
-- Le retrait dépend de l'existence de la table, absente d'une base migrée jusqu'à une version antérieure à V42 (test de
-- migration arrêté à une version cible). Une migration qui renommerait ratings adapte ces lignes dans la même pull
-- request.
--
-- Exception (L1-ACC-03, effacement à l'échéance d'un compte passager) : UPDATE des seules colonnes qui rattachent la
-- note au compte et de son commentaire. La note, la course, le rôle de l'auteur et l'horodatage ne se réécrivent pas.
DO $$
BEGIN
    IF to_regclass('"${flyway:defaultSchema}".ratings') IS NOT NULL THEN
        REVOKE UPDATE, TRUNCATE ON TABLE "${flyway:defaultSchema}".ratings FROM fidju_app;
        GRANT UPDATE (rater_user_id, target_user_id, comment) ON TABLE "${flyway:defaultSchema}".ratings TO fidju_app;
    END IF;
END
$$;

-- Signalements après la course (L1-SAF-02, V49). Même règle que ratings : un signalement est écrit une fois et jamais
-- modifié ; fidju_app garde SELECT, INSERT et DELETE (purge à 12 mois), perd UPDATE et TRUNCATE. Le retrait dépend de
-- l'existence de la table, absente d'une base migrée jusqu'à une version antérieure à V49.
-- Exception (L1-ACC-03) : UPDATE du seul auteur, détaché du compte passager effacé.
DO $$
BEGIN
    IF to_regclass('"${flyway:defaultSchema}".ride_reports') IS NOT NULL THEN
        REVOKE UPDATE, TRUNCATE ON TABLE "${flyway:defaultSchema}".ride_reports FROM fidju_app;
        GRANT UPDATE (reporter_user_id) ON TABLE "${flyway:defaultSchema}".ride_reports TO fidju_app;
    END IF;
END
$$;

-- Journal des paramètres d'escalade des alertes de sécurité (updateSafetySettings, L1-SAF-01, V46). Même règle que
-- payment_settings_changes : une modification est écrite une fois et jamais modifiée ni supprimée ; fidju_app garde
-- SELECT et INSERT, perd UPDATE, DELETE et TRUNCATE. La durée de conservation n'est pas fixée et aucune purge n'existe.
-- safety_escalation_settings, elle, reste modifiable par fidju_app (le cœur y remplace l'ensemble des paramètres), sans
-- DELETE ni TRUNCATE : supprimer la ligne rendrait le 404 SAFETY_SETTINGS_NOT_SET sans trace au journal.
--
-- Le retrait dépend de l'existence des tables, absentes d'une base migrée jusqu'à une version antérieure à V46 (test de
-- migration arrêté à une version cible). Une migration qui renommerait ces tables adapte ces lignes dans la même pull
-- request.
DO $$
BEGIN
    IF to_regclass('"${flyway:defaultSchema}".safety_escalation_settings_changes') IS NOT NULL THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON TABLE "${flyway:defaultSchema}".safety_escalation_settings_changes FROM fidju_app;
    END IF;
    IF to_regclass('"${flyway:defaultSchema}".safety_escalation_settings') IS NOT NULL THEN
        REVOKE DELETE, TRUNCATE ON TABLE "${flyway:defaultSchema}".safety_escalation_settings FROM fidju_app;
    END IF;
END
$$;

-- Échéance d'escalade des alertes de sécurité (safety_alert_escalations, L1-SAF-01 partie 2b-2a, V47) : écrite une seule
-- fois à la création de l'alerte et jamais déplacée. fidju_app garde SELECT et INSERT, perd UPDATE, DELETE et TRUNCATE ;
-- la suppression en cascade depuis alerts (clé étrangère) reste possible, elle s'exécute avec les droits du propriétaire.
-- Le retrait dépend de l'existence de la table (base migrée jusqu'à une version antérieure à V47).
DO $$
BEGIN
    IF to_regclass('"${flyway:defaultSchema}".safety_alert_escalations') IS NOT NULL THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON TABLE "${flyway:defaultSchema}".safety_alert_escalations FROM fidju_app;
    END IF;
END
$$;

-- Issue de l'échéance d'escalade des alertes de sécurité (safety_alert_escalation_outcomes, L1-SAF-01 partie 2b-2b, V48) :
-- écrite une seule fois par la tâche d'envoi du SMS. fidju_app garde SELECT et INSERT, perd UPDATE, DELETE et TRUNCATE ;
-- la suppression en cascade depuis safety_alert_escalations reste possible, elle s'exécute avec les droits du
-- propriétaire. Le retrait dépend de l'existence de la table (base migrée jusqu'à une version antérieure à V48).
DO $$
BEGIN
    IF to_regclass('"${flyway:defaultSchema}".safety_alert_escalation_outcomes') IS NOT NULL THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON TABLE "${flyway:defaultSchema}".safety_alert_escalation_outcomes FROM fidju_app;
    END IF;
END
$$;

-- Journal des paramètres de suivi (updateTrackingSettings, L1-TRK-01, V50). Même règle que
-- safety_escalation_settings_changes : une modification est écrite une fois et jamais modifiée ni supprimée ; fidju_app
-- garde SELECT et INSERT, perd UPDATE, DELETE et TRUNCATE. La durée de conservation n'est pas fixée et aucune purge
-- n'existe. tracking_settings, elle, reste modifiable par fidju_app (le cœur y remplace l'ensemble des paramètres), sans
-- DELETE ni TRUNCATE : supprimer la ligne rendrait le 404 TRACKING_SETTINGS_NOT_SET sans trace au journal.
--
-- Le retrait dépend de l'existence des tables, absentes d'une base migrée jusqu'à une version antérieure à V50.
DO $$
BEGIN
    IF to_regclass('"${flyway:defaultSchema}".tracking_settings_changes') IS NOT NULL THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON TABLE "${flyway:defaultSchema}".tracking_settings_changes FROM fidju_app;
    END IF;
    IF to_regclass('"${flyway:defaultSchema}".tracking_settings') IS NOT NULL THEN
        REVOKE DELETE, TRUNCATE ON TABLE "${flyway:defaultSchema}".tracking_settings FROM fidju_app;
    END IF;
END
$$;

-- Marqueurs d'émission de PAYMENT_TIMEOUT (L1-PAY-02, partie 5, V51 ; défense en profondeur sur le modèle de
-- cash_handover_validations et odometer_readings, issue #216). Un marqueur est écrit une fois et ne change plus : fidju_app
-- garde SELECT et INSERT, perd UPDATE, DELETE et TRUNCATE sur la table ; même avec ses identifiants, un marqueur ne se
-- réécrit pas, ne s'efface pas, et l'émission d'un message ne se rejoue donc pas. Aucune purge n'existe : une purge
-- éventuelle rendra DELETE dans sa propre pull request. La suppression d'une course supprime son marqueur par la clé
-- étrangère ON DELETE CASCADE, exécutée sous le propriétaire de la table, sans droit DELETE de fidju_app.
--
-- Le retrait dépend de l'existence de la table, absente d'une base migrée jusqu'à une version antérieure à V51.
DO $$
BEGIN
    IF to_regclass('"${flyway:defaultSchema}".ride_payment_timeouts') IS NOT NULL THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON TABLE "${flyway:defaultSchema}".ride_payment_timeouts FROM fidju_app;
    END IF;
END
$$;

-- Noms d'utilisateur Keycloak opaques des passagers (L1-ACC-01, partie 3, V55 ; défense en profondeur sur le modèle de
-- fares et otp_requests). Une réservation est écrite une fois, puis seulement supprimée quand le compte local est écrit :
-- fidju_app garde SELECT, INSERT et DELETE, perd UPDATE et TRUNCATE. Même avec ses identifiants, le nom réservé à un
-- numéro ne se réécrit pas : la reprise d'une création interrompue chercherait sinon un autre compte et en créerait un
-- second. Aucune purge n'existe (durée de conservation non fixée).
--
-- Le retrait dépend de l'existence de la table, absente d'une base migrée jusqu'à une version antérieure à V55.
DO $$
BEGIN
    IF to_regclass('"${flyway:defaultSchema}".passenger_keycloak_usernames') IS NOT NULL THEN
        REVOKE UPDATE, TRUNCATE ON TABLE "${flyway:defaultSchema}".passenger_keycloak_usernames FROM fidju_app;
    END IF;
END
$$;

-- Codes promotionnels et leur journal (L1-PRC-02, V64). Le journal est écrit une fois : fidju_app garde SELECT et
-- INSERT, perd UPDATE, DELETE et TRUNCATE. Un code se désactive et ne se supprime pas : fidju_app perd DELETE et
-- TRUNCATE sur promo_codes, et n'y garde UPDATE que sur les colonnes modifiables par updatePromoCode (comme fares, C78).
-- Le code, son type de réduction, son auteur, sa date de création et ses usages (usage_count, first_used_at) ne sont
-- donc pas réécrits ; les deux colonnes d'usage sont écrites à la commande et à l'annulation (V67).
--
-- Journal des usages (V67) : une ligne ne se supprime pas ; fidju_app n'y réécrit que la libération (status,
-- released_at) et l'effacement du numéro du client à l'échéance (customer_phone).
DO $$
BEGIN
    IF to_regclass('"${flyway:defaultSchema}".promo_code_changes') IS NOT NULL THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON TABLE "${flyway:defaultSchema}".promo_code_changes FROM fidju_app;
    END IF;
    IF to_regclass('"${flyway:defaultSchema}".promo_codes') IS NOT NULL THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON TABLE "${flyway:defaultSchema}".promo_codes FROM fidju_app;
        GRANT UPDATE (description, discount_amount_xof, discount_percent, valid_from, valid_until, max_total_uses,
            max_uses_per_passenger, active, usage_count, first_used_at)
            ON TABLE "${flyway:defaultSchema}".promo_codes TO fidju_app;
    END IF;
    IF to_regclass('"${flyway:defaultSchema}".promo_code_redemptions') IS NOT NULL THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON TABLE "${flyway:defaultSchema}".promo_code_redemptions FROM fidju_app;
        GRANT UPDATE (status, released_at, customer_phone)
            ON TABLE "${flyway:defaultSchema}".promo_code_redemptions TO fidju_app;
    END IF;
    -- Détachement du compte passager à l'échéance de sa suppression (L1-ACC-03, V81) : le déclencheur
    -- promo_code_redemptions_account_guard n'admet que le retrait daté.
    IF EXISTS (SELECT 1 FROM information_schema.columns
               WHERE table_schema = '${flyway:defaultSchema}' AND table_name = 'promo_code_redemptions'
                 AND column_name = 'passenger_detached_at') THEN
        GRANT UPDATE (passenger_user_id, applied_by_user_id, passenger_detached_at)
            ON TABLE "${flyway:defaultSchema}".promo_code_redemptions TO fidju_app;
    END IF;
END
$$;

-- Reçus des courses payées (L1-PAY-04, V61). Un reçu émis est écrit une fois et ne change plus : fidju_app garde SELECT
-- et INSERT, perd UPDATE, DELETE et TRUNCATE. La durée de conservation n'est pas fixée et aucune purge n'existe ; la
-- suppression d'une course supprime son reçu par la clé étrangère ON DELETE CASCADE, exécutée sous le propriétaire de
-- la table, sans droit DELETE de fidju_app. Le retrait dépend de l'existence de la table, absente d'une base migrée
-- jusqu'à une version antérieure à V61.
DO $$
BEGIN
    IF to_regclass('"${flyway:defaultSchema}".payment_receipts') IS NOT NULL THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON TABLE "${flyway:defaultSchema}".payment_receipts FROM fidju_app;
    END IF;
END
$$;

-- Demandes d'envoi du reçu par SMS (L1-PAY-04, V71) : en ajout seul, le compte des demandes d'une course porte la limite
-- des envois. La suppression d'une course les supprime par la clé étrangère ON DELETE CASCADE.
DO $$
BEGIN
    IF to_regclass('"${flyway:defaultSchema}".payment_receipt_sms_dispatches') IS NOT NULL THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON TABLE "${flyway:defaultSchema}".payment_receipt_sms_dispatches FROM fidju_app;
    END IF;
END
$$;

-- Journal du dossier chauffeur (L1-DRV-03, V62) : en ajout seul. Aucune purge n'existe (durée de conservation non
-- fixée) ; une purge future rendra DELETE à fidju_app dans la même pull request.
--
-- Le retrait dépend de l'existence de la table, absente d'une base migrée jusqu'à une version antérieure à V62.
DO $$
BEGIN
    IF to_regclass('"${flyway:defaultSchema}".driver_document_access_traces') IS NOT NULL THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON TABLE "${flyway:defaultSchema}".driver_document_access_traces FROM fidju_app;
    END IF;
END
$$;

-- Journal des suppressions de compte (L1-ACC-03, V65) : en ajout seul, comme staff_user_changes et
-- payment_settings_changes. fidju_app garde SELECT et INSERT, perd UPDATE, DELETE et TRUNCATE. La durée de conservation
-- n'est pas fixée : la purge, une fois la durée fixée, rendra DELETE par une migration.
--
-- Retrait conditionnel, pour une base migrée en deçà de V65.
DO $$
BEGIN
    IF to_regclass('"${flyway:defaultSchema}".account_deletion_events') IS NOT NULL THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON TABLE "${flyway:defaultSchema}".account_deletion_events FROM fidju_app;
    END IF;
END
$$;

-- Journal des paramètres du module chauffeurs (updateDriverSettings, V70). Même règle que tracking_settings_changes :
-- fidju_app garde SELECT et INSERT, perd UPDATE, DELETE et TRUNCATE (aucune purge, durée non fixée). driver_settings
-- reste modifiable, sans DELETE ni TRUNCATE : supprimer la ligne rendrait le 404 DRIVER_SETTINGS_NOT_SET sans trace.
-- Retrait conditionnel, pour une base migrée en deçà de V70.
DO $$
BEGIN
    IF to_regclass('"${flyway:defaultSchema}".driver_settings_changes') IS NOT NULL THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON TABLE "${flyway:defaultSchema}".driver_settings_changes FROM fidju_app;
    END IF;
    IF to_regclass('"${flyway:defaultSchema}".driver_settings') IS NOT NULL THEN
        REVOKE DELETE, TRUNCATE ON TABLE "${flyway:defaultSchema}".driver_settings FROM fidju_app;
    END IF;
END
$$;

-- Liens de partage du trajet (L1-RID-04, V72). Un lien est écrit une fois : son échéance, sa course et le condensat de
-- son jeton ne se réécrivent pas. fidju_app garde SELECT, INSERT et DELETE (effacement à venir), perd UPDATE et TRUNCATE.
-- Une migration qui supprimerait ou renommerait ride_share_links adapte ces lignes dans la même pull request.
-- Retrait conditionnel, pour une base migrée en deçà de V72.
DO $$
BEGIN
    IF to_regclass('"${flyway:defaultSchema}".ride_share_links') IS NOT NULL THEN
        REVOKE UPDATE, TRUNCATE ON TABLE "${flyway:defaultSchema}".ride_share_links FROM fidju_app;
    END IF;
END
$$;

-- Remboursements (L1-PAY-03, V74 ; même règle que cash_handovers). Un remboursement est écrit une fois ; seule son issue
-- change. fidju_app garde SELECT et INSERT, perd UPDATE, DELETE et TRUNCATE sur la table, et ne reçoit que UPDATE des
-- colonnes de l'issue : ni le montant, ni le motif, ni l'auteur ne se réécrivent. La suppression en cascade avec le
-- paiement reste possible (elle est faite au nom du propriétaire de la table). Le journal d'audit est en SELECT et
-- INSERT seulement. Une migration qui renommerait ces tables ou colonnes adapte ces lignes dans la même pull request.
DO $$
BEGIN
    IF to_regclass('"${flyway:defaultSchema}".payment_refunds') IS NOT NULL THEN
        REVOKE UPDATE, DELETE, TRUNCATE ON TABLE "${flyway:defaultSchema}".payment_refunds FROM fidju_app;
        GRANT UPDATE (status, provider_reference, failure_reason, unconfirmed_reason, provider_answered, completed_at)
            ON TABLE "${flyway:defaultSchema}".payment_refunds TO fidju_app;
        REVOKE UPDATE, DELETE, TRUNCATE ON TABLE "${flyway:defaultSchema}".payment_refund_journal FROM fidju_app;
    END IF;
END
$$;

-- Saisie de l'issue d'un remboursement par le support (L1-PAY-03, V79) : colonnes de l'issue ajoutées à celles que
-- fidju_app réécrit. Bloc à part, conditionné à la colonne, pour une base migrée en deçà de V79.
DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM information_schema.columns
        WHERE table_schema = '${flyway:defaultSchema}' AND table_name = 'payment_refunds'
            AND column_name = 'support_check_required_at') THEN
        GRANT UPDATE (support_check_required_at, outcome_recorded_by_user_id, outcome_recorded_by_role, outcome_comment)
            ON TABLE "${flyway:defaultSchema}".payment_refunds TO fidju_app;
    END IF;
END
$$;

-- Essais de code promotionnel refusés (V75, limite par compte sur createPriceEstimate.promoCode). Une ligne est écrite
-- une fois et jamais modifiée : fidju_app garde SELECT, INSERT et DELETE (effacement des essais sortis de la période),
-- perd UPDATE et TRUNCATE. Retrait conditionnel, pour une base migrée en deçà de V75.
DO $$
BEGIN
    IF to_regclass('"${flyway:defaultSchema}".promo_code_attempts') IS NOT NULL THEN
        REVOKE UPDATE, TRUNCATE ON TABLE "${flyway:defaultSchema}".promo_code_attempts FROM fidju_app;
    END IF;
END
$$;
