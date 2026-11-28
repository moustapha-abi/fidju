-- L1-RID-01 (issue #413, partie 1) : une seule course ouverte par passager (ADR 0069 ; contrat d'API 3.15.0,
-- createPassengerRide, code 409 PASSENGER_RIDE_ALREADY_OPEN ; dossier de conception, section 5).
--
-- Exécutée par Flyway sous le rôle fidju_migration, propriétaire du schéma fidju : aucun GRANT ici.
--
-- Numérotation : V43 (#425) et V44 (#431) sont prises par des pull requests ouvertes au moment de l'écriture.
--
-- Course ouverte, pour cette règle seulement : course rattachée à un compte passager dont le statut est DEMANDEE,
-- RECHERCHE, DISPATCH_OPERATEUR, ACCEPTEE, SUR_PLACE, EN_COURSE ou TERMINEE (TERMINEE : course terminée pas encore
-- payée, réponse du product owner titulaire du 27 novembre 2026, question 62 du contrat, option B). Seuls PAYEE et
-- ANNULEE sont hors de l'index. Les courses sans compte passager (saisies par l'opérateur, hélées) n'y entrent pas :
-- passenger_id est NULL. Même modèle que rides_active_driver_uk (V10).
--
-- Un changement de la liste des statuts par le titulaire se traduit par une nouvelle migration qui recrée l'index.
--
-- Aucune donnée n'est supprimée ni modifiée. Si une base contient déjà deux courses ouvertes du même passager (cas
-- possible avant cette règle), la migration s'arrête avec un message qui ne cite que le nombre de comptes concernés,
-- jamais un identifiant : la reprise de ces données est une décision humaine.

-- Verrou en partage jusqu'à la fin de la migration : aucune écriture sur rides entre le contrôle et la création de
-- l'index (les lectures restent possibles).
LOCK TABLE rides IN SHARE MODE;

DO $$
DECLARE
    offenders bigint;
BEGIN
    SELECT count(*) INTO offenders FROM (
        SELECT passenger_id FROM rides
        WHERE passenger_id IS NOT NULL
          AND status IN ('DEMANDEE', 'RECHERCHE', 'DISPATCH_OPERATEUR', 'ACCEPTEE', 'SUR_PLACE', 'EN_COURSE', 'TERMINEE')
        GROUP BY passenger_id HAVING count(*) > 1) duplicated;
    IF offenders > 0 THEN
        RAISE EXCEPTION 'V45 : % compte(s) passager ont plusieurs courses ouvertes ; les régulariser avant la migration',
            offenders;
    END IF;
END
$$;

CREATE UNIQUE INDEX rides_open_passenger_uk ON rides (passenger_id)
    WHERE passenger_id IS NOT NULL
      AND status IN ('DEMANDEE', 'RECHERCHE', 'DISPATCH_OPERATEUR', 'ACCEPTEE', 'SUR_PLACE', 'EN_COURSE', 'TERMINEE');

COMMENT ON INDEX rides_open_passenger_uk IS
    'Une seule course ouverte par compte passager, même entre requêtes concurrentes (ADR 0069, L1-RID-01).';
