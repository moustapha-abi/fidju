-- L1-ACC-01, partie 2a (issue #512) : compte passager créé par la vérification du code SMS (verifyOtp), sans nom.
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju : aucun GRANT ici.
--
-- Le contrat (schéma UserProfile) laisse le prénom et le nom du passager facultatifs : il les renseigne ensuite par
-- updateMyProfile. Un compte passager est donc écrit sans nom (les deux colonnes nulles), alors que V17 les exigeait
-- toutes deux, non vides. Les règles du personnel ne changent pas : un compte chauffeur ou back-office garde un prénom
-- et un nom non vides (schéma User, UserCreate).
--
-- Règle de la nouvelle contrainte : un prénom ou un nom présent n'est jamais vide ; l'un comme l'autre peut être absent
-- (le passager peut ne renseigner que l'un des deux : UserProfileUpdate), mais seulement pour un compte dont les rôles
-- sont exactement PASSENGER ; tout autre compte a les deux.

ALTER TABLE users
    ALTER COLUMN first_name DROP NOT NULL,
    ALTER COLUMN last_name DROP NOT NULL;

ALTER TABLE users DROP CONSTRAINT users_names_ck;

ALTER TABLE users ADD CONSTRAINT users_names_ck CHECK (
    (first_name IS NULL OR length(btrim(first_name)) > 0)
    AND (last_name IS NULL OR length(btrim(last_name)) > 0)
    AND ((first_name IS NOT NULL AND last_name IS NOT NULL) OR roles = ARRAY['PASSENGER']::varchar(20)[]));

COMMENT ON COLUMN users.first_name IS 'Prénom ; absent pour un passager qui ne l''a pas encore renseigné.';
COMMENT ON COLUMN users.last_name IS 'Nom ; absent pour un passager qui ne l''a pas encore renseigné.';

-- La table accueille désormais aussi les comptes passagers, créés par la connexion par code SMS (L1-ACC-01, partie 2a) :
-- les commentaires de V17 qui la réservaient aux comptes de L1-ACC-02 sont corrigés.
COMMENT ON TABLE users IS
    'Comptes gérés par le module account : chauffeurs et back-office (L1-ACC-02), passagers (L1-ACC-01) ; identifiant = identifiant Keycloak.';
COMMENT ON COLUMN users.created_by_id IS
    'Auteur de la création : identifiant du compte Keycloak de l''administrateur, ou le compte lui-même pour un passager.';
COMMENT ON COLUMN users.updated_by_id IS
    'Auteur de la dernière modification (égal à l''auteur de la création à la création) : l''administrateur, ou le passager lui-même.';
COMMENT ON COLUMN keycloak_admin_calls.actor_id IS
    'Auteur : identifiant du compte Keycloak de l''administrateur ; UUID nul (00000000-0000-0000-0000-000000000000) pour un appel fait par la connexion d''un passager (aucun administrateur).';
