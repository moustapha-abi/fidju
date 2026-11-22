# Chiffrage : remplacer la tablette du tricycle par un téléphone

Demande du product owner titulaire du 12 novembre 2026 : passer de la tablette au téléphone pour l'app chauffeur, **en chiffrant l'adaptation avant de modifier la décision**. Budget visé par appareil, donné le même jour : 50 000 FCFA au plus.

*Établi le 12 novembre 2026, pour l'issue #13 (L0-H4). Les ADR 0003, 0019, 0040, 0045, 0052, 0053 et 0055, le planning `docs/backlog/planning-lot-1.md`, la charte et le prototype ont été relus. Ce document ne change aucune décision : il prépare l'arbitrage.*

**Unité.** Les charges sont comptées en pull requests (PR), l'unité des débits du planning (2,5 ou 2,0 PR par jour pour une app). Une « partie » du planning vaut 2,5 PR estimées.

**Légende.** **[M]** : mesuré dans le dépôt le 12 novembre 2026. **[C]** : prix confirmé, relevé en ligne à la date indiquée. **[E]** : estimation de l'équipe, à vérifier.
**Taux utilisés.** 1 € = 655,957 FCFA (parité fixe). 1 $ ≈ 570 FCFA, cours estimé (même hypothèse que le chiffrage du 6 novembre).

---

## 1. En bref

