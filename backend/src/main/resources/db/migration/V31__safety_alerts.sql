-- L1-SAF-01, partie 1 : déclenchement d'une alerte de sécurité (triggerSafetyAlert ; issue #291 ; constat C25 de la
-- conformité, issue #59 ; ADR 0015, ADR 0024).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent des
-- droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici. La version 30 est prise par la
-- branche lot1/account-modification-compte (staff_user_changes), d'où le numéro 31.
--
-- 1. Le registre des alertes (V22, module tracking) reçoit les colonnes propres aux alertes SAFETY : l'auteur du
--    déclenchement (raisedBy du contrat) et le compte du passager de la course. Aucune donnée personnelle n'est copiée :
--    ni nom, ni numéro, seulement des identifiants de compte ; le nom d'affichage du passager est relu dans l'annuaire des
--    comptes à chaque lecture, comme le chauffeur (AlertViews). La position du déclenchement reprend les colonnes
--    existantes (geography(Point, 4326) et heure de réception par le serveur). L'heure donnée par l'appareil
--    (SafetyAlertCreate.occurredAt) n'est qu'une information : elle n'est pas conservée (ADR 0015, point 6).
--
-- 2. Table des réponses mémorisées par clé Idempotency-Key du module safety, même structure que
--    ride_idempotent_requests (V10). Conservation : 30 jours après la création (ADR 0047, point 6), par la purge du
--    module (SafetyIdempotentResponsePurge).
--
-- Aucune valeur métier ici : ni délai d'accusé de réception, ni destinataires du SMS d'escalade, ni durée de
-- conservation des alertes SAFETY (questions ouvertes de l'issue #291).

ALTER TABLE alerts
    ADD COLUMN raised_by_id   uuid,
    ADD COLUMN raised_by_role varchar(20),
    ADD COLUMN passenger_id   uuid;

-- Auteur du déclenchement : Actor.role du contrat restreint aux deux rôles de triggerSafetyAlert (x-roles PASSENGER,
-- DRIVER) ; l'identifiant et le rôle vont ensemble.
ALTER TABLE alerts
    ADD CONSTRAINT alerts_raised_by_role_ck CHECK (raised_by_role IS NULL OR raised_by_role IN ('PASSENGER', 'DRIVER')),
    ADD CONSTRAINT alerts_raised_by_ck CHECK ((raised_by_id IS NULL) = (raised_by_role IS NULL)),
    -- Une alerte de sécurité porte toujours sa course et son auteur ; auteur et passager n'existent que pour ce type.
    -- Le passager reste nul pour une course sans compte passager (course hélée ou saisie par l'opérateur).
    ADD CONSTRAINT alerts_safety_ck CHECK (
        (type = 'SAFETY' AND ride_id IS NOT NULL AND raised_by_id IS NOT NULL)
        OR (type <> 'SAFETY' AND raised_by_id IS NULL AND passenger_id IS NULL));

COMMENT ON COLUMN alerts.raised_by_id IS
    'Alerte SAFETY : compte (sub Keycloak) qui a déclenché l''alerte, passager ou chauffeur de la course ; jamais un nom.';
COMMENT ON COLUMN alerts.raised_by_role IS 'Alerte SAFETY : rôle de l''auteur (PASSENGER ou DRIVER).';
COMMENT ON COLUMN alerts.passenger_id IS
    'Alerte SAFETY : compte du passager de la course, nul sans compte passager ; le nom d''affichage est relu dans l''annuaire, jamais copié.';
COMMENT ON COLUMN alerts.position IS
    'Position WGS84 (SRID 4326) : tablette silencieuse, dernière position du service en cours (jamais d''un service précédent, nulle s''il n''en a aucune) ; alerte SAFETY, position du déclenchement envoyée par l''appareil, nulle sans position. Donnée de localisation, jamais journalisée.';
COMMENT ON COLUMN alerts.position_recorded_at IS
    'Heure de mesure de la position ; pour une alerte SAFETY, heure de réception par le serveur (l''heure de l''appareil n''est pas conservée, ADR 0015).';

CREATE TABLE safety_idempotent_requests (
    id              uuid        NOT NULL,
    caller_id       uuid        NOT NULL,
    idempotency_key uuid        NOT NULL,
    operation       varchar(40) NOT NULL,
    request_hash    bytea       NOT NULL,
    response_status integer     NOT NULL,
    response_body   text        NOT NULL,
    created_at      timestamptz NOT NULL,
    CONSTRAINT safety_idempotent_requests_pk PRIMARY KEY (id),
    CONSTRAINT safety_idempotent_requests_caller_key_uk UNIQUE (caller_id, idempotency_key),
    -- Empreinte SHA-256 de l'opération et du corps.
    CONSTRAINT safety_idempotent_requests_request_hash_ck CHECK (octet_length(request_hash) = 32),
    CONSTRAINT safety_idempotent_requests_response_status_ck CHECK (response_status BETWEEN 200 AND 499)
);

COMMENT ON TABLE safety_idempotent_requests IS
    'Réponses mémorisées des opérations du module safety par clé Idempotency-Key (L1-SAF-01) ; conservées 30 jours (ADR 0047).';
COMMENT ON COLUMN safety_idempotent_requests.caller_id IS 'Appelant : identifiant du compte Keycloak (sub du jeton).';
COMMENT ON COLUMN safety_idempotent_requests.request_hash IS
    'Empreinte SHA-256 de l''opération et de la requête : ni la course, ni la position, ni l''heure n''y sont lisibles.';
COMMENT ON COLUMN safety_idempotent_requests.response_body IS
    'Réponse rendue : pour une alerte SAFETY, l''alerte avec sa position de déclenchement ; supprimée avec la ligne.';
