-- L1-ACC-01, partie 3 (issue #671) : nom d'utilisateur Keycloak opaque du passager (ADR 0086, « Choix techniques »).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju. Les droits de fidju_app viennent des
-- droits par défaut posés par infra/recette/postgres/roles-coeur.sh : aucun GRANT ici. afterMigrate.sql retire UPDATE et
-- TRUNCATE à fidju_app sur cette table.
--
-- Pourquoi une table. Keycloak recopie le nom d'utilisateur dans ses journaux : celui d'un passager ne doit pas être son
-- numéro. Le cœur donne donc à chaque compte passager un nom tiré au hasard (UUID v4, sans lien avec le numéro : ni
-- hachage, qui se retrouverait en essayant tous les numéros, ni secret de plus). Mais ce nom sert aussi de clé de reprise :
-- une création interrompue (réponse perdue, échec avant l'attribution des rôles ou avant l'écriture locale) est retrouvée
-- à la connexion suivante par ce nom d'utilisateur. Le nom doit donc être retenu pour le numéro, avant l'appel qui crée
-- le compte dans Keycloak, dans une transaction validée à part : même si la connexion échoue ensuite, le nom reste, et la
-- reprise cherche le même compte au lieu d'en créer un second.
--
-- Une ligne par numéro dont la première connexion est en cours ou a échoué. Elle est supprimée dans la transaction qui
-- écrit la ligne locale du compte (users) : un numéro qui a son compte passager n'a plus de ligne ici. Une ligne qui reste est la
-- trace d'un compte Keycloak possible sans ligne locale. Aucune durée de conservation n'est fixée (question ouverte) :
-- effacer la ligne d'un compte Keycloak qui existe peut-être ferait créer un doublon à la connexion suivante.

CREATE TABLE passenger_keycloak_usernames (
    phone_number varchar(13) NOT NULL,
    username     uuid        NOT NULL,
    reserved_at  timestamptz NOT NULL,
    CONSTRAINT passenger_keycloak_usernames_pk PRIMARY KEY (phone_number),
    -- Schéma PhoneNumber du contrat : E.164 sénégalais (comme users_phone_number_format_ck).
    CONSTRAINT passenger_keycloak_usernames_phone_number_ck CHECK (phone_number ~ '^\+221[0-9]{9}$'),
    -- Deux numéros ne partagent jamais un nom d'utilisateur.
    CONSTRAINT passenger_keycloak_usernames_username_uk UNIQUE (username)
);

COMMENT ON TABLE passenger_keycloak_usernames IS
    'Nom d''utilisateur Keycloak opaque retenu pour le numéro d''un passager dont la première connexion est en cours ou a échoué (L1-ACC-01, ADR 0086) ; supprimé avec l''écriture de la ligne users.';
COMMENT ON COLUMN passenger_keycloak_usernames.phone_number IS
    'Numéro du passager (donnée personnelle, comme users.phone_number) ; jamais envoyé à Keycloak.';
COMMENT ON COLUMN passenger_keycloak_usernames.username IS
    'UUID aléatoire (v4) : nom d''utilisateur du compte dans Keycloak, sans lien avec le numéro.';
COMMENT ON COLUMN passenger_keycloak_usernames.reserved_at IS 'Heure de la réservation, horloge du cœur (UTC).';
