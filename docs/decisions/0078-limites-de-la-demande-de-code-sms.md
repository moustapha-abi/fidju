# 0078 — Limites de la demande de code SMS (`requestOtp`)

- Statut : acceptée
- Date : 5 décembre 2026
- Décideur : Moustapha, product owner titulaire. Réponse écrite du 5 décembre 2026, dans la session du point quotidien : « 8-B » (proposition demandée à l'agent `product-owner`), puis « Point 8 Ok » sur la proposition publiée le même jour dans la PR #515.
- Complète : ADR 0076, décision 1 (envoi asynchrone) ; ADR 0062 (plafond quotidien d'envois réels en recette, inchangé) ; question 2 de la PR #515 ; question 10 de `docs/api/README.md` pour ces trois paramètres.
- Numérotation : 0078 était libre sur `main` et sur les branches distantes le 5 décembre 2026 (dernière ADR : 0077, PR #518).

## Décision

| Paramètre | Valeur |
| --- | --- |
| Limite par adresse IP (`FIDJU_ANONYMOUS_REQUEST_OTP_PER_IP_LIMIT`, `_WINDOW`) | 20 demandes par 15 minutes |
| Limite globale de SMS de code (`FIDJU_ACCOUNT_OTP_GLOBAL_SMS_LIMIT`, `_WINDOW`) | 100 SMS par heure |
| Durée minimale de réponse (`FIDJU_ACCOUNT_OTP_MIN_RESPONSE_TIME`) | 2 s, applicable une fois l'envoi asynchrone (ADR 0076, décision 1) livré |

Motifs : beaucoup d'abonnés mobiles partagent une même adresse IP chez les opérateurs ; la limite globale borne le coût et le débit d'un abus pour un pilote de 8 tricycles. Valeurs à revoir après un mois de données réelles.

## Conséquences

- Tant que l'envoi reste synchrone, le minimum technique de 9 s (`read-timeout` + 1 s) s'impose et `requestOtp` reste fermée en recette (avis `conformite` du 4 décembre sur #515).
- Agent `devops` : valeurs dans la configuration de recette après la livraison de l'envoi asynchrone et de la réserve R5 (#516).
- Agent `architecte` : ces trois paramètres sortent de la question 10.
- Les autres paramètres du code SMS (longueur, validité, délai de renvoi, essais avant blocage) restent ouverts.
- Aucune autre ADR n'est modifiée.
