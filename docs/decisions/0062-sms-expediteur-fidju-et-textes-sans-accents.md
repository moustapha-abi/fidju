# 0062 — SMS : expéditeur « Fidju », textes sans accents, pas de liste d'adresses IP, crédit de test de 80 SMS

- Statut : acceptée
- Date : 13 novembre 2026
- Décideur : Moustapha, product owner titulaire. Message écrit du 13 novembre 2026, 22 h 23 (heure de Dakar), dans la conversation de travail avec l'agent `product-owner`, en réponse à six questions numérotées sur LAfricaMobile : « le sender id déclaré c'est "Fidju" , 2-non, 3- ça passe mais risque d'augmenter le cout donc on ecrit sans accent, 4-Oui, 5- j'ai fourni le rccm de kanureen, 6) il reste 80 sms donc à utiliser avec parcimonie ». La question 1 (adresse de l'API) n'a pas reçu de réponse (décision 5).
- Remplace en partie (le texte de l'ADR citée n'est pas modifié) : ADR 0061, décision 2, sur la valeur de l'expéditeur : elle est exactement « Fidju », casse comprise, et non « FIDJU ». Le reste de l'ADR 0061 (pas de préfixe dans le texte, pas de sous-compte, ABI contractant, écrit de Kanuuren SUARL avant tout SMS réel) reste en vigueur.
- Complète : ADR 0052 (fournisseur SMS, D5), ADR 0057 (français seul).
- Numérotation : 0062 était libre sur `main` le 13 novembre 2026 (dernière ADR : 0061).
- Issues : #18 (fournisseur SMS), #90 (connexion).

## Contexte

L'ADR 0061 fixe l'expéditeur des SMS à « FIDJU ». Six questions ont été posées au titulaire sur la demande faite à LAfricaMobile (adresse de l'API, liste d'adresses IP autorisées, accents, expéditeur actif chez les opérateurs, pièce exigée, crédit de test). Il a répondu à cinq le 13 novembre 2026, 22 h 23 ; l'adresse de l'API n'a pas reçu de réponse.

## Décision

1. **L'expéditeur des SMS est exactement « Fidju »** (question « sender id déclaré »). Réponse : « le sender id déclaré c'est "Fidju" ». C'est la valeur déclarée chez LAfricaMobile, casse comprise ; elle remplace « FIDJU » pour l'expéditeur seul (la marque reste « FIDJU »). Le nom est actif chez les opérateurs (réponse « Oui » à la question 4, expéditeur déjà actif chez Orange, Free et Expresso) : la condition « aucun SMS réel avant la validation du nom » de l'ADR 0061 est levée pour l'opérateur ; les autres conditions de l'ADR 0061 (écrit de Kanuuren SUARL, étape S6 du planning) restent. La valeur est un paramètre de l'adaptateur, jamais une valeur du code. Pièce fournie à LAfricaMobile pour un expéditeur au nom d'une marque qui n'est pas celle d'ABI : le RCCM de Kanuuren SUARL (réponse à la question 5 : « j'ai fourni le rccm de kanureen »).
2. **Les textes des SMS sont écrits sans accents ni caractères hors de l'alphabet GSM 03.38 de base**. Réponse : « ça passe mais risque d'augmenter le cout donc on ecrit sans accent ». LAfricaMobile accepte les accents, mais un caractère hors de l'alphabet de base fait passer le SMS en codage Unicode : 70 caractères par SMS au lieu de 160 en 7 bits, donc un coût plus élevé. La règle s'applique aux gabarits de SMS du cœur et au texte du code de connexion. Elle est vérifiée par un test automatique qui échoue sur tout caractère hors de l'alphabet GSM 03.38 de base (les caractères de l'extension, comme `[ ] { } \ ^ ~ | €`, comptent double et sont évités). Les textes des apps et du back-office gardent leurs accents : seuls les SMS sont concernés. La règle du français seul (ADR 0057) est inchangée.
3. **Pas de liste d'adresses IP autorisées chez LAfricaMobile** (question 2). Réponse : « 2-non » : LAfricaMobile n'exige pas de liste d'adresses IP autorisées. Aucune adresse du serveur n'est à déclarer chez le fournisseur.
4. **Le crédit de test est de 80 SMS**, « à utiliser avec parcimonie » (question 6). Mesures techniques proposées par l'équipe pour l'économiser, présentées comme une proposition, que le titulaire peut modifier :
   - en recette, envoi réel seulement vers une liste fermée de numéros de test tenue hors du dépôt (secret de recette) ;
   - un plafond quotidien d'envois réels, paramétrable ;
   - tout autre envoi est refusé et journalisé (sans le numéro en clair ni le code) ; l'ADR 0061 réserve le faux fournisseur au profil `dev` (D5) : l'y ajouter en recette serait un écart à D5, à décider par le titulaire (voir « Ce qui reste ouvert ») ;
   - un plan de test qui liste les envois réels prévus : premier SMS, code de connexion, accusé de réception.
   La liste fermée est un filtre sur l'envoi, non un contournement de la connexion : un numéro de la liste reçoit un vrai code par SMS réel ; aucun code fixe ni numéro qui évite le SMS n'est accepté (D5 inchangé).
