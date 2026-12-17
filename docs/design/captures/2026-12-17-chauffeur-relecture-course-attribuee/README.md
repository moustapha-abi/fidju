# Relecture de la course attribuée en échec sur « Disponible », app chauffeur (écran réel)

Issue #681 (L1-DSP-01). Écran réel de l'app chauffeur rendu par un golden test (vraies polices et icônes), téléphone en portrait 360 × 800 dp, données fictives. Quand la relecture du service (« ma course attribuée n'a-t-elle pas été manquée ? ») échoue, l'écran Disponible montre une notice avec « Actualiser », à la place des textes de lecture des propositions.

Régénérer : action `captures-tests` du workflow `mobile-outillage.yml` (test `mobile/chauffeur/test/features/offer/offer_recover_captures_test.dart`).

| N° | Capture | Ce qu'elle montre |
| --- | --- | --- |
| 01 | `01-echec-coeur.png` | Erreur du cœur : « Votre course n’a pas pu être vérifiée. », « Actualiser » actif |
| 02 | `02-hors-reseau.png` | Sans réseau : « Pas de réseau : votre course ne peut pas être vérifiée. », pictogramme wifi barré, « Actualiser » actif |
| 03 | `03-delai-demande.png` | Délai demandé par le cœur (`Retry-After`) : « Patientez quelques secondes, puis réessayez. », « Actualiser » inactif |
| 04 | `04-refus-403.png` | Téléphone refusé (403) : « Votre course n’a pas pu être vérifiée. Appelez le gestionnaire de flotte. », « Actualiser » actif |
| `…-texte-130` | les quatre mêmes écrans à 130 % de taille de texte | |
| `…-texte-130-defile` | idem, zone centrale défilée jusqu'à « Actualiser » | |

Le texte du 401 (« Votre session a expiré. Reconnectez-vous. ») est celui déjà en place ; il n'a pas de capture propre.

Sans réseau, une seule notice est affichée : si la lecture des propositions échoue aussi, c'est sa notice (« Pas de réseau : la course proposée ne peut pas être lue. ») qui prend la place, jamais les deux. L'état « Actualiser » inactif est volontaire (le cœur a demandé d'attendre) ; son contraste est faible par construction.

Le logo en haut à gauche vient du gabarit commun de l'écran de service ; il n'est pas propre à cet écran.
