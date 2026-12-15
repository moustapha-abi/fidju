# 0086 — Connexion du passager : durée de session, journal des connexions, SMS réels en recette

- Statut : acceptée, pour la section « Décision ». La section « Choix techniques de l'équipe » n'est pas une décision du titulaire.
- Date : 15 décembre 2026
- Décideur : Moustapha, product owner titulaire. Réponse écrite du 15 décembre 2026, dans la session de travail : « #657 A A A A A, #644 AAA, #512 1A 2A 3A, #641 A A ». La présente ADR consigne la partie « #512 1A 2A 3A ». Options et recommandation : commentaire de l'agent `architecte` dans #512 (https://github.com/moustapha-abi/fidju/issues/512#issuecomment-7732969822). Chaque réponse suit la recommandation.
- Complète, sans la modifier : ADR 0077 (jetons Keycloak du passager), points laissés dans « Ce qui reste ouvert ».
- Confirme : ADR 0062 (écrit de Kanuuren SUARL avant tout SMS réel). Précise : ADR 0030, point 3, pour le journal des connexions seulement (voir « Écart relevé »).
- Numérotation : 0086 était libre sur `main` et sur les branches distantes le 15 décembre 2026 (précédente : 0085, même branche).
- Issues : #512 (partie 2, `verifyOtp`), #18 (fournisseur SMS), #590 (essai de la variante RFC 7523).

## Décision

1. **Session du passager : 30 jours d'inactivité, 90 jours au plus.** Un nouveau code SMS est demandé après 30 jours sans ouvrir l'app, et au plus tard tous les 90 jours. Options écartées : B, 90 jours et un an ; C, 7 jours et 30 jours.
2. **Journal des connexions (date, compte, adresse IP) : gardé 90 jours.** Options écartées : B, 30 jours ; C, 12 mois.
3. **SMS réels en recette : la règle de l'ADR 0062 est gardée.** Si la lettre signée de Kanuuren SUARL et les identifiants LAfricaMobile ne sont pas là le **vendredi 18 décembre 2026 au soir**, la connexion est démontrée sur l'environnement de développement. Le critère 2 de G2 porte alors la réserve « connexion par SMS réel à confirmer en recette ». Options écartées : B, exception temporaire avec lecture du code sur le serveur de recette ; C, démonstration reportée après le 22 décembre.

## Choix techniques de l'équipe

Présentés au titulaire comme techniques, sans réponse attendue. Ils sont proposés par l'équipe dans le cadre de l'ADR 0077 et soumis à l'avis de `conformite` avant fusion. La variante RFC 7523 n'applique pas tous les garde-fous de l'ADR 0077 (essai #590) : l'extension Keycloak s'applique donc, selon la décision 2 de cette ADR.

| Sujet | Choix |
| --- | --- |
| Signature du ticket | ES256, seul algorithme accepté ; `kid` = empreinte de la clé publique |
| Clé privée | Détenue par le cœur seul, une par environnement, générée sur le serveur ; rotation annuelle et à tout soupçon ; clé absente : route fermée |
| Contenu du ticket | Identifiant Keycloak du compte, jamais le numéro |
| Durée | 60 s, avec 5 s de tolérance d'horloge |
| Rejeu | `jti` refusé au second passage, y compris après un redémarrage de Keycloak |
| Qui présente le ticket | Le cœur, par le réseau interne. Le flux de `fidju-passenger-app` n'accepte que le ticket : ni mot de passe, ni code, ni repli |
| Rôles | Rôles effectifs, groupes compris ; tout rôle autre que `PASSENGER` et les rôles techniques est refusé |
| Session longue | Session « hors ligne » de Keycloak, réservée à ce client, pour ne pas relever le plafond de 10 heures du back-office |
| Nom d'utilisateur Keycloak | Opaque, pas le numéro, que Keycloak recopierait dans ses journaux ; à faire avant le premier compte réel |
| Panne de Keycloak | Aucun jeton ; le code est consommé et le passager en redemande un |
| Image Keycloak | Construite en CI depuis la version 26.7.5 épinglée, avec l'extension et ses tests |

**« Rôles techniques »** : l'ADR 0077 exige des rôles « exactement `PASSENGER` ». Les rôles que Keycloak ajoute lui-même doivent donc former une liste fermée, écrite dans l'extension et relue par `conformite`. Aucun rôle du chauffeur ou du back-office ne peut y entrer.

## À prouver par un essai avant la fusion

- Rejeu d'un ticket refusé après un redémarrage de Keycloak, dans toute sa durée de validité, tolérance comprise.
- Durées réelles de 30 et 90 jours. Keycloak mesure l'inactivité depuis le dernier renouvellement, pas depuis l'ouverture de l'app : vérifier que l'ouverture de l'app avec du réseau renouvelle la session.
- Plafond de 10 heures du back-office inchangé.
- Déconnexion, suppression et désactivation du compte (L1-ACC-03) : la session hors ligne est bien révoquée.
- Création d'un compte sans nom : le profil de recette exige un prénom et un nom.
- Ni ticket, ni jeton, ni numéro dans les journaux.
- ES256 : l'essai #590 n'a joué que RS256.

## Écart relevé, à corriger par `conformite`

L'ADR 0030 (point 3) et la politique publiée fixent « journaux techniques : 30 jours ». La question posée au titulaire ne citait pas cet écart. Lecture retenue : la décision 2, plus récente et plus précise, vaut pour le seul journal des connexions ; les autres journaux techniques restent à 30 jours. La politique ne mentionne pas cette durée de 90 jours : elle est à compléter avant le premier passager réel. Les sauvegardes gardent ensuite une copie jusqu'à la fin de leur rotation (ADR 0076).

## Ce qui reste ouvert

- Réponse exacte de `verifyOtp` quand Keycloak est en panne : à ajouter au contrat.
- Durée du journal d'administration de Keycloak : la décision 2 ne porte que sur les connexions.
- Critère 3 de G2 : le planning (étape S5) lie aussi ce critère au SMS réel ; la réserve de la décision 3 ne vise que le critère 2.
- Connexion en développement avec le faux fournisseur SMS : le mode retenu n'existe pas en production (ADR 0077).

## Conséquences

- Agent `architecte` : contrat de `verifyOtp` : panne de Keycloak, émission des jetons, durée de session ; question 21 de `docs/api/README.md` à clore.
- Agent `devops` : extension Keycloak, image et tests en CI ; durées de session sur le client et le royaume ; journal des connexions à 90 jours dans chaque environnement déployé ; clients `fidju-passenger-app` et `fidju-backend` en recette ; fiche de génération de la clé sur le serveur et fiche de saisie LAfricaMobile.
- Agent `backend` : émetteur du ticket et échange réel derrière l'interface du module `account`, compte au nom opaque, route fermée sans clé.
- Agent `mobile` : renouvellement à l'ouverture de l'app ; retour à l'écran du numéro quand la session a pris fin.
- Agent `conformite` : avis sur la session hors ligne, les rôles techniques et la signature ; registre T1 et T9 ; politique de confidentialité.
- Agent `qa` : essais ci-dessus et scénario de connexion ; démonstration en recette, ou en développement après le 18 décembre.
- Agent `product-owner` : constat le 18 décembre au soir ; réserve du critère 2 écrite dans le planning si elle s'applique.
- Titulaire, avant le 18 décembre au soir : obtenir la lettre signée de Kanuuren SUARL ; saisir les identifiants LAfricaMobile et la liste des numéros de l'équipe. Aucun agent ne lit ni ne saisit ces valeurs.
- Aucune autre ADR n'est modifiée.
