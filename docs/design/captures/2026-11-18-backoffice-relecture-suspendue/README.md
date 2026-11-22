# Captures de la relecture automatique suspendue après un refus 401 ou 403

Issue #337, branche `lot1/backoffice-relecture-suspendue`. Sur « Courses » et « Demandes sans chauffeur », après un refus 401 ou 403, la pastille du mode devient « Relecture automatique suspendue », accompagnée de « La liste n'est plus relue automatiquement tant que l'accès à cette page est refusé. » ; sur « Demandes sans chauffeur », l'introduction ne mentionne plus la relecture toutes les 30 secondes. Captures à 1280 × 800 (facteur 2), dans la mise en page réelle.

| Fichier | État |
| --- | --- |
| `courses-relecture-suspendue-403-1280x800.png` | Courses, refus 403, sans bouton |
| `courses-relecture-suspendue-401-1280x800.png` | Courses, refus 401, bouton « Se reconnecter » |
| `demandes-sans-chauffeur-relecture-suspendue-403-1280x800.png` | Demandes sans chauffeur, refus 403 |
| `demandes-sans-chauffeur-relecture-suspendue-401-1280x800.png` | Demandes sans chauffeur, refus 401 |

## Contraste

Pastille : texte `#6E5200` sur jaune clair `#FEF3CD`, rapport 6,59 (AA), contour jaune `#F6C21C`.

## Méthode

Build réel du back-office servi en local, session simulée (rôle `OPERATOR`, « Awa Démo ») et API simulée par interception réseau. Données fictives. Ces substitutions ne sont pas versionnées. Le volet de détail fermé par un refus n'est pas capturé : l'écran obtenu est celui de « Courses » ci-dessus.
