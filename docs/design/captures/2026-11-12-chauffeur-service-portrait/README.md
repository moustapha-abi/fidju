# Captures : prise de service et disponibilité du chauffeur en portrait

Issue #301 (deuxième pull request), ADR 0056 (téléphone en portrait), ADR 0057 (français seul), ADR 0058 (tailles 64 / 72 / 96 dp, mot « téléphone »). Captures des écrans `c_planning`, `c_controle`, `c_km_debut`, `c_hors_planning`, `c_dispo`, `c_km_fin` et `c_ferme` du prototype, à 360 × 800 dp, densité 2 (720 × 1600 px), Chromium en français, police Outfit du site. Données fictives (chauffeur « Modou DÉMO », plaque DEMO-ZG-02, remise REM-DEMO-0042). Aucune bascule de langue.

| Fichier | Écran et état |
| --- | --- |
| `01-planning-nominal-fr.png` | Planning : aujourd'hui en jaune, « Prendre mon service » |
| `02-planning-sans-reseau-fr.png` | Planning sans réseau : bandeau, date de la dernière version reçue |
| `03-controle-nominal-fr.png` | Contrôle avant service : quatre points à toucher |
| `04-controle-deux-points-coches-fr.png` | Contrôle : deux points cochés |
| `05-controle-sans-reseau-fr.png` | Contrôle sans réseau |
| `06-km-debut-nominal-fr.png` | Kilométrage de début : relevé saisi, pavé numérique |
| `07-km-debut-erreur-inferieur-fr.png` | Erreur : relevé inférieur au dernier (12 400 pour 12 480), avec l'issue « Si le compteur est juste, prévenez le gestionnaire » |
| `08-km-debut-erreur-vide-fr.png` | Erreur : validation sans chiffre |
| `09-km-debut-sans-reseau-erreur-fr.png` | Sans réseau, avec l'erreur : le cas le plus chargé, tout tient |
| `10-km-debut-saisie-en-cours-fr.png` | Saisie en cours (12 512) |
| `11-hors-planning-nominal-fr.png` | Prise de service hors planning |
| `12-hors-planning-sans-reseau-fr.png` | Hors planning sans réseau |
| `13-disponible-nominal-fr.png` | Disponible, service ouvert (aucune course) |
| `14-disponible-avec-courses-du-jour-fr.png` | Disponible avec 4 courses et 1 900 FCFA à remettre (parcours 3) |
| `15-disponible-sans-reseau-fr.png` | Disponible sans réseau : l'état dit qu'aucune course n'arrive |
| `16-km-fin-nominal-fr.png` | Kilométrage de fin |
| `17-km-fin-erreur-inferieur-fr.png` | Erreur : fin de service inférieure au dernier relevé |
| `18-service-ferme-fr.png` | Service fermé (en ligne : fermeture acceptée par le serveur, qui a créé la remise et déconnecte le chauffeur, ADR 0012 et 0014) |
| `19-service-ferme-sans-reseau-fr.png` | Fermeture enregistrée sans réseau : le téléphone n'annonce ni service fermé, ni numéro de remise, ni déconnexion ; le service reste ouvert, le montant est indicatif, « Gardez le téléphone allumé et restez à portée du réseau » (avis de conformité, condition C1) |

## Ce qui change par rapport à la tablette en paysage

- Un geste principal par écran, en jaune, collé en bas : « Prendre mon service », « Tout est en ordre », « Valider le kilométrage », « Ouvrir quand même », « Terminer » (72 dp) ; « Course hélée » en 96 dp sur l'écran Disponible. Les actions secondaires (« Ce n'est pas moi », « Signaler un problème », « Annuler », « Fermer mon service ») sont des boutons blancs à contour de 64 dp.
- Écran Disponible : carte en haut, état « Disponible » en grand bloc vert, compteurs, « Course hélée », « Fermer mon service » en bas du panneau (il était en haut du panneau paysage).
- Libellés raccourcis pour tenir sur 328 dp : « Prendre mon service » (au lieu de « Commencer la prise de service »), « Tout est en ordre » (au lieu de « Tout est en ordre, continuer »), « Contrôle avant service », « Inférieur au dernier relevé (12 480 km). Vérifiez le compteur. ». Mot « téléphone » partout (« Téléphone fixé et alimenté »).
- Les écrans de service n'affichent plus la carte, sauf « Disponible » : elle n'aide pas le geste à ce moment.
- Sans réseau, l'écran « Disponible » ne promet plus de course : le bloc d'état le dit.
- Sans réseau, « Service fermé » ne ment plus : la fermeture est seulement enregistrée sur le téléphone et mise en file (le serveur seul accepte la fermeture, crée la remise et autorise la déconnexion). Le bouton devient « Réessayer l'envoi » ; il n'y a plus de « Terminer » qui déconnecterait.

## Écrans laissés en paysage (lots suivants de l'issue #301)

Course proposée, refusée, vers le passager, sur place, en course, course hélée et sa destination, paiement, encaissement, course payée, alerte (et alerte envoyée), récapitulatif, fermeture refusée, fermeture avec paiement Wave en attente. Le prototype les enchaîne encore : le cadre passe du portrait au paysage quand le parcours entre dans la course.

## Méthode

`node docs/design/apercus/capturer-chauffeur.js <dossier> --lot=service` : le script joue chaque état et contrôle, pour chacun : cadre de 360 × 800, aucun élément hors du cadre, aucune zone qui défile (le bouton principal est visible sans défiler dans tous les états), zones tactiles (48 dp au moins, 64 dp pour touches, cases et boutons secondaires, 72 dp pour le bouton principal, 96 dp pour « Course hélée »), 8 dp au moins entre deux boutons, contraste WCAG AA de chaque texte. Résultat : 19 captures, aucune erreur ; contraste le plus faible 5,43 (blanc sur vert `#1B7A2E`). Contrôle aussi passé avec la police de repli du poste (`--sans-outfit`), plus large qu'Outfit. Les 150 états du prototype (tous les parcours, avec et sans réseau) s'ouvrent sans erreur dans la console.

## À éprouver sur l'appareil d'essai

Lisibilité au soleil du bloc vert « Disponible » et du pavé numérique, taille des touches avec des mains de chauffeur (ADR 0058), lisibilité de la carte à 320 dp de haut.
