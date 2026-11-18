# Captures du contrôle d'accès du volet de détail de « Non payées »

Issue #337 (suites de #335), branche `lot1/backoffice-non-payees-controle-acces`. Sur « Courses » › « Non payées », tant que le volet de détail est ouvert, un contrôle d'accès relit la course du volet toutes les 30 secondes. Sur un refus 401 ou 403, le volet est fermé, la liste et les données qu'elle porte sont effacées, et l'état d'erreur de la page s'affiche. Captures à 1280 × 800 (facteur 2), dans la mise en page réelle.

| Fichier | État |
| --- | --- |
| `non-payees-volet-ouvert-1280x800.png` | « Non payées », volet de détail ouvert |
| `non-payees-refus-403-1280x800.png` | Même page après un refus 403 du contrôle : volet fermé, liste effacée, message de refus, sans bouton |

## Méthode

Build réel du back-office servi en local, session simulée (rôle `OPERATOR`, « Awa Démo ») et API simulée par interception réseau (la seconde capture refuse la relecture de la course du volet par un 403). Données fictives (« DEMO »). Le minuteur de 30 secondes est accéléré pour la capture. Ces substitutions ne sont pas versionnées. Aucune métadonnée EXIF.
