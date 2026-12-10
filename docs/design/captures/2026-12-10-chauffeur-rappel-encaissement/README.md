# Captures : rappel d'un encaissement en espèces en file ou refusé (maquette)

Issue #199 (L1-PAY-01), suite des avis de conformité et de design de la PR #540. Depuis « Course terminée », le chauffeur peut toucher « Je suis disponible » alors que son encaissement est encore en file ; un refus tardif n'est plus vu une fois l'écran quitté. La maquette ajoute un rappel sur « Disponible » et au kilométrage de fin (fermeture du service), et la course concernée derrière ce rappel. Proposition 52 du README de `docs/design/`.

Captures du prototype (`docs/design/prototype/index.html`), 360 × 800 dp, densité 2 (720 × 1600 px), police Outfit du site, logo vectoriel FIDJU, données fictives. Produites par `node docs/design/apercus/capturer-chauffeur.js <dossier> --lot=rappel-encaissement`, qui contrôle aussi débordements, zones tactiles (64, 72 et 96 dp), espaces entre boutons et contrastes AA.

| Fichier | Écran et état |
| --- | --- |
| `01-disponible-encaissement-en-file-fr.png` | « Disponible », sans réseau : rappel « Encaissement en file, pas encore reçu par FIDJU » |
| `02-disponible-encaissement-refuse-fr.png` | « Disponible » : rappel « Encaissement refusé » et consigne de prévenir le gestionnaire de flotte |
| `03-disponible-encaissement-en-file-reseau-revenu-fr.png` | « Disponible », réseau revenu, encaissement pas encore reçu : même rappel |
| `04-fermeture-rappel-encaissement-en-file-fr.png` | Kilométrage de fin : rappel court, encaissement en file |
| `05-fermeture-rappel-encaissement-refuse-fr.png` | Kilométrage de fin : rappel court, encaissement refusé |
| `06-course-concernee-encaissement-en-file-fr.png` | Course ouverte depuis le rappel : encaissement en file (« Actualiser » inactif sans réseau) |
| `07-course-concernee-encaissement-refuse-fr.png` | Course ouverte depuis le rappel : « Encaissement refusé » et sa cause |
| `08-disponible-encaissement-refuse-texte-130-fr.png` | « Disponible » avec rappel refusé, texte à 130 % |
| `09-disponible-encaissement-en-file-texte-130-fr.png` | « Disponible » avec rappel en file, texte à 130 % |
| `10-fermeture-rappel-encaissement-refuse-texte-130-fr.png` | Kilométrage de fin avec rappel refusé, texte à 130 % |
| `11-disponible-sans-rappel-reference-fr.png` | Référence : « Disponible » sans rappel (encaissement reçu) |
| `12-disponible-sans-rappel-texte-130-reference-fr.png` | Référence : « Disponible » sans rappel, texte à 130 % |

## Ce que montrent les captures

- Le rappel est une carte à toucher (au moins 64 dp) ; elle ouvre la course concernée. Elle ne désactive aucun bouton : « Course hélée », « Fermer mon service » et « Valider le kilométrage » restent offerts, le cœur seul décide de la fermeture (refus `WAVE_PAYMENT_PENDING` et `RIDE_IN_PROGRESS` inchangés).
- À 360 × 800 dp, taille de texte par défaut, « Course hélée » (96 dp), « Fermer mon service » (64 dp) et « Valider le kilométrage » (72 dp) restent visibles sans défilement. La carte du fond de « Disponible » se réduit pour faire place au rappel.
- Pas de rouge : « en file » est une carte sombre à filet jaune (ton calme), « refusé » une carte jaune clair à contour jaune, plus visible.
- « Espèces à remettre » ne compte pas l'encaissement tant que FIDJU ne l'a pas reçu (compteurs du cœur, comme dans l'app livrée) : 1 900 FCFA avec le rappel, 2 400 FCFA sans (captures 11 et 12).
- À 130 %, la colonne de « Disponible » défile (captures 08 et 09) : « Course hélée » reste visible, « Fermer mon service » demande un défilement. Sans rappel, tout tient (capture 12). Au kilométrage de fin, la zone du pavé défile et « Valider le kilométrage » reste fixé en bas (capture 10).

## Textes

- Repris de l'app livrée (`mobile/chauffeur/lib/l10n/app_fr.arb`) : « Encaissement en file, pas encore reçu par FIDJU » (`cashQueuedTitle`), « Gardez le téléphone allumé. » (2e phrase de `cashQueuedNotPaid`), « Encaissement refusé » (`cashRefusedTitle`), la cause de la course concernée (`cashFailureHandoverValidated`), « Je suis disponible » (`cashAvailable`), « Actualiser » (`rideRefresh`), pastille « Payée · en file ».
- Proposés, à valider par le product owner : « Voir la course » (lien du rappel) ; « Cet encaissement n'a pas été enregistré : la course reste non payée. Prévenez le gestionnaire de flotte. » (texte du rappel refusé : `cashFailureHandoverValidated` sans la cause, car le rappel ne connaît pas la cause de l'écran de la course).

## Reste ouvert (hors PR)

Questions 53 à 57 du README de `docs/design/` : autres issues d'un encaissement (montant changé, expiré, course introuvable), plusieurs encaissements, fin du rappel, refus après la fermeture du service, taille de texte agrandie.
