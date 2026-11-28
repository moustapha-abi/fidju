# Captures de la vue de détail d'une course

Story L1-RID-04, partie 3 (issue #151), branche `lot1/backoffice-detail-course`. Dans la liste des courses, la date de création ouvre un volet de détail. Pour une course annulée, ce volet montre en tête le motif, le rôle de l'auteur, le statut au moment de l'annulation et l'heure. Captures à 1280 × 800, largeur minimale du back-office, dans la mise en page réelle (menu latéral, logo, en-tête).

| Fichier | État |
| --- | --- |
| `01-liste-date-ouvre-le-detail-1280x800.png` | Liste des courses : la date est un lien vers le détail, et l'introduction le dit. Course avec code promotionnel : 500 FCFA annoncés, « Dû : 400 FCFA » |
| `02-detail-course-annulee-motif-long-1280x800.png` | Course annulée : encadré « Annulation » jaune clair en tête, motif long qui passe à la ligne, auteur désigné par son rôle (« Opérateur d'exploitation »), statut au moment de l'annulation, heure |
| `03-detail-course-en-cours-attribuee-1280x800.png` | Course en cours, attribuée : chauffeur et véhicule, paiement (500 FCFA annoncés, 100 FCFA de réduction, 400 FCFA dus, mode de paiement prévu Wave), début des étapes |
| `04-detail-erreur-course-introuvable-1280x800.png` | Course introuvable (réponse 404 simulée) : « Cette course est introuvable. Fermez le volet, puis actualisez la liste. » |
| `05-detail-erreur-serveur-reessayer-1280x800.png` | Erreur du serveur (réponse 500 simulée) : message en clair et bouton « Réessayer » |
| `06-detail-course-payee-especes-etapes-1280x800.png` | Bas du volet d'une course payée en espèces : 500 FCFA, aucune réduction, étapes complètes de la création au paiement |

Les captures ont été reprises après la relecture design : tarif unique de 500 FCFA (ADR 0007) avec une réduction de 100 FCFA (ADR 0013), libellé « Mode de paiement prévu », message 404 raccourci. La capture 06 a été ajoutée à cette occasion.

## Méthode

- Back-office servi en local (`ng serve`) avec une session simulée (rôle `OPERATOR`) à la place de Keycloak, le temps des captures. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chromium) avec des données fictives : lieux et clients suffixés « (démo) », chauffeurs « Aliou Démo », « Fatou Démo » et « Modou Démo », plaques `DEMO-ZG-01` à `DEMO-ZG-03`, motif d'annulation rédigé pour la démonstration.
- Réponses 404 et 500 simulées pour les captures 04 et 05.
