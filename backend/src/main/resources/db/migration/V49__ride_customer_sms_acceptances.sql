-- L1-RID-02 et L1-NOT-01, partie 4 : SMS « Acceptée » au client d'une course saisie par l'opérateur, un par attribution
-- (issue #443).
--
-- NUMÉROTATION : V48 est prise par la pull request #440 ; à fusionner après elle.
--
-- Exécutée par Flyway sous le rôle fidju_migration. Les droits de fidju_app viennent des droits par défaut posés par
-- infra/recette/postgres/roles-coeur.sh : aucun GRANT ici, et aucun retrait dans afterMigrate.sql (le cœur insère).
--
-- Décision du product owner titulaire du 28 novembre 2026 : si un chauffeur annule et qu'un autre accepte ensuite (la
-- course repasse en ACCEPTEE), le client d'une course saisie par l'opérateur reçoit un nouveau SMS « Acceptée ». Le
-- registre V44 (clé (ride_id, status)) ne le permet pas : il garde un SMS par course et par étape. Cette table, dédiée à
-- l'étape ACCEPTEE des courses saisies par l'opérateur, réserve un envoi par transition : la clé est la version de
-- l'événement de course (RideStatusChanged.version, rang de la transition dans la course). Un même événement rejoué
-- (même version) ne réserve rien et n'envoie pas un second SMS.
--
-- Le registre V44 reste inchangé et garde le SMS de secours des courses APP (un SMS par course et par étape), ainsi que
-- le SMS « Sur place » des courses saisies par l'opérateur (un au plus par course). Aucune donnée sur le destinataire
-- ni sur le texte : deux identifiants techniques et une date. Pas de clé étrangère vers rides (module distinct). Aucune
-- durée de conservation ni purge ici : comme V44, à décider (question ouverte pour la conformité).

CREATE TABLE ride_customer_sms_acceptances (
    ride_id    uuid        NOT NULL,
    version    bigint      NOT NULL,
    created_at timestamptz NOT NULL,
    CONSTRAINT ride_customer_sms_acceptances_pk PRIMARY KEY (ride_id, version)
);

COMMENT ON TABLE ride_customer_sms_acceptances IS
    'SMS Acceptée déjà réservés au client d''une course saisie par l''opérateur, un par transition (L1-NOT-01) : aucune donnée personnelle.';
COMMENT ON COLUMN ride_customer_sms_acceptances.version IS
    'Version de l''événement de course (RideStatusChanged.version) qui a amené la course en ACCEPTEE.';
COMMENT ON COLUMN ride_customer_sms_acceptances.created_at IS 'Réservation de l''envoi (UTC).';
