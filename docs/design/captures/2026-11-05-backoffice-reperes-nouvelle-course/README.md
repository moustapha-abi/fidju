# Captures des repères dans « Nouvelle course »

Story L1-RID-02, partie 4b (issue #117), branche `lot1/backoffice-reperes-nouvelle-course`. Sous le libellé du départ et de la destination, « Choisir … parmi les repères » ouvre une recherche et la liste des repères locaux (`listLandmarks`). Captures de l'écran réel, page entière (menu latéral, logo, volet de 460 px), à 1280 × 800 (largeur minimale du back-office) et 1440 × 900, rendues en densité 2.

| Fichier | État |
| --- | --- |
| `01-liste-des-reperes-ouverte-*.png` | Liste du départ ouverte, focus sur « Rechercher un repère », bouton devenu « Fermer la liste des repères » : « 60 repères proposés », repères triés par nom avec leur quartier, liste qui défile dans sa propre zone, attribution « Repères : © les contributeurs d'OpenStreetMap » sous la liste |
| `02-recherche-filtree-*.png` | Recherche « marche » (sans accent) : « 8 repères correspondent à « marche » », seuls les marchés restent ; pas de croix d'effacement native dans le champ |
| `03-reperes-choisis-places-sur-la-carte-*.png` | « Marché Saint-Maur » choisi pour le départ, « Gare routière de Ziguinchor » pour la destination (recherche « gare routiere ») : libellés remplis, « Placé sur la carte au repère « … » » sous chaque lieu, repères D et A cadrés ensemble sur la carte (marge de 64 px, sans zoom supplémentaire), focus revenu au bouton de la destination |
| `04-erreur-de-chargement-*.png` | Réponse 500 simulée : message de l'écran (aucun texte du serveur), référence pour le support, « Réessayer », attribution toujours présente ; la saisie sur la carte reste possible |

## Méthode

- Back-office construit en local (`ng build --configuration development`) avec une session simulée (rôle `OPERATOR`, nom « Opératrice Démo ») à la place de Keycloak, le temps des captures. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chrome) : liste des courses vide ; `listLandmarks` sert, en une page, les 60 repères publics de `docs/cartographie/reperes-initiaux.csv` (© les contributeurs d'OpenStreetMap, ODbL) avec des identifiants fictifs ; capture 04 : réponse 500 avec une référence de trace fictive.
- Données fictives : numéro du client +221 77 000 00 00.
- Fond de carte : les tuiles de Ziguinchor ne sont pas servies sur le poste de capture. La carte s'affiche sans les rues et l'écran montre son vrai message « Le fond de carte de Ziguinchor n'a pas pu être chargé » (capture 03), comme dans les captures de la partie 3. Ce n'est pas l'aspect définitif de la carte.
- Contrôle aux deux largeurs : aucun défilement horizontal de la page.
- Console du navigateur : seulement les 404 du fond de carte absent et la 500 simulée de la capture 04.
- PNG sans métadonnées.
