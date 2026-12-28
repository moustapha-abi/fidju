# Lot 1 — Planning du lot 1 complet

- Mis à jour le 28 décembre 2026, sur la décision du 27 : lot 1 complet, ADR 0094 (issue #805). Cibles : code fusionné du 5 au 7 janvier 2027, recette des critères de sortie vers le 15 janvier 2027, avec réserves. **La section 00 prévaut sur toutes les suivantes**, ainsi que sur la date butoir et le titre d'origine (« jusqu'au 22 décembre 2026 »).
- Établi le 8 novembre 2026, mis à jour le 12 novembre 2026, par l'agent `product-owner`, à la demande du product owner titulaire (message du 7 novembre 2026, 22 h 57, heure de Dakar : « Je veux une date engageante. Je me suis engagé à finir l'appli avant fin décembre et je suis en congés à partir du 23/12. »).
- Statut : **planning de référence**, périmètre et dates fixés par l'ADR 0094 (section 00). Historique : décisions D1 à D8 rendues par le product owner titulaire le 8 novembre 2026 (section 0, ADR 0052) ; D9 et D10 tranchées le 13 novembre 2026 (ADR 0061). Les reports de L1-PRC-02 et de L1-PAY-03 sont levés par l'ADR 0094.
- Tient lieu du chiffrage des durées prévu au début du lot 1 (ADR 0025, conséquences ; dossier de conception, section 11).
- Sources : état du dépôt, des issues et des pull requests lu le 12 novembre 2026 (`main` au commit `5afb760`), ADR 0049 à 0053, messages du titulaire des 8 et 11 novembre 2026 ; `docs/backlog/lot-1.md`, `docs/conception/dossier-conception.md` (sections 7, 10, 11), ADR 0002, 0008, 0013, 0039, 0045 à 0048, `docs/backlog/actions/`, issues et pull requests du dépôt lues le 8 novembre 2026, historique de `main` depuis le 26 octobre 2026, contenu de `backend/`, `backoffice/` et `mobile/` au commit `5c73df2`.
- Convention : **[M]** mesuré dans le dépôt ; **[E]** estimé par l'équipe, avec son hypothèse.

Cibles : **code fusionné du 5 au 7 janvier 2027, recette vers le 15 janvier 2027** (ADR 0094 ; pilote après le retour de congé, D7). La date butoir d'origine, le mardi 22 décembre 2026, est remplacée.

---

## 00. Lot 1 complet, décision du 27 décembre 2026 (ADR 0094)

Cette section prévaut sur les sections 0 à 11, gardées comme historique du planning au 22 décembre. Les reports des sections 0.2 et 6.1 sont levés, sauf le hors service ; les coupes de l'option C (6.2) ne sont pas appliquées, et toute coupe demanderait une nouvelle décision.

### 00.1 Périmètre

| Priorité | Stories de `lot-1.md` |
| --- | --- |
| P0 | L1-ACC-01 à 04, L1-FLT-01, L1-DRV-01, L1-DRV-02, L1-TRK-01, L1-TRK-02, L1-PRC-01, L1-RID-01 à 05, L1-DSP-01, L1-DSP-02, L1-PAY-01, L1-PAY-02, L1-SAF-01, L1-NOT-01 |
| P1 | L1-FLT-02, L1-DRV-03, L1-DRV-04, L1-TRK-03 (sans le hors service), L1-PRC-02, L1-PAY-03, L1-PAY-04, L1-SAF-02 |
| P2 | L1-TRK-04, hors des P0 et P1 de la décision, déjà faite (6.1) |

La liste donne le périmètre, pas l'avancement : une partie des stories est déjà livrée.

**Exclu** : la collecte des positions hors service (L1-TRK-01, ADR 0065) et l'alerte de circulation hors service (fin de L1-TRK-03).

### 00.2 Cibles

| Jalon | Cible **[E]** |
| --- | --- |
| Code du lot 1 fusionné, au plus tôt | du 5 au 7 janvier 2027 |
| À partir du 5 janvier 2027 | recette et correctifs seulement |
| Recette des critères de sortie (dossier, section 11) | vers le 15 janvier 2027 |

Ces cibles sont des estimations, sans calcul de marge : le débit par flux n'a pas été remesuré pour cette section. Le titulaire a écrit pouvoir attendre « limite » la première semaine de janvier ; la recette visée tombe après. La cible de code (du 5 au 7 janvier) chevauche la période réservée à la recette et aux correctifs (à partir du 5, 00.3) : une story non fusionnée le 5 est signalée au point quotidien.

### 00.3 Ordre de réalisation

1. L'ADR de périmètre (ADR 0094).
2. Ce qui bloque une démonstration en recette d'un critère de sortie.
3. Maquettes et contrats des stories non commencées : L1-ACC-03, L1-PAY-02 (paiement en ligne), L1-PAY-03, L1-PAY-04, L1-PRC-02, L1-DRV-03, partage SMS de L1-RID-04.
4. Cœur, dans cet ordre : L1-PAY-02, L1-ACC-03, L1-RID-05, L1-PRC-02, L1-PAY-03, L1-PAY-04, L1-DRV-04, L1-DRV-03, partage SMS de L1-RID-04, L1-PAY-01.
5. Écrans sur bouchon dès que le contrat existe, sans attendre le cœur.
6. À partir du 5 janvier 2027 : recette et correctifs seulement.

