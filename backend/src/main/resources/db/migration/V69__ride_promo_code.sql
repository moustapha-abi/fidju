-- L1-PRC-02, partie 3 (issue #818) : code promotionnel porté par la course (schéma Ride du contrat, champ promoCode),
-- figé à la création avec la réduction et le montant dû, qu'une modification ou la fin du code ne change pas.
--
-- Exécutée par Flyway sous le rôle fidju_migration. Aucun GRANT ici : les droits de fidju_app sur rides sont inchangés.
--
-- La valeur est copiée, sans clé étrangère vers promo_codes : la table des codes appartient au module pricing.

ALTER TABLE rides
    ADD COLUMN promo_code varchar(30),
    -- Pas de code sur une course hélée, et pas de course gratuite avec un code (contrat 3.35.0).
    ADD CONSTRAINT rides_promo_code_ck CHECK (
        promo_code IS NULL OR (origin <> 'HELEE' AND amount_due_xof >= 1));

COMMENT ON COLUMN rides.promo_code IS
    'Code promotionnel appliqué à la création de la course (L1-PRC-02) ; NULL sans code.';
