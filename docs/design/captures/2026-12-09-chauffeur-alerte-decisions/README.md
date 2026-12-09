# Captures : alerte du chauffeur après les décisions du 6 décembre 2026 (maquette `c_alerte` mise à jour)

Issue #291 (L1-SAF-01), suite de la PR #545. Décisions du product owner titulaire du 6 décembre 2026 (réponse « A A A A » sur la PR #545) : bouton Alerte offert en `EN_COURSE` seulement ; « Envoyer l'alerte » en 96 dp ; sans réseau, dans la partie livrée, envoi inactif et expliqué à l'écran, file locale et « Appeler l'opérateur » en partie 2 ; seconde alerte possible après l'envoi. ADR 0056 (téléphone en portrait), ADR 0057 (français seul), ADR 0058. Captures du prototype (`docs/design/prototype/index.html`), à 360 × 800 dp, densité 2 (720 × 1600 px), police Outfit du site, logo vectoriel FIDJU, données fictives. Produites par `node docs/design/apercus/capturer-chauffeur.js <dossier> --lot=alerte-decisions`, qui contrôle aussi débordements, zones tactiles et contrastes.

| Fichier | Écran et état |
| --- | --- |
| `01-en-course-bouton-alerte-fr.png` | « En course » : bouton rouge « Alerte » (offert à ce statut) |
| `02-vers-le-passager-sans-alerte-fr.png` | « Vers le passager » (`ACCEPTEE`) : pas de bouton Alerte |
| `03-sur-place-sans-alerte-fr.png` | « Sur place » (`SUR_PLACE`) : pas de bouton Alerte |
| `04-confirmation-fr.png` | Confirmation : « Envoyer l'alerte » (96 dp), « Annuler » (64 dp) |
| `05-confirmation-sans-reseau-envoi-inactif-fr.png` | Partie livrée, sans réseau : bandeau « Hors réseau », raison écrite, « Envoyer l'alerte » inactif |
| `06-confirmation-sans-reseau-mise-en-file-partie-2-fr.png` | Partie 2, pas encore livrée : sans réseau, l'alerte est mise en file, le bouton reste actif |
| `07-alerte-envoyee-fr.png` | « Alerte envoyée » (la maquette garde « Appeler l'opérateur », partie 2 : l'app livrée ne l'a pas encore) |
| `08-alerte-en-attente-partie-2-fr.png` | Partie 2, pas encore livrée : « Alerte en attente d'envoi », jamais « envoyée » |
| `09-en-course-apres-un-envoi-fr.png` | Retour à la course après « Revenir à la course » : le bouton Alerte reste offert, une seconde alerte est possible |

## Reste ouvert (README de `docs/design/`, propositions 28 à 30)

Retrait d'une alerte et accusé de prise en charge ; SMS de secours (questions 65 à 67 de `docs/api/README.md`) ; expiration d'une alerte en file ; écran sans aucun signal.
