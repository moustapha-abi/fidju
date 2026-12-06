-- L1-RID-03 (issue #561) : déclaration « payé par Wave » par le QR fixe du marchand (declareWaveQrPayment, contrat 3.21.0,
-- ADR 0081 et ADR 0082).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju : aucun GRANT ici.
--
-- 1. Canal du paiement (Payment.channel) : CASH_COLLECTION pour les espèces, ONLINE_CHECKOUT pour le paiement Wave en
--    ligne, MERCHANT_QR_DECLARATION pour la déclaration du chauffeur. Les lignes existantes sont des espèces (aucun
--    paiement mobile n'est encore écrit) ; la règle de repli du contrat est reprise pour tout autre cas.
-- 2. Véhicule de la tablette appelante au moment de la déclaration (Payment.vehicle), gardé avec son numéro d'immatriculation
--    et son numéro de flotte tels qu'ils étaient à la déclaration : le module payment ne lit pas la flotte.
-- 3. Clé d'idempotence de la déclaration, conservée avec elle pour le journal (L1-RID-03). L'heure de la déclaration sur
--    la tablette (Payment.declaredAt) est la colonne occurred_at existante (V21), qui porte déjà « l'heure du geste ».
--
-- Données personnelles : aucune donnée du compte Wave du passager (numéro, nom, solde) ni référence de transaction n'est
-- stockée (ADR 0082, décision 3, réponse F). Le montant n'entre pas dans la remise de caisse (seules les espèces y
-- entrent, ADR 0081, décision 4) : la remise ne lit que method = 'CASH'.

ALTER TABLE payments
    ADD COLUMN channel             varchar(25),
    ADD COLUMN vehicle_id          uuid,
    ADD COLUMN vehicle_plate_number varchar(20),
    ADD COLUMN vehicle_fleet_number varchar(10),
    ADD COLUMN idempotency_key     uuid;

UPDATE payments
SET channel = CASE method WHEN 'CASH' THEN 'CASH_COLLECTION' ELSE 'ONLINE_CHECKOUT' END;

-- La colonne reste nullable : le cœur écrit toujours le canal ; une ligne insérée sans canal (jeu de données, import) est
-- lue avec la règle de repli du contrat (CASH_COLLECTION pour les espèces, ONLINE_CHECKOUT sinon).
ALTER TABLE payments
    ADD CONSTRAINT payments_vehicle_fk FOREIGN KEY (vehicle_id) REFERENCES vehicles (id),
    -- PaymentChannel du contrat.
    ADD CONSTRAINT payments_channel_ck CHECK (
        channel IS NULL OR channel IN ('CASH_COLLECTION', 'ONLINE_CHECKOUT', 'MERCHANT_QR_DECLARATION')),
    -- Le canal suit le mode : espèces <-> encaissement ; la déclaration par le QR fixe est un paiement Wave.
    ADD CONSTRAINT payments_channel_method_ck CHECK (
        channel IS NULL
        OR (method = 'CASH' AND channel = 'CASH_COLLECTION')
        OR (method = 'WAVE' AND channel IN ('ONLINE_CHECKOUT', 'MERCHANT_QR_DECLARATION'))
        OR (method = 'ORANGE_MONEY' AND channel = 'ONLINE_CHECKOUT')),
    -- Déclaration par le QR fixe : réussie dès sa création, déclarée par un chauffeur, sur le service et le véhicule de la
    -- course, avec l'heure de la déclaration, la clé d'idempotence et sans référence de fournisseur (aucune n'existe
    -- dans la table pour l'instant).
    ADD CONSTRAINT payments_wave_qr_ck CHECK (
        channel IS DISTINCT FROM 'MERCHANT_QR_DECLARATION'
        OR (status = 'SUCCEEDED'
            AND recorded_by_user_id IS NOT NULL
            AND recorded_by_role = 'DRIVER'
            AND shift_id IS NOT NULL
            AND vehicle_id IS NOT NULL
            AND vehicle_plate_number IS NOT NULL
            AND amount_xof = amount_due_xof
            AND occurred_at IS NOT NULL
            AND idempotency_key IS NOT NULL));

-- Au plus un paiement réussi déclaré par le chauffeur par course (espèces ou déclaration par le QR fixe), quel que soit le
-- mélange : garde en base, en plus du verrou de la course et de son passage à PAYEE dans la même transaction
-- (declareWaveQrPayment). Le paiement en ligne (ONLINE_CHECKOUT) en est exclu. method = 'CASH' couvre aussi les lignes
-- anciennes sans canal. Complète payments_cash_succeeded_uq (V21, espèces seules), conservé tel quel.
CREATE UNIQUE INDEX payments_driver_declared_succeeded_uq
    ON payments (ride_id)
    WHERE status = 'SUCCEEDED' AND (method = 'CASH' OR channel = 'MERCHANT_QR_DECLARATION');

-- Paiement Wave en ligne en attente d'une course, annulé par un encaissement ou une déclaration (ADR 0009, ADR 0082).
CREATE INDEX payments_ride_pending_idx ON payments (ride_id) WHERE status = 'PENDING';

COMMENT ON COLUMN payments.channel IS 'Canal du paiement (Payment.channel) : CASH_COLLECTION, ONLINE_CHECKOUT ou MERCHANT_QR_DECLARATION.';
COMMENT ON COLUMN payments.vehicle_id IS 'Véhicule de la tablette appelante à la déclaration par le QR fixe du marchand (Payment.vehicle).';
COMMENT ON COLUMN payments.vehicle_plate_number IS 'Immatriculation du véhicule à la déclaration (VehicleSummary.plateNumber).';
COMMENT ON COLUMN payments.vehicle_fleet_number IS 'Numéro de flotte du véhicule à la déclaration (VehicleSummary.fleetNumber).';
COMMENT ON COLUMN payments.idempotency_key IS 'Idempotency-Key de la déclaration par le QR fixe, gardée pour le journal (L1-RID-03).';
