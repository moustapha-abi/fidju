# Captures du contrôle d'accès des volets « Nouvelle course », « Annuler » et « Attribuer »

Issue #337 (suite de #338 et #343), branche `lot1/backoffice-controle-volets-refus`. Volet ouvert, un refus 401 ou 403 (contrôle d'accès toutes les 30 s, envoi ou requête du volet) ferme le volet et efface la liste et les données du client ; l'état de refus de la page s'affiche, avec « Retour à l'accueil » (403) ou « Se reconnecter » (401). Captures à 1280 × 800 (facteur 2), dans la mise en page réelle.

| Fichier | État |
| --- | --- |
| `01-courses-nouvelle-course-refus-403.png` | Courses, volet « Nouvelle course » ouvert puis refus 403 |
| `02-courses-annuler-refus-403.png` | Courses, volet « Annuler la course » ouvert puis refus 403 |
| `03-demandes-attribuer-avant-refus.png` | Demandes sans chauffeur, volet « Attribuer » ouvert (nom et numéro du client affichés), avant le refus |
| `04-demandes-attribuer-refus-403.png` | Même volet après un refus 403 : plus de client, plus de liste |
| `05-demandes-attribuer-refus-401.png` | Même volet après un refus 401, bouton « Se reconnecter » |
| `06-demandes-annuler-refus-403.png` | Demandes sans chauffeur, volet « Annuler la course » puis refus 403 |

## Méthode

Build de développement du back-office servi en local, session simulée (rôle `OPERATOR`, « Awa Démo ») et API simulée par interception réseau, minuteur avancé de 31 s. Données fictives (« DEMO-ZG-01 », client « Démo »). Ces substitutions ne sont pas versionnées.
