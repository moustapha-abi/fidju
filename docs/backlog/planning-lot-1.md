# Lot 1 — Planning de référence jusqu'au 22 décembre 2026

- Établi le 8 novembre 2026 par l'agent `product-owner`, à la demande du product owner titulaire (message du 7 novembre 2026, 22 h 57, heure de Dakar : « Je veux une date engageante. Je me suis engagé à finir l'appli avant fin décembre et je suis en congés à partir du 23/12. »).
- Statut : **proposition**, à valider par le product owner titulaire (décisions de la section 10). Tant qu'elle n'est pas validée, le périmètre du lot 1 reste celui de `docs/backlog/lot-1.md`.
- Tient lieu du chiffrage des durées prévu au début du lot 1 (ADR 0025, conséquences ; dossier de conception, section 11).
- Sources : `docs/backlog/lot-1.md`, `docs/conception/dossier-conception.md` (sections 7, 10, 11), ADR 0002, 0008, 0013, 0039, 0045 à 0048, `docs/backlog/actions/`, issues et pull requests du dépôt lues le 8 novembre 2026, historique de `main` depuis le 26 octobre 2026, contenu de `backend/`, `backoffice/` et `mobile/` au commit `5c73df2`.
- Convention : **[M]** mesuré dans le dépôt ; **[E]** estimé par l'équipe, avec son hypothèse.

Date butoir : **mardi 22 décembre 2026**. Tout geste ou accord écrit du product owner titulaire doit être donné au plus tard ce jour-là.

---

## 1. Ce que veut dire « application finie au 22 décembre »

### 1.1 Un préalable : G2 n'est pas atteignable au 22 décembre

Le dossier de conception (section 11) définit G2 comme « pilote validé sur le terrain ». Plusieurs de ses critères demandent le terrain : les 3 tricycles qui remontent leur position, une course de bout en bout sur iOS installée par TestFlight. G2 ne peut donc pas être prononcé avant que le pilote ait roulé. Les options ci-dessous parlent de **lot 1 livré**, c'est-à-dire chaque critère de G2 démontré en recette, prêt à être confirmé sur le terrain.

### 1.2 Options

| Option | Contenu au 22 décembre | Tenable ? | Conditions |
| --- | --- | --- | --- |
| **A1 — Lot 1 livré, P1 non nécessaires reportés** (recommandée) | Toutes les stories P0, plus la notation (L1-SAF-02, exigée par le critère 2 de G2), codées, fusionnées et recettées. Les 8 critères de G2 sont démontrés en recette : Android sur appareil réel ; iOS sur simulateur, puis sur iPhone par TestFlight dès que le compte Apple existe ; tablette d'essai et 2 tablettes simulées pour le critère 5. Les apps sont prêtes pour le test fermé (Google Play) et pour TestFlight, et y sont versées dans les 2 jours qui suivent l'ouverture des comptes. Les P1 non nécessaires à G2 passent après le 22 décembre (section 6). | **Oui**, avec une marge de 6 jours dans le scénario prudent (section 4.3). | Décisions D1 à D4 rendues le 10 novembre ; deux flux back-end et deux flux mobile dès le 9 novembre ; accords `validation-humaine` donnés chaque jour (section 7.2) ; tablette d'essai achetée le 13 novembre au plus tard. |
| **A2 — Lot 1 livré, toutes les P1 comprises** | A1 plus L1-PRC-02, L1-PAY-03, L1-PAY-04, L1-DRV-03, la fin de L1-TRK-03 et de L1-DRV-04. | **Non engageable.** Le scénario prudent finit le code mobile le 10 décembre : 1 jour de marge avant la date limite du 11 décembre ; le scénario pessimiste la dépasse. | Débit mobile mesuré d'au moins 2,5 PR par jour et par flux, et environ 40 accords de plus. |
| **B — A1, plus le pilote démarré** | A1, plus des passagers réels en production avant le 22 décembre. | **Non engageable.** Dépend de 7 tiers (Apple, Google, Wave, CDP, commune, opérateur SMS, fournisseurs des tablettes et des SIM ; section 1.3) dont aucun n'a de délai garanti. Aucun correctif sensible ne pourrait non plus être fusionné pendant le congé du product owner titulaire (risque R9). | Toutes les démarches de la section 7.1 aux dates indiquées, réponses des tiers au 11 décembre, et une solution pour les accords pendant le congé. |
| **C — Périmètre réduit** (repli) | A1 sans L1-DSP-01 (toutes les courses de l'app sont attribuées par l'opérateur, comme aujourd'hui selon l'ADR 0039), sans le paiement Wave (pilote en espèces, Wave ajouté ensuite), sans le partage de trajet par SMS ni le signalement d'un passager par le chauffeur. | **Oui**, avec une marge d'environ 10 jours [E]. | Accord du titulaire sur ces coupes ; un opérateur présent pendant toutes les heures d'ouverture du pilote. |

**Recommandation : A1 comme engagement, C comme repli prédéfini**, déclenché au point de contrôle du 27 novembre si la marge projetée tombe sous 2 jours (section 9). B reste un objectif possible, sans engagement. Démarrage du pilote recommandé au retour du congé (décision D7).

### 1.3 Ce que l'équipe garantit et ce qui dépend d'un tiers

