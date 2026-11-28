# Captures du contrôle d'accès des volets « Nouvelle course », « Annuler » et « Attribuer »

Issue #337 (suite de #338 et #343), branche `lot1/backoffice-controle-volets-refus`. Volet ouvert, un refus 401 ou 403 (contrôle d'accès toutes les 30 s, envoi ou requête du volet) ferme le volet, efface la liste et les données du client, et affiche l'état de refus de la page : « Se reconnecter » (401) ou « Retour à l'accueil » (403). Captures à 1280 × 800 (facteur 2), dans la mise en page réelle.

L'état après refus est le même pour les trois volets : il ne dépend que de la page (Courses ou Demandes sans chauffeur) et du code du refus. Il n'est donc capturé qu'une fois par page et par code ; ce sont les captures « avant refus » qui montrent, volet par volet, ce que le refus fait disparaître.

| Fichier | État |
| --- | --- |
| `01-courses-nouvelle-course-avant-refus.png` | Courses, volet « Nouvelle course » ouvert, champs fictifs saisis (client « Client Démo », numéro fictif), avant le refus |
| `02-courses-refus-403.png` | Courses après un refus 403, quel que soit le volet ouvert (« Nouvelle course » ou « Annuler ») : plus de volet, plus de liste, « Retour à l'accueil » |
| `03-courses-annuler-avant-refus.png` | Courses, volet « Annuler la course » ouvert, motif fictif saisi, avant le refus |
| `04-demandes-attribuer-avant-refus.png` | Demandes sans chauffeur, volet « Attribuer » ouvert (nom et numéro du client affichés), avant le refus |
| `05-demandes-attribuer-refus-403.png` | Demandes sans chauffeur après un refus 403, quel que soit le volet (« Attribuer » ou « Annuler ») : plus de client, plus de liste |
| `06-demandes-refus-401.png` | Demandes sans chauffeur après un refus 401, bouton « Se reconnecter » |

## Méthode

Build de développement du back-office servi en local, session simulée (rôle `OPERATOR`, « Awa Démo ») et API simulée par interception réseau, minuteur avancé de 31 s. Données fictives (« DEMO-ZG-01 », client « Démo »). Ces substitutions ne sont pas versionnées.
