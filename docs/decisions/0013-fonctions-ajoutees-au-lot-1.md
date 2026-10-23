# 0013 — Fonctions de la section 3 ajoutées au lot 1

- Statut : acceptée
- Date : 23 octobre 2026
- Décideur : Moustapha, product owner (arbitrage écrit du product owner du 23 octobre 2026)

## Contexte

Plusieurs fonctions de la section 3 du dossier de conception, classées au lot 1, n'avaient pas de story dans `docs/backlog/lot-1.md` et restaient donc hors du contrat d'API v1 : codes promotionnels, remboursement, reçu de paiement, dossier chauffeur, planning des services, entretien des véhicules, traitement des signalements par le support.

## Décision

Six fonctions sont ajoutées au lot 1, en priorité P1, avec les identifiants de story suivants :

| Identifiant | Fonction | Module |
| --- | --- | --- |
| L1-PRC-02 | Codes promotionnels : l'administrateur crée un code (réduction en FCFA entiers ou en pourcentage, période de validité, nombre d'usages total et par passager) ; le passager le saisit à la commande ; la réduction s'affiche avant de commander ; le prix annoncé reste le tarif en vigueur et la réduction est portée à part (`discountXof`), le montant dû étant le prix annoncé moins la réduction ; usage journalisé | `pricing` |
| L1-PAY-03 | Remboursement : le support ou l'administrateur rembourse une course payée, avec un motif obligatoire, et l'action est journalisée. Pour Wave, remboursement par l'API marchande si elle le permet (à confirmer avec la documentation Wave, action L0-H3), sinon remboursement manuel tracé. Pour les espèces, remboursement manuel tracé | `payment` |
| L1-PAY-04 | Reçu : après paiement, le passager retrouve un reçu dans « Mes courses » (date, départ, arrivée, montant, réduction, mode de paiement, référence de transaction) et peut le recevoir par SMS ; une course commandée par l'opérateur reçoit son reçu par SMS | `payment` |
| L1-DRV-03 | Dossier chauffeur : le gestionnaire enregistre les pièces du chauffeur (pièce d'identité, permis avec date d'expiration, photo) ; alerte avant expiration du permis ; accès restreint (données personnelles) | `driver` |
| L1-DRV-04 | Planning des services : le gestionnaire planifie les services (chauffeur, véhicule, créneau) ; le chauffeur voit son planning sur la tablette ; une prise de service hors planning reste possible mais elle est signalée au gestionnaire | `driver` |
| L1-FLT-02 | Entretien des véhicules : kilométrage relevé à chaque prise et fin de service ; entretiens planifiés par seuil de kilométrage ou par date ; alerte d'entretien dû ; historique des entretiens ; un véhicule en entretien passe au statut `MAINTENANCE` et n'est plus proposé au dispatch | `fleet` |

Ces fonctions ne changent pas les critères de sortie G2 du lot 1 (section 11 du dossier de conception).

Le traitement des signalements par le support reste au lot 2, avec le module Support.

## Conséquences

- Le contrat d'API v1 reçoit les routes et schémas de ces six fonctions. Les valeurs non fixées (délais d'alerte, tolérances, limites) y sont des paramètres, sans valeur par défaut.
- Codes promotionnels : le prix annoncé reste le tarif en vigueur (ADR 0007). La course porte à part la réduction (`discountXof`) et le montant dû (`amountDueXof`). Le paiement mobile, l'encaissement en espèces et la caisse attendue se calculent sur le montant dû (ADR 0009 et 0012).
- Les statuts de véhicule `ACTIVE`, `MAINTENANCE` et `RETIRED` sont retenus de fait par L1-FLT-02, sauf avis contraire du product owner.
- Le dossier chauffeur contient des données personnelles : accès réservé au gestionnaire de flotte et à l'administrateur, consultations journalisées, durée de conservation à fixer avec la conformité, revue de l'agent `conformite`.
- Les nouvelles alertes (permis bientôt expiré, entretien dû, prise de service hors planning) rejoignent la liste des alertes du back-office. L'alerte de permis n'est visible que du gestionnaire de flotte et de l'administrateur.
- Le remboursement Wave par l'API dépend de la documentation marchande Wave (L0-H3). Tant qu'elle n'est pas confirmée, seul le remboursement manuel tracé est disponible.
- La signalisation d'un passager par le chauffeur reste enregistrée au lot 1 (`reportRideIssue`), sans traitement par le support avant le lot 2.
