-- L1-TRK-03, partie 3a : une seule alerte « sortie de zone » (OUT_OF_ZONE) ouverte par service (issue #111).
--
-- Décision du product owner titulaire du 19 novembre 2026 : tant que l'alerte d'un service n'est pas accusée (statut
-- OPEN), aucune autre alerte OUT_OF_ZONE n'est créée pour ce service, y compris pour un lot de positions renvoyé après
-- une coupure. Une nouvelle sortie après l'accusé de réception (ACKNOWLEDGED) ouvre une nouvelle alerte.
--
-- Exécutée par Flyway sous le rôle fidju_migration, comme V22 : aucun GRANT ici. La version 32 est prise par
-- dispatch_settings (main), d'où le numéro 33.
--
-- La création insère avec ON CONFLICT DO NOTHING sur cet index : deux lots concurrents d'un même service ne créent
-- jamais deux alertes ouvertes, même sans le verrou du véhicule pris par la détection (filet de sécurité en base).
-- Aucune valeur métier ici.

-- Une alerte « sortie de zone » est toujours émise pendant un service : véhicule, chauffeur et service connus. Sans
-- service, l'index ci-dessous ne protégerait rien (les valeurs nulles sont toutes distinctes).
ALTER TABLE alerts
    ADD CONSTRAINT alerts_out_of_zone_shift_ck CHECK (
        type <> 'OUT_OF_ZONE' OR (vehicle_id IS NOT NULL AND driver_id IS NOT NULL AND shift_id IS NOT NULL));

CREATE UNIQUE INDEX alerts_out_of_zone_open_shift_uk
    ON alerts (shift_id) WHERE type = 'OUT_OF_ZONE' AND status = 'OPEN';