Les suites mineures (issues de retouche et de relecture qui ne contribuent à aucun critère de sortie ni à un critère d'acceptation) sont regroupées et reportées après le lot 1.

### 00.4 Point de départ, lu dans le dépôt le 28 décembre 2026 **[M]** (`main` au commit `fec057b9`)

| Objet | Constat |
| --- | --- |
| Contrat 3.29.0 | routes présentes pour les codes promotionnels, le remboursement, le reçu, les pièces des chauffeurs, le paiement mobile en ligne et le partage du trajet ; **aucune route de suppression du compte** (L1-ACC-03) |
| Cœur | aucun contrôleur trouvé pour les codes promotionnels, le remboursement, le reçu, les pièces des chauffeurs, le partage, le paiement mobile en ligne ni la suppression du compte |
| L1-DRV-04 | consultation du planning par le chauffeur en PR #587, ouverte |
| L1-RID-05 | code d'anonymisation présent dans `ride` ; reste à mesurer contre les critères |

### 00.5 Réserves et risques

- **Questions métier ouvertes** dans `lot-1.md` : L1-ACC-03, L1-PAY-02, L1-PAY-03, L1-PAY-04, L1-PRC-02, L1-DRV-03 et L1-DRV-04. Elles sont posées au titulaire avec options et recommandation dès les maquettes et les contrats (étape 3).
- **iOS** : TestFlight dépend du compte Apple (#11, ADR 0070).
- **Wave réel** : compte marchand non ouvert (#12, #634) ; recette sur bouchon.
- **Terrain** : les 8 tricycles équipés ne sont pas démontrables par l'équipe seule.
- **Données personnelles** : partage du trajet, dossier chauffeur et reçus demandent l'avis `conformite` ; les vraies pièces des chauffeurs dépendent de la déclaration ou de l'autorisation de la CDP (`docs/conformite/dossier-cdp.md`).

---

## 0. Décisions du 8 novembre et état au 12 novembre 2026

Cette section prévaut sur les sections 1 à 5, qui restent celles de la proposition du 8 novembre (chiffres de base, à jour au commit `5c73df2`). Elle donne les décisions rendues, l'état mesuré au 12 novembre et la marge recalculée.

### 0.1 Décisions rendues

Réponses écrites du product owner titulaire du 8 novembre 2026, au choix parmi les options de la proposition du 8 novembre (consignées dans l'ADR 0052) :

| N° | Réponse | Effet sur le planning |
| --- | --- | --- |
| D1 | **Lot 1 livré au 22 décembre ; pilote à son retour de congé** | Périmètre : **A1 révisée** = A1 plus L1-DRV-03, fin de L1-TRK-03, fin de L1-DRV-04 et L1-PAY-04 (D2). Option B écartée |
| D2 | **Au cas par cas.** Reportés après le 22 décembre : **L1-PRC-02 et L1-PAY-03** seulement | Restent dans le 22 décembre : L1-DRV-03, fin de L1-TRK-03, fin de L1-DRV-04, L1-PAY-04. 13 parties de plus que dans A1 : cœur 8, back-office 3, app passager 1, app chauffeur 1 |
| D3 | Oui : deux flux back-end et deux flux mobile en parallèle | Hypothèse du calcul. **Aucune trace de leur démarrage au 12 novembre** (0.3) |
| D4 | À chaque fois | Les coupes de l'option C sont posées au titulaire le jour où le point passe au rouge |
| D5 | Attendre le fournisseur SMS (pas de code fixe en recette) | Chemin critique de la connexion passager ; voir 0.5 : fournisseur choisi le 11 novembre |
| D6 | Repères et épingle (recherche dans les repères validés, épingle sur la carte), pas de géocodeur | L1-RID-01 précisée dans `lot-1.md` |
| D6 bis | Courriel à `contact@fidju.sn` pour la suppression du compte sans l'app | L1-ACC-03, question 1 : option B ; critères précisés |
| D7 | Pilote après son retour de congé | Pas de pilote avant le 22 décembre ; aucun correctif sensible attendu pendant le congé (R9 levé) |
| D8 | Profil marchand Wave ouvert par M. THIAM, plus l'appel au service entreprises | Gestes de la section 7.1 |
| D9 | Nombre de tricycles du pilote | **8** (13 nov., ADR 0061) |
| D10 | Texte et expéditeur des SMS | **Expéditeur « Fidju » (casse exacte), sans préfixe** (13 nov., ADR 0061 puis ADR 0062 pour la valeur) ; textes sans accents |

**Contradiction D1 et D7, et sa résolution.** Le titulaire avait d'abord coché pour D1 l'option B (« pilote démarré » avant le 22 décembre). D7 demandait le démarrage du pilote après le retour du congé. Interrogé sur cette contradiction, il a choisi : « Lot 1 livré, pilote à mon retour ». D1 est donc l'option A (lot 1 livré, pilote après le congé), et non B.

### 0.2 Périmètre au 22 décembre

Le lot 1 livré au 22 décembre comprend toutes les stories P0, la notation (L1-SAF-02) et les quatre P1 maintenus par D2. **L1-PRC-02 (codes promotionnels) et L1-PAY-03 (remboursement) passent après le 22 décembre, avant l'ouverture au public.** Ils changent le périmètre du lot 1 de l'ADR 0013 : la mention est ajoutée en tête de `lot-1.md`. Pendant le pilote, un remboursement se fait hors plateforme, noté par le support ; il n'y a pas de code promotionnel.

**Mise à jour du 22 novembre 2026 (ADR 0064)** : le premier levier de la section 0.6 est appliqué. L1-DRV-03, la fin de L1-DRV-04, L1-PAY-04 et la fin de L1-TRK-03 (circulation hors service) passent aussi après le 22 décembre, faute de démarrage des flux mobiles au 16 novembre (socle mobile #281 à #283 bloqué depuis le 12 novembre, repris par l'agent `mobile` le 22 novembre). Le lot 1 livré au 22 décembre comprend donc les stories P0 et la notation (L1-SAF-02). Les coupes de l'option C ne sont pas décidées : elles seront reposées au point du 27 novembre, après la première mesure du débit mobile.

### 0.3 État réel au 12 novembre 2026 **[M]** (dépôt, issues et pull requests lues le 12 novembre)

| Mesure | Valeur | Base |
| --- | --- | --- |
| PR fusionnées depuis le point de base (après #223, le 7 novembre à 22 h 41 UTC) | **28** : cœur 10, back-office 10, mobile 1 (correctif de typographie, #274), docs et décisions 6, infra 1 | API GitHub, `merged_at` |
| Répartition | 3 le 7 novembre au soir, 23 le 8, **0 le 9**, 2 le 10 (#274 et #277, missions Codex), **0 le 11 et le 12** | idem |
| Rythme | **5,6 PR par jour** sur 5 jours (9,8 avant) ; cœur **2,0** et back-office **2,0** par jour, contre 3,1 prévus par flux | idem |
| Dernière PR de code ouverte | #271, le 8 novembre à 13 h 03 UTC. Dernière branche poussée : 8 novembre, 14 h 21 UTC. **Aucun commit de code depuis** ; cause non établie dans le dépôt (le point du 10 novembre note le navigateur non joignable et quatre PR en attente de décisions) | branches, `main` |
| PR de code ouvertes | 4, toutes `validation-humaine` : #267 et #270 (modification d'un compte, décisions 1 et 2 du point du 10 novembre), #269 et #271 (courses non payées, Q1). Revue Codex terminée, CI verte, aucun conflit | PR ouvertes |
| App mobile | **0 PR de fonction** ; 574 lignes de Dart (squelettes du lot 0). Le socle `mobile/shared/` (jalon du 13 novembre) n'est pas commencé : aucune branche | `mobile/`, branches |
| Deuxième flux back-end, second flux mobile (D3) | aucune branche ni PR de l'un ou de l'autre | branches |
| Stories sans issue | 9 (L1-PAY-02 a reçu #268 le 8 novembre) : L1-RID-01, L1-DSP-01, L1-SAF-01, L1-SAF-02, L1-NOT-01 et quatre P1 | issues |
| Contrat d'API | 3.7.1 sur `main` (3.6.1 au 7 novembre) | `docs(api)` |
| Décisions | ADR 0049 à 0051 sur `main` ; ADR 0042 toujours hors de `main` ; **0052 et 0053 en branche** | `docs/decisions/` |

**Stories avancées depuis le 8 novembre :**

- L1-ACC-02 : désactivation et réactivation d'un compte, cœur et back-office (#265, #266) ; journal des consultations (#258). Modification d'un compte : #267 et #270 attendent deux réponses.
- L1-DRV-01 : récapitulatif `getShiftSummary` (#248). Reste la tablette.
- L1-RID-04 : temps réel STOMP `/ws` et `/topic/fleet/rides` (#241, #250, #253). Restent le sujet de statut d'une course, la position du chauffeur, le partage et les deux apps.
- L1-TRK-01 : `/topic/fleet/positions` (#256, #257). L1-TRK-02 : `/topic/alerts` (#259, #261) ; reste la vérification avec la tablette.
- L1-PAY-02 : issue #268 ; liste des courses non payées en PR (#269, #271) ; Q2 et Q3 ouvertes.

**Parties restantes du cœur** (base du 8 novembre, moins le fait depuis, plus D2) **[E]** : 40 (A1) + 8 (P1 maintenus) − 4 (parties faites : récapitulatif, positions de la flotte, temps réel des courses, désactivation de compte) + 1 (adaptateur du fournisseur SMS, 0.5) = **45 parties, soit 112 PR**. Back-office : 9 + 3 − 3 = **9 parties, 22 PR** (la partie PAY-02 en PR #271 comptée comme restante). App passager : 23 + 1 = **24 parties, 60 PR**. App chauffeur : 22 + 1 = **23 parties, 57 PR**.

### 0.4 Effets des ADR 0049 et 0050

- **ADR 0049 (accord permanent).** L'accord écrit du titulaire n'est plus demandé PR par PR : seulement quand une PR porte un choix ouvert entre deux options. Les 220 accords prévus en 7.2 tombent à quelques dizaines de choix, posés avec une réponse d'un mot au point quotidien. La charge du titulaire se réduit ; le risque change : une PR bloquée par un choix (#267, #269, #270, #271 depuis le 8 novembre) arrête son flux tant que la réponse manque. Les choix doivent être posés **groupés, en tête du point, le jour où ils naissent**.
- **ADR 0050 (Codex sur tâches bornées).** Codex peut prendre : traductions et typographie, fichiers `.env.example`, tests, client d'API généré du contrat, écrans répétitifs sans `validation-humaine` (L1-RID-01 est sans validation humaine). Il ne peut pas prendre les PR `validation-humaine` (connexion, paiement, positions GPS, comptes), qui forment l'essentiel du chemin critique mobile. **Allègement estimé 3 à 5 parties sur les 47 mobiles, soit 1 à 2 jours par flux [E]. Il n'est pas compté dans la marge** tant qu'aucune mission n'est écrite (`docs/codex/missions.md`). Aucune mission de socle mobile ni de client d'API n'est encore écrite : à proposer le 13 novembre. Plus de relecture de textes en wolof : français seul (ADR 0057).

### 0.5 Fournisseur SMS (D5)

D5 (attendre le fournisseur) mettait la connexion passager sur le chemin critique. Le titulaire a écrit le 11 novembre 2026, 23 h 10 : « j'ai un fournisseur sms c'est LAM et le sous compte kanuuren est deja crée » (LAM = LAfricaMobile). **Le choix du fournisseur n'est plus un risque** (L0-H9, #18). Le sous-compte Kanuuren existe. À 23 h 12 il précisait que le nom d'expéditeur déjà pris est « Kanuuren », et à 23 h 13 qu'il créera lui-même le nom « FIDJU » sur le sous-compte. **Correction du 13 novembre 2026 : pas de sous-compte Kanuuren, un nom d'expéditeur « FIDJU » sur le compte d'ABI (ADR 0061).**

Reste sur le chemin critique, dans cet ordre :

| # | Étape | Qui | Date limite |
| --- | --- | --- | --- |
| S1 | Adaptateur LAfricaMobile derrière l'interface de passerelle SMS existante (envoi du code de connexion, SMS de secours), testé sur un bouchon HTTP, délais maximaux, jamais le code dans les journaux. PR `validation-humaine` avec avis de la conformité | agent `backend` (C2) | PR ouverte **ven. 20 nov.** |
| S2 | Identifiants d'API du compte LAfricaMobile d'ABI saisis dans les secrets de l'environnement `recette` (fiche de la PR #75). Aucun agent ne les lit ni ne les crée | titulaire ou ABI | **ven. 20 nov.** |
| S3 | Crédit d'essai sur le compte d'ABI : 80 SMS restants au 13 nov. (ADR 0062), à utiliser avec parcimonie ; recharge éventuelle : geste d'ABI | ABI (paiement) | **ven. 20 nov.** |
| S4 | **Condition : écrit de Kanuuren SUARL reçu (ADR 0061, décision 2), y compris pour un téléphone de l'équipe.** Premier SMS réel (expéditeur « Fidju », actif chez les opérateurs, ADR 0062) envoyé de la recette à un numéro de la liste fermée de numéros de test, preuve jointe à #18 ; au plus 80 SMS pour tout le plan de test | agent `devops` avec `backend` | **mar. 24 nov.** |
| S5 | Connexion passager de bout en bout en recette par SMS réel (critères 2 et 3 de G2, sans code fixe, D5) | agent `qa` | **ven. 27 nov.** |
| S6 | Mise à jour du registre des traitements et de la politique de confidentialité (LAfricaMobile destinataire, sous-traitant ultérieur d'ABI pour le compte de Kanuuren SUARL) | agent `conformite`, issue `validation-humaine` | **ven. 4 déc.**, et avant tout SMS vers un numéro de passager réel |

**Nom d'expéditeur (corrigé le 13 novembre 2026, ADR 0061).** Il n'y a pas de sous-compte Kanuuren : le titulaire a écrit à 21 h 53 « pour lafricamobile, c'est pas un sous compte un sender id au nom de fidju puis ABI fera le suivi, ». Le nom d'expéditeur est déclaré sur le compte LAfricaMobile d'ABI, qui en assure le suivi. **Mise à jour du 13 novembre 2026, 22 h 23 (ADR 0062)** : la valeur est exactement « Fidju » (pas « FIDJU »), le nom est actif chez les opérateurs (réponse « 4-Oui » à la question « expéditeur déjà actif chez Orange, Free et Expresso ? »), la pièce fournie est le RCCM de Kanuuren SUARL ; les SMS partent sans préfixe dans le texte. La validation de l'opérateur ne bloque donc plus S4 ; **l'écrit de Kanuuren SUARL reste exigé avant tout SMS vers un numéro réel, S4 et téléphone d'un testeur compris** (ADR 0061, décision 2) ; S6 reste exigée avant tout SMS vers un numéro de passager réel. Les textes sont sans accents (7 bits). Pas de liste d'adresses IP chez LAfricaMobile. L'adresse de l'API (`https://lamsms.lafricamobile.com/api`) n'est pas confirmée. Le crédit de 80 SMS impose, en recette, une liste fermée de numéros de test, un plafond quotidien et un plan de test des envois réels (S1, S4, S5). Le nom de l'expéditeur est un paramètre, jamais une valeur du code.

**Questions à poser à LAfricaMobile ou au titulaire** : le sous-compte dépend-il d'un compte parent d'ABI ? Qui est le contractant, qui paie, qui détient les identifiants, au regard des ADR 0017 et 0036 (comptes au nom de l'exploitant) ? Accusés de réception et plafond d'envoi du sous-compte ?

**Effet de D5 sur la revue des stores.** Sans code fixe, ni Apple (soumission pour la production) ni Google ne pourront se connecter avec un compte de démonstration. Sans effet au 22 décembre (test fermé Google Play, TestFlight interne, sans revue de production), mais à reposer au titulaire avant la soumission publique (risque R12).

### 0.6 Marge recalculée au 12 novembre

Date limite de fin du code, inchangée : **vendredi 11 décembre** (9 jours de recette, 2 jours d'accords). Les durées viennent du chiffrage de 0.3 : PR restantes divisées par le débit. Le mobile n'ayant produit aucune PR, son débit reste une hypothèse. Hypothèse de redémarrage : tous les flux sont actifs le **13 novembre** (au mieux) ou le **lundi 16 novembre**.

| Flux | PR restantes **[E]** | Débit nominal | Débit mesuré ou prudent |
| --- | --- | --- | --- |
| Cœur, 2 flux | 112 | 6,2 par jour (3,1 chacun, mesure du 27 octobre au 7 novembre) | 4,0 par jour (2,0 chacun, mesure du 8 au 12 novembre) |
| Cœur, 1 flux | 112 | 3,1 par jour | 2,0 par jour |
| App passager | 60 | 2,5 par jour | 2,0 par jour |
| App chauffeur | 57 | 2,5 par jour | 2,0 par jour |

| Scénario | Redémarrage 13 nov. | Redémarrage 16 nov. |
| --- | --- | --- |
| **Nominal** : cœur 2 flux à 3,1 ; mobile à 2,5. Fin : cœur 1er déc. ou 4 déc. ; passager 7 déc. ou 10 déc. ; chauffeur 6 déc. ou 9 déc. | **7 déc. : marge 4 jours (orange)** | **10 déc. : marge 1 jour (rouge)** |
| **Prudent** : cœur 2 flux à 2,0 ; mobile à 2,0. Fin : cœur 11 déc. ou 14 déc. ; passager 13 déc. ou 16 déc. ; chauffeur 12 déc. ou 15 déc. | **13 déc. : marge −2 jours (rouge)** | **16 déc. : marge −5 jours (rouge)** |
| Cœur à **un seul flux** (D3 non appliquée), à 3,1 par jour | 19 déc. : −8 jours | 22 déc. : −11 jours |

(Marge = 11 décembre moins la fin du flux le plus tardif. Vert : 5 jours ou plus ; orange : 2 à 4 ; rouge : moins de 2.)

**Option C** (coupes 1 à 4 de la section 6.2, environ 3 parties de moins pour l'app passager, 4 pour l'app chauffeur, 10 pour le cœur) : redémarrage le 16 novembre, mobile à 2,5 par jour : fin le 7 décembre (marge 4) ; à 2,0 par jour : fin le 12 décembre (marge −1).

**Réponse franche : A1 révisée ne tient plus avec la marge de 6 jours du 8 novembre.** Cette marge reposait sur un début le 9 novembre et sur six P1 reportées au lieu de deux. Elle est maintenant entre **+4 jours (tout redémarre demain, débit mobile de 2,5)** et **−5 jours (redémarrage lundi, débit de 2)**. Au sens de la section 9, la projection prudente est **déjà rouge** : selon D4, la question des coupes est posée au titulaire (ligne en tête du point du 13 novembre). A1 révisée tient seulement si **toutes** les conditions suivantes sont réunies :

1. les deux flux mobiles (socle compris) et les deux flux du cœur **démarrent au plus tard le lundi 16 novembre**, sinon le cœur seul passe le 11 décembre ;
2. le débit mobile mesuré sur les 7 jours suivants atteint **2,5 PR par jour et par flux** (mesure le vendredi 20 novembre) ;
3. le cœur tient **au moins 3 PR par jour et par flux** malgré la fin des PR faciles du back-office, ce qui suppose que les choix sont tranchés le jour où ils naissent ;
4. les gestes S1 à S3 de 0.5 sont faits aux dates ;
5. les missions Codex de 0.4 sont écrites, pour 1 à 2 jours de réserve par flux mobile.

**Leviers, dans l'ordre :** (1) reporter les quatre P1 maintenus par D2 (L1-DRV-03, fin de L1-TRK-03, fin de L1-DRV-04, L1-PAY-04) : aucun effet sur G2, gain d'environ 3 jours pour le cœur, 1 jour pour chaque app, décision « au cas par cas » du titulaire ; (2) coupes 1 et 2 de l'option C (attribution automatique, Wave), avec accord à chaque fois (D4) ; (3) coupes 3 et 4 ; (4) ramener la recette de 9 à 5 jours, c'est-à-dire reculer la date limite du 11 au 15 décembre (effet sur la qualité de la recette, décision du titulaire). **Recommandation :** ne rien couper avant la mesure du vendredi 20 novembre, sauf si le redémarrage passe le 16 novembre ; poser alors les leviers 1 et 2 ensemble.

### 0.7 Ce que le point du 27 novembre devra regarder

Le point du 20 novembre (nouveau) mesure le premier débit mobile. Le point du 27 novembre est le point de contrôle principal :

1. **Débit mobile** sur 14 jours, par flux, et PR restantes P et Ch ; fin projetée ; marge.
2. **Débit du cœur** sur les 7 derniers jours (flux 1 et flux 2 séparés) et nombre de PR bloquées par un choix ouvert.
3. **Critères 4 à 7 de G2** démontrés en recette sur Android avec la tablette d'essai (livraison prévue vers le 23 novembre si commandée le 13).
4. **Connexion par SMS réel** (S4, S5) et jetons du passager.
5. **Gestes humains** de 7.1 en retard : tablette, D-U-N-S et comptes des stores, Wave, valeurs d'exploitation, D9.
6. Décision : lever les leviers 1 à 3, ou reprendre L1-PAY-04 si la marge est de 5 jours ou plus.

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

**Recommandation : A1 comme engagement, C comme repli prédéfini**, déclenché au point de contrôle du 27 novembre si la marge projetée tombe sous 2 jours (section 9). B reste un objectif possible, sans engagement. Démarrage du pilote recommandé au retour du congé (décision D7). Voir la section 0.6 pour la marge recalculée au 12 novembre.

### 1.3 Ce que l'équipe garantit et ce qui dépend d'un tiers

| Critère de G2 (dossier, section 11) | Ce que l'équipe garantit au 22 décembre (option A1) | Ce qui dépend d'un tiers |
| --- | --- | --- |
| 1. App passager installable en test sur Google Play et TestFlight | Builds Android et iOS prêts, fiches et formulaires des stores remplis, APK installable directement en recette | Comptes Google Play et Apple (D-U-N-S, vérifications de Google et d'Apple), revue des pistes de test |
| 2. Course de l'app attribuée, suivie, encaissée, notée, Android et iOS | Parcours complet en recette, paiement en espèces et paiement Wave sur bouchon de l'API Wave | iOS sur iPhone : compte Apple. Wave réel : compte marchand et clés (L0-H3). Code SMS réel : fournisseur (L0-H9) |
| 3. Course saisie par l'opérateur, même cycle | Parcours complet en recette, SMS des étapes envoyés vers la liste fermée de numéros de test (80 SMS au plus), les autres refusés et journalisés | SMS réels : fournisseur (L0-H9) |
| 4. Course hélée démarrée et encaissée depuis la tablette | Sur la tablette d'essai, en recette | Achat de la tablette d'essai (ADR 0045) |
| 5. Les 8 tricycles remontent leur position (ADR 0061 : 8, au lieu de 3 au dossier) | Tablette d'essai et 7 tablettes simulées en recette | 8 tablettes en série plus rechanges, SIM, MDM, pose sur les tricycles (L0-H4, L0-H5) |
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
- **Débit mobile** : **non mesuré**. Hypothèse : 2,5 PR par jour (nominal) ou 2 (prudent et pessimiste), en dessous du cœur, pour les captures Android et iOS et la relecture `design` ; plus de textes en wolof (ADR 0057). **À mesurer le 13 novembre** (section 9).
- **Début** : lundi 9 novembre 2026, jour 1.

---

## 3. Inventaire chiffré des stories du lot 1

Parties restantes par dossier : **C** cœur, **BO** back-office, **P** app passager, **Ch** app chauffeur, **I** infra et site. PR estimées = total × 2,5. « G2 » : numéro du critère de sortie concerné.

### 3.1 Stories du backlog (28)

| Story | Prio | G2 | État au 8 novembre **[M]** | Reste à faire **[E]** | Parties C / BO / P / Ch / I | PR est. | Dépendances |
| --- | --- | --- | --- | --- | --- | --- | --- |
| L1-ACC-01 Connexion par numéro | P0 | 2 | En cours : contrat (#91), service du code (#97). Aucune route publique, aucun jeton passager | Routes `requestOtp` et `verifyOtp` avec plafonds par adresse IP et global ; émission des jetons Keycloak du passager ; création du compte ; purge. App : numéro, code, erreurs, sans réseau. Client Keycloak passager en recette | 4 / 0 / 2 / 0 / 1 | 17,5 | ADR du mécanisme de jetons (architecte) ; D5 ; L0-H9 pour le pilote (adaptateur SMS réel : 1 partie de plus) |
| L1-ACC-02 Comptes chauffeurs et back-office | P0 | 2 à 7 | En cours : rôles (#84), double facteur (#101), annuaire et création (#168, #181, #188) | Modification, désactivation, réactivation, paramètres de session et de blocage. Tablette : enrôlement par code QR et clé du Keystore (ADR 0040), connexion par matricule, messages en français, blocage, expiration, sans réseau. Clients Keycloak des tablettes | 2 / 1 / 0 / 4 / 1 | 20 | Tablette d'essai ; MDM (ADR 0045) |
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
| L1-NOT-01 Push et SMS de secours | P0 | 3 | Pas commencée, pas d'issue (faux fournisseur SMS seulement, aucun FCM) | FCM, appareils, gabarits en français, SMS de secours, SMS des courses opérateur ; push dans les deux apps | 4 / 0 / 1 / 1 / 0 | 15 | Projet Firebase (geste humain) ; clé APNs (compte Apple) |

Bilan au 8 novembre **[M]** : 8 stories faites côté cœur et back-office (L1-FLT-01, L1-FLT-02, L1-DRV-02, L1-DSP-02, L1-TRK-02, L1-TRK-04, L1-PRC-01, L1-RID-02), 9 en cours, 11 pas commencées. Seules L1-FLT-01, L1-PRC-01, L1-TRK-04 et L1-DRV-02 peuvent être fermées sans les apps mobiles ; les autres attendent une partie mobile ou L1-NOT-01. Dix stories n'ont pas encore d'issue (L1-RID-01, L1-DSP-01, L1-PAY-02, L1-SAF-01, L1-SAF-02, L1-NOT-01 et les quatre P1 sans issue).

### 3.2 Travaux sans story au backlog, nécessaires à A1

Ils couvrent des critères de G2 ou la section 10 du dossier. Ils ne changent pas le périmètre ; ils seront ajoutés à `docs/backlog/lot-1.md` après la validation de ce planning.

| Travail proposé | Pourquoi | Parties | PR est. | Dépendances |
| --- | --- | --- | --- | --- |
| L1-MOB-00 Socle mobile partagé (`mobile/shared/`) : client d'API écrit à la main d'après le contrat (ADR 0055), jetons, file locale avec `Idempotency-Key`, client STOMP, carte MapLibre, bandeau réseau, structure Riverpod (ADR 0014) | Préalable à toutes les parties P et Ch | P 5 | 12,5 | — |
| L1-OPS-01 Sauvegarde et restauration en recette (pgBackRest, Object Storage) | Critère 8 de G2 | I 3 | 7,5 | Conteneur Object Storage (geste humain) |
| L1-OPS-02 Chaîne de publication mobile : signature, numéros de version, piste de test fermé, TestFlight, Crashlytics, éléments des fiches | Critère 1 de G2 | I 3, P 1 | 10 | Clé d'envoi Android et clés Apple (gestes humains) |
| L1-QA-01 Scénarios de bout en bout des 8 critères (`tests/e2e/`) | Preuve de G2 en recette | 5 (agent `qa`) | 12,5 | Toutes les stories P0 |
| L1-RID-05 Anonymisation des courses à 12 mois (story ajoutée le 19 novembre 2026, ADR 0063, décision 20 ; #322) | Préalable à toute donnée réelle (ADR 0061, décision 8) | C 4 (découpage du modèle `anonymisation-courses.md`, §7, purges préalables comptées dans la ligne suivante), BO et P à chiffrer | à chiffrer | Réponses de l'ADR 0063 ; contrat à faire évoluer par l'architecte |
| Purges et suites de conformité (ADR 0047, #216, #238, #243) | Préalable à toute donnée réelle | C 2 | 5 | — |
| L1-OPS-03 Environnement de production | Option B seulement | I 4 | 10 | Serveur commandé, secrets saisis (gestes humains) |

Les totaux de la section 3.3 ne comprennent pas L1-RID-05, ajoutée le 19 novembre 2026 : son chiffrage reste à faire par le product owner délégué avec `architecte` et `backend`, avant toute modification des dates.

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

### 6.1 Reports décidés (D2, 8 novembre) et reports encore possibles

D2, « au cas par cas », a retenu deux reports. Les P1 ont été ajoutées au lot 1 par l'ADR 0013, qui précise qu'elles « ne changent pas les critères de sortie G2 » : les deux reports sont sans effet sur G2.

| Story | Parties évitées | Décision |
| --- | --- | --- |
| L1-PRC-02 Codes promotionnels | 6 (C 3, BO 2, P 1) | **Reportée après le 22 décembre**, avant l'ouverture au public |
| L1-PAY-03 Remboursement | 5 (C 3, BO 2) | **Reportée après le 22 décembre**, avant l'ouverture au public ; pendant le pilote, remboursement hors plateforme noté par le support |

**Mise à jour du 22 novembre 2026 (ADR 0064)** : les 13 parties ci-dessous sont reportées après le 22 décembre (premier levier appliqué). Texte d'origine : restaient dans le 22 décembre, par décision de D2 : L1-DRV-03 (5 parties : C 3, BO 2, et une revue de conformité lourde, #25 et #33), la fin de L1-TRK-03 (3 : C 2, BO 1), la fin de L1-DRV-04 (2 : C 1, Ch 1) et L1-PAY-04 (3 : C 2, P 1). Ces 13 parties sont le **premier levier** de la section 0.6, à reposer « au cas par cas » au titulaire si la marge passe sous 2 jours. L1-SAF-02 reste dans le périmètre : le critère 2 de G2 exige une course « notée ». L1-FLT-02 (P1) et L1-TRK-04 (P2) sont déjà faites.

### 6.2 Coupes prédéfinies de l'option C (repli, après le levier 1 de 6.1)

À appliquer dans cet ordre, seulement si le point de contrôle passe au rouge (section 9) et avec l'accord du titulaire :

| Ordre | Coupe | Parties évitées | Effet |
| --- | --- | --- | --- |
| 1 | L1-DSP-01 Attribution automatique | 7 (C 4, BO 1, Ch 2) | Le critère « attribuée » de G2 reste rempli par l'opérateur (ADR 0039, déjà en place). Le pilote demande un opérateur pendant toutes les heures d'ouverture |
| 2 | L1-PAY-02 Wave | 8 (C 4, BO 1, P 2, Ch 1) | Pilote en espèces ; Wave ajouté ensuite. Le dossier (section 11) annonce « Espèces et Wave » au lot 1 : c'est un changement de périmètre. Aucun effet sur un critère de G2 |
| 3 | Partage du trajet par SMS (L1-RID-04) | 1 à 2 | Aucun effet sur G2 |
| 4 | Signalement d'un passager par le chauffeur (L1-SAF-02) | 1 à 2 | Aucun effet sur G2 ; la note du passager reste |

### 6.3 Choix qui allègent sans couper

- **Recherche de la destination** (L1-RID-01) : repères locaux validés, épingle sur la carte et recherche dans la liste des repères, sans géocodeur au lot 1 (aucun géocodeur n'existe dans `infra/`). Évite 3 parties. **Décision D6, 8 novembre.**
- **Connexion par SMS réel, sans code fixe** (D5) : le fournisseur est LAfricaMobile (section 0.5) ; l'adaptateur et les secrets de recette sont sur le chemin critique.

---

## 7. Actions humaines et charge du product owner titulaire

### 7.1 Démarches et gestes, avec date limite

Les dates sont les **dates limites de lancement** : au-delà, le résultat ne peut plus arriver avant le 22 décembre, même si le tiers répond dans les délais qu'il annonce. Les délais des tiers ne sont pas garantis. Colonne « Statut au 12 nov. » : ce que les issues et le dépôt montrent ; le titulaire peut avoir agi hors de GitHub, auquel cas la réponse est à consigner dans l'issue.

| Action | Geste du titulaire (ou de la personne citée) | Date limite | Statut au 12 nov. |
| --- | --- | --- | --- |
| Décisions D1 à D8 | Réponse écrite | mar. 10 nov. | **Faites le 8 novembre** (ADR 0052) |
| Choix du fournisseur SMS (L0-H9, #18) | Réponse | ven. 20 nov. | **Fait le 11 novembre : LAfricaMobile ; corrigé le 13 novembre : pas de sous-compte, un nom d'expéditeur sur le compte d'ABI, valeur « Fidju »** (ADR 0061, ADR 0062) |
| Nom d'expéditeur « Fidju » sur le compte LAfricaMobile d'ABI (demande, validation, crédit) | Suivi par ABI ; confirmer l'adresse de l'API | **ven. 20 nov.** | **Déclaré et actif chez les opérateurs le 13 nov.** (ADR 0062) ; adresse de l'API non confirmée ; 80 SMS de crédit |
| Identifiants d'API LAfricaMobile dans les secrets de recette ; crédit d'essai | Saisie hors dépôt, paiement | **ven. 20 nov.** | À venir |
| Choix entre A, B et C pour la tablette d'essai (point du 10 novembre, décision 3) | Réponse, puis achat de la SM-X306B (A : environ 611 700 FCFA, livraison à confirmer à la commande) | **ven. 13 nov.** (livraison vers le 23 nov. si le délai affiché est de 10 jours) | Pas de réponse consignée ; achat non consigné dans #13. Pas de retard avant demain |
| L0-H5 : ligne SIM d'essai (voix et data) au nom de Kanuuren SUARL | Souscription, activation à la livraison de la tablette | **ven. 20 nov.** | À venir (après la tablette) |
| L0-H2 : relance de Dun & Bradstreet si aucun D-U-N-S | Envoi du message prêt (`L0-H2-reception-duns.md`, branche `lot0/actions-l0-h2-reception-duns`, section 5) | **ven. 13 nov.** | D-U-N-S non consigné ; relance prête, à envoyer demain |
| Wave (D8) : profil marchand ouvert par M. THIAM, plus l'appel au service entreprises | Gestes de M. THIAM et appel ; fiche `L0-H3-formulaire-wave-business-10-novembre.md` (formulaire commercial de Wave) | **ven. 13 nov.** | Décision rendue ; aucun geste consigné dans #12 depuis le 1er novembre |
| Projet Firebase (push et Crashlytics) au nom de Kanuuren SUARL, conditions acceptées | Création, acceptation | lun. 16 nov. | À venir |
| MDM : comptes ManageEngine et Android Enterprise au nom d'ABI, **compte de réactivation au nom de Kanuuren SUARL** créé par M. THIAM ou la personne qu'il désigne (ADR 0053) | Création, acceptation des conditions | **lun. 23 nov.** (avant l'essai, à la livraison de la tablette ; était le 16 nov.) | À venir ; ADR 0053 en PR |
| Questions de L1-ACC-03 (2 à 5 et 7 ; la 1 est tranchée par D6 bis) et trop-perçu de L1-PAY-01 | Réponses | lun. 16 nov. | À venir |
| Choix en attente sur les PR #267, #269 (point du 10 novembre, décisions 1 et 2) | Réponse d'un mot | **dès que possible** : quatre PR en dépendent depuis le 8 nov. | Pas de réponse consignée |
| Séance avec M. THIAM : mandat signé, Play Console et inscription Apple (`L0-H2-reception-duns.md`, section 3) | Geste de M. THIAM, paiement par ABI (25 USD et 99 USD par an) | ven. 20 nov. (dès le D-U-N-S reconnu par Apple) | À venir |
| OVHcloud Object Storage pour les sauvegardes | Création et paiement ; identifiants hors dépôt | ven. 20 nov. | À venir |
| Valeurs des paramètres d'exploitation (heures d'ouverture, cadences, délai d'attente Wave, rayon et délai du dispatch, tablette silencieuse, session de la tablette) | Réponses (liste unique préparée) | ven. 27 nov. | À venir |
| Clé d'envoi Android et secrets de signature dans GitHub (fiche de `devops`) | Saisie par le titulaire | ven. 27 nov. | À venir |
| Commande en série (D9 tranchée : 8 tricycles, ADR 0061) des tablettes, SIM et supports, après un essai réussi et le transfert des comptes MDM à Kanuuren SUARL (ADR 0053) | Décision, achat | commande après l'essai ; matériel pour 8 tricycles plus rechanges à rechiffrer | D9 tranchée |
| Serveur de production (VPS-3, L0-H6) | Commande et paiement | **au plus tard le 11 déc.** (pilote après le congé, D7 ; au lieu du 27 nov.) | Assoupli par D7 |
| CDP : relecture du juriste et dépôt du dossier par Kanuuren SUARL | Envoi au juriste, dépôt | **au plus tard le 11 déc.** (au lieu du 30 nov.), avant le pilote ; les délais des tiers sont inconnus : plus tôt est préférable | Assoupli par D7 |
| L0-H7 : courrier à la commune | Envoi par M. THIAM | **au plus tard le 11 déc.** (au lieu du 20 nov.), avant le pilote ; délai de la commune inconnu : plus tôt est préférable | Assoupli par D7 |
| Comptes stores ouverts ; clé APNs ; clé d'API App Store Connect saisie hors dépôt | Gestes du titulaire et de M. THIAM | lun. 7 déc. | À venir |
| Wave réel : ADR d'exception si aucun environnement de test, clés et liste blanche des adresses IP | Décision, saisie des clés hors dépôt | lun. 7 déc., ou après le 22 déc. si le réel n'est pas démontré | À venir |
| Relecture des textes en wolof des deux apps par un locuteur natif | Sans objet : français seul, wolof abandonné (ADR 0057) | sans objet | Sans objet (ADR 0057) |
| Fiches des stores (textes, captures, sécurité des données) | Validation | ven. 11 déc. | À venir |
| Note d'information signée par chaque chauffeur, comptes des chauffeurs, pose des tablettes | Gestes de Kanuuren SUARL et du technicien | **après le retour du congé** (D7) | Assoupli par D7 |
| Décision « lot 1 livré » | Réponse écrite | **mar. 22 déc.** | À venir |

Sans commande de la tablette le 13 novembre, la livraison dépasse le 27 novembre, et les critères 4 à 6 de G2 ne sont plus démontrables en recette avant le 4 décembre.

### 7.2 Accords `validation-humaine` par semaine

**Section remplacée par l'ADR 0049 (8 novembre 2026).** L'accord du titulaire est donné d'avance à toute PR `validation-humaine` qui remplit les conditions de fusion ; il n'est demandé que pour un choix ouvert entre deux options. Les 220 accords écrits prévus le 8 novembre ne sont plus à donner. Reste à donner : les choix, groupés dans le point quotidien (une réponse d'un mot, par exemple « 1 A, 2 B »). Volume constaté du 8 au 12 novembre : 4 PR bloquées par 2 choix. Une journée sans réponse arrête quand même le flux de la PR concernée.

---

## 8. Risques et parades

| N° | Risque | Effet sur la date | Parade |
| --- | --- | --- | --- |
| R1 | Débit mobile inconnu : aucune PR Flutter au lot 1 | Fin du code entre le 1er et le 18 décembre selon le scénario | Deux flux mobiles ; socle la première semaine ; mesure le 13 novembre ; coupes de l'option C prêtes |
| R2 | Accords et revues de conformité : environ 220 accords et autant de revues `conformite` | Flux bloqués, comme les 3 et 4 novembre | Une réponse par jour ; revues de conformité dans l'ordre du chemin critique ; PR sensibles petites |
| R3 | Comptes des stores : D-U-N-S non reçu au 6 novembre, vérification Apple non chiffrée | Critère 1 de G2 non démontré au 22 décembre | APK installable en recette ; builds prêts ; versement dans les 2 jours après l'ouverture des comptes ; critère 1 présenté comme dépendance |
| R4 | Wave : pas d'environnement de test dans la documentation officielle, pas de réponse au 7 novembre (point du 7 novembre) | Paiement Wave réel impossible à démontrer | Bouchon de l'API Checkout ; coupe 2 de l'option C ; pilote en espèces possible |
| R5 | Fournisseur SMS (D5 : pas de code fixe) : fournisseur choisi le 11 novembre (LAfricaMobile, compte d'ABI, nom « Fidju ») ; restent les identifiants en recette (20 novembre) et l'adaptateur (PR le 20 novembre) | Connexion passager non démontrée en recette si l'une des deux étapes glisse | Étapes S1 à S6 de la section 0.5 ; nom « Fidju » actif chez les opérateurs (ADR 0062) ; crédit de 80 SMS à ménager (liste fermée, plafond, plan de test) |
| R6 | Tablette : appel vocal par la SIM non confirmé (ADR 0019, ADR 0045), localisation en arrière-plan en mode kiosque non essayée | App chauffeur à reprendre tard | Achat au plus tard le 13 novembre ; essais de l'appel et du GPS dès la semaine S2 |
| R7 | Questions ouvertes et versions du contrat (3.0.0 à 3.6.2 en 8 jours) | Boucles d'ADR et de contrat sur chaque story | Questions groupées par story et tranchées aux dates de la section 7.1 ; contrats écrits avant chaque flux |
| R8 | Deux flux sur le même dépôt du cœur : collisions de migrations Flyway et de fichiers partagés | PR à reprendre | Modules séparés par flux ; numéro de migration réservé dans l'issue |
| R9 | Congé du titulaire à partir du 23 décembre | Aucun choix tranché pendant le congé | **Levé** : pilote après le retour (D7) ; aucun correctif sensible à fusionner pendant le congé ; l'ADR 0049 réduit déjà les accords à donner |
| R10 | iOS : appareils réels et push seulement avec le compte Apple | Critère 2 sur iOS démontré sur simulateur seulement | Simulateur en CI (compilation iOS déjà en place, #66) ; TestFlight dès le compte |
| R11 | Pilote à 8 tricycles au lieu de 3 (non tranché, ADR 0002 en vigueur) | Aucun effet sur le code (paramètres, MDM gratuite jusqu'à 25 appareils) ; achats, poses et chauffeurs à multiplier | Décision au plus tard le 27 novembre, avec la commande en série |
| R12 | Revue des stores et D5 : sans code fixe, les relecteurs d'Apple et de Google ne peuvent pas se connecter | Soumission de production refusée ou bloquée | Sans effet au 22 décembre (test fermé, TestFlight interne) ; question à poser au titulaire avant la soumission publique |
| R13 | **Aucun commit de code depuis le 8 novembre, 14 h 21 UTC** ; flux 2 et flux mobiles non démarrés (section 0.3) | Marge de −5 à +4 jours (section 0.6) | Redémarrage de tous les flux au plus tard le 16 novembre ; mesure du débit le 20 novembre ; choix posés le jour où ils naissent ; missions Codex à écrire |

---

## 9. Point de contrôle hebdomadaire

Chaque vendredi, le point quotidien ajoute une section « Tenue de la date du 22 décembre », de 6 lignes au plus :

1. **Jalon** : stories prévues au jalon de la semaine, stories terminées (liste).
2. **Reste par flux** : PR estimées restantes pour C1, C2, BO, MP, MC, et débit mesuré sur les 7 derniers jours.
3. **Fin du code projetée** : pour chaque flux, PR restantes / débit des 7 derniers jours ; la date la plus tardive est retenue.
4. **Marge** : 11 décembre moins la date projetée. **Vert** : 5 jours ou plus. **Orange** : 2 à 4 jours. **Rouge** : moins de 2 jours.
5. **Actions humaines en retard** sur leur date limite (section 7.1).
6. **Proposition** : au rouge, coupe ou levier suivant (6.1 puis 6.2), posé en tête du point comme décision attendue, le jour même (D4).

Seuils fixés :

- **13 novembre** : premier point. Vérifier que les flux 2 du cœur et les deux flux mobiles ont démarré ; sinon la marge est rouge (section 0.6).
- **20 novembre** (nouveau) : premier débit mobile mesuré sur 7 jours. Au-dessous de 2 PR par jour et par flux, la fin du code dépasse le 11 décembre : leviers 1 et 2 posés ensemble.
- **27 novembre** : point de contrôle principal (section 0.7). Au rouge, leviers et coupes posés ensemble. Au vert avec 5 jours de marge ou plus, L1-PAY-04 est confirmée.
- **11 décembre** : la liste des parties non fusionnées est posée le jour même en tête du point, comme décision attendue (D4). Aucune n'est reportée après le 22 décembre sans l'accord écrit du product owner titulaire, partie par partie ; la proposition distingue les parties nécessaires à G2 et les quatre P1 maintenues par D2 de celles qui peuvent attendre. Les correctifs bloquants pour un critère de G2 continuent jusqu'au 22 décembre.

---

## 10. Décisions du product owner titulaire

| N° | Question | Réponse | Date |
| --- | --- | --- | --- |
| D1 | Définition de « application finie au 22 décembre » | **Lot 1 livré au 22 décembre, pilote à son retour de congé** (premier choix B, corrigé après la contradiction avec D7) | 8 nov. |
| D2 | Report des P1 non nécessaires à G2 | **Au cas par cas** : L1-PRC-02 et L1-PAY-03 reportées ; les quatre autres P1 maintenues | 8 nov. |
| D3 | Deux flux back-end et deux flux mobile | **Oui** | 8 nov. |
| D4 | Coupes de l'option C | **À chaque fois**, posées le jour où le point passe au rouge | 8 nov. |
| D5 | Connexion sans SMS réel en recette et pour les stores | **Attendre le fournisseur SMS** (pas de code fixe en recette) ; fournisseur choisi le 11 nov. (LAfricaMobile) | 8 nov. et 11 nov. |
| D6 | Destination dans l'app | **Repères et épingle** (recherche dans les repères validés), pas de géocodeur | 8 nov. |
| D6 bis | L1-ACC-03, demande sans l'app | **Courriel à `contact@fidju.sn`** (option B) | 8 nov. |
| D7 | Démarrage du pilote | **Après son retour de congé** | 8 nov. |
| D8 | Wave | **Profil marchand ouvert par M. THIAM, plus l'appel au service entreprises** | 8 nov. |
| D9 | Nombre de tricycles du pilote | **Non tranché.** 3 (ADR 0002) ou 8 (nouvelle ADR) ; décision du titulaire et du client, après l'essai de la tablette | avant le 27 nov. |
| D10 | Texte et expéditeur des SMS | **Expéditeur « Fidju », sans préfixe dans le texte, textes sans accents** ; pas de sous-compte Kanuuren, nom d'expéditeur sur le compte d'ABI | 13 nov. (ADR 0061 ; valeur et accents : ADR 0062) |

---

## 11. Suites

- Consigner D1 à D8 et le choix du fournisseur SMS dans l'ADR 0052 (fait, branche `lot1/planning-reference-2`).
- Inscrire en tête de `docs/backlog/lot-1.md` les reports de L1-PRC-02 et de L1-PAY-03 et préciser L1-RID-01 (D6), L1-ACC-03 (D6 bis) et L1-ACC-01 (D5) (fait).
- Créer les issues des stories sans issue (L1-RID-01, L1-DSP-01, L1-SAF-01, L1-SAF-02, L1-NOT-01 et les quatre P1 maintenues) et des travaux de la section 3.2, avec les labels `lot-1`, module et `validation-humaine` selon les règles de `CLAUDE.md`. L1-PAY-02 a l'issue #268.
- Ajouter à `docs/backlog/lot-1.md` les stories de la section 3.2 (L1-MOB-00, L1-OPS-01 et suivantes).
- Écrire les premières missions Codex (ADR 0050) : client HTTP commun (appels écrits à la main, ADR 0055), fichiers de traduction, `.env.example`, tests.
- Ajouter la section « Tenue de la date du 22 décembre » au point quotidien dès le vendredi 13 novembre, et la mesure du 20 novembre.
