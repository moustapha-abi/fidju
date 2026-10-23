# Couverture OpenStreetMap de Ziguinchor

Story L0-06, issue #61. Ce rapport décrit ce qu'OpenStreetMap (OSM) contient pour la commune de Ziguinchor (quartiers, voies nommées, repères) et ce que cela implique pour le géocodage de FIDJU.

Données : © les contributeurs d'OpenStreetMap, disponibles sous licence Open Database License (ODbL) 1.0.

## En bref

- **Fond de carte solide** : 25 884 bâtiments et environ 526 km de voies cartographiés. Positionner une épingle sur la carte est fiable dans toute la ville.
- **Rues presque sans nom** : 5 % seulement de la longueur de voirie roulable porte un nom (25,6 km sur 511,8 km), 43 noms de voies distincts, 2 objets seulement avec un numéro d'adresse. La saisie d'une adresse postale ne peut pas fonctionner.
- **Quartiers bien couverts, mais en points** : 31 quartiers (place=suburb ou neighbourhood) ; 20 des 25 noms de la liste de référence s'y retrouvent, plus Diabir juste hors de la limite communale d'OSM. Aucun n'a de contour : le rattachement d'une position à un quartier reste approximatif.
- **Repères nombreux au centre** : 501 lieux nommés, dont les marchés, hôpitaux, gares, ronds-points, administrations et lieux de culte les plus connus. Des manques et des erreurs de saisie demandent une validation sur le terrain.
- **Conséquence** : le géocodage doit s'appuyer sur la recherche par repère et sur l'épingle, pas sur l'adresse. La liste initiale de 60 repères (`reperes-initiaux.csv`) est proposée pour validation par le product owner.

## Méthode

