-- L1-SAF-01 (issue #291, partie 2b-2a) : échéance d'escalade par SMS d'une alerte de sécurité, posée à la création de
-- l'alerte (règles écrites du product owner titulaire du 26 novembre 2026, portées par le contrat 3.17.0, triggerSafetyAlert,
-- « Escalade par SMS »). Cette migration ne porte que l'échéance : l'envoi du SMS (lecture des alertes échues, envoi,
-- compte rendu) vient avec une partie suivante.
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent des
-- droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici.
--
-- Table propre au module safety plutôt que colonne de alerts (module tracking) : l'échéance est une règle de safety,
-- interne (aucun champ du contrat ne l'expose) et propre aux alertes SAFETY ; le registre de tracking n'a pas à la
-- connaître. Une ligne par alerte QUI A UNE ÉCHÉANCE : l'absence de ligne signifie « pas d'échéance » (paramètres
-- d'escalade jamais saisis à la création). La ligne est écrite une fois, dans la transaction qui crée l'alerte, et
-- n'est jamais déplacée : une modification ultérieure du délai ou la première saisie des paramètres ne la touche pas.
--
-- escalation_due_at = heure de création de l'alerte (heure du serveur, ADR 0015) + acknowledgement_timeout_seconds en
-- vigueur à cet instant, en timestamptz (UTC). Les destinataires ne sont PAS figés ici : aucun numéro n'est stocké, ils
-- seront lus dans les paramètres au moment de l'envoi. Aucune donnée personnelle dans cette table.
--
-- Écriture unique garantie par les droits : afterMigrate.sql retire UPDATE, DELETE et TRUNCATE à fidju_app (SELECT et
-- INSERT restent).
--
-- Suppression en cascade : si une alerte est supprimée du registre, son échéance disparaît avec elle (la cascade
-- s'exécute avec les droits du propriétaire, donc malgré le retrait du DELETE à fidju_app).

CREATE TABLE safety_alert_escalations (
    alert_id          uuid        NOT NULL,
    escalation_due_at timestamptz NOT NULL,
    CONSTRAINT safety_alert_escalations_pk PRIMARY KEY (alert_id),
    CONSTRAINT safety_alert_escalations_alert_fk FOREIGN KEY (alert_id) REFERENCES alerts (id) ON DELETE CASCADE
);

-- Retrouver les échéances passées par ordre d'échéance (future tâche d'envoi).
CREATE INDEX safety_alert_escalations_due_ix ON safety_alert_escalations (escalation_due_at);

COMMENT ON TABLE safety_alert_escalations IS
    'Alerte SAFETY : échéance d''escalade par SMS fixée à la création (création + délai en vigueur), jamais déplacée ; pas de ligne = pas d''échéance (paramètres non saisis à la création). Aucun numéro ici.';
COMMENT ON COLUMN safety_alert_escalations.escalation_due_at IS
    'Heure de création de l''alerte (serveur, UTC) + acknowledgement_timeout_seconds en vigueur à cet instant.';
