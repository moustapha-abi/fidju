# Rapport de recette — Lot <N> — <AAAA-MM-JJ>

Modèle à copier sous `docs/rapports/recette/AAAA-MM-JJ-lot<N>.md`, rédigé par l'agent `qa`. Les scénarios sont ceux de `tests/e2e/README.md` ; les critères de sortie sont ceux de la section 11 du dossier de conception. Un critère sans preuve est un critère non vérifié. Aucune donnée réelle, aucun secret, aucun mot de passe dans ce rapport ni dans ses preuves.

## 1. En-tête

| Champ | Valeur |
| --- | --- |
| Lot | <N> (critères de sortie : G<N>) |
| Environnement | développement (docker compose, faux fournisseurs) / recette (`https://recette.fidju.sn`) / appareil réel |
| Version de `main` | commit `<SHA court>` ; contrat d'API `<version>` |
| Versions des apps | passager `<version>` (Android / iOS, simulateur ou iPhone) ; chauffeur `<version>` ; back-office `<version>` |
| Date et heure (`Africa/Dakar`) | <AAAA-MM-JJ, hh:mm à hh:mm> |
| Testeur | <nom ou rôle> |
| Appareils | <modèle, version du système, opérateur de la carte SIM, ou « simulateur »> |
| Paramètres saisis | <valeur d'essai ou valeur du titulaire, par paramètre, avec la source : voir section 3 de `tests/e2e/README.md`> |
| Fournisseurs | SMS : faux / réel (numéros de la liste fermée) ; push : faux / FCM ; paiement : bouchon / environnement de test Wave |
| Crédit SMS consommé | <nombre d'envois réels> sur <crédit d'essai restant avant le test> |

## 2. Résultat par critère

Résultats admis : **Passé**, **Échoué**, **Bloqué** (un préalable manque : le citer), **Non joué**, **Réserve** (passé avec une réserve écrite, par exemple iOS sur simulateur, ADR 0070). Une ligne par scénario ; un critère est « Passé » seulement si tous ses scénarios le sont.

| Critère de sortie | Scénario | Résultat | Preuve | Anomalies ouvertes |
| --- | --- | --- | --- | --- |
| 1. App passager installable en test (Google Play, TestFlight) | G2-1.1 | | | |
| | G2-1.2 | | | |
| | G2-1.3 | | | |
| | G2-1.4 | | | |
| | G2-1.5 | | | |
| 2. Course de l'app attribuée, suivie, encaissée, notée (Android et iOS) | G2-2.1 à G2-2.13 | | | |
| 3. Course saisie par l'opérateur, même cycle | G2-3.1 à G2-3.4 | | | |
| 4. Course hélée démarrée et encaissée depuis la tablette | G2-4.1 à G2-4.4 | | | |
| 5. Les 8 tricycles remontent leur position pendant tout le service | G2-5.1 à G2-5.6 | | | |
| 6. Tablette éteinte ou déconnectée : alerte au gestionnaire | G2-6.1 à G2-6.5 | | | |
| 7. Remise de caisse saisie, rapprochée, validée | G2-7.1 à G2-7.8 | | | |
| 8. Sauvegarde et restauration testées en recette | G2-8.1 à G2-8.4 | | | |

Développer chaque ligne « G2-x.y à G2-x.z » en une ligne par scénario au moment de remplir le rapport. Colonne « Preuve » : type (JRN-API, TRAMES, CAP, VID, SQL, JRN-CŒUR) et lien ou nom du fichier joint. Colonne « Anomalies ouvertes » : numéros d'issues.

## 3. Détail des scénarios non passés

Pour chaque scénario Échoué, Bloqué ou en Réserve : identifiant, étape en cause, constat en une phrase, preuve, issue ouverte ou préalable manquant (avec son numéro d'issue ou de pull request), et ce qui permettra de le rejouer.

| Scénario | Étape | Constat | Preuve | Issue ou préalable |
| --- | --- | --- | --- | --- |
| | | | | |

## 4. Anomalies

Une issue GitHub par anomalie (modèle `.github/ISSUE_TEMPLATE/anomalie.md`, label `anomalie`), affectée à l'agent du dossier concerné : `backend`, `mobile`, `backoffice`, `devops`, `design`. L'agent `qa` ne corrige pas le code de production. Gravité : **bloquante** (un critère de sortie ne peut pas passer), **majeure** (un critère passe en contournement ou une règle d'une story est violée), **mineure** (le critère passe, défaut sans effet sur la règle).

| Issue | Titre | Gravité | Story | Scénario | Affectée à | État |
| --- | --- | --- | --- | --- | --- | --- |
| | | | | | | |

Contenu de chaque issue :

- **Story concernée** : `L?-MOD-??`, avec le critère d'acceptation en cause.
- **Gravité** : bloquante / majeure / mineure.
- **Étapes de reproduction** : numérotées, avec les données fictives utilisées, les paramètres saisis et l'ordre des appels ; un tiers doit pouvoir rejouer sans rien deviner.
- **Résultat attendu** : avec sa source (critère de la story, ADR, contrat d'API).
- **Résultat obtenu** : constat factuel.
- **Environnement** : application, version, appareil, environnement, commit de `main`.
- **Preuves** : captures, journaux, trames, sans donnée personnelle ni secret ; numéros de téléphone masqués.

## 5. Écarts de sources relevés

Deux sources qui se contredisent ne sont pas tranchées par l'agent `qa` : l'écart est noté ici, puis dans l'issue concernée, et le product owner arbitre.

| Source A | Source B | Écart | Issue |
| --- | --- | --- | --- |
| | | | |

## 6. Conclusion

- Critères passés : <n> sur <total> ; critères en réserve : <liste et réserve> ; critères échoués ou bloqués : <liste>.
- Anomalies ouvertes par gravité : bloquantes <n>, majeures <n>, mineures <n>.
- Recommandation de l'agent `qa` au product owner : <prononcer / ne pas prononcer la sortie du lot, avec la condition>. La décision de sortie revient au product owner.
- Pour les critères qui demandent le terrain à Ziguinchor (par exemple G2-5.6) : la recette terrain est humaine ; renvoyer à sa fiche et à son compte rendu.
