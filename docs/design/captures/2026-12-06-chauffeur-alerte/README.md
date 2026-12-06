# Captures : bouton Alerte et alerte du chauffeur (app Flutter)

L1-SAF-01 (issue #291), partie mobile chauffeur 1. Maquettes de référence : `docs/design/captures/2026-12-05-chauffeur-alertes-portrait/` (captures 01 à 03). ADR 0056 (téléphone en portrait), ADR 0057 (français seul), ADR 0058 (tailles). Golden tests de `mobile/chauffeur/test/features/alert/alert_captures_test.dart`, produits par `mobile/scripts/captures-tests.sh`, à 360 × 800 dp, police Outfit, logo FIDJU, données fictives, sans bandeau de débogage. Aucune bascule de langue.

| Fichier | Écran et état |
| --- | --- |
| `01-en-course-bouton-alerte.png` | « En course » : bouton rouge « Alerte », dernier bouton, sous « Terminer la course » |
| `02-confirmation.png` | Confirmation « Déclencher une alerte ? » : la course et « Vous et le passager » ; « Envoyer l'alerte » (96 dp), « Annuler » (64 dp) |
| `03-confirmation-sans-reseau.png` | Sans réseau : bandeau « Hors réseau », raison au-dessus du bouton, « Envoyer l'alerte » inactif (la mise en file est une partie suivante) |
| `04-envoi-en-cours.png` | Envoi en cours : bouton « Envoi de l'alerte… » inactif, « Annuler » inactif |
| `05-alerte-envoyee.png` | « Alerte envoyée », seulement après la réponse 201 du cœur ; sans « Appeler l'opérateur » (partie suivante) |
| `06-erreur-course-non-active.png` | 409 `RIDE_NOT_ACTIVE` : « Alerte non envoyée », pas de renvoi |
| `07-erreur-envoi-non-confirme.png` | Pas de réponse du cœur : « Envoi non confirmé », « Réessayer l'envoi » (même clé d'idempotence) |
| `08-confirmation-texte-130.png` | Confirmation, texte à 130 % |
| `09-alerte-envoyee-texte-130.png` | « Alerte envoyée », texte à 130 % |
| `10-en-course-texte-130.png` | « En course » avec « Alerte », texte à 130 % |
| `11-confirmation-course-helee.png` | Confirmation ouverte depuis la course hélée : « Vous » seul, aucun passager identifié dans FIDJU |

## Tailles tactiles

96 dp pour « Envoyer l'alerte » ; 72 dp pour « Réessayer l'envoi » ; 64 dp pour « Alerte », « Annuler » et « Revenir à la course ». Les lignes « ce que l'opérateur reçoit » font 48 dp au moins. Contrôlées par les tests de widgets (zone visible sans défiler à 360 × 800, y compris à 130 %).

## Contrastes (WCAG 2.1)

| Texte | Fond | Rapport |
| --- | --- | --- |
| Blanc | Rouge `#B42318` | 6,57 |
| Noir | Rouge clair `#FCE9E7` | 15,75 |

Le rouge ne sert jamais seul : chaque état porte un libellé.

## Différences avec les maquettes du 5 décembre

- Le bandeau nom du chauffeur et tricycle (« Modou DÉMO · Tricycle 02 ») n'apparaît pas : le rendu de test n'a pas d'en-tête de session et l'écran course ne connaît pas ces données ; aucun texte de remplacement n'est inventé.
- Pas de carte (elle n'existe pas encore dans l'app) ni de « Appeler l'opérateur » (le numéro n'est pas fourni à l'app).
- Sans réseau : pas d'écran « Alerte en attente d'envoi » ; l'envoi est inactif et l'écran le dit.
- La confirmation ne cite pas la position : l'app n'en transmet pas.
