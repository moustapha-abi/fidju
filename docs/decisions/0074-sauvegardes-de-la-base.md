# 0074 — Sauvegardes de la base : dépôt de la recette, rythme, durée, perte maximale, réseau

- Statut : acceptée
- Date : 29 novembre 2026
- Décideur : Moustapha, product owner titulaire. Réponse écrite du 29 novembre 2026, vers 09 h 32 (heure de Dakar), dans la session de la tâche horaire : « Ok sur tes recommandations ». Elle accepte les recommandations de l'agent `product-owner` sur les quatre questions de la PR #470 (issue #469, story L1-OPS-01).
- Numérotation : 0074 était libre sur `main` et sur les branches distantes le 29 novembre 2026 (dernière ADR : 0073).
- Issues et pull requests : #469 (L1-OPS-01) et PR #470.

## Décision

1. **Dépôt des sauvegardes de la recette : A.** Dépôt local (posix) sur le serveur de recette, dès maintenant. Option écartée pour la recette : B, conteneur Object Storage. Object Storage (Strasbourg, fiche L0-H6 section 5) vient avec la commande de la production, et la chaîne réelle y sera testée avant toute donnée réelle.
2. **Rythme : une sauvegarde complète chaque nuit**, avec archivage continu des WAL.
3. **Conservation : 29 jours** (`FIDJU_BACKUP_RETENTION_DAYS=29`, conservation par durée). Avec une complète par jour, une donnée supprimée sort des sauvegardes au plus 30 jours après sa suppression. Le texte publié « 30 jours glissants » reste donc exact (option a proposée par `conformite`). Options écartées : b, garder 30 jours et corriger la politique publiée ; c, ne rien changer.
4. **Perte de données maximale (RPO) : 5 minutes** (`archive_timeout` = 5 minutes).
5. **Réseau de la base avec Object Storage, en production : option 2.** Un conteneur pgBackRest séparé est le seul à joindre Object Storage et le seul à détenir les clés S3 ; la base reste sur son réseau isolé. Options écartées : 1, ouvrir à la base un réseau sortant limité au point d'accès ; 3, dépôt local recopié vers Object Storage. Sans objet en recette (décision 1).

## Ce qui reste ouvert

- **Verrouillage des objets** (protection contre l'effacement) : à décider à la création du conteneur Object Storage.
- **Journal des demandes d'effacement** : à créer avant la production (réserve de `conformite`).
- **Heure de la sauvegarde nocturne** : à fixer par `devops`, hors des heures d'exploitation. Aucune valeur dans cette ADR.
- **Durée de conservation** : relecture par le juriste, avec la décision M6.

## Conséquences

- Agent `devops` : partie suivante de L1-OPS-01. L'extension `compose.sauvegarde.yaml` est activée en recette par le déploiement, avec la durée de 29 jours et l'`archive_timeout` de 5 minutes. La minuterie nocturne est installée par un geste humain. Puis premier test de restauration sur le serveur de recette (critère 8 de G2). En production : conteneur pgBackRest séparé (décision 5).
- Agent `conformite` : registre des traitements T10 (moyens, lieu, 29 jours et durée maximale de 30 jours, test mensuel) ; dossier CDP, décisions M6 et M8. La politique de confidentialité publiée reste inchangée.
- Aucune ADR existante n'est modifiée.

## Sources

- PR #470, `infra/runbooks/sauvegarde-restauration.md`, section 10 « Questions ouvertes ».
- Issue #469.
- Fiche `docs/backlog/actions/L0-H6-serveur-ovh.md`, section 5.
- Politique de confidentialité publiée, section 7 (`docs/conformite/politique-confidentialite-site.md`, ligne « Sauvegardes : 30 jours glissants »).
- Registre des traitements, T10 (`docs/conformite/registre-traitements.md`).
