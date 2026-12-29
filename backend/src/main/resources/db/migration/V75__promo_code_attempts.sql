-- L1-PRC-02, partie 4 (issue #818) : codes promotionnels refusés par compte, pour la limite de createPriceEstimate
-- .promoCode (3 refus par période de 15 minutes, décisions du product owner titulaire du 29 décembre 2026 : un code
-- accepté ne compte pas). En base pour que la limite tienne avec plusieurs instances du cœur et après un redémarrage.
--
-- Une ligne par essai refusé. Ni code saisi, ni numéro, ni motif : le compte et l'heure suffisent. Une ligne ne sert que
-- le temps de la période.
--
-- Exécutée par Flyway sous le rôle fidju_migration. Les droits de fidju_app sont posés par le rappel afterMigrate.sql.

CREATE TABLE promo_code_attempts (
    id           uuid        NOT NULL,
    user_id      uuid        NOT NULL,
    attempted_at timestamptz NOT NULL,
    CONSTRAINT promo_code_attempts_pk PRIMARY KEY (id)
);

CREATE INDEX promo_code_attempts_user_idx ON promo_code_attempts (user_id, attempted_at);

COMMENT ON TABLE promo_code_attempts IS 'Codes promotionnels refusés par compte (limite de tentatives, L1-PRC-02).';
COMMENT ON COLUMN promo_code_attempts.user_id IS 'Compte appelant (sub du jeton) : passager ou opérateur.';
