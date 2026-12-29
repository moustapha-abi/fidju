# Charte des applications FIDJU

Version du 6 décembre 2026 · équipe design ABI · story L0-05, logo ajouté pour la story L0-08, version vectorielle du logo (issue #81), téléphone du chauffeur en portrait, tous écrans migrés (ADR 0056, issue #301), wolof et bascule de langue retirés (ADR 0057), paiement Wave par le QR fixe et paiement en deux parts du téléphone du chauffeur (ADR 0081, issue #547) · à valider par le product owner

Cette charte prolonge la direction visuelle validée le 21 octobre 2026 (`docs/conception/maquettes.md`). Elle s'applique à l'app passager (téléphone), à l'app chauffeur (téléphone fixé au tricycle, en portrait depuis l'ADR 0056 ; le mot « tablette » reste le nom technique de l'appareil), au back-office et au site public `fidju.sn`. Le prototype `docs/design/prototype/` l'applique écran par écran ; ses jetons sont définis en tête de `prototype/style.css`.

Le logo officiel de FIDJU, fourni par le client, est rangé dans `docs/design/logo/` (section 0). Le site public l'utilise depuis le 30 octobre 2026. Le prototype affiche encore le nom « FIDJU » en texte à la place du logo, sauf sur l'écran de connexion du chauffeur, qui utilise le logo vectoriel ; les apps l'intégreront à partir des fichiers de la section 0.

## 0. Logo et slogan

### Le logo

Lettres « FIDJU » noires avec des accents jaunes, un tricycle jaune dans le « U », et, sous les lettres, le slogan « Petit prix, grand confort ! » (« Petit prix, » en noir, « grand confort ! » en vert), souligné d'une vague jaune. Le logo est un dessin fourni par le client : l'équipe ne le redessine pas, ne le recolore pas et ne le déforme pas. Ses couleurs sont celles du fichier d'origine (tableau « Couleurs du logo » ci-dessous) ; elles ne sont pas réalignées sur les jetons de l'interface, et les jetons de l'interface ne changent pas.

### Fichiers

| Fichier | Contenu | Dimensions | Usage |
| --- | --- | --- | --- |
| `logo/logo-fidju-original.jpg` | Original fourni par le client, conservé tel quel | 1080 × 540, JPEG, fond blanc | Source de toutes les déclinaisons, envoi à un imprimeur |
| `logo/logo-fidju-complet.png` | Logo complet avec le slogan, recadré au plus près | 1044 × 374, PNG | Mise en avant : accueil du site, visuels des stores, documents |
| `logo/logo-fidju-sans-slogan.png` | Lettres et tricycle, sans le slogan | 1026 × 247, PNG | En-têtes, barres de titre, petites tailles |
| `logo/logo-fidju-icone.png` | Lettre F du logo sur carré blanc | 512 × 512, PNG | Icônes (favicon du site, raccourci d'écran d'accueil) |
| `logo/generer_declinaisons.py` | Script qui produit les déclinaisons et les fichiers du site | | `python3 -I docs/design/logo/generer_declinaisons.py` |
| `logo/vectoriel/logo-fidju-complet.svg` | Logo complet avec le slogan, vectoriel, fond transparent | viewBox 1044 × 374 (même cadre que le PNG), 539 Ko | Apps, visuels des stores ; validé par le product owner (31 octobre 2026, #143) |
| `logo/vectoriel/logo-fidju-sans-slogan.svg` | Lettres et tricycle, vectoriel, fond transparent | viewBox 1026 × 247 (même cadre que le PNG), 522 Ko | Apps, visuels des stores ; validé par le product owner (31 octobre 2026, #143) |
| `logo/vectoriel/logo-fidju-icone.svg` | Lettre F sur carré blanc, même découpe que le PNG | viewBox 512 × 512, 2 Ko | Validée par le product owner (31 octobre 2026, #81) |
| `logo/vectoriel/generer_vectoriel.py` | Script qui produit les trois SVG et, sur demande, les contrôles de fidélité | | `python3 -I docs/design/logo/vectoriel/generer_vectoriel.py [--controle DOSSIER]` |
| `captures/2026-10-31-logo-vectoriel/` | Contrôles de la version vectorielle : planches « original, vectoriel, différence », détail du tricycle, fonds, petites et grandes tailles | WebP | Preuves de fidélité |

Le site public sert des versions WebP légères, produites par le même script : `site/images/logo-fidju-entete.webp` (48 px de haut) et `-2x.webp` (96 px, écrans haute densité), `site/images/logo-fidju-complet-480.webp` et `-960.webp`, ainsi que `site/favicon.svg` et `site/apple-touch-icon.png`.

Opérations faites sur l'original, et seulement celles-ci : recadrage, redimensionnement proportionnel, encodage. Le fond presque blanc relié au bord de l'image (composantes à 244 ou plus) est passé en blanc pur `#FFFFFF`, pour que le logo se fonde dans un fond blanc de page ; l'écart est de 11 niveaux au plus, invisible.

**Pas de version détourée des PNG (fond transparent).** Le toit et les reflets du tricycle sont blancs et touchent le fond : un détourage les effacerait, et les bords adoucis des lettres garderaient un liseré blanc sur fond sombre. La version à fond transparent est la version vectorielle ci-dessous.

### Version vectorielle (31 octobre 2026, validée)

Vectorisation réalisée par l'équipe à partir du logo validé par le client ; fichier d'origine du créateur non disponible. Les SVG reproduisent l'original JPEG trait pour trait : rien n'est redessiné, ni la typographie, ni les proportions, ni le tricycle, ni le slogan. Ils sont validés par le product owner (31 octobre 2026, #143). Le site garde les WebP, plus légers. Les SVG servent aux apps et aux visuels des stores.

- **Lettres, slogan, vague** : aplats unis, tracés au demi-pixel près sur l'original (écart de contour de 0,25 à 0,5 px dans 99 % des cas).
- **Tricycle** : son rendu est photographique dans l'original (ombres et reflets en dégradés). Il est reproduit par 48 aplats superposés, sans dégradé SVG, principe validé par le product owner le 31 octobre 2026. Il est fidèle à la taille d'usage ; au-delà d'un agrandissement d'environ 3 fois, des aplats apparaissent là où l'original est fondu. Le JPEG d'origine reste la référence.
- **Fond transparent** : le toit du tricycle, le liseré blanc qui le sépare du U et l'intérieur du U sont une forme blanche explicite, visible sur tout fond. Sur la droite du toit, l'original est blanc sur blanc, sans aucun contour : le bord du toit y est prolongé en ligne droite entre ses parties visibles (100 pixels de l'original, au-dessus de la cabine).
- **Couleurs** : celles du logo validé par le client, mesurées sur l'original (médiane des zones pleines, à 4 px au moins de tout bord).

### Couleurs du logo

| Couleur | Valeur | Où |
| --- | --- | --- |
| Jaune | `#FEC209` | Accents des lettres, vague sous le slogan |
| Noir des lettres | `#0E0E0C` | Lettres « FIDJU », dont le U |
| Noir du slogan | `#010101` | « Petit prix, » |
| Vert | `#095A25` | « grand confort ! » |

Par décision du product owner du 31 octobre 2026, ces couleurs sont réservées au logo. Les écrans (apps, back-office, site) gardent les couleurs de la charte de la section 2 : jaune `#F6C21C`, noir `#141414`, vert `#1B7A2E`. Les deux jeux ne se mélangent pas : on ne recolore pas le logo aux couleurs des écrans, et on ne reprend pas les couleurs du logo pour un élément d'interface.

Les règles de fond, de zone de protection et de taille minimale ci-dessous valent pour les PNG comme pour les SVG. Les SVG ont un fond transparent, mais sur le jaune ou le noir ils restent posés sur la plaque blanche : sans elle, les accents jaunes disparaissent sur le jaune et les lettres noires sur le noir.

### Fond, zone de protection, taille minimale

- **Fond** : toujours blanc. Sur fond jaune ou noir, le logo est posé sur une **plaque blanche** aux coins arrondis (14 px pour le logo sans slogan, 24 px pour le logo complet), validée par le product owner (31 octobre 2026, #134). Jamais sur une photo, sur le jaune ni sur le noir directement : les accents jaunes disparaissent sur le jaune, et le fond blanc du fichier se verrait sur le noir.
- **Zone de protection** : un quart de la hauteur du logo sans slogan, tout autour (10 px pour un logo de 40 px de haut). Aucun texte, aucun bord de plaque ou d'écran dans cette zone.
- **Taille minimale à l'écran** : logo sans slogan, 32 px de haut (environ 130 px de large) ; logo complet, 240 px de large, pour que le slogan reste lisible. En dessous, utiliser l'icône.
- **Interdits** : recolorer, déformer, ajouter une ombre ou un contour, détourer, isoler le tricycle, réécrire « FIDJU » dans une autre police à côté du logo.
- **Texte alternatif** : `FIDJU` pour le logo sans slogan ; `FIDJU. Petit prix, grand confort !` pour le logo complet.

### Icône

L'icône est la lettre F du logo, recadrée telle quelle sur un carré blanc (marge de 12 %). Le recadrage s'arrête là où commence la lettre I : la pointe de la barre jaune du F, qui passe au-dessus du I, est coupée verticalement. La lettre reste lisible à 16 et 32 px ; le tricycle, trop détaillé, ne l'est pas. C'est l'icône du site, validée par le product owner (31 octobre 2026, #81) ; elle existe aussi en SVG (`logo/vectoriel/logo-fidju-icone.svg`).

### Le slogan

« Petit prix, grand confort ! » est un élément de la marque. Il s'écrit tel quel, avec une espace insécable avant le point d'exclamation, et ne se reformule pas. Il figure dans le logo complet ; il peut aussi être écrit en texte (titre, store, message), en noir sur fond clair. Il n'existe pas de version wolof : les apps sont en français seul (ADR 0057).

## 1. Principes

- **Lisible en plein soleil.** Grands contrastes, textes épais, aplats francs, pas de gris clair pour une information utile. Sur la tablette, le panneau d'actions est noir et les actions principales sont jaunes.
- **Un geste, une action.** Une action principale par écran, en jaune, en bas ou en tête du panneau. La course hélée démarre en un seul geste.
- **Repères locaux d'abord.** Marché, gare routière, hôpital, pharmacie : le repère passe avant l'adresse.
- **Le réseau peut tomber à tout moment.** Chaque écran prévoit son état hors ligne : ce qui reste visible, ce qui est mis en file, ce qui est impossible et quoi faire à la place.
- **Le prix est connu et fixe.** Le tarif unique (500 FCFA, ADR 0007) et le montant dû sont toujours écrits en gros, en francs CFA entiers.
- **Pas d'emoji.** Une icône au trait, toujours accompagnée d'un libellé.

## 2. Couleurs

### Couleurs de la marque

| Jeton | Valeur | Usage |
| --- | --- | --- |
| `--jaune` | `#F6C21C` | Action principale, marqueurs des tricycles, onglet actif, mise en avant |
| `--noir` | `#141414` | Texte, bandeaux d'état, panneau de la tablette, menu du back-office |
| `--vert` | `#1B7A2E` | Disponible, succès, arrivée, paiement reçu |
| `--rouge` | `#B42318` | Alerte de sécurité et erreurs uniquement |
| `--carte` | `#EEF0E6` | Fond de carte |

### Couleurs d'appui (proposées, à valider)

| Jeton | Valeur | Usage |
| --- | --- | --- |
| `--blanc` | `#FFFFFF` | Fonds des volets, cartes, champs actifs |
| `--gris-50` | `#F4F5F0` | Fond des champs, encarts neutres |
| `--gris-100` / `--gris-200` / `--gris-300` | `#EEF0E6` / `#E2E4DB` / `#D6D9CF` | Séparateurs, bordures, contours de boutons secondaires |
| `--gris-600` | `#5A5D55` | Texte secondaire sur fond clair |
| `--gris-800` | `#2E302B` | Texte courant long sur fond clair |
| `--noir-2` / `--noir-3` | `#262626` / `#3A3A3A` | Cartes et touches sur le panneau noir de la tablette |
| `--gris-sur-noir` | `#B9BCB3` | Texte secondaire sur fond noir |
| `--texte-sur-noir` | `#D9DBD3` | Texte courant sur fond noir |
| `--jaune-clair` | `#FEF3CD` | Encart prix, avertissement, ligne mise en avant |
| `--vert-clair` | `#E6F2E8` | Message de succès, badge « Disponible » |
| `--rouge-clair` | `#FCE9E7` | Message d'erreur, paiement refusé |
| `--vert-sur-noir` | `#4CC26A` | Indicateur « Disponible » sur fond noir (élément graphique) |
| `--rouge-sur-noir` | `#FF8A7A` | Erreur et écart négatif sur fond noir |

### Contrastes vérifiés (WCAG 2.1)

Rapports calculés avec la formule de luminance relative de WCAG 2.1. Seuils AA : 4,5 pour le texte courant, 3 pour le grand texte (24 px, ou 18,7 px en gras) et pour les éléments graphiques utiles.

| Texte | Fond | Rapport | Verdict | Où |
| --- | --- | --- | --- | --- |
| Noir `#141414` | Blanc | 18,42 | AA et AAA | Texte courant |
| Noir `#141414` | Jaune `#F6C21C` | 11,10 | AA et AAA | Boutons principaux, onglet actif |
| Blanc | Noir `#141414` | 18,42 | AA et AAA | Bandeaux d'état, panneau tablette |
| Jaune `#F6C21C` | Noir `#141414` | 11,10 | AA et AAA | Nom FIDJU, statut de course dans le prototype |
| Blanc | Vert `#1B7A2E` | 5,43 | AA | Pastille « Disponible », bandeau de succès |
| Vert `#1B7A2E` | Blanc | 5,43 | AA | Textes de succès |
| Vert `#1B7A2E` | Vert clair `#E6F2E8` | 4,71 | AA | Messages et badges de succès |
| Blanc | Rouge `#B42318` | 6,57 | AA | Bouton Alerte, bandeau d'alerte, écran « Alerte envoyée » |
| Rouge `#B42318` | Blanc | 6,57 | AA | Texte d'erreur |
| Rouge `#B42318` | Rouge clair `#FCE9E7` | 5,62 | AA | Messages d'erreur |
| Gris `#5A5D55` | Blanc | 6,71 | AA | Texte secondaire |
| Gris `#5A5D55` | `#F4F5F0` | 6,12 | AA | Texte secondaire dans les champs |
| Gris `#5A5D55` | Fond de carte `#EEF0E6` | 5,83 | AA | Libellés sur la carte |
| `#6A6D64` | Fond de carte `#EEF0E6` | 4,58 | AA | Noms de quartiers sur la carte |
| `#2E302B` | Blanc | 13,34 | AA et AAA | Texte long |
| `#B9BCB3` | Noir `#141414` | 9,57 | AA et AAA | Texte secondaire tablette |
| `#B9BCB3` | `#262626` | 7,86 | AA et AAA | Libellés des compteurs |
| `#D9DBD3` | Noir `#141414` | 13,18 | AA et AAA | Texte courant tablette |
| Blanc | `#262626` | 15,13 | AA et AAA | Cartes du panneau tablette |
| `#FF8A7A` | `#262626` | 6,61 | AA | Écart négatif, erreur sur fond noir |
| `#6E5200` | Jaune clair `#FEF3CD` | 6,59 | AA | Badge « À valider » |
| Noir `#141414` | Jaune clair `#FEF3CD` | 16,59 | AA et AAA | Encart prix |

**Associations interdites pour du texte**

| Texte | Fond | Rapport | Règle |
| --- | --- | --- | --- |
| Jaune `#F6C21C` | Blanc | 1,66 | Le jaune n'est jamais une couleur de texte sur fond clair. Il sert de fond, avec un texte noir. |
| Vert `#1B7A2E` | Noir `#141414` | 3,39 | Pas de texte vert sur noir : utiliser une pastille verte avec texte blanc, ou `#4CC26A`. Acceptable comme élément graphique (seuil 3). |
| Rouge `#B42318` | Noir `#141414` | 2,80 | Pas de texte rouge sur noir : utiliser `#FF8A7A`. Le bouton Alerte rouge du panneau noir reste identifiable par son libellé blanc (6,57) ; un liseré clair est envisageable si le contrôle d'accessibilité le demande. |

## 3. Typographie

- **Police** : Outfit, graisses 400 à 800. Repli : Inter, puis la police système (`system-ui`, Roboto sur Android, SF Pro sur iOS). Le prototype ne charge aucune police depuis Internet : il s'affiche en Outfit si elle est installée sur le poste, sinon dans la police de repli.
- **Chiffres** : montants, heures et kilométrages en chiffres tabulaires quand ils sont alignés ou changent en direct.
- **Montants** : francs CFA entiers, séparateur des milliers par une espace insécable, unité « FCFA » après une espace insécable (`1 900 FCFA`). Jamais de décimale.
- **Heures** : format 24 h, fuseau `Africa/Dakar` (`10:42`, `23/10/2026 · 10:42`).

| Rôle | Téléphone | Tablette | Back-office |
| --- | --- | --- | --- |
| Montant mis en avant | 36 px, 800 | 42 à 52 px, 800 | 24 px, 800 |
| Titre d'écran | 24 à 26 px, 800 | 26 px, 800 | 22 px, 800 |
| Bandeau d'état | 19 px, 700 | 17 à 23 px, 700 | 15 px, 700 |
| Bouton principal | 18 px, 700 | 21 à 24 px, 700 | 15 px, 700 |
| Texte courant | 15 à 16,5 px, 400 à 600 | 16,5 à 17 px | 13,5 à 14,5 px |
| Texte secondaire (minimum) | 12,5 px, 600 | 14 px | 12 px |

**Tailles adaptables** : les apps Flutter respectent le réglage de taille de texte du système. Les écrans doivent rester utilisables à 130 % : libellés sur deux lignes autorisés, volets défilants, aucun texte tronqué sur une action.

## 4. Espacements, rayons et zones tactiles

- **Grille de 4 px** : 4, 8, 10, 12, 14, 16, 20, 24, 32.
- **Marges latérales** : 16 à 20 px sur téléphone, 24 px sur le panneau de la tablette et le contenu du back-office.
- **Rayons** : 12 px (champs et petits boutons du back-office), 14 à 16 px (champs, raccourcis, cartes compactes), 18 px (boutons principaux, cartes), 22 à 24 px (cartes de course, dialogues), 28 px (volet bas du téléphone), cercle pour les avatars, marqueurs et pastilles.
- **Zones tactiles** : 48 dp au minimum partout ; sur la tablette, 64 dp au minimum, 72 dp pour les actions principales et 96 dp pour les gestes clés (course hélée, terminer la course, encaisser).
- **Hauteur des boutons principaux** : 60 px sur téléphone, 72 px sur tablette (96 px pour les gestes clés), 48 px dans le back-office.

### Téléphone du chauffeur (portrait, 360 × 800 dp)

Depuis l'ADR 0056 (12 novembre 2026), l'app chauffeur tourne sur un téléphone Android fixé au tricycle, en portrait, en mode kiosque. Cette section vaut pour tous les écrans de l'app chauffeur : le prototype les a migrés écran par écran (issue #301) et n'en garde aucun en paysage. Écrans migrés : `c_connexion` (première pull request), puis les écrans de prise de service et de disponibilité : `c_planning`, `c_controle`, `c_km_debut`, `c_hors_planning`, `c_dispo`, `c_km_fin`, `c_ferme` (deuxième pull request), puis les écrans de la course : `c_offre`, `c_offre_refusee`, `c_vers`, `c_surplace`, `c_encourse`, `c_helee`, `c_helee_dest` (troisième pull request), puis l'encaissement et la fin de service : `c_paiement`, `c_encaisser`, `c_paye`, `c_recap`, `c_fin_refusee`, `c_fin_wave` (quatrième pull request), puis l'alerte et les états d'exception : `c_alerte`, `c_alerte_envoyee`, `c_gps`, `c_session`, `c_desactive`, `c_file` (cinquième et dernière pull request). Les valeurs « Tablette » des tableaux de cette charte sont les anciennes valeurs du paysage, gardées pour mémoire.

- **Format de référence** : 360 × 800 dp, portrait. Barre d'état de 32 dp ; hauteur utile 768 dp. Marges latérales de 16 dp, largeur utile de 328 dp. Aucune barre de navigation (kiosque).
- **Un geste principal par écran** : un seul bouton jaune plein par écran, en bas de la zone utile, à la hauteur de l'action (72 dp, ou 96 dp pour un geste clé). Les autres actions sont secondaires (bouton blanc à contour, lien) et ne se confondent jamais avec lui. Un écran porte une seule question ou une seule décision ; l'information qui n'aide pas ce geste est repliée ou retirée.
- **Sans défilement pour l'action principale** : à 360 × 800 dp, taille de texte par défaut, le bouton principal et le texte qui l'explique sont visibles sans défiler, dans tous les états (nominal, erreur, hors ligne). À 130 % de taille de texte, la colonne défile ; le bouton reste atteignable.
- **Indice de défilement** : quand une zone défile, un seul modèle, celui de l'app (`_HintedScroll`, `mobile/chauffeur`) : dégradé de 24 dp en pied de zone, de transparent à la couleur du fond, et flèche vers le bas de 24 dp (blanche sur fond noir, noire sur fond clair), sans libellé car décorative. Il n'apparaît que tant qu'il reste du contenu en dessous et disparaît en fin de zone ; il ne reçoit aucun toucher et n'est pas lu par les lecteurs d'écran. Il ne remplace pas la règle ci-dessus : à la taille de texte par défaut, l'action principale et son texte ne défilent pas. Prototype : `ui.indices` et `.indice-defile` (écran d'annulation du chauffeur).
- **Tailles retenues** (les valeurs de la section 4 pour l'appareil fixe sont conservées, confirmées par le product owner) :

| Élément | Taille |
| --- | --- |
| Action principale | 72 dp de haut, pleine largeur (328 dp), texte 21 px, 700 |
| Geste clé (course hélée, terminer la course, encaisser) | 96 dp de haut, pleine largeur |
| Champ de saisie, action ordinaire | 64 dp de haut au moins |
| Action mineure (lien « Afficher ») | 48 × 48 dp au moins ; jamais sur un geste de la course |
| Titre d'écran | 24 px, 800 |
| Heure, écran de connexion | 36 px, 800 |
| Texte courant, texte secondaire, rappels | 14 px au moins, 15,5 px pour un message |
| Espace entre deux zones tactiles | 8 dp au moins |

- **Écran de connexion** (modèle des écrans à zone intégrée) : une colonne. En haut, la partie native sur fond noir : plaque blanche portant le logo sans slogan (32 dp de haut, zone de protection comprise dans la plaque), à côté l'heure et la date, puis le tricycle et appareil, rappels (déconnexion en fin de service, position hors service). En bas, une zone blanche à coins supérieurs arrondis de 24 dp : c'est la page de connexion de Keycloak intégrée (ADR 0055, décision 3), avec le titre, « Matricule », « Mot de passe », « Se connecter », le message d'échec neutre et « trop d'essais ». Le thème Keycloak (issue #294) reprend cette zone à l'identique. Sans réseau, la page n'est pas chargée : la zone blanche porte un message natif et un bouton « Réessayer ». À l'ouverture du clavier, la partie native se replie sur la ligne logo, heure et date.
- **Gabarit « formulaire »** (planning, contrôle avant service, kilométrage, hors planning, service fermé) : même construction que la connexion. Partie haute noire de 130 dp environ : plaque blanche avec le logo sans slogan à gauche, nom du chauffeur et tricycle à droite, bandeau « Hors réseau » sous la plaque quand le téléphone n'a plus de réseau (fond `#262626`, filet jaune à gauche, icône jaune, texte blanc 14,5 px). Puis une feuille blanche à coins supérieurs arrondis de 24 dp : titre de 24 px, texte d'aide de 15,5 px, contenu. Les actions sont collées en bas de la feuille : bouton principal jaune de 72 dp, puis, s'il y en a un, bouton secondaire blanc à contour noir de 64 dp, 8 dp plus bas. L'espace entre le contenu et les actions reste vide : le pouce atteint le geste sans viser.
- **Pavé numérique** (kilométrage) : affichage en gros chiffres (52 px, 800, 80 dp de haut minimum, unité « km » à droite), cerclé de rouge en cas d'erreur ; message d'erreur rouge clair juste dessous, qui dit la règle et la valeur de référence (« Inférieur au dernier relevé (12 480 km). Vérifiez le compteur. ») ; consigne « Touchez les chiffres du compteur » tant que rien n'est saisi. Touches en grille de 3 colonnes, 64 dp de haut, 8 dp d'écart, chiffres de 30 px à 700, fond `#EEF0E6` à contour `#D6D9CF` ; dernière ligne : case vide, 0, « Effacer » (icône et libellé). Le pavé est collé au-dessus du bouton « Valider le kilométrage » (72 dp) : il tient sans défiler, message d'erreur et bandeau hors réseau compris. Un relevé inférieur au dernier est refusé (L1-FLT-02) ; un relevé vide aussi.
- **Gabarit « course » (écran Disponible)** : carte en haut, plein cadre, qui occupe ce que le panneau laisse (environ 320 dp) ; panneau noir à coins supérieurs arrondis de 24 dp, chevauchant la carte. Dans le panneau, de haut en bas : le chauffeur (avatar, nom, tricycle et début du service), l'état en grand bloc vert (« Disponible » en 36 px à 800, blanc sur `#1B7A2E`, 5,43), les deux compteurs (courses du jour, espèces à remettre), le geste clé « Course hélée » en 96 dp (icône, libellé de 26 px, sous-titre « Démarrer la course »), puis « Fermer mon service » en bouton blanc à contour de 64 dp : une action de fin de journée ne se confond pas avec le geste clé. Sans réseau, le bloc d'état passe en gris foncé `#3A3A3A` avec l'icône jaune « hors réseau » et dit la conséquence (« Pas de réseau : aucune nouvelle course pour le moment. La course hélée reste possible. ») ; le bandeau « Hors réseau » se pose sur la carte.
- **Gabarit « course » (course proposée, vers le passager, sur place, en course, course hélée)** : le gabarit de l'écran Disponible. Carte en haut ; le bandeau « Hors réseau » se pose sur la carte, comme sur Disponible. Panneau noir à coins supérieurs arrondis de 24 dp : pastille de statut jaune (« Vers le passager », « Sur place », « En course », « En course · hélée »), puis un ou deux blocs sur `#262626` (lieu en 25 px à 800, libellé de 14 px en capitales, distance et temps restants en dernière ligne, 19 px à 700, icône jaune ; cette ligne disparaît sans réseau, le temps d'arrivée venant du serveur), puis les actions. Le geste principal est le premier bouton, jaune : 72 dp (« Accepter », « Je suis arrivé », « Démarrer la course »), ou 96 dp pour un geste clé (« Terminer la course »). Les actions secondaires suivent, 8 dp plus bas, en boutons à contour blanc de 64 dp ; « Alerte » est le seul bouton rouge et reste en dernier. Aucune action de la course n'est un lien : 64 dp au moins.
- **Gabarit « course » avec la carte réelle** (L1-RID-04, ADR 0068, issue #801) : règles du comportement livré sur « Vers le passager » (`c_vers`, course `ACCEPTEE`), à reprendre quand un autre écran de course recevra la carte. Elles ne disent rien de l’en-tête de ces écrans : ce choix reste ouvert (issue #793).
    - **Le panneau passe avant la carte** : il prend sa hauteur entière, la carte n’a que la place restante au-dessus de lui. Le haut arrondi du panneau (24 dp) chevauche la carte.
    - **Sans place pour un repère entier, pas de carte** : il faut 48 dp libres entre le bandeau (ou le haut de la zone) et l’attribution. Sinon rien n’est montré ni chargé (ni carte, ni repère, ni attribution, ni message) et la place reste noire. Le cas se présente à texte agrandi ou quand le panneau porte un message long (action en file).
    - **Contenu** : fond de carte FIDJU centré sur la prise en charge, avec un seul repère, l’épingle noire de 48 dp, jamais cachée par le bandeau. Ni tricycle, ni tracé, ni position du téléphone. La carte ne prend aucun geste. Nom accessible « Carte du lieu de prise en charge » ; l’épingle n’est pas lue. Pendant le chargement : fond uni `#EEF0E6` avec l’épingle et l’attribution, sans indicateur.
    - **Attribution** : « © les contributeurs d’OpenStreetMap » puis « openstreetmap.org/copyright », toujours visible tant que la carte est montrée, en bas à gauche, au-dessus du panneau (noir, 14 px à 600, sur cartouche blanc à 90 %). Texte simple, non cliquable (kiosque, ADR 0068) : aucun toucher n’ouvre quoi que ce soit.
    - **Carte indisponible** (style, source ou rendu en échec, ou tuiles en échec sans aucune affichée) : à la place de la carte, sur `#EEF0E6`, une icône de carte grise et le message « La carte ne peut pas s’afficher pour le moment. » (17 px, noir), sans repère, attribution, bouton ni détail technique. La course reste utilisable. La carte est réessayée au retour du réseau.
    - **Course sans point** (point absent ou illisible) : pas de carte du tout, donc ni fond clair, ni faux repère, ni message. La place reste noire et le panneau ne change pas.
    - **Bandeau « Hors réseau »** : « Hors réseau : les actions seront envoyées au retour du réseau. » avec le lien « Voir ». Quand la carte ou son message est là, il est posé dessus ; sinon il garde la même place, en haut, sur le fond noir au-dessus du panneau. La ligne « Arrivée estimée dans {minutes} min » disparaît.
    - **Quand la carte n’est pas montrée** : pendant la lecture de la course, après un échec de cette première lecture et quand l’état de la course est incertain. Elle est retirée dès que le statut ou la course change.
- **Course proposée** : titre « Nouvelle course » (26 px, 800) et origine en pastille blanche ; barre de temps restant (8 dp, jaune sur `#3A3A3A`) et libellé « Temps restant pour répondre », sans chiffre tant que le délai n'est pas fixé ; bloc du trajet (prise en charge avec distance et temps, arrivée), deux cases « Montant dû » et « Paiement » (24 px, 800) ; « Accepter » (72 dp) au-dessus de « Refuser » (64 dp, contour blanc). Les deux boutons ne sont jamais côte à côte (risque de toucher le mauvais en roulant). Sans réseau : les deux sont inactifs (fond `#262626`, texte `#A9ACA3`, contour `#3A3A3A`) et une ligne blanche à icône jaune dit pourquoi, juste au-dessus ; le bandeau générique « actions envoyées au retour du réseau » n'est pas affiché, parce qu'il serait faux (rien ne peut être envoyé).
- **Paiement et encaissement** (gabarit « course », écrans `c_paiement`, `c_encaisser`, `c_paye`) : pastille de statut blanche « Course terminée », puis une carte (blanche en attente ou en espèces, rouge clair `#FCE9E7` si Wave est refusé, vert clair `#E6F2E8` une fois payée) : titre de 21 px à 800 avec icône, libellé du montant de 15 px, montant de 38 px à 800. Le geste « Encaisser » est un geste clé : 96 dp, jaune, libellé « Encaisser 500 FCFA en espèces » ou « Confirmer 500 FCFA encaissés ». Pendant l'attente du paiement Wave, « Encaisser en espèces » est un bouton blanc de 96 dp, comme tout geste « encaisser » (ADR 0058, décision 1) ; blanc et non jaune, pour ne pas se confondre avec un geste principal : le chauffeur n'a rien à faire tant que le passager paie, mais l'encaissement reste possible à tout moment (ADR 0061, point 6). Le délai d'attente est écrit « [paramètre à fixer] » tant que la valeur n'est pas décidée. Sans réseau : le bandeau « Hors réseau » se pose sur la carte, l'écran garde son état et une ligne noire à icône jaune dans la carte dit que la confirmation de Wave ne peut pas arriver. Course payée : pastille verte « Payée », carte verte « Course payée » avec le mode et le montant confirmé, l'écart avec le montant dû rappelé s'il y en a un, les deux compteurs du jour, puis « Je suis disponible » en 72 dp (« Revenir à la fermeture » quand l'encaissement a lieu pendant la fin de service). **Sans réseau (choix C, 9 décembre 2026, issue #562)** : l'encaissement en espèces ou la déclaration Wave (QR) est gardé sur le téléphone ; la pastille reste verte et dit « Payée · en file », mais l'écran ne dit pas « Course payée ». La carte reste verte avec sa coche, comme dans l'app livrée ; seuls le titre et le texte changent. Elle dit que l'action est en file, pas encore reçue par FIDJU : titre « Encaissement en file, pas encore reçu par FIDJU » (espèces) ou « Déclaration en file, pas encore reçue par FIDJU » (Wave, QR), puis le texte « Encaissement enregistré sur le téléphone. Il partira seul dès que possible. Gardez le téléphone allumé. » (espèces) ou « Déclaration enregistrée sur le téléphone. Elle partira seule dès que possible. Gardez le téléphone allumé. » (Wave, QR) ; le mode et le montant restent affichés, avec une espace insécable avant les deux-points. Cette formule est vraie avec ou sans réseau (elle ne dit plus « au retour du réseau », faux quand le service de connexion est en panne alors que le réseau marche) : proposée par la proposition 63 du `README.md`, à valider par le product owner (choix 1) ; l'app livrée garde son ancien texte tant que `mobile` ne l'a pas repris. Une course payée en deux parts, mise en file, reprend le texte de l'encaissement tant que rien n'est décidé. Le passage à une icône d'attente ou à une carte neutre à la place de la coche verte n'est pas décidé : il attend l'arbitrage du product owner (point 2 de l'issue #562). Le reste (compteurs, « Je suis disponible ») ne change pas.
- **Écart d'encaissement** (gabarit « formulaire », `c_encaisser` après « Le montant reçu est différent ») : trois lignes montant dû, reçu et écart (24 px à 800, l'écart en rouge `#B42318` sur rouge clair, 5,62), puis « Choisissez le motif de l'écart » et trois choix de 64 dp à case ronde, sur le modèle des cases de contrôle. « Confirmer 400 FCFA encaissés » reste inactif tant qu'aucun motif n'est choisi. La saisie du montant reçu n'est pas dessinée : l'écart de l'exemple est fixe (voir `README.md`, proposition 24).
- **Choix du mode de paiement d'une course hélée** (gabarit « course », `c_paiement` pour une course hélée, ADR 0081, issue #547) : pastille « Course terminée », titre de 24 px, montant dû en grand sur carte `#262626`, puis trois gestes à poids décroissant : « Encaisser 500 FCFA en espèces » (jaune, 96 dp), « Paiement par Wave » (blanc, 72 dp, pictogramme QR) et « Une partie par Wave, le reste en espèces » (contour blanc, 64 dp). Un seul bouton jaune.
- **Paiement par Wave, QR fixe du marchand** (gabarit « course », `c_wave_qr`) : carte blanche avec le pictogramme QR et le titre, le montant à payer par Wave (38 px, 800), une ligne qui dit de montrer l'autocollant du tricycle (pictogramme générique de 64 dp à contour noir : il montre où pointer, il n'est pas le QR), un encart jaune clair « Sur l'écran du passager, vérifiez » avec trois lignes à coche verte (montant, nom du marchand, paiement réussi à l'instant), puis le geste principal « Le passager a payé par Wave » (jaune, 96 dp, geste clé d'encaissement) et un bouton à contour de 64 dp (« Le passager paie en espèces » ; « Modifier la part Wave » pour une part). Le nom du marchand reste entre crochets « [à fournir] » tant que le compte n'existe pas. L'écran ne dit jamais « confirmé » : seule la déclaration du chauffeur fait passer la course à `PAYEE` (ADR 0081, décision 1).
- **Saisie de la part Wave** (gabarit « formulaire », `c_part_wave`) : le pavé du kilométrage (touches de 64 dp, affichage de 46 px avec l'unité « FCFA », cerclé de rouge en cas d'erreur), une ligne « Solde en espèces » (24 px, 800) calculée pendant la saisie, sur jaune clair quand elle est valide, « — » sinon, et le bouton principal « Valider la part Wave » (72 dp).
- **Solde en espèces et course payée à deux parts** (`c_encaisser`, `c_paye`) : l'écran d'encaissement dit « Solde dû en espèces » et rappelle en jaune « Déjà payé par Wave : 200 FCFA » ; « Course payée » liste une ligne par part (« Wave », « Espèces », 24 px, 800), un filet noir, puis « Total payé » (30 px). Le jaune sur `#262626` fait 9,12 (texte), le vert `#1B7A2E` des coches sur jaune clair `#FEF3CD` 4,88 (élément graphique, seuil 3).
- **Parts Wave déclarées au récapitulatif** (`c_recap`) : sous le bloc jaune de la remise, un encart gris clair `#F4F5F0` « Parts Wave déclarées » (montant 21 px, 800) et une ligne « Hors remise · 2 courses, dont 1 en deux parts » (gris `#5A5D55`, 6,12). L'encart n'apparaît que s'il y a une part déclarée.
- **Récapitulatif de fin de service** (gabarit « formulaire », `c_recap`) : lignes libellé à gauche, valeur à droite (horaire, kilométrage, courses dont hélées, payées en espèces, Wave, terminées non payées ; cette dernière ligne passe sur jaune clair quand elle n'est pas à zéro), puis un bloc jaune plein « Montant attendu de la remise » (36 px à 800, noir sur jaune) et une ligne qui rappelle que la remise est créée automatiquement, sans montant à saisir (ADR 0012). L'écran apparaît une fois la fermeture acceptée par le cœur : le chauffeur est alors déjà déconnecté (décision du product owner du 6 décembre 2026, issue #107, ADR 0010) et le récapitulatif reste affiché jusqu'à « Terminer ». Une ligne à coche dit « Vous êtes déconnecté du téléphone. Touchez « Terminer » pour revenir à la connexion. » ; « Terminer » est l'unique action, bouton principal jaune de 72 dp, qui ramène à l'écran de connexion. Il n'y a plus de « Fermer et me déconnecter » ni de « Revenir au service » ici : une fois la fermeture acceptée, il n'y a plus de service à reprendre. Le geste « retour » du système ne quitte pas le récapitulatif (comportement livré). « Revenir au service » reste sur les écrans où le service est encore ouvert : fermeture enregistrée sans réseau, fermeture refusée (`c_fin_wave`), actions en attente (`c_file`).
- **Fermeture refusée** (gabarit « formulaire », `c_fin_refusee`, `c_fin_wave`) : icône ronde jaune, titre centré, une phrase qui dit la cause, puis la ligne verte « Votre service reste ouvert. Vous restez connecté. » (le chauffeur ne doit jamais croire que son service est fermé). Course en cours : « Revenir à la course » en principal. Paiement Wave en attente : « Encaisser en espèces » en geste clé de 96 dp, « Revenir au service » en secondaire ; la ligne d'issue dit qu'on peut aussi attendre la fin du délai. Il n'y a pas de « Fermer quand même » : c'est le paiement refusé, abandonné ou le délai écoulé qui lève le refus (ADR 0061, point 6). Au renvoi d'une fermeture enregistrée sans réseau, le titre devient « Fermeture refusée au renvoi » et la phrase rappelle que la fermeture avait été enregistrée sans réseau ; rien n'est simulé.
- **Alerte du chauffeur, confirmation** (gabarit « formulaire », `c_alerte`, L1-SAF-01) : le bouton « Alerte » qui l'ouvre n'est offert qu'au statut `EN_COURSE` (course en cours et course hélée), pas en `ACCEPTEE` ni en `SUR_PLACE` (décision du 6 décembre 2026, PR #545). Icône ronde rouge clair, titre « Déclencher une alerte ? », une phrase et trois lignes de 48 dp qui disent ce que l'opérateur reçoit (la position, la course en cours, le chauffeur et le passager), puis « Envoyer l'alerte » en bouton Danger de 96 dp (rouge `#B42318`, texte blanc, 6,57 ; taille décidée le 6 décembre 2026) et « Annuler » en contour noir de 64 dp. Le bouton rouge est le seul geste de l'écran : l'alerte est un geste de sécurité, il prend la taille d'un geste clé. Sans réseau, partie livrée de l'app : le bandeau est court (« Hors réseau »), « Envoyer l'alerte » est inactif (gris, texte `#4A4D45`) et la raison est écrite juste au-dessus : « Pas de réseau : l'alerte ne peut pas partir pour le moment. Elle n'est pas gardée sur le téléphone. ». Partie 2, pas encore livrée : la file locale ; le bouton reste actif et une ligne dit que l'alerte sera mise en file et partira dès le retour du réseau. La confirmation est un écran plein et non un dialogue sur la course : rien ne se touche par erreur derrière elle.
- **Course annulée par le passager ou l'opérateur** (gabarit « course », `c_annulee_autre`, L1-RID-04, issue #654) : carte centrée sur le tricycle, sans l'épingle de prise en charge (la position du passager ne reste pas affichée) ; pastille grise « Annulée » (comme sur « Signaler un passager »), puis une carte blanche sans couleur d'état (`.paie-carte.annulee`) : icône à croix blanche sur disque noir de 48 dp, doublée du titre « Course annulée » (30 px, 800), la phrase qui dit qui a annulé (21 px, 700), un filet gris et le repère de prise en charge en texte (18 px, 600, noir `#141414`, 18,42), sans référence de course. Un seul geste, « Je suis disponible » (jaune, 72 dp), qui ramène à Disponible. L'écran ne se ferme pas à l'heure, mais une proposition ou une attribution reçue passe devant (option A de la proposition 60, tranchée le 16 décembre 2026). Sans rouge (réservé à l'alerte), sans compteurs, sans motif. Contraste le plus faible : 11,10 (noir sur jaune). Sans réseau, le bandeau de la carte dit « Hors réseau » seul (rien n'est à envoyer, choix 3 de la proposition 60) et le bouton reste actif : le geste est local.
- **Avis « à reprendre » sur « Disponible »** (signalement non envoyé, non confirmé ou refusé parce qu'une course a fermé l'écran ; `.chf-retour`, proposition 66, à valider) : carte d'avertissement jaune clair à filet jaune, en haut du panneau noir ; icône d'information, titre de 20 px à 800, phrase de 16 px, ligne de la course de 15 px à 700, le tout en noir `#141414` ; boutons à fond blanc et contour noir de 64 dp, l'un sous l'autre (`.btn-contour-noir`), jamais jaunes : « Course hélée » reste le geste principal. Reste jusqu'à un de ces boutons. Tant qu'il est là, le nom du chauffeur se replie, le bloc « Disponible » tient sur deux lignes et, à texte agrandi, les compteurs se replient. Sans rouge. Contraste le plus faible de l'écran : 5,43 (blanc sur vert).
- **Alerte envoyée, ou en attente** (gabarit « course », `c_alerte_envoyee`) : carte centrée sur le tricycle (halo), pastille rouge « Alerte envoyée » ; carte rouge clair « Alerte envoyée à l'opérateur » (il a reçu la position et la course, il peut appeler) ; « Revenir à la course » en contour blanc de 64 dp ; au retour à la course le bouton Alerte reste offert, une seconde alerte est possible (décision du 6 décembre 2026). Dans l'app livrée, l'écran n'a pas encore « Appeler l'opérateur ». Partie 2, pas encore livrée : « Appeler l'opérateur » en principal jaune de 72 dp, et, sans réseau, l'écran ne dit jamais « envoyée » : pastille rouge « Alerte en attente », carte jaune clair (avertissement) « Alerte en attente d'envoi » qui dit que l'opérateur n'a rien reçu et qu'il faut l'appeler sans attendre. L'appel sera alors l'action principale dans les deux états. Restent ouverts : l'expiration d'une alerte en file, ce que dit l'écran sans aucun signal, le retrait d'une alerte et l'accusé de prise en charge (README, propositions 28 et 30).
- **États d'exception** (gabarit « formulaire », une icône ronde jaune clair, un titre, une ou deux phrases) : `c_gps` « Position introuvable », « Localisation coupée » ou « Localisation non autorisée » (FIDJU ne voit plus le tricycle ; un seul bouton, « Réessayer la position », principal de 72 dp ; aucun bouton vers les réglages du système, le téléphone est en mode kiosque : la consigne est « Placez le téléphone à découvert, puis touchez « Réessayer la position ». » pour « introuvable » et « Prévenez le gestionnaire de flotte. » pour les deux autres ; choix A2, B1 et C1 du product owner titulaire, 9 décembre 2026). Une course proposée ou acceptée passe devant cet écran. Pendant le problème, le message de fin de proposition (carte grise à filet noir, comme le message de Disponible) et l'échec de lecture de la course proposée (carte jaune clair à filet jaune, message et « Actualiser » en contour noir de 64 dp, inactif avec sa raison écrite quand le cœur demande d'attendre) s'écrivent au-dessus du pictogramme (README, propositions 50 et 51) ; `c_session` « Votre session a expiré » (« Me reconnecter » en principal ; sans réseau, une ligne dit que la connexion demande le réseau) ; `c_desactive` « Ce téléphone est désactivé » (tricycle et téléphone nommés en deux lignes de 24 px, aucune action, jamais de bouton « Réessayer » : le téléphone ne réessaie pas en boucle). Quand aucun chauffeur n'est connecté (session expirée, téléphone désactivé), la partie haute noire porte le tricycle et sa plaque à la place du nom. Aucune de ces phrases n'annonce ce que devient le service ou une course : ce n'est pas décidé (README, questions ouvertes).
- **Actions en attente d'envoi** (gabarit « formulaire », `c_file`) : la file locale vue depuis le bandeau « Hors réseau ». Titre, une phrase, une ligne de 68 dp par action gardée (icône, libellé, heure, étiquette « En attente » en jaune clair cerclé de jaune), consigne « Gardez le téléphone allumé… », « Réessayer l'envoi » en principal de 72 dp, « Revenir au service » en contour de 64 dp. Réseau revenu : titre « Tout est envoyé », étiquettes vert clair « Envoyée », « Revenir au service » en principal. Aucune action ne se supprime depuis cet écran.
- **Choix d'un repère** (destination d'une course hélée) : lignes de 64 dp sur `#262626` cerclées de `#6F7268` (3,7 contre le noir, composant graphique lisible), icône et nom du repère ; « Plus tard » en contour blanc. Écran sans bouton jaune : la décision est le choix lui-même.
- **Bouton inactif avec sa raison** : un bouton principal inactif (fond `#E2E4DB`, texte `#4A4D45`, contour gris de 2 px) est toujours précédé, juste au-dessus, d'une ligne qui dit pourquoi et où on en est (icône et texte de 16,5 px à 600 : « Touchez les quatre points pour continuer (2 sur 4). »). Quand la condition est remplie, la ligne passe au vert avec une coche et le bouton devient jaune. Exemple : contrôle avant service (choix du product owner, ADR 0060).
- **Écran d'avertissement à deux actions** : quand une valeur est probablement fausse mais pas interdite (relevé élevé), un écran dédié reprend les valeurs à comparer (lignes de 24 px à 800, l'écart en jaune clair), une phrase qui n'invoque aucune règle chiffrée, puis deux actions : « Corriger » en principal jaune de 72 dp, « C'est bien ça » en secondaire à contour de 64 dp. Le principal est l'action la moins risquée ; la confirmation reste un geste volontaire.
- **Cases de contrôle** (contrôle avant service) : lignes de 64 dp, case de 32 dp à contour gris foncé ; cochée, la ligne passe en vert clair `#E6F2E8` cerclée de vert `#1B7A2E`, case verte à coche blanche.
- **Gabarit « recette »** (mise en service du téléphone de test, ADR 0087, proposition 61 ; APK de recette seulement, jamais dans l'app des chauffeurs) : gabarit « formulaire » avec une partie haute noire réduite à une ligne (plaque blanche portant le logo à gauche, pastille « Recette » à droite). Pastille : jaune `#F6C21C`, texte noir 15 px, 800, capitales, interlettrage 0,1 em, 40 dp de haut, coins ronds ; elle figure sur chaque écran de ce gabarit (noir sur jaune, 11,10 : 1). Sur l'écran de connexion de recette (celui des démarrages suivants), une bande jaune « Recette · téléphone de test » (14 px, 800, capitales) s'ajoute sous l'en-tête, et la porte « Identifiant et clé » en pied de feuille : porte **native, hors de la vue web (hors du bloc Keycloak), visible quel que soit l'état de la page et du réseau, en recette seulement** ; lien souligné, icône de cadenas, 48 dp au moins (ADR 0040, Conséquences : l'écran de la clé n'est pas montré à chaque démarrage). Corps : zone qui défile avec l'indice de défilement ci-dessus, actions fixées en bas (ligne de raison ou de condition de 15 px, 600, puis bouton principal de 72 dp). **Champ d'identifiant** : trois lignes, police à chasse fixe de 15,5 px, fond `#F4F5F0`, indication de saisie en `#5A5D55` ; la forme attendue reste écrite sous le champ (une indication placée dans le champ disparaîtrait à la frappe). **Refus de format** : contour noir de 3 px et message d'avertissement (section 5), sans rouge. **Cartes de la clé** : fond `#F4F5F0`, filet `#E2E4DB` de 1,5 px, coins de 16 px, libellé 14,5 px 700 précédé d'une icône (cadenas pour l'identifiant verrouillé, bouclier pour l'empreinte, note pour la clé publique). Identifiant : chasse fixe de 14 px, préfixe `fidju-tablette-` en gris `#5A5D55` (6,12 : 1 sur `#F4F5F0`), UUID en 800 noir. Empreinte : chasse fixe de 17 px, 800, deux groupes de huit caractères par ligne. Légendes et forme attendue : 14 px au moins, comme le reste de la charte. Clé publique : PEM en chasse fixe de **12 px**, sur fond blanc, **exception écrite au minimum de 14 px** : c'est un texte à copier, jamais à lire ; même valeur dans le CSS du prototype, bouton « Copier la clé publique » de 64 dp dans la carte. Contrastes de l'écran : 5,43 : 1 au plus bas (vert sur blanc, « Clé créée » en 22 px gras).
- **Messages d'état** : rouge clair pour un échec ou un blocage (texte `#B42318`, 5,62), noir à icône jaune pour l'absence de réseau, vert sur noir `#4CC26A` pour le succès sur la partie noire (8,10). Un bouton désactivé dit pourquoi, juste au-dessus de lui.
- **Contrastes vérifiés** sur l'écran de connexion, les écrans de service (23 états), les écrans de la course (19 états), les écrans d'encaissement et de fin de service (22 états), les écrans du paiement Wave par le QR fixe et du paiement en deux parts (20 états) et les écrans d'alerte et d'exception (14 états) : le plus faible, hors bouton désactivé, est vert `#1B7A2E` sur vert clair `#E6F2E8`, 4,71 (étiquette « Envoyée » de la file), puis blanc sur vert `#1B7A2E`, 5,43, par script (`docs/design/apercus/capturer-chauffeur.js`) : tous les textes visibles sont à 4,5 au moins, sauf le libellé du bouton désactivé (`#6A6D64` sur `#E2E4DB`, 4,10 ; élément désactivé, hors exigence de contraste de WCAG 2.1, texte gras de 21 px donc au-dessus du seuil de 3).
- **Champs et bouton « Afficher »** : en production, les deux champs sont vides à chaque affichage (jamais préremplis ni mémorisés) ; les valeurs du prototype sont fictives. Le bouton « Afficher » est gardé (décision du product owner du 12 novembre 2026, ADR 0059), avec les règles de l'avis de conformité : mot de passe masqué par défaut à chaque chargement ; retour automatique au masquage après 5 secondes au plus, à la sortie du champ et à l'envoi ; bascule faite par la page Keycloak elle-même, sans interface JavaScript de l'app ; bouton désactivé en « trop d'essais ». Exigences pour le thème Keycloak (#294) et la mission 9.
- **Rappel hors service** : « Hors service, le téléphone n’envoie pas sa position à FIDJU. » (ADR 0065, point 2, qui remplace le texte complet de l'ADR 0059 : pendant le pilote, aucune position n'est collectée hors service), en 14 px sur la partie noire. Le texte plus long de l'ADR 0059 ne revient qu'avec la collecte hors service, sur nouvelle décision.
- **Vocabulaire** : dans les textes affichés au chauffeur, on écrit « téléphone » (« le téléphone envoie une position espacée »). « Tablette » reste le nom technique de l'appareil dans le code, le contrat d'API, le royaume Keycloak, le back-office et les identifiants (`DEMO-TAB-02`). Libellé du premier champ de connexion : « Matricule ».
- **Décision du product owner** (12 novembre 2026, ADR 0058, issue #311) : les tailles de la section sont confirmées, 64, 72 et 96 dp, à revalider au soleil sur le Galaxy A07 pendant l'essai.
- **À éprouver sur l'appareil d'essai** (Galaxy A07, ADR 0056) : lisibilité au soleil, taille des zones tactiles avec des mains de chauffeur, saisie du matricule avec le clavier ouvert. 

## 5. Composants

### Boutons

| Variante | Rendu | Usage |
| --- | --- | --- |
| Principal | Fond jaune, texte noir 700 | Une seule action principale par écran : commander, accepter, encaisser, valider |
| Secondaire | Fond blanc, contour noir de 2 px | Annuler, refuser, choix alternatif |
| Sombre | Fond noir, texte blanc | Action neutre forte (appliquer un code, calculer un écart) |
| Danger | Fond rouge, texte blanc | Alerte de sécurité uniquement |
| Sur fond noir | Fond blanc ou contour blanc | Actions secondaires du panneau de la tablette |
| Lien | Texte souligné 600, zone tactile de 48 × 48 px minimum | Actions mineures (modifier, retirer, annuler la course) |
| Désactivé | Fond gris, texte gris foncé | Action impossible : toujours accompagnée d'un message qui dit pourquoi |

### Champs

Hauteur 56 px (téléphone), 64 px (tablette), 48 px (back-office). Icône à gauche, libellé au-dessus du champ, fond `#F4F5F0`, contour noir quand le champ est actif, contour rouge et message rouge en cas d'erreur. Les identifiants et mots de passe de la tablette ne sont jamais préremplis en production ; le prototype affiche des valeurs fictives.

### Cartes et encarts

- **Alerte avec suppression** (back-office, actions gardées sur un téléphone, proposition 68, à valider) : carte d'avertissement jaune clair ; ce qui est définitivement perdu est isolé dans un bloc blanc à contour noir de 2 px avec icône et titre, le badge de statut est noir à texte blanc, l'action « Accuser réception » noire suit le bloc. Sans rouge.
- **Offre** (téléphone) : fond jaune clair, contour jaune, icône du tricycle sur pavé jaune, « 3 places · Prix fixé avant le départ », montant à droite. Avec un code promo : prix barré, montant dû en gros.
- **Chauffeur** (téléphone, suivi) : avatar jaune à la seule initiale du prénom (ADR 0018), prénom, puis tricycle et plaque sur une ligne entière en dessous ; sur la ligne du prénom, à droite, la note moyenne au format « 4,8 ★ » (une décimale, virgule, étoile pleine jaune à contour noir placée après le chiffre, texte noir 700), libellé accessible « Note moyenne 4,8 sur 5 » ; sous 5 notes, badge jaune clair « Nouveau chauffeur » à la même place (ADR 0033). Si le prénom est long, la note ou le badge passe sous le prénom ; la ligne du tricycle ne se coupe pas sur un écran de 360 dp. L'étoile n'est jamais jaune sans contour sur fond clair (rapport 1,66).
- **Montant dû** : libellé, montant en très gros, détail prix et réduction en dessous.
- **Nouvelle course** (téléphone du chauffeur) : voir le gabarit « course » de la section 4 ; origine (app passager ou opérateur), barre de temps restant jaune, prise en charge et arrivée, montant dû et mode de paiement, Accepter au-dessus de Refuser.
- **Paiement** (téléphone du chauffeur) : carte blanche (en attente), rouge clair (refusé) ou vert clair (payé), titre de 21 px avec icône, montant de 38 px ; voir la section 4.
- **Récapitulatif** : liste à deux colonnes, libellé à gauche, valeur en gras à droite.

### Bandeaux d'état

| Bandeau | Rendu | Exemple |
| --- | --- | --- |
| Statut de course (téléphone) | Noir plein écran en haut, icône jaune, texte blanc 19 px | « Votre chauffeur arrive dans 4 min » |
| Hors ligne | Noir, icône jaune « hors réseau », texte blanc | « Hors connexion. Vos actions seront envoyées au retour du réseau. » |
| Succès | Vert plein ou vert clair | « Course payée, merci ! », « Remise validée » |
| Avertissement | Jaune clair, contour jaune | « 1 demande sans chauffeur » |
| Alerte de sécurité | Rouge plein, texte blanc, bouton blanc « Accuser réception » | Back-office, dès réception |

### Navigation

- **Téléphone** : barre basse de 84 px, quatre onglets Accueil, Mes courses, Paiement, Compte ; icône et libellé, onglet actif sur pastille jaune.
- **Tablette** : pas de navigation par onglets (mode kiosque) ; en-tête du panneau avec avatar, nom, tricycle ; pastille de statut ; bouton « Fermer mon service ».
- **Back-office** : menu latéral noir de 232 px (Flotte en direct, Courses, Chauffeurs et services, Caisse, Véhicules et tablettes, Tarifs et zones, Support), élément actif jaune, compteur en pastille (rouge si urgent). Les détails s'ouvrent dans un volet latéral de 460 px.

### Pastilles de statut (tablette)

| Statut affiché | Couleur | Statut de course |
| --- | --- | --- |
| Hors service, Fin de service | Gris foncé | aucun |
| Disponible | Vert, texte blanc | aucun |
| Vers le passager, Sur place, En course, En course · hélée | Jaune, texte noir | `ACCEPTEE`, `SUR_PLACE`, `EN_COURSE` |
| Course terminée | Blanc, texte noir | `TERMINEE` |
| Payée | Vert, texte blanc | `PAYEE` |
| Alerte envoyée | Rouge, texte blanc | alerte en cours |

Côté passager, les étapes Acceptée, Sur place et En course forment un indicateur à trois pastilles : vert coché (fait), jaune cerclé de noir (en cours), blanc (à venir).

### Autres composants

- **Bascule de langue FR · WO** : abandonnée (ADR 0057, français seul). Aucune bascule n'est affichée dans les apps ; le composant n'est pas à développer. Le prototype ne la montre plus (retirée de l'app passager le 5 décembre 2026).
- **Dialogue de confirmation** : voile noir à 55 %, carte blanche, icône dans un cercle, titre, conséquence en une phrase, action confirmée en couleur, « Annuler » en secondaire. Obligatoire avant une alerte. Sur le téléphone du chauffeur, la confirmation de l'alerte est un écran plein (section 4), pour la même raison : un seul geste, des boutons de 96 et 64 dp, rien à toucher par erreur derrière.
- **Message d'avertissement** (jaune clair, proposition 61) : fond `#FEF3CD`, filet jaune `#F6C21C` de 2 px, texte noir (16,59 : 1), icône d'alerte noire en triangle (aussi celle du rond de l'écran de connexion refusée), titre en 800 puis une à trois phrases. Il sert aux refus et aux avertissements qui ne sont pas une alerte de sécurité (format refusé, connexion refusée en recette) et remplace le message rouge clair de la section 8 quand le rouge doit rester réservé à l'alerte ; la carte d'échec de connexion de l'app livrée, en rouge clair, reste à aligner (proposition 61, point E).
- **Ligne de choix** (motif d'annulation du passager, proposition 59) : bouton pleine largeur de 56 dp au moins, rond à cocher de 24 dp (anneau gris `#5A5D55`, 6,71 : 1 sur blanc) puis libellé 600 de 16,5 px, coins de 16 px. La ligne choisie prend un contour noir de 2,5 px, un fond `#FFF8E1` et un point noir dans le rond : la sélection ne repose jamais sur la couleur seule. Verrouillée (envoi en cours, réponse non confirmée), la ligne choisie reste noire et les autres passent en gris `#5A5D55`. Prototype : `.motif`.
- **Suppression définitive** (compte passager, proposition 78, à valider) : bouton sombre avec l'icône corbeille, au-dessus ; « Annuler » secondaire, en bas, avec 16 px d'écart. Jamais en rouge. L'entrée « Supprimer mon compte » est une ligne à contour de 64 px avec corbeille, libellé et chevron.
- **Note par étoiles** (note de la course, proposition 62) : cinq boutons radio de 56 dp, 8 dp d'écart, nommés par le titre qui les précède ; chacun lit sa valeur (« 4 étoiles sur 5 »). Étoile pleine jaune `#F6C21C` à contour noir jusqu'à la note choisie, étoile vide à contour gris `#5A5D55` (6,71 : 1 sur blanc) ensuite ; la valeur est aussi écrite sous les étoiles (700, 16,5 px) : jamais la couleur seule. Verrouillées (non tactiles, mêmes couleurs) pendant l'envoi. Même étoile que la note du chauffeur, qui reste en lecture.
- **Message éphémère** : pastille noire, texte blanc, 2,5 s, au-dessus de la barre de navigation.
- **Pavé numérique** (tablette) : touches de 52 px minimum sur fond `#262626`, chiffres de 28 px, touche d'effacement.

### Partage du trajet (L1-RID-04, proposition 75, à valider)

- **Suivi** : « Partager mon trajet » reste entre « Appeler » et « Alerte », sur deux lignes à la taille de texte par défaut. À texte agrandi, les trois actions s'empilent, les trois étapes passent en lignes et le volet défile sous le bandeau.
- **App** : avant tout envoi, l'écran dit ce que verra le proche, que pendant la course la position du tricycle est celle du passager, et que toute personne qui reçoit le lien peut ouvrir la page. Champ du numéro précédé de « +221 » (à texte agrandi, l'indicatif passe au-dessus : aucun chiffre coupé). Ligne de raison au-dessus d'un bouton inactif. Rouge pour les échecs seulement ; sans réseau, trop de demandes et réponse perdue sont en gris.
- **Durées** : l'app dit avant l'envoi et après « Le lien est valable 2 heures au plus, et s’arrête 15 minutes après la fin de la course. » ; « Course terminée » ou « annulée » reste servie 15 minutes (décision du 28 décembre 2026).
- **Page du proche** : logo du client (sans slogan) et « Trajet partagé », carte de statut noire, carte du chauffeur, carte avec l'heure du relevé en toutes lettres (« Position relevée à 10:31 », jamais « en direct »), « Actualiser » de 56 px, lien « Confidentialité ». Une colonne sur téléphone ; à partir de 900 px, informations à gauche (440 px) et carte à droite. Aucune ressource tierce ni traceur ; attribution d'OpenStreetMap sur la carte.

## 6. Icônes

Trait de 2 px, grille de 24 px, extrémités arrondies, couleur héritée du texte. Toujours accompagnées d'un libellé visible (ou d'un libellé accessible pour l'avatar du compte). Pas d'emoji, pas de logo de marque tierce dans le prototype : Wave et Orange Money sont écrits en toutes lettres ; leurs logos officiels pourront être ajoutés selon leurs règles d'usage.

Jeu utilisé dans le prototype (`prototype/js/icones.js`) : recherche, repère, position, accueil, courses, portefeuille, compte, téléphone, partager, alerte, fermer, retour, suivant, validé, horloge, espèces, mobile, tricycle, hors réseau, réseau, étoile, SMS, carte, personnes, caisse, tablette, tarif, support, plus, déconnexion, compteur, calendrier, contrôle, bouclier, actualiser, info, navigation, drapeau, marché, gare, hôpital, maison, cadenas, file d'attente, rappel, note, cible, attente, langue, corbeille.

## 7. Carte

- Fond `#EEF0E6`, routes blanches bordées de gris, îlots bâtis légèrement plus foncés, fleuve et marigot en bleu-vert pâle.
- Zone de service : contour vert en pointillé, remplissage vert à 5 %.
- Tricycle : disque jaune cerclé de noir, avec son numéro (back-office) ou l'icône du tricycle (apps) ; pastille d'état en haut à droite (vert disponible, noir en course, rouge alerte, gris tablette silencieuse) ; marqueur grisé si la position est ancienne (hors ligne).
- Passager : point noir cerclé de blanc avec halo. Départ : épingle noire. Arrivée : épingle verte.
- Trajet : trait noir de 6 px ; approche du chauffeur en pointillé.
- Repères : étiquette blanche avec icône et nom.
- Le prototype utilise un plan schématique de Ziguinchor, non à l'échelle. Les apps utiliseront les tuiles OpenStreetMap (couverture vérifiée au lot 0, story L0-06), avec la même légende.

## 8. États

| État | Règle | Exemples dans le prototype |
| --- | --- | --- |
| Chargement | Anneau jaune animé, phrase qui dit ce qui se passe | Recherche d'un chauffeur, validation dans Wave, paiement Wave en attente, déconnexion |
| Attente longue | Icône dans un cercle jaune clair, explication, solution de repli | Aucun chauffeur : relais opérateur et bouton « Appeler FIDJU » |
| Vide | Icône verte, phrase courte et rassurante | « Aucune demande en attente », « Aucune alerte ouverte » |
| Erreur | Fond rouge clair, texte rouge, cause en clair, action possible ; jamais de code technique | Code promo invalide, identifiant ou mot de passe incorrect (sans dire lequel), kilométrage inférieur au dernier relevé, écart de caisse sans commentaire |
| Paiement refusé | Carte rouge clair, aucun débit, repli en espèces proposé aussitôt | Paiement Wave refusé (téléphone du passager et téléphone du chauffeur) |
| Hors ligne | Bandeau noir à icône jaune, ce qui est en file et combien, dernière donnée affichée avec son âge, actions impossibles désactivées avec leur raison | Suivi avec dernière position grisée, encaissement mis en file, fermeture de service en file, planning « reçu le 23/10 à 06:12 » |
| Succès | Vert, icône validé, récapitulatif de ce qui a été enregistré | Course payée, service fermé et remise créée, remise validée |
| Alerte | Rouge plein, confirmation préalable, consignes et appel en un geste | Alerte passager, alerte chauffeur, réception au back-office |

## 9. Ton et libellés

- Phrases courtes, au présent, qui disent quoi faire : « Payez 500 FCFA en espèces au chauffeur. »
- Vouvoiement dans l'app passager ; formulation directe sur la tablette (« Je suis arrivé », « Je suis disponible »).
- Typographie française (ADR 0051) : espace insécable U+00A0 devant « : ; ! ? », à l'intérieur des guillemets « » et entre un nombre et son unité de mesure, y compris en toutes lettres (« 10 minutes », « 5 jours », « 500 FCFA »). Pas d'espace insécable exigée entre un nombre et un nom compté (« 15 chiffres », « 3 courses »). Ne pas utiliser U+202F ni U+2011, non vérifiés dans la police Outfit embarquée.
- Les textes d'interface vivent dans le seul fichier de traduction `fr` (ADR 0057). Aucune bascule de langue. Une autre langue ne pourrait venir que par un nouveau fichier, sur nouvelle décision. Les textes wolof proposés pour le prototype sont archivés dans `docs/design/textes-wolof.md`, qui n'est plus tenu.

## 10. Points de la charte à valider

- Couleurs d'appui (gris, teintes claires, vert et rouge sur noir) ajoutées aux quatre couleurs de la marque.
- Logo FIDJU : point clos le 31 octobre 2026 (section 0). Logo fourni par le client le 30 octobre ; plaque blanche sur fond jaune ou noir et icône tirée de la lettre F validées par le product owner (#134, #81) ; le fichier vectoriel du créateur n'est plus demandé, remplacé par la vectorisation de l'équipe (#143).
- Échelle typographique, en particulier la taille minimale de 14 px sur la tablette.
- Liseré clair autour du bouton Alerte sur fond noir (contraste de l'élément graphique 2,80).
- Affichage des logos Wave et Orange Money.
