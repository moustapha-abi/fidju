# 0007 — Tarif unique de 500 FCFA par course

- Statut : acceptée
- Date : 21 octobre 2026
- Décideur : Moustapha, product owner

## Contexte

La règle de prix d'une course n'était pas arbitrée (action L0-H1). Deux règles étaient envisagées :

- un forfait par zone, fixé pour chaque couple de zones de départ et d'arrivée ;
- un prix au kilomètre, calculé sur la distance d'itinéraire, avec d'éventuels prise en charge, prix plancher et arrondi.

Le contrat d'API v1 portait les deux règles en attendant l'arbitrage.

## Décision

Le tarif FIDJU est unique : 500 FCFA par course, quel que soit le nombre de passagers (jusqu'à 3) et quelle que soit la distance dans la zone de service. Il n'y a ni forfait par zone, ni prix au kilomètre, ni majoration.

## Conséquences

- Le prix est connu avant la commande et il est identique pour tous les passagers.
- Le montant est un paramètre d'administration, pour éviter un redéploiement si le tarif change : l'administrateur peut le modifier, la valeur initiale est 500 FCFA, chaque modification est journalisée (auteur, date, ancien et nouveau montant) et ne s'applique qu'aux courses créées après elle.
- Une course garde le prix annoncé au moment de sa création, quelle que soit son origine (app passager, opérateur, course hélée).
- L'estimation de prix devient un simple affichage du tarif en vigueur ; elle vérifie toujours que le départ et l'arrivée sont dans la zone de service.
- Plus besoin de calcul de distance pour le prix ; OSRM reste utile pour le temps d'arrivée du chauffeur et le tracé du trajet.
- Les zones de tarif disparaissent du modèle : une zone est de service ou interdite.
- La caisse attendue d'un service se calcule simplement : nombre de courses payées en espèces × prix annoncé de chacune.