| Élément | Valeur |
| --- | --- |
| Source | API Overpass d'OpenStreetMap (lecture seule, rien n'a été créé ni modifié dans OSM) |
| Date des données | 23 octobre 2026 |
| Extraction | Script `scripts/osm/couverture_ziguinchor.py`, lancé par le workflow `.github/workflows/osm-couverture.yml` (les serveurs OSM ne sont pas joignables depuis les postes de l'équipe) |
| Données produites | `docs/cartographie/donnees/osm-ziguinchor.json` (comptages, quartiers, voies nommées, repères) et `docs/cartographie/donnees/osm-ziguinchor-reperes.csv` (501 repères nommés) |
| Emprise | Limite administrative OSM « Ziguinchor », relation 13009661, admin_level 8 |

**Emprise.** Le script cherche les limites administratives qui contiennent le centre-ville et retient la plus fine dont le nom contient « Ziguinchor » et dont l'étendue reste compatible avec la commune. Il a écarté le Sénégal, la région (admin_level 4) et le département (admin_level 5), et retenu la commune (admin_level 8). Son rectangle englobant va de 12,526 à 12,595 N et de −16,305 à −16,238 E. Il est plus étroit que l'emprise attendue (12,52 à 12,62 N, −16,33 à −16,21 E) : au nord, la différence correspond surtout au fleuve Casamance ; à l'ouest et à l'est, elle laisse dehors quelques lieux habités (voir « Lieux juste hors de la limite OSM »). Si la limite n'avait pas été trouvée, le script aurait utilisé le rectangle attendu.

**Requêtes.** Cinq requêtes : limites administratives, lieux habités (place=*), lieux habités de l'emprise attendue situés hors de la limite, repères (aménités, commerces nommés, santé, tourisme, sport, bureaux, transport, bâtiments nommés, adresses), voies (highway=*, avec géométrie pour les longueurs) et nombre de bâtiments. Le script essaie trois points d'accès Overpass à tour de rôle, avec délais et nouvel essai, et s'identifie par un User-Agent FIDJU.

**Traitements.**
- Repères classés en catégories FIDJU selon leurs étiquettes OSM (voir le tableau plus bas). Les bâtiments d'habitation (building=house, residential, apartments, etc.) sont écartés, même nommés, pour ne pas retenir de données personnelles.
- Quartier d'un repère : point de quartier OSM le plus proche, dans un rayon de 1 km. Seuls les types suburb, quarter, neighbourhood, village et hamlet sont admis ; les lieux-dits (place=locality) et les habitations isolées sont exclus, car ce sont souvent de simples bâtiments. Aucun quartier n'ayant de contour dans OSM, ce rattachement est indicatif. 472 des 501 repères nommés reçoivent ainsi un quartier ; les 29 autres, presque tous sur le campus de l'Université Assane Seck, n'ont aucun point de quartier à moins d'1 km.
- Caractères invisibles retirés des noms (par exemple un trait d'union conditionnel dans « Pont Émile Badiane »).
- Sorties triées et arrondies à 6 décimales : deux extractions des mêmes données OSM produisent des fichiers identiques.

**Limites.** Une voie qui sort de la commune est comptée en entier. Les comptages ne disent rien de l'exactitude des positions ni de la fraîcheur des données : seule une vérification sur le terrain le peut.

## Chiffres de couverture

### Voies

| Type de voie | Tronçons nommés | Tronçons sans nom | km nommés | km sans nom |
| --- | ---: | ---: | ---: | ---: |
| trunk (route nationale) | 2 | 10 | 0,76 | 17,83 |
| primary | 1 | 17 | 0,08 | 18,58 |
| secondary | 5 | 12 | 5,41 | 7,94 |
| tertiary | 15 | 51 | 4,75 | 24,16 |
| unclassified | 9 | 37 | 2,40 | 23,35 |
| residential | 41 | 2 230 | 12,11 | 379,27 |
| service | 1 | 102 | 0,11 | 12,78 |
| track (piste) | 0 | 5 | 0 | 2,22 |
| pedestrian | 0 | 3 | 0 | 0,06 |
| footway, path, cycleway | 0 | 159 | 0 | 13,96 |
| autres (bretelles, travaux) | 0 | 4 | 0 | 0,16 |
| **Voies roulables** | **74** | **2 467** | **25,62** | **486,20** |

Les 43 noms de voies distincts comprennent les grands axes (avenue Émile Badiane, avenue Djiniabo Bassène, avenue Ousmane A. Guèye, rue du Commerce, rue Général de Gaulle, rue de France, rue Insa Ndiaye, route de Santhiaba), mais aussi des codes de cartographie (« BS Rue 39 », « KH Rue 37 », « NE-84 »). Ces codes ne sont pas des noms utilisés par les habitants. Les axes principaux sont souvent nommés sur une partie de leur longueur seulement.

### Adresses et bâtiments

| Indicateur | Valeur |
| --- | ---: |
| Objets avec un nom de rue (addr:street) | 21 |
| Objets avec un numéro (addr:housenumber) | 2 |
| Bâtiments | 25 884 |

### Repères

| Catégorie | Objets OSM | Dont nommés | Remarques |
| --- | ---: | ---: | --- |
| Marchés | 11 | 9 | Saint-Maur, Escale, Tilène, Kandé, Colobane, Mancagne, Maracana, Ancien Bac |
| Hôpitaux et centres de santé | 13 | 13 | Hôpital régional, Hôpital de la Paix, dispensaire Colette Senghor, postes de santé |
| Pharmacies | 14 | 11 | |
| Écoles et universités | 85 | 68 | Université Assane Seck, UCAO, lycées Djignabo et Peyrissac |
| Lieux de culte | 60 | 43 | Cathédrale, mosquées de quartier ; plusieurs erreurs de catégorie (voir plus bas) |
| Banques et distributeurs | 19 | 15 | |
| Stations-service | 9 | 7 | |
| Gares routières, embarcadère, arrêts | 20 | 7 | Gare routière, gare maritime, Garage Banjul, Dakar Dem Dikk ; 13 pontons sans nom ; 2 arrêts seulement |
| Aéroport | 2 | 1 | Aéroport de Ziguinchor |
| Administrations | 22 | 21 | Mairie, gouvernance, poste, police, gendarmerie, tribunaux, douanes |
| Hôtels et hébergements | 22 | 21 | |
| Stades et terrains | 18 | 16 | Stade Aline Sitoé Diatta, stade Jules François Bocandé, stade municipal |
| Places | 0 | 0 | Aucune place (place=square) cartographiée |
| Ronds-points nommés | 4 | 4 | Jean-Paul II, Aline Sitoé Diatta, Boucotte Sindiang, Kandé |
| Ponts nommés | 1 | 1 | Pont Émile Badiane |
| Autres lieux nommés | 264 | 264 | Bâtiments publics, bureaux, commerces, restaurants, lieux culturels |
| **Total des repères nommés** | | **501** | |

## Quartiers

### Comparaison avec la liste de référence

La liste de référence ci-dessous est **à confirmer localement**, en particulier l'orthographe et le statut (quartier officiel, sous-quartier ou simple lieu-dit). Les graphies diffèrent souvent d'une source à l'autre ; le rapprochement tient compte des variantes connues (Kénia pour Kenya, Djefaye pour Diéfaye, Kolobane pour Colobane).

| Quartier de référence | Statut dans OSM | Objet OSM |
| --- | --- | --- |
| Escale | trouvé | Escale (node/2133856361) |
| Boucotte | trouvé, en 5 parties | Boucotte Centre, Est, Nord, Ouest, Sud |
| Santhiaba | trouvé | Santhiaba (node/2133860861) |
| Tilène | trouvé | Tilène (node/2277339526) |
| Lyndiane | trouvé | Lyndiane (node/2281028644) |
| Kandé | trouvé, en 2 parties | Kandé Alassane, Kandé Sibe |
| Néma | trouvé | Néma (node/2277289924) |
| Belfort | trouvé | Belfort (node/2277305577) |
| Goumel | trouvé | Goumel (node/2277310786) |
| Djibock | trouvé | Djibock (node/2277316455) |
| Colobane | trouvé, deux fois | Colobane (node/2277279938) et Kolobane (node/2386189369), à un peu plus d'1 km l'un de l'autre : doublon ou deux lieux distincts, à vérifier |
| Kenya | trouvé sous « Kénia » | Kénia (node/2277292901) |
| Diéfaye | trouvé sous « Djefaye » | Djefaye (node/2277311461) |
| Boudody | trouvé | Boudody (node/2277305585) |
| Kandialang | trouvé, en 2 parties | Kandialang Est, Kandialang Ouest |
| Djiringho | trouvé | Djiringho (node/2277297722) |
| Soucoupapaye | trouvé | Soucoupapaye (node/2277300382) |
| Coboda | trouvé | Coboda (node/2277282661) |
| Cobitène | trouvé | Cobitène (node/2277307365) |
| Diabir | trouvé hors de la limite OSM | Diabir (node/2276765336), à l'ouest de l'université, juste à l'extérieur de la limite communale d'OSM |
| Peyrissac | **manquant** | cité seulement dans « Lycée Peyrissac » |
| Grand-Dakar | **manquant** | cité seulement dans « Mosquée Grand Dakar » |
| Kadior | **manquant** | cité dans « Mosquée Kadior » et « Hôtel Néma Kadior » |
| Château d'eau | **manquant** | aucun quartier ; aucun château d'eau cartographié comme tel |
| Alwar | **manquant** | aucune mention |

Bilan : 20 quartiers de référence trouvés dans la commune, 1 trouvé juste à l'extérieur de la limite OSM, 4 cités seulement dans le nom d'un autre lieu, 1 absent.

### Lieux d'OSM absents de la liste de référence

| Nom OSM | Type | Remarque |
| --- | --- | --- |
| Kansahoudi | neighbourhood | Autour de l'hôpital régional ; écrit aussi « Kansaoudhi » et « Kansahoudy » dans d'autres noms |
| Djibanar Kanssaoudi | neighbourhood | Au sud ; à rapprocher de Kansahoudi |
| Diassi | neighbourhood | Entre Néma et Boucotte |
| Tidele | neighbourhood | Près de Tilène |
| Kantène | neighbourhood | Au sud, saisi récemment dans OSM |
| Cafétaria | locality | Bâtiment de l'université saisi à tort comme lieu-dit ; exclu du rattachement des repères aux quartiers |

### Lieux juste hors de la limite OSM

Ces lieux habités sont dans l'emprise attendue mais en dehors de la limite communale d'OSM : Diabir (neighbourhood), Bainouk et Petikan (villages au sud-ouest), Boutoute (village à l'est, vers l'aéroport et Kandé), Djifanghor (village à l'est), Bernal, Djibélor et Foulakounda (hameaux). Il faut vérifier auprès de la commune si certains font partie de la ville, et décider avec le product owner s'ils entrent dans la zone desservie par le pilote.

### Forme des données de quartier

Les 31 quartiers sont des **points**, sans contour, et aucune limite infracommunale n'existe dans OSM. On ne peut donc pas dire avec certitude dans quel quartier se trouve une position : le rattachement au point le plus proche se trompe près des limites.

## Repères : manques et erreurs notables

**Manques**
- Aucun château d'eau n'est cartographié comme tel (man_made=water_tower), alors que c'est un repère courant ; un seul est cité dans un nom (« chateau d'eau EATA »).
- Aucune place publique (place=square).
- Peu de points de transport : aucune station de taxis ou de clandos (amenity=taxi), 2 arrêts seulement, 13 pontons sans nom.
- Les carrefours et ronds-points connus des chauffeurs ne sont pas tous nommés (4 seulement).
- Les repères des quartiers périphériques (Kandialang, Djibock, Lyndiane, Kénia, Kantène) sont rares par rapport au centre (Escale, Boucotte, Santhiaba).

**Erreurs de saisie à ne pas reprendre**
- Faux hôpital : « #cognizantindia » (amenity=hospital), du spam.
- Faux lieux de culte : « Assurance ASKIA », « Direction Générale des Finances », « Librerie Kamaano », « Librerie la Ziguinchoroise », « Salon Couture Sope NABY », « SEN-INTERIM ».
- Doublons : Marché de Kandé et Marché Banéto (même emplacement), deux « Mosquée Belfort », deux « Mairie de Ziguinchor » (Escale et Boucotte Centre : siège et annexe, ou erreur, à vérifier), points de quartier Colobane et Kolobane.
- Fautes d'orthographe : « Hopital Regional de Ziginchor », « Commissairat », « Pharmatie du Boulevard », « Cimitiére ». La liste initiale reprend ces lieux sous un nom corrigé ; l'identifiant OSM garde le lien avec la donnée d'origine.

**Données personnelles.** L'extraction ne retient que des lieux publics : établissements, commerces, équipements, voies. Les bâtiments d'habitation sont écartés, même nommés. Certains noms d'établissements contiennent un nom de personne (cabinet médical, maison d'hôtes familiale) : ils restent dans les données brutes, qui reproduisent OSM, mais ne figurent pas dans la liste initiale.

## Liste initiale de repères

`docs/cartographie/reperes-initiaux.csv` propose 60 repères, choisis parmi les 501 lieux nommés pour leur utilité à la prise en charge ou comme destination d'un tricycle : gares et embarcadère, ronds-points et pont, marchés, structures de santé, pharmacies, établissements d'enseignement supérieur et lycées, lieux de culte et lieux culturels connus, administrations, banque, stations-service, hôtels, stades et Place des Naufragés.

| Colonne | Contenu |
| --- | --- |
| `nom` | Nom d'usage proposé, orthographe corrigée |
| `quartier` | Point de quartier OSM le plus proche (moins d'1 km), indicatif |
| `categorie` | Catégorie FIDJU |
| `lat`, `lon` | Coordonnées WGS 84 (centre de l'objet OSM) |
| `source` | `OpenStreetMap` pour toutes les lignes de cette première version |
| `id_osm` | Identifiant de l'objet d'origine (par exemple `way/201956120`) |
| `a_valider` | `oui` pour toutes les lignes, en attente de la validation du product owner |

Points à trancher lors de la validation :
- Université Assane Seck : aucun point de quartier à moins d'1 km, quartier laissé vide.
- Mairie de Ziguinchor : deux objets (Escale et Boucotte Centre) ; garder le siège réel, et l'annexe s'il y en a une.
- Mosquée de Kadior et Mosquée de Grand-Dakar : le quartier indiqué (Boucotte Est, Boucotte Sud) vient du point OSM le plus proche ; Kadior et Grand-Dakar sont peut-être des quartiers à part entière.
- Coordonnées : centre de l'objet OSM, qui n'est pas toujours l'endroit où un tricycle s'arrête. Pour les grands sites (aéroport, université, hôpital régional, gare routière), il faudra fixer l'entrée.

## Conséquences pour le géocodage

| Mode de saisie | Faisabilité avec OSM seul | Conséquence |
| --- | --- | --- |
| **Recherche par repère** | Bonne au centre, partielle en périphérie | Mode principal. Les noms des lieux les plus connus sont dans OSM. Il faut une table de repères propre à FIDJU, validée, avec les noms d'usage et les variantes d'orthographe, que Nominatim ou Photon ne fournissent pas. |
| **Recherche par quartier** | Bonne | Les 31 quartiers sont trouvables par leur nom. Utile pour une destination approximative, à compléter par l'épingle. |
| **Saisie libre d'adresse** | Non viable | 5 % de la voirie a un nom et presque aucun bâtiment n'a d'adresse. Une adresse saisie ne sera presque jamais trouvée : le champ doit chercher dans les repères et les quartiers, pas dans les rues. |
| **Positionnement sur la carte (épingle)** | Bonne | Bâtiments et voirie denses : le passager et le chauffeur se repèrent sur la carte. C'est le mode de secours systématique. |
| **Géocodage inverse** (position vers texte) | Partielle | Une position doit s'afficher sous la forme « près de <repère>, <quartier> » plutôt qu'avec un nom de rue. Le quartier reste approximatif tant qu'il n'y a pas de contours. |
| **Itinéraires et temps d'arrivée (OSRM)** | Probablement bonne | Réseau dense ; reste à vérifier les sens uniques et l'état des pistes avec les chauffeurs. |

Ces constats rejoignent la parade prévue au dossier de conception pour le risque « Adresses peu normalisées » : épingle sur la carte, repères locaux, appel du chauffeur en un geste.

## Recommandations

1. **Valider la liste initiale** `docs/cartographie/reperes-initiaux.csv` (60 repères) avec le product owner, puis avec les chauffeurs lors d'un tour de ville : nom d'usage, quartier, position exacte du point de prise en charge (entrée principale, côté de la rue).
2. **Collecter localement les manques** : quartiers Peyrissac, Grand-Dakar, Kadior, Château d'eau et Alwar (à confirmer d'abord) ; châteaux d'eau, stations de clandos et de taxis, carrefours connus, repères de périphérie. Les ajouter à la table FIDJU avec la source « terrain ».
3. **Gérer une table de repères FIDJU** dans le cœur applicatif : nom, variantes et noms en wolof, quartier, point en `geography(Point, 4326)`, source (OSM ou terrain), identifiant OSM, statut de validation. Sa conception revient à l'agent `architecte`, dans la story du lot 1 qui portera la recherche de destination.
4. **Ordre de recherche** dans les apps et le back-office : repères FIDJU, puis quartiers, puis lieux OSM (Photon ou Nominatim auto-hébergé), puis épingle sur la carte.
5. **Définir la zone desservie** par un contour propre au projet, validé par le product owner, plutôt que par la limite communale d'OSM, qui laisse dehors Diabir et Boutoute.
6. **Dessiner des contours de quartiers** pour le rattachement des positions, en interne d'abord, à partir des points OSM et de la connaissance des chauffeurs.
7. **Relancer l'extraction** avant l'ouverture du pilote pour mesurer l'évolution (même workflow, sorties stables et comparables).
8. **Licence ODbL** : afficher « © les contributeurs d'OpenStreetMap » sur toutes les cartes (apps et back-office). Une table de repères dérivée d'OSM et utilisée publiquement peut constituer une base de données dérivée soumise au partage à l'identique : l'agent `conformite` doit le vérifier avant l'ouverture au public.
9. **Contribution à OSM** : corriger les erreurs relevées et ajouter les repères collectés profiterait à tous, mais cela sort du périmètre de cette story et relève d'une décision du product owner.

## Reproduire l'extraction

Sur une machine qui peut joindre Overpass :

```sh
python3 -m unittest discover -s scripts/osm -p 'test_*.py'
python3 scripts/osm/couverture_ziguinchor.py --sortie docs/cartographie/donnees
```

Sinon, pousser une modification de `scripts/osm/` sur la branche de la story : le workflow « Couverture OSM de Ziguinchor » lance l'extraction, publie le résumé et l'artefact `osm-ziguinchor`, et commite les données si elles ont changé. Sur une pull request, seuls les tests du script tournent. Une fois le workflow sur `main`, il peut aussi être lancé à la main depuis l'onglet Actions ; il ne commite que sur une branche `lot0/cartographie-*` et, ailleurs, publie seulement l'artefact.