5. **L'adresse de l'API est `https://lamsms.lafricamobile.com/api`, d'après les exemples de la documentation, non confirmée par LAfricaMobile** (question 1 sans réponse). C'est un paramètre de configuration, pas une constante du code. Elle est à confirmer par ABI auprès de LAfricaMobile.

## Ce que cette ADR ne décide pas

- La valeur du plafond quotidien d'envois réels en recette.
- Le tarif d'un SMS ni le prix du crédit au-delà des 80 SMS (à relever par ABI ; recharge : geste d'ABI).
- Le délai de livraison et les accusés de réception du fournisseur, à relever par ABI.

## Ce qui reste ouvert

- **Adresse de l'API** : non confirmée par LAfricaMobile ; ABI confirme ou corrige la valeur du paramètre.
- **Faux fournisseur en recette** : la proposition de la décision 4 (« refusé ou faux fournisseur ») contredit l'ADR 0061 et D5 si elle autorise le faux fournisseur en recette. Recommandation : refuser et journaliser, sans faux fournisseur en recette. Réponse d'un mot attendue du titulaire.
- **Crédit de 80 SMS** : suffisant pour les envois prévus du plan de test de S4 et S5 ; insuffisant pour des tests répétés. Le crédit d'essai de « quelques centaines de SMS » du planning (S3) n'est plus tenable : une recharge est un geste d'ABI.
- **Écrit de Kanuuren SUARL** et registre : inchangés (ADR 0061, décision 2).

## Conséquences

- **Agent `backend`** : adaptateur LAfricaMobile avec expéditeur « Fidju », adresse de l'API et identifiants en paramètres ; gabarits de SMS sans accents ; test qui échoue sur tout caractère hors de l'alphabet GSM 03.38 de base, y compris pour le texte du code de connexion ; en recette, liste fermée de numéros de test et plafond quotidien d'envois réels, tout autre envoi refusé et journalisé ; adresse de rappel (accusés de réception) protégée par un jeton secret ; aucune liste d'adresses IP à gérer.
- **Agent `devops`** : fiche de saisie des secrets de recette : identifiant et mot de passe du compte d'ABI, saisis par le titulaire ou ABI, jamais par un agent ; liste fermée de numéros de test tenue hors du dépôt (secret de recette) ; jeton secret de l'adresse de rappel.
- **Agent `conformite`** : registre des traitements : LAfricaMobile, sous-traitant ultérieur d'ABI ; contenu des SMS (code de connexion et messages d'étape, sans donnée de course superflue) ; liste fermée de numéros de test, donnée personnelle de l'équipe tenue hors du dépôt.
- **Agent `product-owner`** : stories L1-NOT-01 et L1-ACC-01 de `docs/backlog/lot-1.md` et planning (`docs/backlog/planning-lot-1.md`, étapes S1 à S6, D10, R5) mis à jour par la présente pull request ; « FIDJU » remplacé par « Fidju » partout où il s'agit de la valeur de l'expéditeur ; le point quotidien porte la question du faux fournisseur.
- **Agent `qa`** : plan de test des envois réels (80 SMS au plus) ; test du codage 7 bits.
- **Agent `design`** : les exemples de SMS du prototype sont écrits sans accents.
- **ABI (geste humain)** : confirmer l'adresse de l'API auprès de LAfricaMobile ; recharger le crédit si besoin.

## Contradictions relevées pendant la rédaction

1. L'ADR 0061 écrit « FIDJU » pour l'expéditeur ; la valeur déclarée est « Fidju ». La présente ADR tranche.
2. L'ADR 0061 et la story L1-ACC-01 excluent tout « numéro de test » en recette (D5) ; la décision 4 prévoit une liste fermée de numéros de test. Lecture retenue : la liste filtre les destinataires de SMS réels et ne contourne pas la connexion.
