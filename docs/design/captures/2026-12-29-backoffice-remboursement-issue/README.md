# Issue d'un remboursement « à vérifier » notée par le support (L1-PAY-03, #813)

Captures du prototype (parcours 17), back-office à 1280 × 800 et au zoom 200 % (fenêtre de 640 × 400), données fictives. Script : `../../apercus/capturer-remboursement-issue.js` ; résultats des contrôles : `controles.json`. Proposition 80 de `../../README.md`.

| Fichier | État |
| --- | --- |
| `01` à `03` | Bandeau du support : un remboursement, deux, liste illisible |
| `04`, `05` | À vérifier : renvois en cours, puis à noter |
| `06` | Vue de l'administrateur, sans saisie |
| `07` à `10` | Saisie vide, incomplète, « remboursé », « pas remboursé » |
| `11`, `12`, `13` | Confirmations et envoi |
| `14`, `15` | Issue notée « Effectué » |
| `16`, `17` | Issue notée « Échec » |
| `18`, `19` | Refus 409, puis course relue |
| `20` à `22` | Refus 422, 400, 404 |
| `23` à `26` | Réponse non reçue, erreur 500, accès refusé, réseau coupé |
| `30` à `35` | Zoom 200 % ; `-bas` : même écran défilé jusqu'aux boutons |

## Libellés

Fichier du prototype : `../../prototype/js/i18n-remboursement-issue.js` (clés `bo.ri.*`, à ajouter sous `rides.detail.refunds` dans `backoffice/src/app/i18n/fr.json`).

Textes déjà livrés à modifier :

| Clé livrée | Texte proposé |
| --- | --- |
| `unconfirmedHelp` | Selon l'état : `bo.ri.aideRenvois`, `bo.ri.aideSupport`, `bo.ri.aideAutre` |
| `blocked.unconfirmed` | `bo.ri.bloque` : « Un remboursement est à vérifier : aucune autre demande tant que son issue n'est pas connue. » |

`bo.ri.causeSupport` porte « [à fixer] » (question 2 de la proposition 80) : ce repère ne va pas dans le code.
