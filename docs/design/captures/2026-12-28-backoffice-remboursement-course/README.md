# Remboursement d'une course (L1-PAY-03, issue #813)

Maquettes avant développement, prises sur le prototype (parcours 12) le 28 décembre 2026. Données toutes fictives. Choix et questions : proposition 73 du `README.md` de design.

Produire : `node docs/design/apercus/capturer-remboursement.js`. Back-office à 1280 × 800 (01 à 32), zoom 200 % (33, 34 : menu masqué, fenêtre de 640 × 400), reçu de l'app passager à 360 × 800 en densité 2 (40 à 45 et 47) et à 130 % de texte (46). `controles.json` donne le résultat des contrôles de chaque image.

| Images | Contenu |
| --- | --- |
| 01 | Détail d'une course payée, rôle support |
| 02 à 06 | Saisie : vide de choix, incomplète, notée à la main, espèces, Wave déclaré par QR |
| 07, 10 | Variantes B non décidées : montant partiel, SMS au passager |
| 08, 09, 11 | Confirmation (Wave, espèces) et envoi |
| 12 à 17 | En attente, effectué (Wave, à la main), échec (refus, sans réponse), après une nouvelle tentative |
| 18 à 23 | Déjà remboursée, deux parts, administrateur, opérateur sans l'action, historique en lecture et non lu |
| 24 à 32 | Refus 409 et 422, 502, réponse non reçue, 500, 403, réseau coupé |
| 35 à 37, 47 | Deux parts jouées au clic : QR remboursé seul, les deux parts remboursées, historique à deux entrées, reçu à deux lignes et total |
| 40 à 46 | Reçu : remboursé (Wave, espèces), variante B à deux lignes, hors ligne, chargement, erreur, grand texte |

Contrastes : au moins 4,71 : 1 sur les textes contrôlés (texte vert sur vert clair). Zones tactiles : 48 px au moins. Les boutons inactifs ne sont pas contrôlés en contraste (WCAG 1.4.3 les exclut).
