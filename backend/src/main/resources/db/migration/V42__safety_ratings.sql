-- L1-SAF-02 (issue #421, partie 1) : notation mutuelle d'une course (rateRide, POST /api/v1/safety/ratings).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent des
-- droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici. Les droits plus étroits sur
-- ratings sont posés par le rappel afterMigrate.sql (une note n'est jamais modifiée).
--
-- Une ligne par note : le passager note le chauffeur attribué (rater_role = PASSENGER), le chauffeur attribué note le
-- passager (rater_role = DRIVER). Une note par auteur et par course (contrat : 409 RATING_ALREADY_SUBMITTED).
--
-- Horodatage : created_at est l'heure du serveur à la réception (ADR 0033, ADR 0015), jamais l'heure de l'appareil ; il
-- n'a pas de valeur par défaut en base, le cœur l'écrit avec son horloge. Il sert à la fenêtre de 12 mois glissants de
-- la note du chauffeur et à la purge (12 mois après l'enregistrement, politique de confidentialité publiée, PR #92) :
-- la purge n'est pas dans cette partie.
--
-- Données personnelles : le commentaire est un texte libre sur une personne, et la note est l'évaluation d'un salarié
-- (ADR 0033, réserve R106). Aucun nom, aucun numéro : les personnes sont des identifiants de compte (sub du jeton,
-- ADR 0015), sans clé étrangère vers users, comme rides.driver_id et rides.passenger_id. Le commentaire n'est jamais
-- journalisé ni sorti du module par DriverRatingProvider, qui ne rend que le nombre et la somme des notes.
--
-- Identifiant UUID v7 généré par le cœur, sans valeur par défaut.

CREATE TABLE ratings (
    id             uuid         NOT NULL,
    ride_id        uuid         NOT NULL,
    rater_user_id  uuid         NOT NULL,
    rater_role     varchar(10)  NOT NULL,
    target_user_id uuid,
    score          smallint     NOT NULL,
    comment        varchar(1000),
    created_at     timestamptz  NOT NULL,
    CONSTRAINT ratings_pk PRIMARY KEY (id),
    CONSTRAINT ratings_ride_fk FOREIGN KEY (ride_id) REFERENCES rides (id),
    -- Une note par auteur et par course.
    CONSTRAINT ratings_ride_rater_uk UNIQUE (ride_id, rater_user_id),
    CONSTRAINT ratings_rater_role_ck CHECK (rater_role IN ('PASSENGER', 'DRIVER')),
    CONSTRAINT ratings_score_ck CHECK (score BETWEEN 1 AND 5),
    -- Une note donnée par un passager vise toujours le chauffeur attribué ; une note du chauffeur vise le compte du
    -- passager, absent pour une course hélée ou saisie par l'opérateur.
    CONSTRAINT ratings_target_ck CHECK (rater_role = 'DRIVER' OR target_user_id IS NOT NULL),
    CONSTRAINT ratings_comment_ck CHECK (comment IS NULL OR char_length(comment) BETWEEN 1 AND 1000)
);

-- Notes reçues par un chauffeur de la part des passagers sur une fenêtre de temps (DriverRatingProvider : nombre et
-- somme). Partiel : les notes données par les chauffeurs n'y figurent pas ; score est inclus pour une lecture sans la
-- table.
CREATE INDEX ratings_driver_received_idx ON ratings (target_user_id, created_at) INCLUDE (score)
    WHERE rater_role = 'PASSENGER';

-- Purge à 12 mois (partie suivante) : parcours par date d'enregistrement.
CREATE INDEX ratings_created_at_idx ON ratings (created_at);

COMMENT ON TABLE ratings IS
    'Notes de course (L1-SAF-02, ADR 0033) : passager vers chauffeur et chauffeur vers passager ; une par auteur et par course ; conservées 12 mois après l''enregistrement.';
COMMENT ON COLUMN ratings.rater_user_id IS 'Auteur de la note : identifiant du compte (sub du jeton).';
COMMENT ON COLUMN ratings.rater_role IS 'Rôle de l''auteur : PASSENGER (note le chauffeur) ou DRIVER (note le passager).';
COMMENT ON COLUMN ratings.target_user_id IS
    'Personne notée : chauffeur attribué, ou compte du passager ; NULL pour un client sans compte (course hélée ou saisie par l''opérateur).';
COMMENT ON COLUMN ratings.comment IS
    'Commentaire facultatif de 1 à 1000 caractères : texte libre sur une personne, jamais journalisé ni rendu hors de la réponse à son auteur.';
COMMENT ON COLUMN ratings.created_at IS 'Heure du serveur à la réception (UTC), jamais l''heure de l''appareil (ADR 0015, ADR 0033).';
