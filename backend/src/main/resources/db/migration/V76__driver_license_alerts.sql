-- L1-DRV-03 : alerte d'expiration du permis (DRIVER_LICENSE_EXPIRING) au registre des alertes (issue #823 ; schéma
-- Alert du contrat : driver, driverDocumentId, dueDate).
--
-- Exécutée par Flyway sous le rôle fidju_migration : les droits de fidju_app viennent des droits par défaut.
--
-- La date d'expiration va dans due_date (V26). Pas de clé étrangère vers driver_documents : la pièce appartient au module
-- driver et peut être supprimée, l'alerte fermée reste au registre.

ALTER TABLE alerts
    ADD COLUMN driver_document_id uuid,
    ADD CONSTRAINT alerts_driver_license_ck CHECK (
        (type = 'DRIVER_LICENSE_EXPIRING' AND driver_id IS NOT NULL AND driver_document_id IS NOT NULL
            AND due_date IS NOT NULL)
        OR (type <> 'DRIVER_LICENSE_EXPIRING' AND driver_document_id IS NULL));

-- Un chauffeur n'a qu'un permis en vigueur : une seule alerte non résolue par chauffeur, donc par permis.
CREATE UNIQUE INDEX alerts_driver_license_unresolved_driver_uk
    ON alerts (driver_id) WHERE type = 'DRIVER_LICENSE_EXPIRING' AND status <> 'RESOLVED';

COMMENT ON COLUMN alerts.driver_document_id IS 'Permis concerné, pour une alerte DRIVER_LICENSE_EXPIRING.';
