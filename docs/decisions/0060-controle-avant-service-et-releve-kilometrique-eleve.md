# 0060 — Contrôle avant service obligatoire et avertissement de relevé kilométrique élevé

- Statut : acceptée
- Date : 12 novembre 2026
- Décideur : Moustapha, product owner titulaire. Message écrit du 12 novembre 2026, 16 h 53 (heure de Dakar), dans la conversation de travail avec l'agent `product-owner` : « 1-B, 2-B », en réponse aux choix posés avec la PR #315 (écrans de prise de service du chauffeur) :
  1. contrôle avant service : A, le bouton « Tout est en ordre » coche les quatre points à la place du chauffeur ; B, bouton inactif tant que les quatre points ne sont pas touchés (recommandé) ; C, une seule question, sans cases ;
  2. relevé kilométrique anormalement haut : A, ne rien ajouter ; B, avertir au-delà de 300 km d'écart avec le dernier relevé.
- Modifie le périmètre : story L1-FLT-02 (kilométrage et entretien) et story L1-DRV-01 (prise et fin de service), pour l'avertissement du point 2.
- Numérotation : 0060 était libre sur `main` et sur les branches distantes le 12 novembre 2026.
- Issue : #316.

## Décision

1. **Le contrôle avant service est obligatoire.** Le chauffeur touche chacun des points de contrôle ; le bouton « Tout est en ordre » reste inactif tant qu'ils ne sont pas tous touchés, et la raison est écrite au-dessus. L'app ne coche jamais un point à sa place. « Signaler un problème » reste possible à tout moment.
2. **Un relevé kilométrique très supérieur au dernier relevé déclenche un avertissement.** Au-delà de 300 km d'écart, à l'ouverture comme à la fermeture du service, l'app rappelle le dernier relevé, le relevé saisi et l'écart, et propose « Corriger » ou « C'est bien ça ». Le relevé n'est pas refusé. Le refus d'un relevé inférieur au dernier (L1-FLT-02) ne change pas.

## Ce qui reste ouvert

- **La liste des points de contrôle** (aujourd'hui : pneus et freins, feux et klaxon, cabine propre, téléphone fixé et alimenté) : à valider par le titulaire.
- **La trace du contrôle** : aucune, simple (qui, quand, résultat) ou point par point. Une trace est une donnée personnelle du chauffeur : registre et note d'information à mettre à jour avant le premier service réel (avis de conformité de la PR #315).
- **Le seuil de 300 km** : valeur de départ. Il sera remplacé si le titulaire retient son idée du même jour : estimer les kilomètres parcourus avec les positions du téléphone et comparer au relevé saisi.
- **Le contrôle côté cœur** de l'avertissement (le cœur doit-il savoir que le chauffeur a confirmé un relevé élevé ?) : à proposer par l'architecte.

## Conséquences

- **Agent `design`** : PR #315 mise à jour (bouton inactif et sa raison ; écran d'avertissement à deux actions).
- **Agent `product-owner`** : critères d'acceptation de L1-DRV-01 et de L1-FLT-02 complétés dans `docs/backlog/lot-1.md` ; planning mis à jour (issue #310).
- **Agent `architecte`** : dire si la confirmation d'un relevé élevé passe par le contrat (champ ou motif) ; sans changement du contrat, l'avertissement reste un contrôle de l'app seule.
- **Agent `mobile`** : les deux comportements sont codés d'après les écrans de la PR #315.
- **Agent `conformite`** : rien tant que la trace du contrôle n'est pas décidée.
