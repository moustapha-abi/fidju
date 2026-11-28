-- L1-SAF-02 (issue #421, partie 4) : signalement d'un problème après la course (reportRideIssue,
-- POST /api/v1/safety/reports).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent des
-- droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici. Les droits plus étroits sur
-- ride_reports sont posés par le rappel afterMigrate.sql (un signalement n'est jamais modifié).
--
-- Une ligne par signalement : le passager de la course signale un problème sur la course ou sur le chauffeur
-- (reporter_role = PASSENGER), le chauffeur attribué signale le passager (reporter_role = DRIVER). Le contrat ne limite
-- pas le nombre de signalements par course et par auteur : aucune contrainte d'unicité ; le rejeu d'une même requête est
-- écarté par la clé d'idempotence (safety_idempotent_requests, V31), pas par la table.
--
-- Horodatage : created_at est l'heure du serveur à la réception (ADR 0033, ADR 0015), jamais l'heure de l'appareil ; il
-- n'a pas de valeur par défaut en base, le cœur l'écrit avec son horloge. Il sert à la purge, 12 mois après le dépôt
-- (arbitrage du 31 octobre 2026, L1-SAF-02).
--
-- Données personnelles : la description est un texte libre sur une personne (réserve R106 de l'avis de conformité sur
-- l'ADR 0033). Aucun nom, aucun numéro : l'auteur est un identifiant de compte (sub du jeton, ADR 0015), sans clé
-- étrangère vers users, comme ratings.rater_user_id. La description n'est jamais journalisée.
--
-- Identifiant UUID v7 généré par le cœur, sans valeur par défaut.

CREATE TABLE ride_reports (
    id               uuid          NOT NULL,
    ride_id          uuid          NOT NULL,
    reporter_user_id uuid          NOT NULL,
    reporter_role    varchar(10)   NOT NULL,
    description      varchar(2000) NOT NULL,
    created_at       timestamptz   NOT NULL,
    CONSTRAINT ride_reports_pk PRIMARY KEY (id),
    CONSTRAINT ride_reports_ride_fk FOREIGN KEY (ride_id) REFERENCES rides (id),
    CONSTRAINT ride_reports_reporter_role_ck CHECK (reporter_role IN ('PASSENGER', 'DRIVER')),
    CONSTRAINT ride_reports_description_ck CHECK (char_length(description) BETWEEN 1 AND 2000)
);

-- Lecture par course (traitement par le support, lot 2) et appui de la clé étrangère.
CREATE INDEX ride_reports_ride_idx ON ride_reports (ride_id);

-- Purge à 12 mois : parcours par date de dépôt.
CREATE INDEX ride_reports_created_at_idx ON ride_reports (created_at);

COMMENT ON TABLE ride_reports IS
    'Signalements après la course (L1-SAF-02, reportRideIssue) : passager vers course ou chauffeur, chauffeur vers passager ; conservés 12 mois après le dépôt.';
COMMENT ON COLUMN ride_reports.reporter_user_id IS 'Auteur du signalement : identifiant du compte (sub du jeton).';
COMMENT ON COLUMN ride_reports.reporter_role IS 'Rôle de l''auteur : PASSENGER ou DRIVER.';
COMMENT ON COLUMN ride_reports.description IS
    'Description libre de 1 à 2000 caractères : texte libre sur une personne, jamais journalisé ni rendu hors de la réponse à son auteur.';
COMMENT ON COLUMN ride_reports.created_at IS 'Heure du serveur à la réception (UTC), jamais l''heure de l''appareil (ADR 0015, ADR 0033).';
