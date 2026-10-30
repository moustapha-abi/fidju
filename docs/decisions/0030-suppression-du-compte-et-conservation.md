# 0030 — Suppression du compte passager au lot 1, durées de conservation et engagements de l'exploitant

- Statut : acceptée
- Date : 30 octobre 2026
- Décideur : Moustapha, product owner (décisions du 30 octobre 2026 sur la politique de confidentialité du site, PR #92 ; story ajoutée par la PR #94)
- Complète l'ADR 0022 (durées des positions GPS), qui reste valable.

## Contexte

La politique de confidentialité du site public (story L0-08, #81, PR #92) laissait plusieurs points entre crochets : moyen de supprimer son compte, durées de conservation hors positions GPS, engagements de l'exploitant. Apple (règle 5.1.1(v)) et Google Play exigent qu'une app qui crée des comptes permette de les supprimer. La revue du contrat d'API v1 (constat B5) relevait l'absence de cette fonction. La boîte `contact@fidju.sn` recevait les messages sans pouvoir en envoyer (25 octobre).

## Décision

1. **Suppression du compte passager** : une story est ajoutée au lot 1, L1-ACC-03 (#93) : bouton « Supprimer mon compte » dans l'app passager et page de demande sur `fidju.sn`. En attendant leur mise en service, les demandes passent par `contact@fidju.sn`. Les pièces comptables sont gardées pendant la durée légale.
2. **`contact@fidju.sn`** : l'envoi de messages est activé. L'adresse reste celle de l'exercice des droits.
3. **Durées de conservation non fixées par l'ADR 0022** : les propositions de l'agent `conformite` sont retenues, sous réserve de la relecture du juriste :
   - compte passager : jusqu'à sa suppression, ou 24 mois sans connexion ;
   - courses : 12 mois, puis départ et arrivée supprimés ou arrondis au quartier ;
   - notes et signalements : 12 mois ;
   - alertes : 12 mois après leur clôture ;
   - pièce remplacée du dossier chauffeur : 30 jours ;
   - journal des SMS et notifications : 3 mois, numéro masqué, sans le texte ;
   - journaux techniques : 30 jours ;
   - sauvegardes : 30 jours glissants.
   La durée du dossier chauffeur après le départ du chauffeur reste à fixer avec le juriste.
4. **Engagements de Kanuuren SUARL** : service réservé aux 18 ans et plus ; aucune vente de données ; messages promotionnels seulement avec accord préalable ; la vitesse n'est pas utilisée pour noter la conduite des chauffeurs.

## Conséquences

- **Périmètre du lot 1** : une story de plus (L1-ACC-03, `validation-humaine`). Ses règles métier (formulaire ou e-mail, délai de traitement) restent à trancher dans l'issue #93.
- **Juriste** : les durées du point 3 s'ajoutent à celles de l'ADR 0022 dans la relecture demandée (L0-H2, L0-H8). Si l'avis les change, une nouvelle ADR remplace celle-ci sur ce point.
- **Registre et dossier CDP** : à aligner sur ces durées et engagements (réserve R4 de `docs/conformite/revue-politique-site.md`), par l'agent `conformite`.
- **Démarches des opérateurs** : `contact@fidju.sn` peut servir d'adresse d'envoi pour Wave, Orange Money et Dun & Bradstreet dès l'activation.
- **Développement** : les tâches de purge et d'anonymisation suivent ces durées ; le module `account` porte la suppression.
