-- L1-TRK-01, constat C2 (issue #123) : marque de révocation de la tablette (ADR 0040, point 9, réponse 3-B ; contrat
-- 3.2.0, schéma Tablet, champ revokedAt). Le rattachement d'un jeton à sa tablette passe par le client émetteur
-- (azp = fidju-tablette-<tablets.id>) et ne demande aucune colonne (ADR 0040, point 3) : seule la révocation en ajoute
-- une.
--
-- Une tablette révoquée voit tous ses jetons refusés (403 TABLET_REVOKED), y compris ceux déjà émis. Aucune levée de
-- révocation n'est décidée (ADR 0040, point 9 ; arbitrage 33-A du 5 novembre 2026) : une fois renseignée, la date ne
-- change plus, et le déclencheur ci-dessous le garantit en base, même sous le rôle d'exécution fidju_app.
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju.

ALTER TABLE tablets ADD COLUMN revoked_at timestamptz;

COMMENT ON COLUMN tablets.revoked_at IS
    'Heure de la révocation (UTC), NULL si la tablette n''est pas révoquée. Une fois renseignée, ne change plus.';

-- Révocation définitive : une date de révocation ne s'efface ni ne se réécrit. La suppression de la ligne reste
-- possible (aucune route du contrat ne supprime une tablette ; les tests vident la table).
-- search_path figé, comme fares_history_guard (V3) : la fonction ne résout aucun nom par le chemin de l'appelant.
CREATE FUNCTION tablets_revocation_guard() RETURNS trigger
    LANGUAGE plpgsql
    SET search_path = pg_catalog, pg_temp
AS
$$
BEGIN
    IF OLD.revoked_at IS NOT NULL AND NEW.revoked_at IS DISTINCT FROM OLD.revoked_at THEN
        RAISE EXCEPTION 'La révocation d''une tablette est définitive'
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER tablets_revocation_guard
    BEFORE UPDATE OF revoked_at ON tablets
    FOR EACH ROW
EXECUTE FUNCTION tablets_revocation_guard();

COMMENT ON FUNCTION tablets_revocation_guard() IS
    'Refuse d''effacer ou de réécrire tablets.revoked_at une fois renseignée (ADR 0040, point 9).';
