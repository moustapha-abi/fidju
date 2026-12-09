# Captures : écran de position du chauffeur (maquette `c_gps` mise à jour)

Issue #123 (L1-TRK-01), suite de la PR #568. Choix du product owner titulaire du 9 décembre 2026 : A2 (aucun bouton vers les réglages, consigne « Prévenez le gestionnaire de flotte. »), B1 (texte de l'autorisation refusée), C1 (écran plein gardé). ADR 0056 (téléphone en portrait), ADR 0057 (français seul), ADR 0058 (72 dp, mot « téléphone »). Captures du prototype (`docs/design/prototype/index.html#p4/gps`), à 360 × 800 dp, densité 2 (720 × 1600 px), Chromium en français, police Outfit du site, logo vectoriel FIDJU, données fictives. Produites par `node docs/design/apercus/capturer-chauffeur.js <dossier> --lot=position`, qui contrôle aussi débordements, zones tactiles et contrastes.

| Fichier | Écran et état |
| --- | --- |
| `01-position-introuvable-fr.png` | Position introuvable : consigne « Placez le téléphone à découvert… » ; « Réessayer la position » (jaune, 72 dp), seul bouton |
| `02-localisation-coupee-fr.png` | Localisation coupée : « Prévenez le gestionnaire de flotte. », aucun bouton de réglages |
| `03-autorisation-refusee-fr.png` | Localisation non autorisée (B1) : même gabarit, même consigne |
| `04-position-introuvable-sans-reseau-fr.png` | Position introuvable avec le bandeau « Hors réseau » |
| `05-proposition-pendant-le-probleme-fr.png` | Une course proposée passe devant l'écran de position : écran « Course proposée » habituel |
| `06-fin-de-proposition-refusee-fr.png` | Après « Refuser » : retour à l'écran de position avec « Course refusée. » au-dessus du titre (proposition 50) |
| `07-fin-de-proposition-delai-ecoule-fr.png` | Idem, « Délai écoulé. », sur « Localisation coupée » |
| `08-fin-de-proposition-plus-disponible-fr.png` | Idem, « Cette course n'est plus disponible. », sur « Localisation non autorisée » |
| `09-lecture-en-echec-fr.png` | Échec de lecture de la proposition : message et « Actualiser » (64 dp) au-dessus du titre (proposition 51) |
| `10-lecture-en-echec-sans-reseau-fr.png` | Idem sans réseau : « Pas de réseau : la course proposée ne peut pas être lue. » |
| `11-lecture-en-echec-delai-demande-fr.png` | « Actualiser » inactif, raison écrite : « Patientez quelques secondes, puis réessayez. » |

## Hiérarchie

Une course proposée ou une course acceptée passe devant l'écran de position (05). Quand la proposition se termine, l'écran de position revient avec le message de fin (06 à 08). Pendant une course acceptée, aucun avertissement de position n'est dessiné : question ouverte (README, proposition 31).

## Tailles et contrastes

72 dp pour « Réessayer la position » ; 64 dp pour « Actualiser » ; 8 dp au moins entre deux boutons ; le bouton principal est visible sans défiler (bas à 784 dp sur 800). Contraste le plus faible mesuré sur tous les textes : 6,71 (texte du bouton « Actualiser » inactif, gris foncé sur gris clair). Texte noir sur jaune clair `#FEF3CD` et sur gris `#F4F5F0` : supérieur à 15. Aucune information ne repose sur la couleur seule.

## Non dessiné

Le sort du service et la proposition d'une course sans position (proposition 31) ; l'avertissement pendant une course acceptée ; les textes de session expirée et de téléphone refusé dans l'échec de lecture. Le prototype ne rejoue pas l'agrandissement du texte : le défilement du corps au-dessus des actions est celui des captures de l'app (`2026-12-07-mobile-chauffeur-position`).
