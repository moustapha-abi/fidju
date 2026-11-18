# Captures de la relecture automatique refusée en 401 ou 403

Issue #175, branche `lot1/backoffice-relecture-401-403`. Sur « Courses » et « Demandes sans chauffeur », une relecture automatique (30 s) qui reçoit 401 ou 403 efface la liste et affiche l'erreur d'une lecture manuelle ; le minuteur cesse de relire. Captures à 1280 × 800 (facteur 2), dans la mise en page réelle.

| Fichier | État |
| --- | --- |
| `courses-refus-403-1280x800.png` | Courses, refus 403 : « Votre compte n'a pas le droit… », sans bouton |
| `courses-refus-401-1280x800.png` | Courses, refus 401 : « Votre session n'est plus valide… » et bouton « Se reconnecter » |
| `demandes-sans-chauffeur-refus-403-1280x800.png` | Demandes sans chauffeur, refus 403 |

## Méthode

Build réel du back-office servi en local, session simulée (rôle `OPERATOR`, « Awa Démo ») par interception réseau, API simulée : première lecture réussie, relecture suivante refusée. Données fictives (« DEMO »). Ces substitutions ne sont pas versionnées.
