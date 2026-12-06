# Captures : course proposée de l'app chauffeur

Issue #358 (L1-DSP-01, partie chauffeur : écran « Course proposée »), ADR 0056 (téléphone en portrait), ADR 0057 (français seul), ADR 0058 (72 dp pour « Accepter », 64 dp pour « Refuser », mot « téléphone »). Captures des golden tests `mobile/chauffeur/test/features/offer/offer_captures_test.dart`, à 360 × 800 dp, densité 1, police Outfit, données fictives (Boucotte vers le marché Saint-Maur). Produites par l'action `captures-tests` du workflow `mobile-outillage.yml`. La barre de temps restant est figée à mi-délai (15 s sur 30 s des données fictives ; le délai réel est un paramètre d'administration). Maquettes de référence : `docs/design/captures/2026-12-05-chauffeur-course-portrait/` (`c_offre`, `c_offre_refusee`, capture 05).

| Fichier | Écran et état |
| --- | --- |
| `01-course-proposee.png` | Course proposée (Wave) : départ avec distance et temps d'arrivée, arrivée, montant dû, paiement « après la course », barre et secondes restantes ; « Accepter » en principal (72 dp), « Refuser » en secondaire (64 dp) |
| `02-course-proposee-especes.png` | Même écran, paiement en espèces et montant dû servi par le contrat (« 1 400 FCFA » ne se coupe pas : les cartes s'empilent) |
| `03-course-proposee-sans-reseau.png` | Sans réseau (avant tout geste) : les deux boutons sont inactifs, la raison est écrite au-dessus (propositions 15 et 16 du design) |
| `04-course-proposee-chauffeur-indisponible.png` | Le cœur répond `DRIVER_NOT_AVAILABLE` : « Accepter » inactif, « Refuser » actif, la proposition reste jusqu'à son échéance |
| `05-course-refusee.png` | Après « Refuser » : message de la maquette, « Retour » rend la main à l'appelant (l'écran Disponible l'affichera) |
| `06-delai-ecoule.png` | Délai de réponse écoulé (horloge locale recalée sur le serveur, ou `OFFER_EXPIRED`) : message de la maquette |
| `07-course-deja-traitee.png` | `OFFER_ALREADY_ANSWERED` ou `RESOURCE_NOT_FOUND` : « Cette course n'est plus disponible. » |
| `08-lecture-impossible-sans-reseau.png` | Lecture de la proposition impossible faute de réseau, avec « Actualiser » |
| `09-course-proposee-texte-130.png` | Course proposée avec le texte à 130 % |
| `10-course-proposee-sans-reseau-texte-130.png` | Sans réseau avec le texte à 130 % : le corps défile au-dessus des actions, qui restent visibles ; dégradé de 24 dp et chevron au pied du corps disent qu'il y a une suite |
| `11-acceptation-en-attente-de-confirmation.png` | Acceptation sans réponse, **sans réseau** : « Réponse envoyée, en attente de confirmation. Pas de réseau pour vérifier. », « Vérifier » et « Refuser » inactifs ; pas de « délai écoulé » à l'échéance locale |
| `12-acceptation-en-attente-texte-130.png` | Même état, **sans réseau**, texte à 130 % |
| `13-acceptation-en-attente-avec-reseau.png` | Acceptation sans réponse, **avec réseau** : « Réponse envoyée, en attente de confirmation. », « Vérifier » jaune actif (rejeu avec la même clé), « Refuser » inactif |
| `14-verification-en-cours.png` | « Vérifier » en cours de rejeu, avec réseau : bouton occupé, les deux boutons inactifs |

Sans réseau : captures 03, 08, 10, 11 et 12. Toutes les autres sont avec réseau.

## Écarts avec la maquette `c_offre`

- Pas de carte en haut : aucune fausse carte ; le gabarit est celui de l'écran de service (logo, panneau noir).
- Pas de pastille « App passager » ni « Opérateur » : `DispatchOffer` ne sert pas l'origine de la course.
- Pas de prénom du client : `DispatchOffer` ne le sert pas (et jamais de numéro ni d'identifiant, ADR 0019 et 0069).
- Pas de code promotionnel (L1-PRC-02 reportée).
- Secondes restantes écrites à droite de la barre, en plus de la barre (la barre seule ne se lit pas).
- Montant à quatre chiffres ou texte agrandi : les cartes « Montant dû » et « Paiement » s'empilent.
- Textes absents du prototype, à relire par le design : acceptation en attente, « Vérifier », requête en cours, lieu sans libellé, chauffeur indisponible, panne du cœur, session expirée, téléphone refusé, course plus disponible, lecture impossible, retour.
