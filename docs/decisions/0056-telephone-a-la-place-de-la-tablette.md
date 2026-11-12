# 0056 — Un téléphone à la place de la tablette pour l'app chauffeur

- Statut : acceptée
- Date : 12 novembre 2026
- Décideur : Moustapha, product owner titulaire. Messages écrits du 12 novembre 2026 (heure de Dakar), dans la conversation de travail avec l'agent `product-owner` :
  - 13 h 07 : « Et si on prenait plutôt des téléphones ? » ;
  - 13 h 09 : « 2 », en réponse à trois options (1 : rester sur la tablette ; 2 : passer au téléphone, en chiffrant l'adaptation de l'app chauffeur avant de modifier la décision ; 3 : essayer les deux en parallèle) ;
  - 14 h 09 : « Ok », en réponse aux quatre propositions tirées du chiffrage (PR #298) : passage au téléphone ; orientation portrait ; un Galaxy A07 acheté sur place comme appareil d'essai ; mot « tablette » gardé comme nom technique.
- Remplace en partie (le texte des ADR citées n'est pas modifié) :
  - ADR 0003, pour le seul type d'appareil : « une tablette Android fixe » devient « un téléphone Android fixe » ;
  - ADR 0045, point 3, pour le seul modèle de l'appareil d'essai : la Samsung Galaxy Tab Active5 SM-X306B n'est plus achetée ;
  - ADR 0055, décision 3, pour la seule mise en page de l'écran de connexion (deux panneaux).
- Inchangé : le reste de l'ADR 0003 (carte SIM propre, tracker GPS, pas de boîtier dédié, mode kiosque par MDM, alimentation câblée, fixation antivol, alerte « tablette silencieuse », appareil de rechange) ; ADR 0019 (appels lancés par l'app) ; ADR 0021 ; ADR 0040 ; ADR 0045, points 1 et 2, tels que l'ADR 0053 les lit avec l'ADR 0048 ; le mécanisme de connexion de l'ADR 0055 (vue web intégrée et ses règles).
- Numérotation : 0056 était libre sur `main` et sur les branches distantes le 12 novembre 2026.
- Issue : #299. Chiffrage : `docs/backlog/actions/chiffrage-telephone-chauffeur-2026-11-12.md` (PR #298, issue #13).

## Contexte

L'ADR 0003 place une tablette Android sur chaque tricycle. L'ADR 0045 retenait, pour l'essai, une Samsung Galaxy Tab Active5, à environ 340 000 FCFA en import ou 612 000 FCFA livrée au Sénégal (chiffrage du 6 novembre).

Le 12 novembre 2026, le product owner titulaire a cherché un appareil moins cher, avec un budget visé de 50 000 FCFA par appareil, puis a proposé de passer au téléphone. Le chiffrage demandé montre que :

- l'app chauffeur n'est pas encore écrite (3 fichiers Dart, 152 lignes) : aucun code n'est à refaire ;
- les 23 écrans chauffeur du prototype, dessinés pour une tablette en paysage de 1180 × 820, sont à redessiner ;
- la charge est d'environ 8 PR, sans effet sur le 22 décembre si la décision est prise avant le lancement de la mission 9 ;
- un téléphone règle le point éliminatoire du chiffrage du 6 novembre : l'appel vocal avec la carte SIM (ADR 0019) ;
- le budget de 50 000 FCFA n'est pas tenu par les téléphones retenus. Le titulaire en a été informé avant de répondre.

## Décision

1. **Appareil embarqué : un téléphone Android.** Chaque tricycle porte un téléphone Android fixe, avec sa propre carte SIM. Il fait tourner l'app chauffeur en mode kiosque et fournit la position GPS. Toutes les autres exigences de l'ADR 0003 s'appliquent au téléphone.
2. **Orientation : portrait.** L'app chauffeur est dessinée et codée en portrait, sur un format de référence de 360 × 800 dp. Un geste principal par écran. L'écran de connexion passe en une colonne ; le mécanisme de l'ADR 0055 ne change pas. Tant que l'agent `design` n'a pas proposé d'autres valeurs, les tailles « tablette » de la charte (zones tactiles de 64 dp au moins, 72 dp pour les actions principales, 96 dp pour les gestes clés) restent celles de l'app chauffeur.
3. **Appareil d'essai : un seul Samsung Galaxy A07 4G**, acheté sur place, avant toute commande en série. L'essai suit la fiche `docs/backlog/actions/essai-tablette-mdm.md`, adaptée au téléphone. La commande en série n'est passée qu'après un essai réussi : mode kiosque, appel vocal lancé par l'app avec la SIM, enrôlement, GPS.
4. **Nom technique : « tablette ».** Le mot reste le nom de l'appareil embarqué dans le code, le contrat d'API, le royaume Keycloak, la base de données et le back-office (entité, rôle `TABLET`, écran « Véhicules et tablettes », alerte « tablette silencieuse »). Dans les documents, « tablette » désigne désormais le téléphone du tricycle. Aucun renommage n'est à faire.

## Ce qui reste ouvert

- **Prix du Galaxy A07 au Sénégal** : relevé à 72 000 à 81 000 FCFA sur Jumia Côte d'Ivoire le 12 novembre ; à relever à Dakar ou à Ziguinchor au moment de l'achat.
- **Support verrouillable, boîtier étanche et alimentation 12 V** pour un téléphone : à chiffrer (le Galaxy A07 n'est protégé qu'en IP54).
- **Lisibilité au soleil et tenue à la chaleur** en charge permanente : à vérifier pendant l'essai, sur un tricycle.
- **Repli si l'essai échoue** : un téléphone renforcé (Blackview BV4800 SE) ou le retour à la tablette. À proposer au titulaire avec le résultat de l'essai, sans choisir à sa place.
- **Nombre de tricycles du pilote** (D9 de l'ADR 0052) : inchangé, toujours ouvert.

## Conséquences

- **Geste humain** (product owner titulaire, ou la personne qu'il désigne) : achat du Galaxy A07 d'essai et d'une carte SIM d'essai avec voix et data. L'achat de la Tab Active5 est annulé.
- **Agent `design`** : les 23 écrans chauffeur du prototype en portrait, la maquette « Course proposée » de `docs/conception/maquettes.md`, les tailles de la charte pour le téléphone du chauffeur. L'écran `c_connexion` en premier, parce que la mission 9 en dépend.
- **Agent `mobile`** : orientation portrait dans `mobile/chauffeur/lib/main.dart`, écran provisoire, test et captures (émulateur de téléphone, portrait).
- **Agent `devops`** : fiche d'essai adaptée (modèle, orientation, retrait du bouton « Active ») ; thème Keycloak de l'issue #294 en une colonne.
- **Agent `conformite`** : registre des traitements, dossier CDP et note des chauffeurs (issue #240) ; relecture des règles de perte et de vol (ADR 0048 et 0053), un téléphone étant plus facile à emporter et à revendre.
- **Agent `product-owner`** : `docs/codex/missions.md` (captures du chauffeur en « téléphone portrait 360 × 800 », mission 9 lancée seulement après l'écran `c_connexion` en portrait) ; planning (gestes humains, critères 4 à 6 de G2) ; nouveau chiffrage du matériel ; issue #13.
- **Cœur, back-office, contrat d'API** : aucun changement.

## Options écartées

- **Rester sur la Tab Active5** : la plus robuste, avec un mode sans batterie, mais quatre à cinq fois le prix d'un téléphone en import, et davantage achetée au Sénégal.
- **Tablette chinoise renforcée (Oukitel RT3 Pro) ou tablette à moins de 50 000 FCFA** : appel vocal et compatibilité MDM non confirmés ; écran peu lisible au soleil pour les moins chères.
- **Téléphone en paysage** : il ne reste qu'environ 360 dp de hauteur, trop peu pour les gestes clés de 96 dp sur les écrans chargés.
- **Renommer « tablette » dans le code** : plus de 170 fichiers et le contrat d'API, sans bénéfice pour le pilote.
