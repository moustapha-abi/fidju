-- L1-DRV-03, partie 1 : pièces du dossier chauffeur (contrat : uploadDriverDocument, listDriverDocuments,
-- getDriverDocument ; ADR 0013, ADR 0094).
--
-- Exécutée par Flyway sous le rôle fidju_migration. Les droits de fidju_app viennent des droits par défaut ; les droits
-- plus étroits sur le journal sont posés par le rappel afterMigrate.sql.
--
-- Le numéro de la pièce et le fichier ne sont écrits que chiffrés par le cœur (AES-256-GCM, clé hors de la base).
-- Fichier et fiche sont écrits dans la même transaction : un envoi interrompu ou refusé ne laisse aucune ligne.

CREATE TABLE driver_documents (
    id                  uuid        NOT NULL,
    driver_id           uuid        NOT NULL,
    type                varchar(20) NOT NULL,
    status              varchar(10) NOT NULL,
    document_number     bytea,
    issued_on           date,
    expires_on          date,
    content_type        varchar(20) NOT NULL,
    size_bytes          bigint      NOT NULL,
    uploaded_by_user_id uuid        NOT NULL,
    uploaded_by_role    varchar(20) NOT NULL,
    uploaded_at         timestamptz NOT NULL,
    CONSTRAINT driver_documents_pk PRIMARY KEY (id),
    CONSTRAINT driver_documents_type_ck CHECK (type IN ('ID_CARD', 'DRIVING_LICENSE', 'PHOTO')),
    CONSTRAINT driver_documents_status_ck CHECK (status IN ('CURRENT', 'REPLACED')),
    CONSTRAINT driver_documents_license_expiry_ck CHECK (type <> 'DRIVING_LICENSE' OR expires_on IS NOT NULL),
    CONSTRAINT driver_documents_content_type_ck
        CHECK (content_type IN ('image/jpeg', 'image/png', 'application/pdf')),
    CONSTRAINT driver_documents_size_ck CHECK (size_bytes >= 1),
    CONSTRAINT driver_documents_uploaded_by_role_ck CHECK (uploaded_by_role IN ('FLEET_MANAGER', 'ADMIN'))
);

-- Une seule pièce en vigueur par chauffeur et par type.
CREATE UNIQUE INDEX driver_documents_current_uk ON driver_documents (driver_id, type) WHERE status = 'CURRENT';
CREATE INDEX driver_documents_driver_idx ON driver_documents (driver_id, type, uploaded_at DESC, id DESC);

CREATE TABLE driver_document_files (
    document_id uuid  NOT NULL,
    content     bytea NOT NULL,
    CONSTRAINT driver_document_files_pk PRIMARY KEY (document_id),
    CONSTRAINT driver_document_files_document_fk FOREIGN KEY (document_id)
        REFERENCES driver_documents (id) ON DELETE CASCADE
);

-- Journal du dossier : qui, quand, quelle pièce. Jamais un nom, un numéro de pièce ni un contenu. Pas de clé étrangère :
-- la trace survit à la pièce supprimée. document_id vide : consultation d'un dossier sans pièce à rendre.
CREATE TABLE driver_document_access_traces (
    id                  uuid        NOT NULL,
    driver_id           uuid        NOT NULL,
    document_id         uuid,
    action              varchar(10) NOT NULL,
    accessed_by_user_id uuid        NOT NULL,
    accessed_at         timestamptz NOT NULL,
    CONSTRAINT driver_document_access_traces_pk PRIMARY KEY (id),
    CONSTRAINT driver_document_access_traces_action_ck
        CHECK (action IN ('LISTED', 'VIEWED', 'DOWNLOADED', 'ADDED', 'REPLACED', 'UPDATED', 'DELETED'))
);

CREATE INDEX driver_document_access_traces_driver_idx
    ON driver_document_access_traces (driver_id, accessed_at DESC);

COMMENT ON TABLE driver_documents IS 'Pièces du dossier chauffeur (L1-DRV-03) : données personnelles.';
COMMENT ON COLUMN driver_documents.document_number IS 'Numéro de la pièce, chiffré par le cœur.';
COMMENT ON TABLE driver_document_files IS 'Fichiers des pièces, chiffrés par le cœur.';
COMMENT ON TABLE driver_document_access_traces IS 'Journal des consultations et modifications du dossier chauffeur.';
