# Noter la course (L1-SAF-02, issue #704, partie maquette)

Captures du prototype (`docs/design/prototype/index.html`, parcours 1, étapes `payee` et suivantes), app passager ramenée à 360 × 800 dp, rendu ×2. Données fictives. Produites par `docs/design/apercus/capturer-passager.js --lot=noter`, qui contrôle aussi le cadre, les zones tactiles, l'espacement des boutons, les contrastes, et pour le clavier ouvert la visibilité du champ et du bouton d'envoi. Le clavier est simulé (300 dp réservés). Choix et textes à valider : proposition 62 de `docs/design/README.md`. Commentaire d'exemple fictif : « Course rapide et sans histoire, merci. »

| Fichier | Contenu |
| --- | --- |
| `01-course-payee-aucune-etoile.png` | « Course payée » : aucune étoile, envoi inactif, « Vous pouvez aussi repartir sans noter. » |
| `02-etoiles-choisies-sans-commentaire.png` | 4 étoiles, « 4 étoiles sur 5 », envoi actif |
| `03-etoiles-choisies-avec-commentaire.png` | Avec commentaire et compteur ; ligne d'avertissement entre le libellé et le champ |
| `04-clavier-ouvert-commentaire.png` | Clavier ouvert : champ visible, « Envoyer et terminer » au-dessus du clavier |
| `05-envoi-en-cours.png` | Envoi : tout verrouillé |
| `06-note-enregistree.png` | `201` : « Note enregistrée » |
| `07-sans-reseau.png` | Sans réseau : bouton inactif, note non gardée |
| `08` à `10` | Note non confirmée : serveur occupé, réseau coupé, déjà en cours de traitement |
| `11-refus-409-deja-notee.png` | `409 RATING_ALREADY_SUBMITTED` |
| `12-refus-409-course-non-terminee.png` | `409 RIDE_NOT_FINISHED` |
| `13` à `16` | Refus `404`, `401`, `403`, `400` : « Note refusée » |
| `17-renvoi-refus-404-...png` | Refus reçu au renvoi : « Votre premier envoi a peut-être été enregistré. » |
| `18-renvoi-note-enregistree.png` | Renvoi réussi sous la même clé : une seule note |
| `20` à `26` | Texte à 130 % : aucune étoile, bas de zone, clavier ouvert, sans réseau, non confirmée, enregistrée, déjà notée |
