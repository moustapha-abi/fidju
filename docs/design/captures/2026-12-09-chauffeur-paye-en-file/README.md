# Captures : course payée en file, choix C du 9 décembre 2026 (maquette `c_paye`)

Issue #562 (L1-RID-03) et issue #199 (L1-PAY-01), suite des PR #564 et #573. Choix C du product owner titulaire (9 décembre 2026, consigné dans l'issue #562) : sans réseau, la pastille garde « Payée · en file », mais l'écran ne dit pas « Course payée » ; il dit que l'encaissement ou la déclaration est en file, pas encore reçu par FIDJU. Captures du prototype (`docs/design/prototype/index.html`), à 360 × 800 dp, densité 2 (720 × 1600 px), police Outfit du site, logo vectoriel FIDJU, données fictives. Produites par `node docs/design/apercus/capturer-chauffeur.js <dossier> --lot=paye-en-file`, qui contrôle aussi débordements, zones tactiles et contrastes.

| Fichier | Écran et état |
| --- | --- |
| `01-especes-en-file-fr.png` | Espèces, sans réseau : « Encaissement en file, pas encore reçu par FIDJU » |
| `02-wave-qr-en-file-fr.png` | Wave (QR du tricycle), sans réseau : « Déclaration en file, pas encore reçue par FIDJU » |
| `03-payee-en-ligne-especes-reference-fr.png` | Référence : espèces avec réseau, « Course payée » |
| `04-payee-en-ligne-wave-qr-reference-fr.png` | Référence : Wave (QR) avec réseau, « Course payée » |
| `05-especes-en-file-texte-200-fr.png` | Espèces en file, taille de texte à 200 % (colonne défilante) |
| `06-wave-qr-en-file-texte-200-fr.png` | Wave (QR) en file, taille de texte à 200 % (colonne défilante) |

En file, la carte reste verte avec sa coche, comme dans l'app livrée : seuls le titre et le texte changent. Une icône d'attente ou une carte neutre attend l'arbitrage du product owner (point 2 de l'issue #562).

Pour les captures à 200 %, la taille de chaque texte du panneau est doublée, sauf le montant (56 px au lieu de 76 px), les compteurs passent sur une colonne et le panneau défile ; seuls les débordements en largeur sont contrôlés.

## Reste ouvert (hors PR)

Texte d'une course payée en deux parts mise en file (le prototype reprend celui de l'encaissement) ; alignement du texte Wave (QR) de l'app sur la consigne « Gardez le téléphone allumé. » (agent `mobile`).
