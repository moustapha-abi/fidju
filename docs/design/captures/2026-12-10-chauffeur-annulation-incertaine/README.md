# Captures : annulation non confirmée et indice de défilement (maquette `c_annuler_incertain`)

Issue #151 (L1-RID-04) et issue #301 (écrans chauffeur), suite de la maquette de la PR #588 et du code de l'app de la PR #589. Demande du product owner du 10 décembre 2026 : l'état « annulation non confirmée » et un indice de défilement sous le champ du motif. Décisions déjà prises le même jour (« A A A A A ») : sans réseau le bouton est inactif et rien n'est gardé sur le téléphone, la position n'est pas jointe, motif en texte libre seul, « Passager absent » dès « Sur place » sans délai, course relue après un 409.

Captures du prototype (`docs/design/prototype/index.html`, parcours 1, étapes hors chemin principal), à 360 × 800 dp, densité 2 (720 × 1600 px), police Outfit du site, données fictives. Produites par `node docs/design/apercus/capturer-chauffeur.js <dossier> --lot=annulation-incertaine`, qui contrôle aussi, pour chaque état : cadre 360 × 800, aucun débordement, aucune zone qui défile à la taille de texte par défaut, indice de défilement visible exactement quand il reste du contenu (24 dp, sans toucher ni lecture), zones tactiles (72 dp pour « Confirmer l'annulation », 64 dp pour « Revenir à la course »), 8 dp entre boutons, contrastes WCAG AA, police Outfit (le lot passe aussi avec la police de repli du poste).

| Fichier | Écran et état |
| --- | --- |
| `01-annuler-motif-vide-reference-fr.png` | Référence : motif vide, « Confirmer l'annulation » inactif |
| `02-annuler-motif-saisi-reference-fr.png` | Référence : motif saisi, bouton actif |
| `03-annuler-sans-reseau-reference-fr.png` | Référence : sans réseau avant l'envoi, annulation non gardée |
| `04-non-confirmee-sans-reseau-fr.png` | Non confirmée, sans réseau : bandeau « Hors réseau », motif conservé et verrouillé, bouton inactif |
| `05-non-confirmee-reseau-de-retour-fr.png` | Non confirmée, réseau de retour ou serveur occupé : bouton actif pour renvoyer |
| `06-en-cours-de-traitement-fr.png` | Renvoi arrivé pendant le traitement de la demande précédente |
| `07-passager-absent-non-confirmee-fr.png` | Même état depuis « Passager absent : annuler » (`SUR_PLACE`) |
| `08-parcours-reseau-perdu-a-l-envoi-fr.png` | Jeu au clic : « Confirmer l'annulation », le réseau tombe, l'écran passe à « non confirmée » |
| `09-parcours-renvoi-course-annulee-fr.png` | Jeu au clic : renvoi abouti, retour à « Disponible » avec « Course annulée. Le passager est prévenu. » |
| `10-motif-saisi-texte-200-indice-fr.png` | Texte à 200 % : la zone défile, l'indice (dégradé et flèche) est visible en pied de zone |
| `11-non-confirmee-sans-reseau-texte-200-indice-fr.png` | Non confirmée à 200 %, haut de la zone |
| `12-non-confirmee-sans-reseau-texte-200-champ-et-indice-fr.png` | Non confirmée à 200 %, zone défilée jusqu'au champ : l'indice reste sous le champ tant qu'il reste du contenu |
| `13-non-confirmee-sans-reseau-texte-200-fin-de-zone-fr.png` | Non confirmée à 200 %, bas de zone : l'indice a disparu |

## Textes

Aucun texte nouveau : les trois phrases de l'état sont celles de l'app (`cancelOfflineUncertain`, `cancelFailureBusy`, `cancelFailureInProgress`), avec « Confirmer l'annulation » (`cancelConfirm`) et « Revenir à la course » (`cancelBack`).

## Méthode des captures à 200 %

La taille de chaque texte du panneau est doublée ; les boutons grandissent avec leur texte (72 dp et 64 dp au moins) ; la carte est retirée pour laisser la place ; la raison passe dans la zone qui défile, sous le compteur, comme dans l'app au-delà de 130 % ; seuls les débordements en largeur sont contrôlés. Le prototype n'a pas de réglage de taille de texte : cette mise en page est appliquée par le script de captures.

## Limites

- À la taille de texte par défaut, l'écran du prototype ne défile pas, donc l'indice n'y apparaît pas. L'app, elle, défile déjà à 100 % sans réseau (champ du motif rogné, voir sa capture `13-annulation-non-confirmee.png`) : c'est là que l'indice sert, la maquette garde la carte courte qui laisse la place.
- Le champ verrouillé (motif conservé après l'envoi) n'a ni texte ni icône qui l'explique : aucun texte de l'app n'existe pour cela.
- Les trois premières captures sont des références de l'écran d'annulation de la PR #588, refaites avec la mise en page « zone qui défile et bloc fixe ».

## Reste ouvert (hors PR)

Consigne au chauffeur si l'annulation reste non confirmée (appeler l'opérateur ?) : l'app n'en écrit pas, la maquette n'en dessine pas. Décision du product owner.
