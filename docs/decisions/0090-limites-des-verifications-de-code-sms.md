# 0090 — Limites des vérifications de code SMS (`verifyOtp`)

- Statut : acceptée, pour la section « Décision du titulaire ». La section « Lecture de l'équipe » n'est pas une décision du titulaire.
- Date : 17 décembre 2026
- Décideur : Moustapha, product owner titulaire. Deux réponses écrites du 17 décembre 2026 : **« #686 A »**, reportée dans la PR #686 avant sa fusion et dans l'issue #671 ; **« #671 A »**, à 22 h 24 (heure de Dakar), reportée dans l'issue #671. Chaque réponse suit la recommandation.
- Complète : ADR 0078, qui ne fixe que les limites de `requestOtp` ; ADR 0031 (essais erronés et blocage du numéro). Leur texte n'est pas modifié.
- Numérotation : 0090 était libre sur `main` et sur les branches distantes le 18 décembre 2026 (dernière ADR : 0089).
- Issue et pull request : #671 (L1-ACC-01), PR #686 (route `verifyOtp`).

## Contexte

`verifyOtp` vérifie le code reçu par SMS, sans compte. Le contrat annonçait deux limites, sans valeur : par numéro et par adresse IP. Le cœur n'a pas de limite de vérifications par numéro : il bloque le numéro après 5 essais erronés, pendant 15 minutes (ADR 0031). Aucune valeur n'était décidée pour la limite par adresse IP, et la route reste fermée sans elle.

## Options proposées

**Vérifications par numéro** (PR #686)

- **A (recommandée)** : le blocage du numéro après 5 essais erronés suffit.
- **B** : ajouter une limite propre de vérifications par numéro.

**Vérifications par adresse IP** (issue #671)

- **A (recommandée)** : 60 par 15 minutes. Beaucoup d'abonnés partagent une même adresse chez leur opérateur : moins de risque de bloquer des passagers honnêtes. Contrepartie : plus d'essais permis à un attaquant.
- **B** : 20 par 15 minutes, comme les demandes de code. Plus strict, avec plus de risque de bloquer des passagers honnêtes.

## Décision du titulaire

1. **Par numéro : A.** Aucune limite de vérifications propre au numéro. Le blocage après 5 essais erronés suffit.
2. **Par adresse IP : A.** 60 vérifications de code par adresse IP par 15 minutes.

## Lecture de l'équipe

Ces points ne sont pas dans les réponses du titulaire.

**Réglages du cœur** qui portent la décision 2 :

| Variable | Valeur |
| --- | --- |
| `FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_LIMIT` | 60 |
| `FIDJU_ANONYMOUS_VERIFY_OTP_PER_IP_WINDOW` | 15 minutes (`15m`) |

**Ce que le cœur fait déjà** (PR #686, lu dans le code le 18 décembre 2026) :

- Le compteur est propre à `verifyOtp`, sans lien avec celui de `requestOtp`.
- Tout appel qui passe ce contrôle est compté, quelle que soit la réponse ensuite (code faux ou demande expirée compris). Au-delà de la limite : `429 RATE_LIMITED` avec `Retry-After`, jusqu'à la fin de la fenêtre ; ces refus ne l'allongent pas.
- Le contrôle passe avant la lecture du corps et de la base. Un appel refusé par cette limite ne compte donc pas comme essai erroné.
- Un appel qui présente un jeton est refusé avant ce compteur et n'est pas compté.
- La fenêtre est fixe : elle part du premier appel de l'adresse. Le compteur est en mémoire et repart de zéro au redémarrage du cœur. Une adresse IPv6 est comptée par préfixe de 64 bits.
- Sans l'une des deux valeurs, ou sans clé de signature du ticket (ADR 0086), la route est fermée : `401 UNAUTHENTICATED`, code non consommé, rien compté.

**Effet sur les essais d'un attaquant** (calcul de l'équipe, non présenté au titulaire). Une adresse peut faire environ 240 vérifications par heure, soit 5 760 par jour. Avec un code de 6 chiffres, cela donne au plus 0,6 % de chance par jour environ de trouver un code, sur des numéros variés. Plusieurs adresses ensemble peuvent faire plus, mais la limite globale de 100 SMS par heure (ADR 0078) et les 5 essais par numéro plafonnent le total à 500 essais par heure environ, soit 1,2 % par jour au plus.

**Contrat.** Il ne fixe aucune valeur de limite. Il retire seulement la limite « par numéro » de `verifyOtp`. Le blocage `429 OTP_LOCKED` et la limite de demandes par numéro de `requestOtp` restent.

## Ce qui reste ouvert

- **Portée des valeurs.** Les questions et les réponses ne nomment aucun environnement : ni recette seule, ni production. À confirmer par le titulaire avant l'ouverture au public. Le cœur n'a aucune valeur par défaut : chaque environnement déployé a la sienne dans sa configuration.
- **Révision.** L'ADR 0078 prévoit de revoir ses valeurs après un mois de données réelles. Rien n'est écrit pour celles-ci.
- **Écart entre deux ADR acceptées, non tranché ici.** L'ADR 0031 fixe la longueur du code, sa validité, le nombre d'essais, le blocage et les demandes par numéro. L'ADR 0078 dit que la longueur, la validité et les essais « restent ouverts », et la question 10 de `docs/api/README.md` les liste encore. Le cœur applique l'ADR 0031.
- **Question 91** de `docs/api/README.md` (`requestOtp` ouverte alors que `verifyOtp` est fermée) : inchangée.
- Les autres conditions d'ouverture de la route, suivies dans #671 et #669, restent à remplir. La présente ADR n'ouvre pas la route.

## Conséquences

- **Agent `architecte`** : contrat 3.26.1 et question 10 de `docs/api/README.md` (fait avec la présente ADR).
- **Agent `backend`** : aucun changement du comptage. Corriger les textes qui disent la valeur « non décidée » : `backend/README.md`, `application.yml`, `PassengerLoginAccessProperties` et les commentaires de tests concernés. Reprendre 60 et `15m` dans le profil `dev`, comme pour `requestOtp`, reste à proposer dans sa pull request. Pas de valeur par défaut hors de ce profil.
- **Agent `devops`** : les deux variables dans la configuration de recette et dans les fichiers d'exemple. Les poser n'ouvre pas la route tant que la clé manque. Avant de poser la clé : fournisseur Keycloak de recette réel, au lieu de `fake` (#669).
- **Agent `conformite`** : revue des pull requests (`validation-humaine`), dont la mise à jour de la fiche T1 du registre des traitements faite avec la présente ADR.
- **Agent `qa`** : 60 appels admis puis `429 RATE_LIMITED` pour une même adresse ; `requestOtp` non touchée par ce refus ; blocage du numéro au cinquième essai erroné ; essai complet avec un vrai Keycloak avant l'ouverture (#671).
- **Agent `mobile`** : aucun changement de contrat à reprendre ; `429 RATE_LIMITED` et `429 OTP_LOCKED` existent déjà.
- **Agent `product-owner`** : poser au titulaire la question de la portée et signaler l'écart entre les ADR 0031 et 0078.
- Aucune autre ADR n'est modifiée.