- **Le code ne coûte presque rien à adapter**, parce que l'app chauffeur n'est pas encore écrite : 3 fichiers Dart, 152 lignes, un écran provisoire **[M]**. Les 23 parties de l'app chauffeur du planning (57 PR estimées, à 2,5 PR par partie) restent à faire, quel que soit l'appareil.
- **Le coût est dans le design** : les 23 écrans chauffeur du prototype sont dessinés pour une tablette en paysage de 1180 × 820 **[M]**. Ils sont à redessiner pour un téléphone.
- **Charge totale : environ 8 PR [E]**, à comparer aux 57 PR estimées de l'app chauffeur. Elles sont réparties sur quatre agents, soit 2 à 3 jours de travail en parallèle du socle mobile.
- **Effet sur le 22 décembre : nul si la décision est prise avant le lancement de la mission 9 [E]** (connexion du chauffeur, premier écran de l'app chauffeur, `docs/codex/missions.md`). Le planning demande que les flux mobiles démarrent au plus tard le lundi 16 novembre : c'est la date à viser. Chaque écran codé avant la décision serait à refaire.
- **Gain** : un téléphone s'achète sur place. L'appareil d'essai peut être disponible cette semaine, au lieu d'une livraison vers le 23 novembre pour la tablette si elle est commandée le 13 (planning).
- **Le cœur et le back-office ne changent pas** : le mot « tablette » reste le nom technique de l'appareil embarqué (voir 3.5).

---

## 2. État mesuré au 12 novembre

| Élément | Constat **[M]** |
| --- | --- |
| Code de l'app chauffeur | `mobile/chauffeur/lib/` : 3 fichiers, 152 lignes. `home_screen.dart` est un écran provisoire en deux panneaux, sans fonction métier |
| Orientation | Paysage imposé dans `mobile/chauffeur/lib/main.dart` ; test `useLandscapeTablet` dans `mobile/chauffeur/test/widget_test.dart` ; capture « émulateur tablette, paysage » dans `.github/workflows/mobile-captures.yml` |
| Prototype | `docs/design/prototype/js/ecrans-chauffeur.js` : 23 écrans (`c_connexion`, `c_dispo`, `c_offre`, `c_vers`, `c_surplace`, `c_encourse`, `c_encaisser`, `c_helee`, `c_recap`, `c_alerte`…), tous en paysage |
| Maquette de référence | `docs/conception/maquettes.md` : « App chauffeur (tablette paysage, 1180 × 820) », carte à gauche, panneau noir à droite |
| Charte | Zones tactiles de 64 dp au moins sur la tablette, 72 dp pour les actions principales, 96 dp pour les gestes clés |
| Socle mobile en cours | Issues #281 à #286, PR #296 : charte, navigation, client HTTP, file locale, session, base locale. Aucune ne dépend de la taille de l'écran |
| Connexion du chauffeur | ADR 0055, décision 3 : écran en deux panneaux, page de Keycloak dans le panneau de droite. Thème à faire (issue #294) |
| Mot « tablette » dans le code | 81 fichiers du cœur, 54 fichiers de tests, 42 fichiers du back-office, contrat d'API et royaume Keycloak |
| Planning | App chauffeur : 23 parties, soit 57 PR estimées ; fin entre le 6 et le 15 décembre selon le scénario ; marge déjà orange ou rouge |

---

## 3. Ce qu'il faut adapter

### 3.1 Design (agent `design`) : 4 PR **[E]**

Un téléphone de 6,7 pouces offre environ 360 × 800 dp en portrait, contre 1180 × 820 pour la tablette. En paysage, il ne reste qu'environ 360 dp de hauteur : la disposition en deux panneaux, avec des boutons de 72 à 96 dp, n'y tient pas pour les écrans chargés (course proposée, encaissement, récapitulatif).

**Proposition : téléphone en portrait.** Carte en haut, panneau d'action en bas, un seul geste principal par écran. Les gestes clés de 96 dp tiennent sur toute la largeur.

À produire :

1. les 23 écrans chauffeur du prototype en portrait, à 360 × 800 dp ;
2. la charte : tailles des zones tactiles et des boutons pour un téléphone utilisé en conduite (les valeurs « tablette » de la charte sont à reprendre telles quelles ou à ajuster) ;
3. `docs/conception/maquettes.md` : la maquette « Course proposée » en portrait.

Conséquence d'usage à accepter : moins d'informations visibles en même temps, et une carte plus petite. Pour un trajet en ville à tarif unique, c'est jugé acceptable **[E]**, à confirmer par un essai sur un tricycle.

### 3.2 App chauffeur (agent `mobile`) : 1 PR **[E]**

- orientation portrait dans `main.dart`, écran provisoire et test mis à jour ;
- script et workflow de captures : émulateur de téléphone, portrait.

Les 23 parties du planning (57 PR estimées) ne changent pas en nombre : elles sont codées directement d'après les écrans en portrait.

### 3.3 Connexion du chauffeur (agents `devops` et `design`) : 0 PR de plus **[E]**

Le thème Keycloak de l'issue #294 n'est pas encore fait. Il est à dessiner en une colonne au lieu du panneau de droite. La mise en page de la décision 3 de l'ADR 0055 (deux panneaux) est à remplacer sur ce seul point ; le mécanisme (vue web intégrée, règles de sécurité) est inchangé.

### 3.4 Décisions et documents (agents `product-owner` et `devops`) : 2 PR **[E]**

- une nouvelle ADR, qui remplace le point 3 de l'ADR 0045 (modèle de l'appareil d'essai), le mot « tablette » de l'ADR 0003 pour le type d'appareil, et la mise en page de l'ADR 0055 ;
- `CLAUDE.md`, dossier de conception (section 7), planning (gestes humains et critères 4 à 6 de G2) ;
- `docs/codex/missions.md` : format des captures du chauffeur (aujourd'hui « tablette paysage 1180 × 820 ») et mission 9 ;
- fiche d'essai `essai-tablette-mdm.md` : modèle, orientation, retrait du bouton « Active » propre à la Tab Active5 ; les tests de kiosque, d'appel et d'enrôlement restent les mêmes ;
- chiffrage du matériel du 6 novembre : nouvelle version pour les téléphones, les supports et l'alimentation.

### 3.5 Cœur, back-office, contrat d'API : 0 PR

**Proposition : garder « tablette » comme nom technique** de l'appareil embarqué (entité, rôle `TABLET`, routes, écrans « Véhicules et tablettes »). Un téléphone a aussi un IMEI et un numéro de SIM ; rien ne change dans le modèle de données. Renommer toucherait plus de 170 fichiers et le contrat d'API, sans bénéfice pour le pilote. Le libellé affiché dans le back-office pourra être revu plus tard, si le product owner le souhaite.

### 3.6 Conformité (agent `conformite`) : 1 PR **[E]**

Registre des traitements, dossier CDP et note des chauffeurs (issue #240) : le type d'appareil change, pas les données traitées. Un point nouveau à examiner : un téléphone est plus facile à emporter et à revendre qu'une tablette fixée ; les règles de la MDM en cas de perte ou de vol (ADR 0048 et 0053) sont à relire sous cet angle.

### Total

| Dossier | PR **[E]** |
| --- | --- |
| Design | 4 |
| App chauffeur | 1 |
| Connexion (Keycloak) | 0 |
| Décisions et documents | 2 |
| Conformité | 1 |
| Cœur, back-office, contrat | 0 |
| **Total** | **8** |

---

## 4. Matériel

### 4.1 Candidats

| Modèle | Type | Prix | Points forts | Points faibles |
| --- | --- | --- | --- | --- |
| Samsung Galaxy A07 4G (4/128 Go) | Téléphone classique, 6,7 pouces, Android 15 | 72 000 à 81 000 FCFA sur Jumia Côte d'Ivoire **[C]**, relevé le 12 novembre ; prix au Sénégal à relever | Achat sur place, six ans de mises à jour annoncés par Samsung, marque bien gérée par les MDM | Protection IP54 seulement : boîtier étanche nécessaire ; lisibilité au soleil à vérifier |
| Blackview BV4800 SE | Téléphone renforcé, Android 15 | 103 $ hors port chez Banggood, soit environ 59 000 FCFA **[C]**, prix d'avril 2025 | Étanche, GPS, batterie de 5 100 mAh | Import, délai, compatibilité MDM non confirmée |

Sous 50 000 FCFA, les téléphones neufs relevés tournent sous Android Go, dont la gestion par MDM en mode kiosque n'est pas assurée **[E]**. Le budget de 50 000 FCFA n'est donc pas tenu par les deux candidats : l'écart est de 9 000 à 31 000 FCFA par appareil.

### 4.2 Ordre de grandeur, appareil seul

| | 3 tricycles + 1 rechange | 8 tricycles + 2 rechanges |
| --- | --- | --- |
| Galaxy A07, à 75 000 FCFA **[E]** | 300 000 FCFA | 750 000 FCFA |
| Blackview BV4800 SE, à 59 000 FCFA hors port **[E]** | 236 000 FCFA | 590 000 FCFA |
| Rappel : Tab Active5 en import, à 340 000 FCFA **[E]** | 1 360 000 FCFA | 3 400 000 FCFA |

Support verrouillable, boîtier étanche et alimentation 12 V : à chiffrer de nouveau. Le chiffrage du 6 novembre (environ 195 000 FCFA par tricycle) visait une tablette de 8 pouces.

### 4.3 Ce que le téléphone règle, et ce qu'il ne règle pas

- **Réglé** : l'appel vocal avec la carte SIM, point éliminatoire du chiffrage du 6 novembre (ADR 0019). Un téléphone appelle.
- **Non réglé** : aucun de ces téléphones n'a le mode sans batterie de la Tab Active5. La batterie reste en charge permanente, à la chaleur. À surveiller pendant le pilote.
- **Nouveau risque** : le vol. Le verrouillage par MDM et la protection après réinitialisation le limitent sans l'annuler.

---

## 5. Risques

| Risque | Effet | Parade |
| --- | --- | --- |
| Décision prise après le début du code des écrans chauffeur | Écrans à refaire, retard sur le 22 décembre | Décider avant le lancement de la mission 9, au plus tard le 16 novembre |
| Écran trop petit en conduite | Erreurs de saisie, gêne du chauffeur | Portrait, un geste principal par écran, essai sur un tricycle avant la série |
| Mode kiosque incomplet sur le modèle choisi | Appareil non verrouillable | Même fiche d'essai que pour la tablette, sur un seul appareil, avant toute série |
| Pluie et poussière (IP54) | Panne | Boîtier étanche, ou modèle renforcé |
| Vol | Perte de l'appareil, tricycle à l'arrêt | Support à clé, MDM, deux rechanges au lieu d'une |

---

## 6. Ce que le product owner titulaire doit trancher

1. **Confirmer le passage au téléphone**, au vu de ce chiffrage.
2. **Orientation** : portrait (proposé) ou paysage.
3. **Modèle de l'appareil d'essai** : Galaxy A07 acheté sur place (proposé) ou Blackview BV4800 SE en import. Le budget de 50 000 FCFA est dépassé dans les deux cas.
4. **Nom technique** : garder « tablette » dans le code et le back-office (proposé), ou renommer plus tard.

Une fois ces points tranchés, l'équipe écrit la nouvelle ADR, puis l'agent `design` reprend les écrans.

---

## Sources

- Jumia Côte d'Ivoire, Samsung Galaxy A07 4/128 Go : https://www.jumia.ci/galaxy-a07-67-4128go-50-mp-2-sim-4g-5000mah-vert-samsung-mpg916451.html (consulté le 12 novembre 2026)
- Samsung Afrique, Galaxy A07, durée des mises à jour : https://www.samsung.com/africa_fr/smartphones/galaxy-a/galaxy-a07-black-128gb-sm-a075fzkhafb/ (consulté le 12 novembre 2026)
- Notebookcheck, Blackview BV4800 SE : https://www.notebookcheck.net/Blackview-BV4800-SE-Cheap-rugged-smartphone-with-three-card-slots-debuts.1003255.0.html (consulté le 12 novembre 2026)
