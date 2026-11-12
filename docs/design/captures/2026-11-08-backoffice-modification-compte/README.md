# Captures de la modification d'un compte

Story L1-ACC-02, partie « modification d'un compte depuis son détail » (issue #83), branche `lot1/backoffice-modification-compte`. Route `updateUser` du contrat. Le volet de détail porte en tête « Modifier le compte », réservé à l'administrateur : le formulaire prérempli remplace le récapitulatif, seuls les champs modifiés sont envoyés. La langue, absente de `UserUpdate`, n'y figure pas ; le rôle Administrateur ne s'y modifie pas. Captures à 1280 × 800, largeur minimale du back-office, dans la mise en page réelle (menu latéral, logo, en-tête), à lire avec celles de la désactivation (`../2026-11-08-backoffice-desactivation-compte/`).

| Fichier | État |
| --- | --- |
| `01-detail-bouton-modifier-1280x800.png` | Détail d'un chauffeur actif : « Modifier le compte » en tête du volet (zone de 48 px), focus clavier dessus ; « Accès au compte » reste en bas |
| `02-formulaire-prerempli-1280x800.png` | Formulaire prérempli sous le titre « Modifier le compte » : « Seuls les champs modifiés sont enregistrés. », identité, téléphone, courriel (« Videz le champ pour effacer le courriel du compte. »), rôles ; focus sur le prénom |
| `04-refus-409-matricule-deja-pris-1280x800.png` | Matricule déjà pris (réponse `409` simulée) : champ en erreur, message rouge sous le champ, focus sur le champ |
| `05-refus-409-compte-existant-1280x800.png` | Numéro ou courriel déjà utilisé (réponse `409` simulée) : message en clair dans le formulaire, qui prend le focus, avec la référence pour le support |
| `06-modification-enregistree-1280x800.png` | Modification enregistrée (prénom changé, courriel effacé ; réponse `200` simulée) : « Compte modifié. », annoncé par le volet ; le détail, son sous-titre et la ligne de la liste montrent « Alioune Démo » ; courriel « Non renseigné » ; focus revenu sur « Modifier le compte » |
| `07-aucune-modification-1280x800.png` | Envoi sans changement : « Aucune modification à enregistrer. », sans appel au serveur |
| `08-roles-sans-changement-pas-de-rappel-1280x800.png` | Formulaire d'un chauffeur, rôles inchangés : aucun rappel sur les sessions sous les cases |
| `09-role-ajoute-rappel-sessions-1280x800.png` | Rôle « Support client » ajouté à un chauffeur : le rappel apparaît sous les rôles, en trois lignes courtes (sessions fermées à l'enregistrement, connexions en cours arrêtées au plus tard 5 minutes après, rôle retiré actif jusque-là ; tablette du chauffeur ; déconnexion de l'administrateur qui modifie son propre compte). La ligne sur la tablette n'apparaît que si le compte a le rôle Chauffeur ; le rappel disparaît si l'on revient aux rôles d'origine |
| `10-roles-modifies-sessions-fermees-1280x800.png` | Succès après changement de rôles (réponse `200` simulée) : « Compte modifié. Les rôles ont changé : les sessions de ce compte ont été fermées ; les connexions en cours s'arrêtent au plus tard dans 5 minutes. », annoncé par le volet ; sans changement de rôles, le message reste « Compte modifié. » (capture 06) |

## Méthode

- Back-office construit en local (`ng build --configuration development`) avec une session simulée (rôle `ADMIN`, « Administrateur Démo ») à la place de Keycloak, dans une copie hors du dépôt, servie depuis `http://localhost:4200` par le navigateur de capture. Cette substitution n'est pas versionnée.
- API simulée par le navigateur de capture (Playwright, Chromium) avec des données fictives : chauffeurs « Aliou Démo », « Modou Démo », « Ousmane Démo » (matricules `CH-DEMO-01` à `CH-DEMO-03`, permis `PERMIS-DEMO-0x`), « Awa Démo » (opératrice), « Fatou Démo » (gestionnaire de flotte et administratrice) ; numéros de la plage fictive `+221 77 000 00 1x` ; courriels en `example.invalid` ; référence de support `demo-trace-0001`.
- Réponses simulées : `200` avec le compte mis à jour pour la capture 06, `409` pour les captures 04 et 05.
- Contrôle à 1280 px : aucun défilement horizontal de la page.
- PNG sans métadonnées.
