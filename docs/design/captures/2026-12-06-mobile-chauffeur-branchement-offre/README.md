# Captures : course proposée reliée à l'écran Disponible (app chauffeur)

Issue #358 (L1-DSP-01, partie mobile chauffeur 2 : branchement de « Course proposée » à l'écran Disponible, par rattrapage, sans WebSocket), ADR 0056 (téléphone en portrait), ADR 0057 (français seul). Captures des golden tests `mobile/chauffeur/test/features/offer/offer_host_captures_test.dart`, à 360 × 800 dp, densité 1, police Outfit, données fictives (Boucotte vers le marché Saint-Maur), à 100 % et à 200 % de texte (suffixe `-texte-200`). Elles sont produites par l'action `captures-tests` du workflow `mobile-outillage.yml`, lancée sur la branche : l'action ajoute les PNG à ce dossier. La barre de temps restant est figée à mi-délai (15 s sur 30 s des données fictives).

Décisions du product owner titulaire du 6 décembre 2026 appliquées : montant dû et paiement empilés dès 1 000 FCFA ; fin de proposition (refusée, délai écoulé, plus disponible) en message seul sur l'écran Disponible, retour automatique, sans bouton « Retour ».

| Fichier | Écran et état |
| --- | --- |
| `01-disponible.png`, `01-disponible-texte-200.png` | Disponible, aucune proposition en attente (`204`) : écran inchangé |
| `02-offre-depuis-disponible.png`, `02-offre-depuis-disponible-texte-200.png` | Proposition trouvée à l'affichage de Disponible : l'écran « Course proposée » le remplace |
| `03-fin-course-refusee.png`, `03-fin-course-refusee-texte-200.png` | Après « Refuser » : Disponible avec le seul message « Course refusée. », sans bouton |
| `04-fin-delai-ecoule.png`, `04-fin-delai-ecoule-texte-200.png` | Délai de réponse écoulé : Disponible avec le seul message « Délai écoulé. » |
| `05-fin-plus-disponible.png`, `05-fin-plus-disponible-texte-200.png` | Proposition déjà traitée ou retirée : Disponible avec le seul message « Cette course n'est plus disponible. » |

À 200 % de texte, la zone centrale défile (indice de suite au pied) : les captures `03` à `07` ont une variante `-texte-200-defile.png`, écran défilé jusqu'à « Actualiser » (06, 07) ou jusqu'au bloc vert « Disponible » (03 à 05).

Le message reste affiché la durée de la constante `offerNoticeDuration` (`mobile/chauffeur/lib/features/offer/offer_host.dart`), puis l'écran revient seul à Disponible. Valeur : 8 secondes, décision du product owner titulaire du 6 décembre 2026 (PR #560), sur recommandation de l'agent `design`.

Les captures 05 (refusée), 06 (délai écoulé) et 07 (déjà traitée) de `2026-12-06-chauffeur-course-proposee/` montraient un message avec un bouton « Retour » sur l'écran de la course proposée : cet écran n'existe plus, elles sont remplacées par les captures 03 à 05 de ce dossier.
