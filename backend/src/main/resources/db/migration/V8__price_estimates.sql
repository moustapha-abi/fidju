-- L1-RID-02, partie 1 : estimation du prix avant commande (issue #117 ; opération createPriceEstimate du contrat ;
-- ADR 0007 : tarif unique, l'estimation affiche le tarif en vigueur et vérifie la zone de service).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent des
-- droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici ; afterMigrate.sql retire ensuite
-- UPDATE et TRUNCATE sur price_estimates (une estimation ne se réécrit pas).
--
-- Identifiants UUID v7 générés par le cœur, sans valeur par défaut ; instants en timestamptz ; montants en bigint,
-- francs CFA entiers ; points en geography(Point, 4326) de PostGIS (ADR 0015).
--
-- Seules les colonnes dont la commande a besoin (schéma PriceEstimate du contrat et contrôle de l'estimation à la
-- création de la course) : ni distance, ni durée, ni tracé (non calculés, OSRM viendra plus tard), ni code
-- promotionnel (L1-PRC-02 non réalisé : aucune estimation n'en porte). Aucune valeur par défaut, durée de validité
-- comprise : expires_at est calculé par le cœur à partir de la configuration (fidju.pricing.estimate-validity).

CREATE TABLE price_estimates (
    id                 uuid                   NOT NULL,
    fare_id            uuid                   NOT NULL,
    price_xof          bigint                 NOT NULL,
    discount_xof       bigint                 NOT NULL,
    amount_due_xof     bigint                 NOT NULL,
    pickup             geography(Point, 4326) NOT NULL,
    dropoff            geography(Point, 4326) NOT NULL,
    created_by_user_id uuid                   NOT NULL,
    created_by_role    varchar(20)            NOT NULL,
    customer_phone     varchar(13),
    created_at         timestamptz            NOT NULL,
    expires_at         timestamptz            NOT NULL,
    CONSTRAINT price_estimates_pk PRIMARY KEY (id),
    -- Version du tarif appliquée (PriceEstimate.fareId) ; une version du tarif n'est jamais supprimée (V3).
    CONSTRAINT price_estimates_fare_fk FOREIGN KEY (fare_id) REFERENCES fares (id),
    CONSTRAINT price_estimates_price_xof_ck CHECK (price_xof >= 1),
    -- Réduction au plus égale au prix ; montant dû = prix - réduction, jamais négatif (L1-PRC-02).
    CONSTRAINT price_estimates_discount_xof_ck CHECK (discount_xof >= 0 AND discount_xof <= price_xof),
    CONSTRAINT price_estimates_amount_due_xof_ck CHECK (amount_due_xof = price_xof - discount_xof),
    -- x-roles de createPriceEstimate.
    CONSTRAINT price_estimates_created_by_role_ck CHECK (created_by_role IN ('PASSENGER', 'OPERATOR', 'DRIVER')),
    -- Numéro du client qui appelle : saisi par l'opérateur seulement, au format du contrat (PhoneNumber).
    CONSTRAINT price_estimates_customer_phone_ck CHECK (customer_phone IS NULL OR customer_phone ~ '^\+221[0-9]{9}$'),
    CONSTRAINT price_estimates_customer_phone_operator_ck
        CHECK (customer_phone IS NULL OR created_by_role = 'OPERATOR'),
    CONSTRAINT price_estimates_validity_ck CHECK (expires_at > created_at)
);

COMMENT ON TABLE price_estimates IS
    'Estimations du prix avant commande (createPriceEstimate, L1-RID-02) : tarif en vigueur figé, durée de validité.';
COMMENT ON COLUMN price_estimates.fare_id IS 'Version du tarif appliquée ; l''estimation est caduque dès qu''elle n''est plus en vigueur.';
COMMENT ON COLUMN price_estimates.price_xof IS 'Tarif unique en vigueur à la création, en francs CFA entiers.';
COMMENT ON COLUMN price_estimates.discount_xof IS 'Réduction d''un code promotionnel ; 0 tant que L1-PRC-02 n''est pas réalisé.';
COMMENT ON COLUMN price_estimates.amount_due_xof IS 'Montant dû : price_xof - discount_xof.';
COMMENT ON COLUMN price_estimates.pickup IS 'Départ (donnée de position, jamais journalisée).';
COMMENT ON COLUMN price_estimates.dropoff IS 'Arrivée (donnée de position, jamais journalisée).';
COMMENT ON COLUMN price_estimates.created_by_user_id IS 'Auteur : identifiant du compte Keycloak (sub du jeton).';
COMMENT ON COLUMN price_estimates.created_by_role IS 'Rôle de l''auteur : PASSENGER, OPERATOR ou DRIVER.';
COMMENT ON COLUMN price_estimates.customer_phone IS 'Numéro du client qui appelle, seulement s''il est saisi par l''opérateur.';
COMMENT ON COLUMN price_estimates.expires_at IS 'Fin de validité : création + fidju.pricing.estimate-validity.';

-- Réponses mémorisées de createPriceEstimate par clé Idempotency-Key (section « Idempotence » du contrat), même forme
-- que driver_idempotent_requests (V5) en attendant le mécanisme commun (issue #115). Une ligne par appelant et par clé ;
-- seules les réponses 2xx et les erreurs métier 4xx sont mémorisées ; aucune réponse du module ne contient de secret.
CREATE TABLE pricing_idempotent_requests (
    id              uuid        NOT NULL,
    caller_id       uuid        NOT NULL,
    idempotency_key uuid        NOT NULL,
    operation       varchar(40) NOT NULL,
    request_hash    bytea       NOT NULL,
    response_status integer     NOT NULL,
    response_body   text        NOT NULL,
    created_at      timestamptz NOT NULL,
    CONSTRAINT pricing_idempotent_requests_pk PRIMARY KEY (id),
    CONSTRAINT pricing_idempotent_requests_caller_key_uk UNIQUE (caller_id, idempotency_key),
    -- Empreinte SHA-256 de l'opération et du corps.
    CONSTRAINT pricing_idempotent_requests_request_hash_ck CHECK (octet_length(request_hash) = 32),
    CONSTRAINT pricing_idempotent_requests_response_status_ck CHECK (response_status BETWEEN 200 AND 499)
);

COMMENT ON TABLE pricing_idempotent_requests IS
    'Réponses mémorisées des opérations du module pricing par clé Idempotency-Key (L1-RID-02).';
COMMENT ON COLUMN pricing_idempotent_requests.caller_id IS 'Appelant : identifiant du compte Keycloak (sub du jeton).';
