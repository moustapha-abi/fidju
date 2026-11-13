# 0062 — SMS : expéditeur « Fidju », textes sans accents, pas de liste d'adresses IP, crédit de test de 80 SMS

- Statut : acceptée
- Date : 13 novembre 2026
- Décideur : Moustapha, product owner titulaire. Message écrit du 13 novembre 2026, 22 h 23 (heure de Dakar), dans la conversation de travail avec l'agent `product-owner`, en réponse à six questions numérotées sur LAfricaMobile : « le sender id déclaré c'est "Fidju" , 2-non, 3- ça passe mais risque d'augmenter le cout donc on ecrit sans accent, 4-Oui, 5- j'ai fourni le rccm de kanureen, 6) il reste 80 sms donc à utiliser avec parcimonie ». La question 1 (adresse de l'API) n'a pas reçu de réponse (décision 5).
  - Le même soir, réponse au choix sur les envois en recette vers un numéro hors de la liste fermée : « Refuser et journaliser (Recommandé) » (autre option proposée : « Faux fournisseur »).
- Remplace en partie (le texte de l'ADR citée n'est pas modifié) : ADR 0061, décision 2, sur la valeur de l'expéditeur : elle est exactement « Fidju », casse comprise, et non « FIDJU ». Le reste de l'ADR 0061 (pas de préfixe dans le texte, pas de sous-compte, ABI contractant, écrit de Kanuuren SUARL avant tout SMS réel) reste en vigueur.
- Complète : ADR 0052 (fournisseur SMS, D5), ADR 0057 (français seul).
- Numérotation : 0062 était libre sur `main` le 13 novembre 2026 (dernière ADR : 0061).
- Issues : #18 (fournisseur SMS), #90 (connexion).

## Contexte

L'ADR 0061 fixe l'expéditeur des SMS à « FIDJU ». Six questions ont été posées au titulaire sur la demande faite à LAfricaMobile (adresse de l'API, liste d'adresses IP autorisées, accents, expéditeur actif chez les opérateurs, pièce exigée, crédit de test). Il a répondu à cinq le 13 novembre 2026, 22 h 23 ; l'adresse de l'API n'a pas reçu de réponse.

## Décision

1. **L'expéditeur des SMS est exactement « Fidju »**. La phrase « le sender id déclaré c'est "Fidju" » ouvre le message du titulaire ; elle ne répond à aucune des six questions (la question 1 portait sur l'adresse de l'API). C'est la valeur déclarée chez LAfricaMobile, casse comprise ; elle remplace « FIDJU » pour l'expéditeur seul (la marque reste « FIDJU »). Le nom est actif chez les opérateurs : réponse « 4-Oui » à la question 4, que l'agent `product-owner` avait posée ainsi : « expéditeur déjà actif chez Orange, Free et Expresso ? » (la réponse elle-même ne nomme aucun opérateur). La condition de l'ADR 0061, « Aucun SMS de test réel n'est envoyé avant la validation du nom « FIDJU » par l'opérateur », est donc levée pour l'opérateur. **Les autres conditions de l'ADR 0061 restent : l'écrit de Kanuuren SUARL est exigé avant tout SMS vers un numéro réel, y compris le premier SMS de test (S4) et le téléphone d'un membre de l'équipe ; l'étape S6 (registre, politique) est exigée avant tout SMS vers un passager réel.** L'écrit nomme l'expéditeur avec sa valeur exacte, « Fidju ». La valeur est un paramètre de l'adaptateur, jamais une valeur du code. Pièce fournie à LAfricaMobile pour un expéditeur au nom d'une marque qui n'est pas celle d'ABI : le RCCM de Kanuuren SUARL (réponse à la question 5 : « j'ai fourni le rccm de kanureen »).
2. **Les textes des SMS sont écrits sans lettre accentuée et sans caractère hors de l'alphabet GSM 03.38 de base**. Réponse : « ça passe mais risque d'augmenter le cout donc on ecrit sans accent ». LAfricaMobile accepte les accents, mais un caractère hors de l'alphabet de base fait passer le SMS en codage Unicode : 70 caractères par SMS au lieu de 160 en 7 bits, donc un coût plus élevé. La règle s'applique aux gabarits de SMS du cœur et au texte du code de connexion. Elle est vérifiée par un test automatique qui échoue sur **toute lettre accentuée**, y compris celles qui font partie de l'alphabet GSM de base (é, è, à, ù, ì, ò, É, Ç : elles tiennent en 7 bits, mais le titulaire demande « on ecrit sans accent »), et sur tout caractère hors de l'alphabet GSM 03.38 de base (les caractères de l'extension, comme `[ ] { } \ ^ ~ | €`, comptent double et sont évités). La règle est donc : alphabet GSM de base, sans lettres accentuées. Le relecteur des gabarits vérifie le sens des mots sans accent (« a » pour « à », « ou » pour « où »). Les textes des apps et du back-office gardent leurs accents : seuls les SMS sont concernés. La règle du français seul (ADR 0057) est inchangée.
3. **Pas de liste d'adresses IP autorisées chez LAfricaMobile** (question 2). Réponse : « 2-non » : LAfricaMobile n'exige pas de liste d'adresses IP autorisées. Aucune adresse du serveur n'est à déclarer chez le fournisseur.
4. **Le crédit de test est de 80 SMS**, « à utiliser avec parcimonie » (question 6). Mesures techniques proposées par l'équipe pour l'économiser, présentées comme une proposition, que le titulaire peut modifier :
   - en recette, envoi réel seulement vers une liste fermée de numéros de test tenue hors du dépôt (secret de recette) ;
   - un plafond quotidien d'envois réels, paramétrable ;
   - **refus par défaut** : une liste absente ou vide, ou un plafond non paramétré, ne déclenche aucun envoi réel ;
   - tout autre envoi est refusé et journalisé ; le journal ne contient ni le code ni le numéro en clair : numéro masqué (au plus les deux derniers chiffres) ou empreinte HMAC à clé secrète, jamais un simple hachage ; la réponse à l'app est la même que pour une erreur du fournisseur, elle ne révèle pas l'appartenance à la liste, et aucun code n'est créé pour une demande refusée ;
   - la liste ne contient que des numéros, sans nom ; elle est supprimée à la fin de la recette ; chaque testeur dont le numéro y figure en est informé, et son compte de recette est supprimé à la fin ;
   - pas de faux fournisseur en recette, qui reste réservé au profil `dev` (D5, ADR 0052 ; ADR 0061, décision 2) : réponse écrite du titulaire du 13 novembre 2026, au choix entre deux options : « Refuser et journaliser (Recommandé) » ;
   - un plan de test qui liste les envois réels prévus : premier SMS, code de connexion, accusé de réception.
   La liste fermée est un filtre sur l'envoi, non un contournement de la connexion : un numéro de la liste reçoit un vrai code par SMS réel ; aucun code fixe ni numéro qui évite le SMS n'est accepté (D5 inchangé).
5. **L'adresse de l'API est `https://lamsms.lafricamobile.com/api`, d'après les exemples de la documentation, non confirmée par LAfricaMobile** (question 1 sans réponse). C'est un paramètre de configuration, pas une constante du code. Elle est à confirmer par ABI auprès de LAfricaMobile.

## Ce que cette ADR ne décide pas

- La valeur du plafond quotidien d'envois réels en recette.
- Le tarif d'un SMS ni le prix du crédit au-delà des 80 SMS (à relever par ABI ; recharge : geste d'ABI).
- Le délai de livraison et les accusés de réception du fournisseur, à relever par ABI.

## Ce qui reste ouvert

- **Adresse de l'API** : non confirmée par LAfricaMobile ; ABI confirme ou corrige la valeur du paramètre.
- **Crédit de 80 SMS** : suffisant pour les envois prévus du plan de test de S4 et S5 ; insuffisant pour des tests répétés. Le crédit d'essai de « quelques centaines de SMS » du planning (S3) n'est plus tenable : une recharge est un geste d'ABI.
- **Écrit de Kanuuren SUARL** (clause M12 ou mandat) : exigé avant S4 et avant tout SMS vers un numéro réel ; signature humaine ; registre : inchangé (ADR 0061, décision 2).
- **Questions que ABI pose à LAfricaMobile** : pays d'hébergement et de traitement ; durée de conservation des messages (la console garde le texte, donc les codes) ; absence de réutilisation des messages ; possibilité d'une adresse de rappel (`ret_url`) en HTTPS ; identifiants propres à FIDJU, ou à défaut accès à la console limité avec double authentification si le compte d'ABI sert d'autres produits (ADR 0061, décision 2) ; liste d'adresses IP proposée en option, même non exigée (défense en profondeur) ; confirmation de l'adresse de l'API.
- **Accusé de réception du SMS du code** : option de ne pas en demander (décision au plan de test, qui prévoit un accusé).

## Conséquences

- **Agent `backend`** : adaptateur LAfricaMobile avec expéditeur « Fidju », adresse de l'API et identifiants en paramètres ; gabarits de SMS sans accents ; test qui échoue sur toute lettre accentuée et sur tout caractère hors de l'alphabet GSM 03.38 de base, y compris pour le texte du code de connexion ; en recette, liste fermée de numéros de test et plafond quotidien d'envois réels, refus par défaut, tout autre envoi refusé et journalisé (décision 4) ; aucune liste d'adresses IP à gérer. Règles de sécurité :
  - **Appels sortants** : adresse de l'API validée au démarrage (HTTPS obligatoire hors `dev`, `http` refusé, certificat vérifié, aucun repli) ; aucune journalisation des corps ni des en-têtes du client HTTP, même en `DEBUG` ; mot de passe masqué dans tout `toString`, message d'erreur ou trace ; `/credits` appelé en `POST` seulement (un `GET` mettrait le mot de passe dans l'URL). Comme il n'y a pas de liste d'adresses IP, une fuite de l'identifiant et du mot de passe permettrait d'envoyer des SMS sous le nom « Fidju » : en cas de fuite, ABI change le mot de passe (geste humain).
  - **Adresse de rappel des accusés** : LAfricaMobile l'appelle en `GET`, sans signature, avec `push_id`, `ret_id`, `to`, `status` et `text` ; l'URL contient donc le numéro, le texte (le code de connexion) et le jeton. Règles : HTTPS seulement ; jeton aléatoire d'au moins 128 bits, comparé en temps constant, jamais journalisé ; journal d'accès désactivé ou URL masquée pour cette route, au proxy comme dans l'application ; `to` et `text` ignorés, jamais stockés ni journalisés ; rattachement par un `ret_id` aléatoire et opaque (ni identifiant de compte, ni numéro) ; réponse neutre (même statut, corps vide, que le jeton soit bon ou non et que le `ret_id` soit connu ou non) ; traitement idempotent ; limite de débit. Option : ne pas demander d'accusé pour le SMS du code.
- **Agent `devops`** : fiche de saisie des secrets de recette : identifiant et mot de passe du compte d'ABI, saisis par le titulaire ou ABI, jamais par un agent ; liste fermée de numéros de test tenue hors du dépôt (secret de recette) ; jeton secret de l'adresse de rappel ; journal d'accès du proxy masqué ou coupé pour la route de rappel.
- **Agent `conformite`** : registre des traitements : LAfricaMobile, sous-traitant ultérieur d'ABI ; contenu des SMS (code de connexion et messages d'étape, sans donnée de course superflue) ; liste fermée de numéros de test, donnée personnelle des testeurs tenue hors du dépôt, avec leur information et la suppression de la liste en fin de recette ; ligne T6 du registre (« faux fournisseur en développement et en recette ») à corriger ; la politique peut dire que les SMS arrivent sous le nom « Fidju » et que FIDJU ne demande jamais le code.
- **Agent `product-owner`** : stories L1-NOT-01 et L1-ACC-01 de `docs/backlog/lot-1.md` et planning (`docs/backlog/planning-lot-1.md`, étapes S1 à S6, D10, R5) mis à jour par la présente pull request ; « FIDJU » remplacé par « Fidju » partout où il s'agit de la valeur de l'expéditeur .
- **Agent `qa`** : plan de test des envois réels (80 SMS au plus) ; test du codage 7 bits et du rejet des lettres accentuées.
- **Agent `design`** : les exemples de SMS du prototype sont écrits sans accents.
- **ABI (geste humain)** : confirmer l'adresse de l'API auprès de LAfricaMobile ; recharger le crédit si besoin.

## Contradictions relevées pendant la rédaction

1. L'ADR 0061 écrit « FIDJU » pour l'expéditeur ; la valeur déclarée est « Fidju ». La présente ADR tranche.
2. L'ADR 0061 et la story L1-ACC-01 excluent tout « numéro de test » en recette (D5) ; la décision 4 prévoit une liste fermée de numéros de test. Lecture retenue : la liste filtre les destinataires de SMS réels et ne contourne pas la connexion.
