# Captures : alerte du chauffeur et états d'exception en portrait

Issue #301 (cinquième et dernière pull request), ADR 0056 (téléphone en portrait), ADR 0057 (français seul), ADR 0058 (tailles 64 / 72 / 96 dp, mot « téléphone »), ADR 0065 (rappel « Hors service »), ADR 0021 (session), ADR 0040 (téléphone désactivé), L1-SAF-01 (bouton d'alerte). Captures des écrans `c_alerte`, `c_alerte_envoyee`, `c_gps`, `c_session`, `c_desactive`, `c_file` et `c_connexion` (rappel hors service) du prototype, à 360 × 800 dp, densité 2 (720 × 1600 px), Chromium en français, police Outfit du site, logo vectoriel FIDJU. Données fictives (chauffeur « Modou DÉMO », tricycle 02 ou 03, courses `C-DEMO-…`, téléphone `DEMO-TAB-02`). Aucune bascule de langue.

| Fichier | Écran et état |
| --- | --- |
| `01-alerte-confirmation-fr.png` | Confirmation de l'alerte : ce que l'opérateur reçoit (position, course, chauffeur et passager) ; « Envoyer l'alerte » (rouge, 96 dp), « Annuler » (64 dp) |
| `02-alerte-confirmation-sans-reseau-fr.png` | Idem sans réseau : l'alerte sera mise en file et partira au retour du réseau, dit au-dessus du bouton |
| `03-alerte-envoyee-fr.png` | Alerte envoyée : pastille rouge, carte rouge clair, « Appeler l'opérateur » (jaune, 72 dp), « Revenir à la course » (64 dp) |
| `04-alerte-en-attente-sans-reseau-fr.png` | Sans réseau : « Alerte en attente d'envoi », carte jaune clair, l'opérateur n'a rien reçu, appel immédiat en action principale |
| `05-position-introuvable-fr.png` | Position introuvable : FIDJU ne voit plus le tricycle ; « Réessayer la position » (jaune, 72 dp) |
| `06-position-introuvable-sans-reseau-fr.png` | Idem avec le bandeau « Hors réseau » (la position ne dépend pas du réseau) |
| `07-localisation-coupee-fr.png` | Localisation coupée : « Ouvrir les réglages de position » (72 dp), « Réessayer la position » (64 dp) |
| `08-localisation-coupee-sans-reseau-fr.png` | Idem sans réseau |
| `09-session-expiree-fr.png` | Session expirée : « Me reconnecter » (72 dp) ; le sort du service n'est pas affirmé (question ouverte 32 du README) |
| `10-session-expiree-sans-reseau-fr.png` | Idem sans réseau : une ligne dit que la connexion demande le réseau |
| `11-telephone-desactive-fr.png` | Téléphone désactivé (révocation, ADR 0040) : tricycle et téléphone nommés, aucune action, pas de « Réessayer » |
| `12-actions-en-attente-sans-reseau-fr.png` | File locale : deux actions gardées sur le téléphone, étiquettes « En attente » ; « Réessayer l'envoi » (72 dp), « Revenir au service » (64 dp) |
| `13-actions-en-attente-reseau-revenu-fr.png` | File locale, réseau revenu : « Tout est envoyé », étiquettes « Envoyée » ; « Revenir au service » (72 dp) |
| `14-hors-service-rappel-adr-0065-fr.png` | Connexion du téléphone hors service (tricycle 03) avec le rappel de l'ADR 0065 : « Hors service, le téléphone n’envoie pas sa position à FIDJU. » |

La page de changement du mot de passe initial n'est pas redessinée : elle est servie par Keycloak, thème FIDJU de l'issue #294 (pull request #484, ouverte à la date de cette pull request ; `login-update-password.ftl` et captures `04-mot-de-passe-initial-fr.png` et `05-mot-de-passe-initial-erreur-fr.png` du dossier `captures/2026-11-30-keycloak-connexion-chauffeur`). À relire par l'agent `design` à sa fusion.

Pas de capture « téléphone désactivé sans réseau » : l'écran ne dépend pas du réseau ; le téléphone n'apprend la révocation que par un refus du serveur.

## Ce qui change par rapport à la tablette en paysage

