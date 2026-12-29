-- L1-PRC-02, partie 1 (issue #818) : codes promotionnels et journal de leurs modifications (listPromoCodes,
-- createPromoCode, getPromoCode, updatePromoCode, contrat 3.35.0). Pas de table des usages : elle viendra avec la
-- validation à la commande (partie suivante).
--
-- Exécutée par Flyway sous le rôle fidju_migration. Les droits plus étroits de fidju_app (journal en SELECT et INSERT
-- seuls, codes ni supprimés ni vidés) sont posés par le rappel afterMigrate.sql.
--
-- Aucune valeur de code, de réduction, de période ou de nombre d'usages n'est insérée ni fixée par défaut : elles sont
-- choisies par l'administrateur. Les CHECK portent les bornes du contrat : code de 6 à 30 caractères, pourcentage de 1
-- à 99 (pas de course gratuite). La comparaison d'un montant fixe au tarif en vigueur est faite par le cœur : le tarif
-- peut baisser après la création du code.
--
-- usage_count et first_used_at : toujours 0 et NULL tant que la validation à la commande n'existe pas. Ils portent les
-- règles du contrat qui dépendent des usages (usageCount ; réduction figée après le premier usage,
-- 409 PROMO_CODE_NOT_EDITABLE). first_used_at reste renseigné même si l'usage est ensuite libéré.

CREATE TABLE promo_codes (
    id                     uuid         NOT NULL,
    code                   varchar(30)  NOT NULL,
    description            varchar(200),
    discount_type          varchar(20)  NOT NULL,
    discount_amount_xof    bigint,
    discount_percent       integer,
    valid_from             timestamptz  NOT NULL,
    valid_until            timestamptz,
    max_total_uses         integer,
    max_uses_per_passenger integer,
    usage_count            integer      NOT NULL,
    first_used_at          timestamptz,
    active                 boolean      NOT NULL,
    created_by_user_id     uuid         NOT NULL,
    created_at             timestamptz  NOT NULL,
    CONSTRAINT promo_codes_pk PRIMARY KEY (id),
    -- Unicité insensible à la casse : le code est toujours enregistré en majuscules (promo_codes_code_ck).
    CONSTRAINT promo_codes_code_uk UNIQUE (code),
    CONSTRAINT promo_codes_code_ck CHECK (code ~ '^[A-Z0-9-]{6,30}$'),
    CONSTRAINT promo_codes_discount_ck CHECK (
        (discount_type = 'FIXED_AMOUNT' AND discount_amount_xof IS NOT NULL AND discount_amount_xof >= 1
            AND discount_percent IS NULL)
        OR (discount_type = 'PERCENTAGE' AND discount_percent IS NOT NULL AND discount_percent BETWEEN 1 AND 99
            AND discount_amount_xof IS NULL)),
    CONSTRAINT promo_codes_validity_ck CHECK (valid_until IS NULL OR valid_until > valid_from),
    CONSTRAINT promo_codes_uses_ck CHECK (
        (max_total_uses IS NULL OR max_total_uses >= 1)
        AND (max_uses_per_passenger IS NULL OR max_uses_per_passenger >= 1)
        AND usage_count >= 0)
);

-- Liste du plus récent au plus ancien.
CREATE INDEX promo_codes_created_idx ON promo_codes (created_at DESC, id DESC);

CREATE TABLE promo_code_changes (
    id                 uuid        NOT NULL,
    promo_code_id      uuid        NOT NULL,
    changed_by_user_id uuid        NOT NULL,
    changed_at         timestamptz NOT NULL,
    before_state       jsonb,
    after_state        jsonb       NOT NULL,
    CONSTRAINT promo_code_changes_pk PRIMARY KEY (id),
    CONSTRAINT promo_code_changes_code_fk FOREIGN KEY (promo_code_id) REFERENCES promo_codes (id),
    CONSTRAINT promo_code_changes_before_ck CHECK (before_state IS NULL OR jsonb_typeof(before_state) = 'object'),
    CONSTRAINT promo_code_changes_after_ck CHECK (jsonb_typeof(after_state) = 'object'),
    CONSTRAINT promo_code_changes_differ_ck CHECK (before_state IS DISTINCT FROM after_state)
);

CREATE INDEX promo_code_changes_code_idx ON promo_code_changes (promo_code_id, changed_at);

COMMENT ON TABLE promo_codes IS 'Codes promotionnels (L1-PRC-02, schéma PromoCode). Jamais supprimés : désactivés.';
COMMENT ON COLUMN promo_codes.description IS 'Libellé interne (campagne, partenaire).';
COMMENT ON COLUMN promo_codes.valid_until IS 'Fin de validité, exclue ; NULL sans date de fin.';
COMMENT ON COLUMN promo_codes.max_total_uses IS 'Nombre d''usages total ; NULL sans limite.';
COMMENT ON COLUMN promo_codes.max_uses_per_passenger IS 'Nombre d''usages par passager ; NULL sans limite.';
COMMENT ON COLUMN promo_codes.created_by_user_id IS 'Auteur : sub du jeton de l''administrateur.';
COMMENT ON TABLE promo_code_changes IS
    'Journal des créations et modifications des codes promotionnels : qui, quand, avant, après ; jamais modifié ni'
    ' supprimé ; durée de conservation non fixée, aucune purge ; exposé par aucune route.';
COMMENT ON COLUMN promo_code_changes.before_state IS 'Code avant la modification ; NULL à la création.';