| Critère de G2 (dossier, section 11) | Ce que l'équipe garantit au 22 décembre (option A1) | Ce qui dépend d'un tiers |
| --- | --- | --- |
| 1. App passager installable en test sur Google Play et TestFlight | Builds Android et iOS prêts, fiches et formulaires des stores remplis, APK installable directement en recette | Comptes Google Play et Apple (D-U-N-S, vérifications de Google et d'Apple), revue des pistes de test |
| 2. Course de l'app attribuée, suivie, encaissée, notée, Android et iOS | Parcours complet en recette, paiement en espèces et paiement Wave sur bouchon de l'API Wave | iOS sur iPhone : compte Apple. Wave réel : compte marchand et clés (L0-H3). Code SMS réel : fournisseur (L0-H9) |
| 3. Course saisie par l'opérateur, même cycle | Parcours complet en recette, SMS des étapes par le faux fournisseur | SMS réels : fournisseur (L0-H9) |
| 4. Course hélée démarrée et encaissée depuis la tablette | Sur la tablette d'essai, en recette | Achat de la tablette d'essai (ADR 0045) |
| 5. Les 3 tricycles remontent leur position | Tablette d'essai et 2 tablettes simulées en recette | 3 tablettes en série, SIM, MDM, pose sur les tricycles (L0-H4, L0-H5) |
| 6. Tablette éteinte ou déconnectée : alerte | En recette avec la tablette d'essai (le cœur et le back-office sont faits) | Tablette d'essai |
| 7. Remise de caisse saisie, rapprochée, validée | En recette, de la tablette au back-office (cœur et back-office faits) | — |
| 8. Sauvegarde et restauration testées en recette | Test de restauration documenté en recette | Conteneur OVHcloud Object Storage créé et payé (L0-H6) |

Hors G2, pour un pilote réel : déclaration CDP (et autorisation probable pour le transfert vers l'Europe, dossier CDP), autorisation de la commune (L0-H7), serveur de production (L0-H6), note d'information signée par chaque chauffeur, comptes des chauffeurs créés.

---

## 2. Rythme mesuré et méthode d'estimation

### 2.1 Mesures, lot 1, du 27 octobre au 7 novembre 2026 (12 jours)

| Mesure | Valeur | Base |
| --- | --- | --- |
| PR fusionnées dans `main` | 118 **[M]** | API GitHub, `merged_at` |
| dont cœur (`feat`/`fix` des modules), back-office, infra, contrat, docs et décisions | 37, 37, 5, 9, 30 **[M]** | préfixe Conventional Commits du titre |
| dont app mobile | **0** **[M]** | aucune PR `mobile` au lot 1 ; `mobile/` contient 572 lignes de Dart (squelettes du lot 0) |
| Débit du cœur, débit du back-office | **3,1 PR par jour et par flux** (37 / 12) **[M]** | moyenne sur 12 jours. Les 5 à 7 novembre montent à 6,7, mais incluent des PR en attente d'accord depuis le 2 novembre ; la moyenne est retenue |
| PR `validation-humaine` | 80 sur 118, soit **68 %** **[M]** | labels |
| Accords `validation-humaine` donnés | **6,7 par jour** en moyenne, jusqu'à 15 le 5 novembre **[M]** | fusions `validation-humaine` par jour |
| Délai entre ouverture et fusion d'une PR `validation-humaine` | médiane 5,5 h, 80e centile 15,3 h **[M]** ; autres PR : médiane inférieure à 0,1 h | `created_at`, `merged_at` |
| Jours creux | 3 novembre : 1 fusion ; 4 novembre : 0 **[M]** | le 7 novembre au matin, 5 PR attendaient un accord écrit (point du 7 novembre) |
| Versions du contrat d'API | de 3.0.0 (31 octobre) à 3.6.1 sur `main` et 3.6.2 en PR (7 novembre) **[M]** | `docs(api)` |

### 2.2 Écart entre les parties prévues et les PR réelles

Les issues découpent chaque story en « parties ». Le nombre réel de PR est plus élevé (contrats, avis de conformité, corrections) :

| Story | Parties prévues dans l'issue | PR fusionnées | Facteur |
| --- | --- | --- | --- |
| L1-RID-02 | 3 | 5 | 1,7 |
| L1-DRV-04 | 4 | 5 (et 2 restantes) | 1,25 au moins |
| L1-FLT-02 | 4 | 12 | 3 |
| L1-DRV-02 | 3 | 11 | 3,7 |

Médiane : 2,35 **[M]**. **Facteur retenu : × 2,5** (scénarios nominal et prudent), **× 3,5** (scénario pessimiste).

### 2.3 Hypothèses

- **Unité** : la « partie », au sens des issues (une PR prévue). PR estimées = parties × 2,5. Jours de flux = PR estimées / débit.
- **Flux** : un agent sur un dossier, avec les tâches planifiées toutes les heures, 7 jours sur 7. Un jour de flux = un jour calendaire.
- **Débit du cœur, du back-office, de l'infra** : 3,1 PR par jour **[M]**.
- **Débit mobile** : **non mesuré**. Hypothèse : 2,5 PR par jour (nominal) ou 2 (prudent et pessimiste), en dessous du cœur, pour les captures Android et iOS, la relecture `design` et les textes en wolof. **À mesurer le 13 novembre** (section 9).
- **Début** : lundi 9 novembre 2026, jour 1.

---

## 3. Inventaire chiffré des stories du lot 1

Parties restantes par dossier : **C** cœur, **BO** back-office, **P** app passager, **Ch** app chauffeur, **I** infra et site. PR estimées = total × 2,5. « G2 » : numéro du critère de sortie concerné.

### 3.1 Stories du backlog (28)

| Story | Prio | G2 | État au 8 novembre **[M]** | Reste à faire **[E]** | Parties C / BO / P / Ch / I | PR est. | Dépendances |
| --- | --- | --- | --- | --- | --- | --- | --- |
| L1-ACC-01 Connexion par numéro | P0 | 2 | En cours : contrat (#91), service du code (#97). Aucune route publique, aucun jeton passager | Routes `requestOtp` et `verifyOtp` avec plafonds par adresse IP et global ; émission des jetons Keycloak du passager ; création du compte ; purge. App : numéro, code, erreurs, sans réseau. Client Keycloak passager en recette | 4 / 0 / 2 / 0 / 1 | 17,5 | ADR du mécanisme de jetons (architecte) ; D5 ; L0-H9 pour le pilote (adaptateur SMS réel : 1 partie de plus) |
| L1-ACC-02 Comptes chauffeurs et back-office | P0 | 2 à 7 | En cours : rôles (#84), double facteur (#101), annuaire et création (#168, #181, #188) | Modification, désactivation, réactivation, paramètres de session et de blocage. Tablette : enrôlement par code QR et clé du Keystore (ADR 0040), connexion par matricule, messages fr et wo, blocage, expiration, sans réseau. Clients Keycloak des tablettes | 2 / 1 / 0 / 4 / 1 | 20 | Tablette d'essai ; MDM (ADR 0045) |
| L1-ACC-03 Suppression du compte passager | P0 | 1 (stores) | Pas commencée (#93) | Route de suppression, désactivation et révocation, effacement planifié, demandes hors app au back-office ; écrans « Compte » ; page de `fidju.sn` | 4 / 2 / 2 / 0 / 1 | 22,5 | Questions ouvertes 1 à 5 et 7 (D6 bis, section 10) ; contrat (architecte) ; textes (conformité) |
| L1-FLT-01 Véhicules et tablettes | P0 | 5 | **Fait** : parties 1 à 4 (#86, #88, #98, #99) | Vérification en recette, fermeture de #85 | 0 | 0 | — |
| L1-FLT-02 Entretien | P1 | — | **Fait côté cœur et back-office** (12 PR) | Saisie du kilométrage sur la tablette, comptée dans L1-DRV-01 | 0 | 0 | — |
| L1-DRV-01 Prise et fin de service | P0 | 7 | En cours : cœur (#109), écran (#110), remise créée à la fermeture (#209) | Récapitulatif `getShiftSummary`. Tablette : ouverture avec kilométrage, fermeture avec récapitulatif, file ordonnée, déconnexion | 1 / 0 / 0 / 3 / 0 | 10 | Question « paiement Wave en attente à la fermeture » |
| L1-DRV-02 Remise de caisse | P0 | 7 | **Fait côté cœur et back-office** (11 PR, #209 à #228) | Vérification de bout en bout avec la tablette | 0 | 0 | L1-DRV-01, L1-PAY-01 côté tablette |
| L1-DRV-03 Dossier chauffeur | P1 | — | Pas commencée, pas d'issue | Pièces chiffrées, alertes d'expiration, journal | 3 / 2 / 0 / 0 / 0 | 12,5 | Conformité (#25, #33) ; **report proposé** |
| L1-DRV-04 Planning des services | P1 | — | En cours : cœur (#150, #172), écrans (#169, #173), #237 ouverte | Alerte hors planning (tolérance non fixée) ; planning sur la tablette | 1 / 0 / 0 / 1 / 0 | 5 | Tolérance ; **report proposé du reste** |
| L1-TRK-01 Envoi des positions | P0 | 5, 6 | En cours : positions en service (#126), tablette appelante (#183), révocation (#190, #191), flotte en direct (#193, #194) | Positions hors service et rôle `TABLET`, heures d'ouverture et `getTrackingSettings`, purge par catégorie (ADR 0022), diffusion `/topic/fleet/positions` ; carte en temps réel ; tablette : localisation en arrière-plan, cadences, file sans doublon | 4 / 1 / 0 / 4 / 0 | 22,5 | Tablette d'essai ; valeurs des heures d'ouverture et des cadences ; note d'information des chauffeurs avant la production |
| L1-TRK-02 Tablette silencieuse | P0 | 6 | **Fait côté cœur et back-office** (#203, #214) | Vérification avec la tablette | 0 | 0 | L1-TRK-01 côté tablette |
| L1-TRK-03 Géofence et hors service | P1 | — | En cours : zones (#113, #131, #138) | Alertes de sortie de zone et de circulation hors service | 2 / 1 / 0 / 0 / 0 | 7,5 | Seuil de déplacement ; **report proposé du reste** |
| L1-TRK-04 Zone du département | P2 | — | **Fait** (#204, #205, #206) | Vérification, fermeture de #164 | 0 | 0 | — |
| L1-PRC-01 Tarif unique | P0 | 2 | **Fait** (#102, #106, #120) | Fermeture de #100 | 0 | 0 | — |
| L1-PRC-02 Codes promotionnels | P1 | — | Pas commencée, pas d'issue | Codes, usages, écran, saisie dans l'app | 3 / 2 / 1 / 0 / 0 | 15 | Codes du client ; **report proposé** |
| L1-RID-01 Commande depuis l'app | P0 | 2 | Pas commencée, pas d'issue (`createPassengerRide` absent du cœur) | Création de la course rattachée au compte, contrôle du repère. App : carte et départ, destination par repère, épingle ou recherche dans les repères, écran prix et paiement, commande | 2 / 0 / 4 / 0 / 0 | 15 | L1-ACC-01 ; socle mobile ; D6 (géocodeur : 3 parties de plus) |
| L1-RID-02 Commande par l'opérateur | P0 | 3 | **Fait côté cœur et back-office** (#120, #137, #148, #189, #192) | SMS des étapes, compté dans L1-NOT-01 | 0 | 0 | L1-NOT-01 |
| L1-RID-03 Course hélée | P0 | 4 | En cours : cœur (#130), back-office (#141) | `setRideDropoff` ; bouton unique sur la tablette avec file locale | 1 / 0 / 0 / 1 / 0 | 5 | L1-TRK-01 côté tablette |
| L1-DSP-01 Attribution automatique | P0 | 2 | Pas commencée, pas d'issue. Remplacée en attendant par la bascule chez l'opérateur (ADR 0039) | Classement OSRM, propositions successives, accepter et refuser, réglages, `/user/queue/dispatch/offers` ; écran de réglage ; proposition sur la tablette | 4 / 1 / 0 / 2 / 0 | 17,5 | Valeurs du rayon, du délai et des tentatives ; **coupe 1 de l'option C** |
| L1-DSP-02 Bascule opérateur | P0 | 2, 3 | **Fait côté cœur et back-office** (#158, #165, #197, #201) | Message d'attente au passager et course attribuée sur la tablette, comptés dans L1-RID-04 | 0 | 0 | — |
| L1-RID-04 Suivi et cycle de vie | P0 | 2, 3 | En cours (9 PR) : annulation, arrivée, démarrage, fin, détail, historique, relecture toutes les 30 s ; #241 (STOMP `/ws`) ouverte | Fin du temps réel (`/topic/rides/{rideId}/status`), position du chauffeur et temps d'arrivée, lien de partage et sa page ; liste en temps réel ; app : suivi des 3 étapes, attente, annulation, note du chauffeur, partage ; tablette : course attribuée, arrivée, démarrage, fin, appel par l'app (ADR 0019) | 3 / 1 / 4 / 3 / 0 | 27,5 | L1-SAF-02 (note) ; L1-NOT-01 (SMS du partage) |
| L1-PAY-01 Espèces | P0 | 2, 3, 4, 7 | En cours : cœur (#200, #225) | Encaissement sur la tablette, écart et motif, file | 0 / 0 / 0 / 1 / 0 | 2,5 | Trop-perçu (question ouverte) |
| L1-PAY-02 Wave après la course | P0 | 2 (encaissement) | Pas commencée, pas d'issue (`initiateMobileMoneyPayment` et webhook absents) | Adaptateur Wave Checkout sur bouchon, notification signée et idempotente, délai et repli, réglages ; « Courses non payées » ; app et tablette | 4 / 1 / 2 / 1 / 0 | 20 | Délai d'attente ; ADR d'exception si Wave n'a pas d'environnement de test ; L0-H3 pour le réel ; **coupe 2 de l'option C** |
| L1-PAY-03 Remboursement | P1 | — | Pas commencée, pas d'issue | Remboursement tracé, Wave si l'API le permet | 3 / 2 / 0 / 0 / 0 | 12,5 | L0-H3 ; **report proposé** |
| L1-PAY-04 Reçu | P1 | — | Pas commencée, pas d'issue | Reçu, envoi par SMS, « Mes courses » | 2 / 0 / 1 / 0 / 0 | 7,5 | Mentions légales (#31) ; **report conditionnel** (section 6) |
| L1-SAF-01 Bouton d'alerte | P0 | — | Pas commencée, pas d'issue | Alerte, accusé, SMS d'escalade, réglages ; réception au back-office ; bouton dans les deux apps | 2 / 2 / 1 / 1 / 0 | 15 | Destinataires de l'escalade (#59) |
| L1-SAF-02 Notation mutuelle | P1 | **2** (« notée ») | Pas commencée, pas d'issue | Note, moyenne sur 12 mois, purge, signalement ; écran de note ; signalement par le chauffeur | 3 / 0 / 1 / 1 / 0 | 12,5 | — ; signalement par le chauffeur : **coupe 4 de l'option C** |
| L1-NOT-01 Push et SMS de secours | P0 | 3 | Pas commencée, pas d'issue (faux fournisseur SMS seulement, aucun FCM) | FCM, appareils, gabarits fr et wo, SMS de secours, SMS des courses opérateur ; push dans les deux apps | 4 / 0 / 1 / 1 / 0 | 15 | Projet Firebase (geste humain) ; clé APNs (compte Apple) |

Bilan au 8 novembre **[M]** : 8 stories faites côté cœur et back-office (L1-FLT-01, L1-FLT-02, L1-DRV-02, L1-DSP-02, L1-TRK-02, L1-TRK-04, L1-PRC-01, L1-RID-02), 9 en cours, 11 pas commencées. Seules L1-FLT-01, L1-PRC-01, L1-TRK-04 et L1-DRV-02 peuvent être fermées sans les apps mobiles ; les autres attendent une partie mobile ou L1-NOT-01. Dix stories n'ont pas encore d'issue (L1-RID-01, L1-DSP-01, L1-PAY-02, L1-SAF-01, L1-SAF-02, L1-NOT-01 et les quatre P1 sans issue).

### 3.2 Travaux sans story au backlog, nécessaires à A1

Ils couvrent des critères de G2 ou la section 10 du dossier. Ils ne changent pas le périmètre ; ils seront ajoutés à `docs/backlog/lot-1.md` après la validation de ce planning.

| Travail proposé | Pourquoi | Parties | PR est. | Dépendances |
| --- | --- | --- | --- | --- |
| L1-MOB-00 Socle mobile partagé (`mobile/shared/`) : client d'API généré du contrat, jetons, file locale avec `Idempotency-Key`, client STOMP, carte MapLibre, bandeau réseau, structure Riverpod (ADR 0014) | Préalable à toutes les parties P et Ch | P 5 | 12,5 | — |
| L1-OPS-01 Sauvegarde et restauration en recette (pgBackRest, Object Storage) | Critère 8 de G2 | I 3 | 7,5 | Conteneur Object Storage (geste humain) |
| L1-OPS-02 Chaîne de publication mobile : signature, numéros de version, piste de test fermé, TestFlight, Crashlytics, éléments des fiches | Critère 1 de G2 | I 3, P 1 | 10 | Clé d'envoi Android et clés Apple (gestes humains) |
| L1-QA-01 Scénarios de bout en bout des 8 critères (`tests/e2e/`) | Preuve de G2 en recette | 5 (agent `qa`) | 12,5 | Toutes les stories P0 |
| Purges et suites de conformité (ADR 0047, #216, #238, #243) | Préalable à toute donnée réelle | C 2 | 5 | — |
| L1-OPS-03 Environnement de production | Option B seulement | I 4 | 10 | Serveur commandé, secrets saisis (gestes humains) |

### 3.3 Totaux par flux, option A1

| Flux | Parties | PR est. | Débit | Jours de flux | Fin théorique (début le 9 novembre) |
| --- | --- | --- | --- | --- | --- |
| Cœur, si un seul flux | 40 | 100 | 3,1 **[M]** | 32 | 10 décembre : le cœur deviendrait le chemin critique |
| Cœur flux 1 (`ride`, `dispatch`, `payment`, `tracking`) | 18 | 45 | 3,1 | 14,5 | 22 novembre |
| Cœur flux 2 (`account`, `notification`, `safety`, `driver`, purges) | 22 | 55 | 3,1 | 18 | 26 novembre |
| Back-office | 9 | 22,5 | 3,1 | 7 | 15 novembre, puis réserve pour le temps réel, les P1 reportables et les corrections |
| App passager, socle compris | 23 | 57,5 | 2,5 / 2 **[E]** | 23 / 29 | 1er décembre / 7 décembre |
| App chauffeur | 22 | 55 | 2,5 / 2 **[E]** | 22 / 27,5 | 30 novembre / 6 décembre |
| Infra (OPS-01, OPS-02 hors partie P, parties I des stories) | 9 | 22,5 | 3,1 | 7 | non critique ; dépend des gestes humains |
| QA | 5 | 12,5 | — | — | du 23 novembre au 18 décembre |

Option A2 : 14 parties de cœur, 7 de back-office, 2 d'app passager et 1 d'app chauffeur en plus. Le cœur (2 flux) finit vers le 2 décembre ; l'app passager vers le 3 décembre (nominal) ou le **10 décembre** (prudent), soit 1 jour avant la date limite du 11 décembre.

---

## 4. Chemin critique et parallélisation

### 4.1 Organisation proposée des flux

| Flux | Agent | Dossier | Contenu dans l'ordre |
| --- | --- | --- | --- |
| C1 | `backend` | `backend/`, modules `ride`, `dispatch`, `payment`, `tracking` | #241 temps réel, L1-RID-01 cœur, L1-TRK-01 cœur, L1-RID-03, L1-RID-04 cœur, L1-DSP-01, L1-PAY-02 |
| C2 | `backend` (seconde session) | `backend/`, modules `account`, `notification`, `safety`, `driver` | L1-ACC-01 cœur, L1-ACC-02 cœur, L1-DRV-01 récapitulatif, L1-NOT-01, L1-SAF-02, L1-SAF-01, L1-ACC-03 cœur, purges |
| BO | `backoffice` | `backoffice/` | L1-ACC-02, L1-PAY-02 « Courses non payées », L1-TRK-01 et L1-RID-04 en temps réel, L1-SAF-01, réglages, L1-ACC-03, L1-DSP-01 |
| MP | `mobile` | `mobile/passager/` et, la première semaine, `mobile/shared/` | Socle, connexion, commande, suivi, note, alerte, Wave, push, suppression du compte, préparation des stores |
| MC | `mobile` (seconde session) | `mobile/chauffeur/` | Enrôlement et connexion, service et kilométrage, positions, course hélée, course attribuée et cycle, espèces, Wave en attente, alerte, propositions |
| ARCH | `architecte` | `docs/api/`, `docs/decisions/` | Avant chaque flux : ADR des jetons passager (au plus tard le 11 novembre), contrats de L1-ACC-03, L1-DSP-01, L1-PAY-02 (bouchon Wave), L1-SAF-01, L1-NOT-01 |
| OPS | `devops` | `infra/`, `.github/workflows/` | L1-OPS-01, L1-OPS-02, puis L1-OPS-03 si option B |
| QA | `qa` | `tests/e2e/` | L1-QA-01, recette de bout en bout |
| CONF, DES | `conformite`, `design` | revues | Revue de chaque PR `validation-humaine` et de chaque écran, dans l'ordre du chemin critique |

Règles, pour rester dans `CLAUDE.md` :

- Deux sessions d'un même agent ne touchent pas les mêmes modules ni le même dossier d'app. Le flux qui touche un module voisin passe par son API publique ou par un événement, comme aujourd'hui.
- `mobile/shared/` : socle fait la première semaine par MP. Ensuite, toute modification du socle est une petite PR à part, fusionnée avant la PR d'écran qui s'en sert.
- Migrations Flyway : chaque flux du cœur réserve son numéro dans l'issue au moment d'ouvrir sa PR ; en cas de collision, la seconde PR renumérote avant fusion (pratique déjà suivie, issues #100 et #129).
- Contrat d'abord : aucune partie P ou Ch ne commence sur une route absente du contrat. Les écrans peuvent avancer sur un bouchon tiré du contrat pendant que le cœur code la route.
- Une issue, une branche, une PR, comme aujourd'hui.

### 4.2 Chemin critique

Le **mobile** est le chemin critique, à condition que le cœur tourne sur deux flux. Avec un seul flux, le cœur finit le 10 décembre et devient le chemin critique.

1. **Côté passager** : ADR des jetons passager (11 novembre) → L1-ACC-01 cœur (17 novembre) → socle mobile (13 novembre) → connexion dans l'app → commande (L1-RID-01) → suivi (L1-RID-04) → note → Wave → recette sur iOS → TestFlight. Les deux derniers maillons dépendent du compte Apple.
2. **Côté chauffeur** : tablette d'essai achetée (13 novembre) et enrôlée dans la MDM (ADR 0045) → enrôlement Keycloak (ADR 0040) → connexion → service → positions → course hélée et cycle de course → essai terrain à Ziguinchor.

### 4.3 Scénarios de fin du code P0

« Fin du code » : toutes les parties de l'option A1 fusionnées. Date limite : **vendredi 11 décembre**. Elle laisse 9 jours (du 12 au 20 décembre) pour la recette de bout en bout, l'essai terrain, les corrections et les stores, et 2 jours (21 et 22 décembre) pour les derniers accords.

| Scénario | Hypothèses | Fin du code mobile | Marge avant le 11 décembre |
| --- | --- | --- | --- |
| Nominal | × 2,5 ; mobile à 2,5 PR par jour | 1er décembre | 10 jours |
| **Prudent (planning de référence)** | × 2,5 ; mobile à 2 PR par jour | **7 décembre** | **4 jours, plus 2 jours les 21 et 22 décembre : 6 jours** |
| Pessimiste | × 3,5 ; mobile à 2 PR par jour | 18 décembre | **− 7 jours** : date tenue seulement avec l'option C |

Option C dans le scénario prudent : environ 3 parties de moins par flux mobile, soit 4 jours de moins **[E]** ; fin du code vers le 3 décembre ; marge d'environ 10 jours.

---

## 5. Calendrier par semaine et jalons du vendredi

Une story est **terminée** quand tous ses critères (dans le périmètre retenu) sont vérifiés en recette, ses PR fusionnées et son issue fermée. Le jalon du vendredi se constate dans le point quotidien de ce jour (section 9).

| Semaine | Flux du cœur et du back-office | Flux mobile, infra, QA | Jalon vérifiable le vendredi |
| --- | --- | --- | --- |
| **S1, 9 au 15 novembre** | ARCH : ADR des jetons passager. C1 : #241, L1-RID-01 cœur. C2 : L1-ACC-01 cœur (routes publiques, jetons). BO : L1-ACC-02 (désactivation), « Courses non payées » | MP : socle `mobile/shared/`. MC : enrôlement par code QR et clé du Keystore. OPS : L1-OPS-01 commencée | **13 novembre** : socle mobile fusionné ; #241 fusionnée ; L1-FLT-01, L1-PRC-01, L1-TRK-04 fermées ; 10 issues de story créées ; débit mobile mesuré |
| **S2, 16 au 22 novembre** | C1 : L1-TRK-01 cœur complet, L1-RID-03 cœur, L1-DSP-01 commencée. C2 : L1-ACC-02 cœur, L1-DRV-01 récapitulatif, L1-NOT-01 commencée. BO : temps réel (positions, courses) | MP : connexion par code, commande. MC : connexion, service et kilométrage, positions (début). Tablette d'essai enrôlée dans la MDM | **20 novembre** : L1-ACC-01 terminée (avec numéros de test, sans SMS réel) ; L1-DRV-01 terminée sur la tablette d'essai |
| **S3, 23 au 29 novembre** | C1 : L1-DSP-01, L1-RID-04 cœur (position du chauffeur, partage), L1-PAY-02 (bouchon Wave). C2 : L1-SAF-02, L1-SAF-01, L1-ACC-03 cœur. BO : alerte de sécurité, réglages | MP : suivi, annulation, note. MC : positions, course hélée, cycle de course, espèces. QA : premiers scénarios | **27 novembre, point de contrôle principal** : L1-TRK-01, L1-RID-03, L1-PAY-01, L1-DSP-02 terminées ; critères 4, 5, 6 et 7 de G2 démontrés en recette sur Android. Décision de déclencher ou non l'option C |
| **S4, 30 novembre au 6 décembre** | C1 : fin de L1-PAY-02. C2 : fin de L1-NOT-01 et de L1-ACC-03, purges. BO : L1-ACC-03, corrections. **Fin du code du cœur et du back-office** | MP : Wave, push, suppression du compte, préparation des stores. MC : Wave en attente, alerte, propositions de course. OPS : L1-OPS-01 testée, L1-OPS-02 | **4 décembre** : cœur et back-office terminés ; L1-RID-04, L1-DSP-01, L1-SAF-02 terminées ; critère 8 de G2 démontré ; critère 3 démontré sur Android |
| **S5, 7 au 13 décembre** | Corrections de recette | **Fin du code mobile**. QA : recette de bout en bout des 8 critères, Android et iOS. Essai terrain à Ziguinchor avec la tablette d'essai. Versement en test fermé et sur TestFlight si les comptes existent | **11 décembre, date limite de fin du code** : toutes les stories de A1 terminées, sauf la preuve sur iPhone réel si le compte Apple manque |
| **S6, 14 au 20 décembre** | Corrections | Corrections de la recette et des revues des stores ; procès-verbal de recette du lot 1 | **18 décembre** : procès-verbal de recette prêt ; apps en test fermé et sur TestFlight si les comptes ont été ouverts au plus tard le 7 décembre |
| **21 et 22 décembre** | Derniers accords | — | **22 décembre** : décision du titulaire « lot 1 livré » ; si option B, décision de démarrage du pilote |

Si l'option C est retenue au 27 novembre, les jalons du 4 et du 11 décembre restent les mêmes, sans les stories coupées.

---

## 6. Arbitrages de périmètre

Aucune de ces coupes n'est appliquée sans l'accord écrit du product owner titulaire. Les P1 ont été ajoutées au lot 1 par l'ADR 0013, qui précise qu'elles « ne changent pas les critères de sortie G2 ».

### 6.1 Reports proposés pour l'option A1 (P1 non nécessaires à G2)

| Story ou partie | Parties évitées | Effet sur G2 | Ce que le titulaire doit trancher |
| --- | --- | --- | --- |
| L1-PRC-02 Codes promotionnels | 6 (C 3, BO 2, P 1) | aucun | Le client veut-il des codes dès le pilote ? Sinon, report |
| L1-PAY-03 Remboursement | 5 (C 3, BO 2) | aucun | Pendant le pilote, un remboursement se fait hors plateforme, noté par le support. Accepté ? |
| L1-DRV-03 Dossier chauffeur | 5 (C 3, BO 2), et une revue de conformité lourde (#25, #33) | aucun | Pendant le pilote, les pièces des chauffeurs restent chez l'employeur, hors plateforme. Accepté ? |
| L1-TRK-03, alertes de sortie de zone et de circulation hors service | 3 (C 2, BO 1) | aucun | Les zones existent déjà. Report des seules alertes ? |
| L1-DRV-04, alerte hors planning et planning sur la tablette | 2 (C 1, Ch 1) | aucun | Le planning reste au back-office (fait). Report du reste ? |
| L1-PAY-04 Reçu | 3 (C 2, P 1) | aucun | **Report conditionnel** : premier P1 repris si la marge est d'au moins 5 jours au 27 novembre |

Gain : 24 parties, soit 60 PR estimées et environ 40 accords `validation-humaine` de moins.

L1-SAF-02 reste dans A1 : le critère 2 de G2 exige une course « notée ». L1-FLT-02 (P1) et L1-TRK-04 (P2) sont déjà faites.

### 6.2 Coupes prédéfinies de l'option C (repli)

À appliquer dans cet ordre, seulement si le point de contrôle passe au rouge (section 9) et avec l'accord du titulaire :

| Ordre | Coupe | Parties évitées | Effet |
| --- | --- | --- | --- |
| 1 | L1-DSP-01 Attribution automatique | 7 (C 4, BO 1, Ch 2) | Le critère « attribuée » de G2 reste rempli par l'opérateur (ADR 0039, déjà en place). Le pilote demande un opérateur pendant toutes les heures d'ouverture |
| 2 | L1-PAY-02 Wave | 8 (C 4, BO 1, P 2, Ch 1) | Pilote en espèces ; Wave ajouté ensuite. Le dossier (section 11) annonce « Espèces et Wave » au lot 1 : c'est un changement de périmètre. Aucun effet sur un critère de G2 |
| 3 | Partage du trajet par SMS (L1-RID-04) | 1 à 2 | Aucun effet sur G2 |
| 4 | Signalement d'un passager par le chauffeur (L1-SAF-02) | 1 à 2 | Aucun effet sur G2 ; la note du passager reste |

### 6.3 Choix qui allègent sans couper

- **Recherche de la destination** (L1-RID-01) : repères locaux, épingle sur la carte et recherche dans la liste des repères, sans géocodeur auto-hébergé au lot 1 (aucun géocodeur n'existe dans `infra/`). Évite 3 parties. Décision D6.
- **Connexion sans SMS réel en recette et pour la revue des stores** : numéros de test à code fixe, en recette seulement, après avis de la conformité (option b de #90). Sans cela, ni la recette ni la revue d'Apple ne peuvent se connecter tant que le fournisseur SMS manque. Décision D5.

---

## 7. Actions humaines et charge du product owner titulaire

### 7.1 Démarches et gestes, avec date limite

Les dates sont les **dates limites de lancement** : au-delà, le résultat ne peut plus arriver avant le 22 décembre, même si le tiers répond dans les délais qu'il annonce. Les délais des tiers ne sont pas garantis.

| Action | Geste du titulaire (ou de la personne citée) | Date limite | Pour | Délai annoncé par le tiers |
| --- | --- | --- | --- | --- |
| Décisions de ce planning (D1 à D4) | Réponse écrite | **mar. 10 nov.** | A1 | — |
| Décision Wave en attente depuis le 7 novembre (décision 7 du point, #12) | Réponse A, B ou C | **mar. 10 nov.** | B, et Wave réel | — |
| L0-H2 : relance de Dun & Bradstreet si aucun D-U-N-S | Envoi du message prêt (`L0-H2-reception-duns.md`, branche `lot0/actions-l0-h2-reception-duns`, section 5) | **ven. 13 nov.** | A1 critère 1 | D-U-N-S : 5 jours ouvrés annoncés, déjà dépassés |
| L0-H4 : achat de la tablette d'essai SM-X306B (ADR 0045) | Achat | **ven. 13 nov.** | A1 critères 4 à 7 | — |
| L0-H5 : une ligne SIM d'essai (voix et data) au nom de Kanuuren SUARL | Souscription | **ven. 13 nov.** | A1 | — |
| Wave : profil marchand ouvert par M. THIAM, appel au 200 600 | Geste de M. THIAM et appel | **ven. 13 nov.** | B | 3 à 10 jours ouvrés, source non officielle (`L0-H3-envoi-semaine-2-novembre.md`) |
| Projet Firebase (push et Crashlytics) au nom de Kanuuren SUARL, conditions acceptées | Création, acceptation | **lun. 16 nov.** | A1 (L1-NOT-01) | — |
| MDM : comptes Zoho et ManageEngine, Android Enterprise, compte de réactivation au nom de Kanuuren (ADR 0045, ADR 0048) | Création, acceptation des conditions | **lun. 16 nov.** | A1 | — |
| Questions ouvertes de L1-ACC-03 (1 à 5, 7) et trop-perçu (L1-PAY-01) | Réponses | **lun. 16 nov.** | A1 | — |
| Séance avec M. THIAM : mandat signé, Play Console et inscription Apple (`L0-H2-reception-duns.md`, section 3) | Geste de M. THIAM, paiement par ABI (25 USD et 99 USD par an) | **ven. 20 nov.** (dès le D-U-N-S reconnu par Apple) | A1 critère 1 | Google : 24 à 48 h en général, parfois plusieurs jours ; Apple : délai non chiffré par Apple (même fiche) |
| OVHcloud Object Storage pour les sauvegardes | Création et paiement ; identifiants saisis hors dépôt | **ven. 20 nov.** | A1 critère 8 | — |
| L0-H9 : choix du fournisseur SMS | Réponse | **ven. 20 nov.** | B | Orange : abonnement en attente depuis le 31 octobre ; nom d'expéditeur seulement après l'achat d'un premier lot (#18) |
| L0-H7 : courrier à la commune | Envoi par M. THIAM | **ven. 20 nov.** | B | inconnu |
| Valeurs des paramètres d'exploitation : heures d'ouverture, cadences, délai d'attente Wave, rayon et délai du dispatch, tablette silencieuse, session de la tablette | Réponses (une liste unique sera préparée) | **ven. 27 nov.** | A1 (recette réaliste) | — |
| Clé d'envoi Android et secrets de signature dans GitHub (fiche de `devops`) | Saisie par le titulaire | **ven. 27 nov.** | A1 critère 1 | — |
| Nombre de tricycles (3 ou 8) et commande en série des tablettes, SIM et supports, après un essai réussi | Décision, achat | **ven. 27 nov.** | B | délai d'approvisionnement local inconnu |
| SMS : achat du premier lot et demande du nom d'expéditeur « FIDJU » | Paiement | **ven. 27 nov.** | B | inconnu |
| Serveur de production (VPS-3, L0-H6) | Commande et paiement | **ven. 27 nov.** | B | — |
| CDP : relecture du juriste et dépôt du dossier par Kanuuren SUARL | Envoi au juriste, dépôt | **lun. 30 nov.** | B | inconnu ; autorisation probable pour le transfert vers l'Europe (dossier CDP) |
| Comptes stores ouverts ; clé APNs ; clé d'API App Store Connect saisie hors dépôt | Gestes du titulaire et de M. THIAM | **lun. 7 déc.** | A1 critère 1 | — |
| Wave réel : ADR d'exception si aucun environnement de test, clés et liste blanche des adresses IP | Décision, saisie des clés hors dépôt | **lun. 7 déc.** | B | — |
| Relecture des textes en wolof des deux apps par un locuteur natif (L1-RID-04) | Relecture, ou désignation du relecteur | **ven. 11 déc.** | A1 | — |
| Fiches des stores (textes, captures, sécurité des données) | Validation | **ven. 11 déc.** | A1 critère 1 | revue des pistes de test : délai non garanti |
| Note d'information signée par chaque chauffeur, comptes des chauffeurs, pose des tablettes | Gestes de Kanuuren SUARL et du technicien | **ven. 18 déc.** | B | — |
| Décision « lot 1 livré » ; si B, démarrage du pilote | Réponse écrite | **mar. 22 déc.** | A1 | — |

### 7.2 Accords `validation-humaine` par semaine

Base : 68 % des PR sont `validation-humaine` **[M]** ; volume de PR de la section 3.3 (270), plus 2 PR de documentation et de contrat par jour jusqu'au 4 décembre (environ 50) **[E]**.

| Semaine | PR fusionnées attendues **[E]** | Accords écrits attendus **[E]** | Gestes de la semaine (section 7.1) |
| --- | --- | --- | --- |
| S1, 9 au 15 nov. | 45 | 30, soit 4 à 5 par jour | décisions D1 à D4, Wave, D-U-N-S, tablette, SIM |
| S2, 16 au 22 nov. | 65 | 45, soit 6 à 7 par jour | Firebase, MDM, questions de L1-ACC-03, séance des stores, Object Storage, SMS, commune |
| S3, 23 au 29 nov. | 65 | 45 | paramètres d'exploitation, clés Android, nombre de tricycles, production |
| S4, 30 nov. au 6 déc. | 65 | 45 | CDP, comptes stores |
| S5, 7 au 13 déc. | 50 | 35 | wolof, fiches des stores |
| S6, 14 au 20 déc. | 25 | 15 | — |
| 21 et 22 déc. | 5 | 5 | décision finale |
| **Total** | **320** | **220** | |

Charge comparable à celle du 27 octobre au 7 novembre (6,7 accords par jour **[M]**). Une journée sans accord arrête les flux sensibles : les 3 et 4 novembre, 1 seule fusion **[M]**. Format proposé, déjà employé (ADR 0048) : une seule réponse par jour au point quotidien, par exemple « ok 1 à 9 », les PR étant listées avec l'avis de la conformité et la recommandation.

---

## 8. Risques et parades

| N° | Risque | Effet sur la date | Parade |
| --- | --- | --- | --- |
| R1 | Débit mobile inconnu : aucune PR Flutter au lot 1 | Fin du code entre le 1er et le 18 décembre selon le scénario | Deux flux mobiles ; socle la première semaine ; mesure le 13 novembre ; coupes de l'option C prêtes |
| R2 | Accords et revues de conformité : environ 220 accords et autant de revues `conformite` | Flux bloqués, comme les 3 et 4 novembre | Une réponse par jour ; revues de conformité dans l'ordre du chemin critique ; PR sensibles petites |
| R3 | Comptes des stores : D-U-N-S non reçu au 6 novembre, vérification Apple non chiffrée | Critère 1 de G2 non démontré au 22 décembre | APK installable en recette ; builds prêts ; versement dans les 2 jours après l'ouverture des comptes ; critère 1 présenté comme dépendance |
| R4 | Wave : pas d'environnement de test dans la documentation officielle, pas de réponse au 7 novembre (point du 7 novembre) | Paiement Wave réel impossible à démontrer | Bouchon de l'API Checkout ; coupe 2 de l'option C ; pilote en espèces possible |
| R5 | Fournisseur SMS non choisi | Connexion des passagers impossible en production | Numéros de test en recette (D5) ; choix au plus tard le 20 novembre |
| R6 | Tablette : appel vocal par la SIM non confirmé (ADR 0019, ADR 0045), localisation en arrière-plan en mode kiosque non essayée | App chauffeur à reprendre tard | Achat au plus tard le 13 novembre ; essais de l'appel et du GPS dès la semaine S2 |
| R7 | Questions ouvertes et versions du contrat (3.0.0 à 3.6.2 en 8 jours) | Boucles d'ADR et de contrat sur chaque story | Questions groupées par story et tranchées aux dates de la section 7.1 ; contrats écrits avant chaque flux |
| R8 | Deux flux sur le même dépôt du cœur : collisions de migrations Flyway et de fichiers partagés | PR à reprendre | Modules séparés par flux ; numéro de migration réservé dans l'issue |
| R9 | Congé du titulaire à partir du 23 décembre : plus aucun accord `validation-humaine` | Aucun correctif sur le paiement, l'authentification ou les positions pendant le congé ; un pilote lancé le 21 ou le 22 décembre n'aurait aucun correctif possible | Pilote après le retour (D7), ou délégation écrite des accords pendant le congé (nouvelle ADR, décision du titulaire) |
| R10 | iOS : appareils réels et push seulement avec le compte Apple | Critère 2 sur iOS démontré sur simulateur seulement | Simulateur en CI (compilation iOS déjà en place, #66) ; TestFlight dès le compte |
| R11 | Pilote à 8 tricycles au lieu de 3 (non tranché, ADR 0002 en vigueur) | Aucun effet sur le code (paramètres, MDM gratuite jusqu'à 25 appareils) ; achats, poses et chauffeurs à multiplier | Décision au plus tard le 27 novembre, avec la commande en série |

---

## 9. Point de contrôle hebdomadaire

Chaque vendredi, le point quotidien ajoute une section « Tenue de la date du 22 décembre », de 6 lignes au plus :

1. **Jalon** : stories prévues au jalon de la semaine, stories terminées (liste).
2. **Reste par flux** : PR estimées restantes pour C1, C2, BO, MP, MC, et débit mesuré sur les 7 derniers jours.
3. **Fin du code projetée** : pour chaque flux, PR restantes / débit des 7 derniers jours ; la date la plus tardive est retenue.
4. **Marge** : 11 décembre moins la date projetée. **Vert** : 5 jours ou plus. **Orange** : 2 à 4 jours. **Rouge** : moins de 2 jours.
5. **Actions humaines en retard** sur leur date limite (section 7.1).
6. **Proposition** : au rouge, coupe suivante de la section 6.2, posée en tête du point comme décision attendue, le jour même.

Seuils fixés dès maintenant :

- **13 novembre** : si le débit mobile mesuré est inférieur à 2 PR par jour et par flux, la fin du code projetée dépasse le 11 décembre ; la coupe 1 est proposée.
- **27 novembre** : point de contrôle principal. Au rouge, coupes 1 et 2 proposées ensemble. Au vert avec 5 jours de marge ou plus, L1-PAY-04 est reprise.
- **11 décembre** : toute partie non fusionnée passe après le 22 décembre, sauf correctif bloquant pour un critère de G2.

---

## 10. Décisions à prendre par le product owner titulaire

| N° | Question | Options | Recommandation | Avant le |
| --- | --- | --- | --- | --- |
| D1 | Définition de « application finie au 22 décembre » | A1 / A2 / B / C | **A1**, C en repli | 10 nov. |
| D2 | Report après le 22 décembre de L1-PRC-02, L1-PAY-03, L1-DRV-03, et du reste de L1-TRK-03 et de L1-DRV-04 ; L1-PAY-04 reprise si la marge le permet le 27 novembre | oui / non / au cas par cas | **oui** | 10 nov. |
| D3 | Deux flux back-end et deux flux mobile dès le 9 novembre | oui / non | **oui** (avec un seul flux, le cœur finit le 10 décembre) | 10 nov. |
| D4 | Coupes de l'option C (section 6.2) : accord donné d'avance, appliqué au rouge, ou décision à chaque fois | d'avance / à chaque fois | **à chaque fois**, posée le jour même du rouge | 10 nov. |
| D5 | Connexion en recette et pour la revue des stores sans SMS réel | a) code fixe en développement seulement / b) numéros de test à code fixe en recette / c) attendre le fournisseur SMS | **b**, après avis de la conformité | 13 nov. |
| D6 | Destination dans l'app au lot 1 | repères, épingle et recherche dans les repères / géocodeur auto-hébergé | **repères, épingle et recherche dans les repères** | 13 nov. |
| D6 bis | L1-ACC-03, demande sans l'app (question 1) | A formulaire / B courriel à `contact@fidju.sn` | **B** (recommandation déjà inscrite dans la story) | 16 nov. |
| D7 | Démarrage du pilote | après le retour du congé / avant le 22 décembre si tous les tiers sont prêts / délégation écrite des accords pendant le congé | **après le retour du congé** | 11 déc. |
| D8 | Wave (décision 7 du point du 7 novembre) | A attendre / B appel au 200 600 / C profil marchand par M. THIAM et appel | **C** | 10 nov. |
| D9 | Nombre de tricycles du pilote | 3 (ADR 0002) / 8 (nouvelle ADR) | décision du titulaire et du client, après l'essai de la tablette | 27 nov. |

---

## 11. Suites après validation

- Créer les issues des stories retenues sans issue (L1-RID-01, L1-DSP-01, L1-PAY-02, L1-SAF-01, L1-SAF-02, L1-NOT-01) et des travaux de la section 3.2, avec les labels `lot-1`, module et `validation-humaine` selon les règles de `CLAUDE.md`.
- Ajouter à `docs/backlog/lot-1.md` les stories de la section 3.2 et, si D2 est accordée, la mention du report des P1 avec la référence de la décision.
- Consigner D1 à D9 dans une ADR.
- Ajouter la section « Tenue de la date du 22 décembre » au point quotidien dès le vendredi 13 novembre.