- **Alerte** : la confirmation n'est plus un dialogue posé sur la course en paysage mais un écran plein en gabarit « formulaire » ; un seul geste, « Envoyer l'alerte », en bouton Danger de 96 dp (proposition : geste de sécurité, question ouverte 29). Elle dit maintenant ce que l'opérateur reçoit.
- **Alerte envoyée** : « Appeler l'opérateur » passe en action principale jaune de 72 dp (blanc auparavant) ; « Il vous appelle » devient « il peut vous appeler », qui ne promet pas plus que L1-SAF-01. Sans réseau, la pastille et la carte disent « en attente » et non « envoyée ».
- **Ajoutés** : position introuvable, localisation coupée, session expirée, téléphone désactivé, file locale (en attente et réseau revenu).
- **Retirés du prototype** : la bascule FR · WO et les textes wolof (ADR 0057), l'app chauffeur en tablette paysage, la mention « Bascule FR · WO » de la page d'accueil.
- **Rappel « Hors service »** : texte de l'ADR 0065 (point 2) à la place de celui de l'ADR 0059 ; les captures 01 à 06 du dossier `2026-11-12-chauffeur-connexion-portrait` sont refaites avec ce texte.
- **Vocabulaire** : « téléphone » partout dans les textes du chauffeur ; apostrophes courbes (’) et espaces insécables dans les textes ajoutés.

## Tailles et contrastes

Zones tactiles contrôlées par le script (aucune en dessous) : 96 dp pour « Envoyer l'alerte » (largeur 328) ; 72 dp pour « Appeler l'opérateur », « Réessayer la position », « Ouvrir les réglages de position », « Me reconnecter », « Réessayer l'envoi », « Revenir au service » (écran réseau revenu) ; 64 dp pour « Annuler », « Revenir à la course », « Réessayer la position » (secondaire), « Revenir au service » (secondaire) ; 8 dp au moins entre deux boutons. Le bouton principal est visible sans défiler dans tous les états (bas du bouton à 712 ou 784 dp sur 800).

Contrastes WCAG 2.1 calculés sur chaque texte visible (rapport, couleur du texte sur couleur du fond). Seuil 4,5 pour un texte courant, 3 à partir de 24 px ou 18,66 px en gras :

| Texte | Fond | Rapport | Où |
| --- | --- | --- | --- |
| Vert `#1B7A2E` | Vert clair `#E6F2E8` | 4,71 | Étiquette « Envoyée » (13) |
| Gris `#5A5D55` | Gris très clair `#F4F5F0` | 6,12 | Heure des actions en attente (12, 13) |
| Gris `#5A5D55` | Blanc | 6,71 | Phrase d'aide sous le titre |
| Blanc | Rouge `#B42318` | 6,57 | « Envoyer l'alerte » (01, 02), pastille « Alerte envoyée » (03, 04) |
| Gris `#B9BCB3` | Noir `#262626` | 7,86 | Texte secondaire sur bloc sombre |
| Noir `#141414` | Jaune `#F6C21C` | 11,10 | Boutons principaux |
| Noir | Rouge clair `#FCE9E7` | 15,75 | Carte « Alerte envoyée » (03) |
| Noir | Jaune clair `#FEF3CD` | 16,59 | Carte « Alerte en attente » (04), étiquette « En attente » (12) |
| Noir | Gris très clair `#F4F5F0` | 16,81 | Lignes « Ce que l'opérateur reçoit » (01, 02), actions en attente (12, 13) |
| Blanc | Noir `#141414` | 18,42 | Pastilles, texte du panneau noir |

Le plus faible est 4,71 (vert sur vert clair) ; le plus faible de tous les écrans chauffeur, hors bouton désactivé (connexion « trop d'essais »), reste 4,71. Les rouges et verts ne servent jamais seuls : chaque état porte un libellé.

## Méthode

`node docs/design/apercus/capturer-chauffeur.js <dossier> --lot=alertes` : le script joue chaque état et contrôle, pour chacun, le cadre de 360 × 800, l'absence de débordement, l'absence de zone qui défile, les zones tactiles, l'espace entre boutons et le contraste de chaque texte. Résultat : 14 captures, aucune erreur ; contrôle aussi passé avec la police de repli du poste (`--sans-outfit`, plus large qu'Outfit) et sur les 85 états des cinq lots (aucune régression). `FIDJU_DETAIL=1` liste tous les couples texte et fond. Les 182 états du prototype (91 étapes, avec et sans réseau) s'ouvrent sans erreur ni avertissement dans la console, et aucun n'est en paysage.

## À éprouver sur l'appareil d'essai

Lisibilité du bouton rouge « Envoyer l'alerte » et de la carte jaune clair au soleil ; taille du bouton de 96 dp en roulant ; lisibilité de l'étiquette « Envoyée » (4,71, la plus faible) ; ce que le mode kiosque permet pour « Ouvrir les réglages de position » (question ouverte 31).
