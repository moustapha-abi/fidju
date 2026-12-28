# Paiement Wave en ligne, app passager (L1-PAY-02, issue #268)

Captures du prototype (`docs/design/prototype/index.html`, parcours 1, à partir de l'étape `arrivee`), app passager ramenée à 360 × 800 dp, rendu ×2. Données fictives. Produites par `docs/design/apercus/capturer-passager.js <dossier> --lot=wave`, qui contrôle le cadre, les débordements, les zones tactiles, l'espacement des boutons et les contrastes. Choix à valider : proposition 77 de `docs/design/README.md`.

| Fichier | Contenu |
| --- | --- |
| `01`, `02` | Course terminée : montant dû et « Payer 500 FCFA avec Wave » ; sans réseau |
| `03` à `05` | Ouverture de Wave ; page web de retour ; vérification au retour dans l'app |
| `06`, `07` | Paiement en attente ; attente sans réseau |
| `08`, `09` | Confirmation avant de payer en espèces ; attente de l'encaissement par le chauffeur |
| `10`, `11` | Course payée par Wave ; encaissée en espèces par le chauffeur ; accès au reçu |
| `27` | Course payée sur la déclaration du chauffeur (QR fixe, réglage inactif par défaut) : jamais « reçus par Wave » |
| `12`, `13` | Paiement refusé ; abandonné ou session expirée |
| `14`, `15` | Délai écoulé avec une demande en attente ; sans demande lancée |
| `16` | Lecture de l'état en échec (erreur serveur) |
| `17`, `18` | Wave ne s'ouvre pas ; réponse non reçue |
| `19`, `20` | `502` Wave ne répond pas ; `422` paiement Wave fermé |
| `21` à `23` | `409` : paiement déjà en cours, course déjà payée, course non payable |
| `24`, `26` | Refus sans réseau ; espèces sans réseau |
| `25` | Accueil avec une course restée à payer |
| `30` à `33` | Texte à 130 % : arrivée, attente, délai écoulé, confirmation |
