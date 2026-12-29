-- L1-PAY-04, partie 1 : reçu d'une course payée (getRideReceipt), enregistré par le module payment au passage à PAYEE
-- (docs/conception/evenements-modules.md, section 3.8) ou, avant le traitement de l'événement, à la première lecture.
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent des
-- droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici. Les droits plus étroits sur
-- payment_receipts (SELECT et INSERT seulement : un reçu émis ne se modifie ni ne s'efface) sont posés par le rappel
-- afterMigrate.sql.
--
-- Une ligne par course, identifiant UUID v7 généré par le cœur (receiptId). Sont figés le règlement et les montants,
-- en francs CFA entiers ; les instants sont en timestamptz UTC.
--
-- Aucune donnée personnelle ni position : ni nom, ni numéro, ni libellé ou point de départ et d'arrivée. Les libellés
-- restent lus sur la course, où l'anonymisation à 12 mois les efface (ADR 0063) : le reçu n'en garde aucune copie.
--
-- Elle suit la course : supprimée avec elle (ON DELETE CASCADE). Pas de clé étrangère vers payments : le reçu ne garde
-- du paiement que son identifiant et son mode.

CREATE TABLE payment_receipts (
    id                  uuid        NOT NULL,
    ride_id             uuid        NOT NULL,
    payment_id          uuid,
    payment_method      varchar(15) NOT NULL,
    announced_price_xof bigint      NOT NULL,
    discount_xof        bigint      NOT NULL,
    amount_paid_xof     bigint      NOT NULL,
    paid_at             timestamptz NOT NULL,
    issued_at           timestamptz NOT NULL,
    CONSTRAINT payment_receipts_pk PRIMARY KEY (id),
    CONSTRAINT payment_receipts_ride_uk UNIQUE (ride_id),
    CONSTRAINT payment_receipts_ride_fk FOREIGN KEY (ride_id) REFERENCES rides (id) ON DELETE CASCADE,
    CONSTRAINT payment_receipts_method_ck CHECK (payment_method IN ('CASH', 'WAVE', 'ORANGE_MONEY')),
    CONSTRAINT payment_receipts_amounts_ck CHECK (
        announced_price_xof >= 0 AND discount_xof >= 0 AND amount_paid_xof >= 0)
);

COMMENT ON TABLE payment_receipts IS
    'Reçus des courses payées (L1-PAY-04), un par course ; ni nom, ni numéro, ni lieu.';
COMMENT ON COLUMN payment_receipts.payment_id IS
    'Paiement qui a réglé la course (table payments) ; null pour un montant dû nul.';
COMMENT ON COLUMN payment_receipts.payment_method IS
    'Mode du paiement qui a réglé la course ; sans paiement, mode prévu à la commande.';
COMMENT ON COLUMN payment_receipts.paid_at IS 'Passage de la course à PAYEE, heure du serveur.';
COMMENT ON COLUMN payment_receipts.issued_at IS 'Enregistrement du reçu, horloge du cœur (issuedAt).';
