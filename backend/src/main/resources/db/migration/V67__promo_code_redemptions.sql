-- L1-PRC-02, partie 2 (issue #818) : code promotionnel porté par l'estimation (createPriceEstimate) et journal des
-- usages (schéma PromoCodeRedemption du contrat), écrit à la création d'une course et libéré à son annulation.
--
-- Exécutée par Flyway sous le rôle fidju_migration. Les droits de fidju_app sont posés par le rappel afterMigrate.sql.
--
-- Aucune contrainte n'impose promo_code_id quand discount_xof est positif : la réduction figée d'une estimation reste
-- décrite par les contraintes de V8.

ALTER TABLE price_estimates
    ADD COLUMN promo_code_id uuid,
    ADD CONSTRAINT price_estimates_promo_code_fk FOREIGN KEY (promo_code_id) REFERENCES promo_codes (id),
    -- Pas de course gratuite avec un code (contrat 3.35.0, question 127).
    ADD CONSTRAINT price_estimates_promo_free_ride_ck CHECK (promo_code_id IS NULL OR amount_due_xof >= 1);

COMMENT ON COLUMN price_estimates.promo_code_id IS 'Code promotionnel appliqué à l''estimation ; NULL sans code.';
COMMENT ON COLUMN price_estimates.discount_xof IS 'Réduction du code promotionnel ; 0 sans code.';

-- Pas de clé étrangère vers rides : la table des courses appartient au module ride.
CREATE TABLE promo_code_redemptions (
    id                 uuid        NOT NULL,
    promo_code_id      uuid        NOT NULL,
    ride_id            uuid        NOT NULL,
    passenger_user_id  uuid,
    customer_phone     varchar(13),
    applied_by_user_id uuid        NOT NULL,
    applied_by_role    varchar(20) NOT NULL,
    discount_xof       bigint      NOT NULL,
    status             varchar(10) NOT NULL,
    created_at         timestamptz NOT NULL,
    released_at        timestamptz,
    CONSTRAINT promo_code_redemptions_pk PRIMARY KEY (id),
    CONSTRAINT promo_code_redemptions_code_fk FOREIGN KEY (promo_code_id) REFERENCES promo_codes (id),
    CONSTRAINT promo_code_redemptions_ride_uk UNIQUE (ride_id),
    CONSTRAINT promo_code_redemptions_discount_ck CHECK (discount_xof >= 0),
    CONSTRAINT promo_code_redemptions_status_ck CHECK (
        (status = 'APPLIED' AND released_at IS NULL) OR (status = 'RELEASED' AND released_at IS NOT NULL)),
    -- Le passager d'un usage : son compte (code saisi dans l'app), ou le numéro du client (code saisi par
    -- l'opérateur), effacé ensuite à l'échéance de conservation.
    CONSTRAINT promo_code_redemptions_passenger_ck CHECK (
        (applied_by_role = 'PASSENGER' AND passenger_user_id IS NOT NULL AND customer_phone IS NULL)
        OR (applied_by_role = 'OPERATOR' AND passenger_user_id IS NULL)),
    CONSTRAINT promo_code_redemptions_phone_ck CHECK (customer_phone IS NULL OR customer_phone ~ '^\+221[0-9]{9}$')
);

-- Liste des usages d'un code, du plus récent au plus ancien, et compte des usages d'un passager.
CREATE INDEX promo_code_redemptions_code_idx ON promo_code_redemptions (promo_code_id, created_at DESC, id DESC);
CREATE INDEX promo_code_redemptions_passenger_idx
    ON promo_code_redemptions (promo_code_id, passenger_user_id) WHERE passenger_user_id IS NOT NULL;
CREATE INDEX promo_code_redemptions_phone_idx
    ON promo_code_redemptions (promo_code_id, customer_phone) WHERE customer_phone IS NOT NULL;

COMMENT ON TABLE promo_code_redemptions IS
    'Journal des usages des codes promotionnels (L1-PRC-02) : code, passager, course, réduction accordée.';
COMMENT ON COLUMN promo_code_redemptions.customer_phone IS
    'Numéro du client, code saisi par l''opérateur seulement ; effacé 12 mois après l''usage.';
COMMENT ON COLUMN promo_code_redemptions.status IS 'APPLIED, ou RELEASED après l''annulation de la course.';
