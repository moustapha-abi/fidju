# Panne du service de connexion et service non lu après une coupure (L1-MOB-00f, issue #699, partie maquette)

Captures du prototype (`docs/design/prototype/index.html`, parcours 3 pour les paiements et les actions en attente, parcours 4 pour l'accueil), app chauffeur ramenée à 360 × 800 dp, rendu ×2, Outfit. Données fictives (matricule DEMO-002, plaque DEMO-ZG-02). Produites par `docs/design/apercus/capturer-chauffeur.js --lot=panne-connexion`, qui contrôle aussi les débordements, les zones tactiles (48 dp, 72 dp pour un bouton principal, 64 dp pour un secondaire), l'espace entre deux boutons, les contrastes WCAG AA et la console du prototype. Les textes sont ceux de la proposition 63 du `README.md` du dossier `docs/design/` : proposés, pas ceux de l'app tant que `mobile` ne les a pas repris. « Réseau présent » veut dire : le réseau marche, le service de connexion ne répond pas ; aucun bandeau « Hors réseau ». Les captures « référence hors réseau » montrent le même écran avec une vraie coupure.

| Fichier | Contenu |
| --- | --- |
| `01-especes-ouverture-reseau-present-fr.png` | « Encaissement en espèces » ouvert pendant la panne : écran nominal, geste offert, aucun bandeau |
| `02-especes-gardees-reseau-present-fr.png` | Espèces gardées : « Encaissement en file, pas encore reçu par FIDJU », « Il partira seul dès que possible. » |
| `03-especes-gardees-hors-reseau-reference-fr.png` | Même carte et même texte avec une vraie coupure (barre d'état sans réseau) |
| `04-especes-gardees-reseau-present-texte-200-fr.png` | Cartes gardées à 200 % de taille de texte |
| `05-wave-ouverture-reseau-present-fr.png` | « Paiement par Wave » (QR du tricycle) pendant la panne : aucune indication |
| `06-wave-declaration-gardee-reseau-present-fr.png` | Déclaration gardée : « Déclaration en file, pas encore reçue par FIDJU », « Elle partira seule dès que possible. » |
| `07-wave-declaration-gardee-hors-reseau-reference-fr.png` | Même carte avec une vraie coupure |
| `08-wave-declaration-gardee-reseau-present-texte-200-fr.png` | Déclaration gardée à 200 % |
| `09-actions-en-attente-reseau-revenu-fr.png` | « En attente d'envoi », réseau revenu et panne en cours : « Elles partent seules dès que possible. » |
| `10-actions-en-attente-apres-reessayer-fr.png` | Après « Réessayer l'envoi » : « Les actions n'ont pas encore pu partir. » |
| `11-actions-en-attente-hors-reseau-reference-fr.png` | Même écran avec une vraie coupure |
| `12-hors-service-service-lu-fr.png` | Accueil « Hors service », service lu : véhicule en haut à droite, « Prendre mon service » seul |
| `13-service-non-lu-option-b-apres-coupure-fr.png` | Service non lu après une coupure au démarrage, option B (recommandée) : carte « Votre service », phrase de lecture impossible, ni « Hors service » ni rappel de position, « Prendre mon service » et « Actualiser » |
| `14-lecture-du-service-en-cours-fr.png` | « Lecture de votre service… » après « Actualiser » ou au retour du réseau |
| `15-lecture-aboutie-reseau-revenu-fr.png` | Service relu : accueil « Hors service » complet, véhicule en haut à droite, « Actualiser » disparu |
| `16-service-non-lu-option-b-texte-130-fr.png` | Option B à 130 % |
| `17-service-non-lu-option-b-texte-200-fr.png` | Option B à 200 % : « Actualiser » reste visible |
| `18-wave-ouverture-reseau-present-texte-130-fr.png` | Écran du QR à 130 % |
| `19-hors-service-option-a-apres-coupure-fr.png` | Même cas, option A (comportement actuel) : « Hors service », rappel de position, consigne d'ouverture, « Actualiser » en plus |
| `20-hors-service-option-a-texte-200-fr.png` | Option A à 200 % : le corps défile, le bloc d'actions défile, « Actualiser » apparaît en partie |

L'écran « En attente d'envoi » n'est pas joué à 130 % ni à 200 % : à 130 %, le contrôle du script signale « Encaissement en espèces » plus large que sa boîte dans la liste des actions, un composant existant que ce lot ne change pas (non corrigé ici, à reprendre avec la proposition 34). Non vérifié : rendu Flutter réel, appareil réel, plein soleil, lecteur d'écran.
