# L0-H3 · Wave : gestes du 13 novembre 2026 (décision D8)

Issue : [#12](https://github.com/moustapha-abi/fidju/issues/12). Préparé le 12 novembre 2026 par l'agent `product-owner`. Fait suite à `L0-H3-formulaire-wave-business-10-novembre.md` et `L0-H3-relance-wave-7-novembre.md`. Aucun agent n'appelle, n'envoie de message, ne remplit de formulaire ni ne crée de compte.

## 1. Décision et échéance

- **D8 (ADR 0052, point 9)** : profil marchand Wave ouvert par M. THIAM, plus l'appel au service entreprises de Wave. C'est l'option C des fiches du 7 et du 10 novembre.
- **Date limite** (planning de référence, section 7.1) : vendredi 13 novembre.
- **État au 12 novembre** : aucun geste consigné dans #12 depuis le 1er novembre ; aucune réponse de Wave consignée.

## 2. Fait nouveau relevé le 12 novembre : liste blanche d'adresses IP irréversible

Source officielle : [docs.wave.com/checkout](https://docs.wave.com/checkout), section « IP Whitelisting ».

- La liste blanche limite l'accès à l'API aux adresses déclarées.
- **Dès la première adresse ajoutée, le contrôle s'active, et il ne peut pas être désactivé depuis le portail.**
- Toujours aucun environnement de test, aucune clé de test, aucune signature de webhook décrite sur cette page ; la seule clé d'exemple est de production (`wave_sn_prod_…`).

Conséquence pour l'équipe : une fois le compte ouvert, **personne n'ajoute d'adresse dans la liste blanche** avant que l'agent `devops` ait donné la liste complète (serveur de recette OVHcloud, futur serveur de production). Une liste incomplète couperait l'un des deux environnements sans retour possible par le portail. Consigne à transmettre à M. THIAM avec le message de la section 4.

## 3. Gestes de demain (dans l'ordre)

| # | Geste | Qui | Durée | Prérequis |
| --- | --- | --- | --- | --- |
| 1 | Envoyer le message de la section 4 à M. THIAM | titulaire | 2 min | aucun |
| 2 | Formulaire « Contacter l'équipe commerciale » de [wave.com/fr/business](https://www.wave.com/fr/business/), réponses de la fiche du 10 novembre (section 4) | M. THIAM, ou le titulaire pour le compte de Kanuuren | 10 min | adresse `contact@fidju.sn` |
| 3 | Appel au service entreprises : déroulé de `L0-H3-appel-wave-5-novembre.md` | titulaire | 5 min | aucun |
| 4 | Compte Wave sur la ligne de Kanuuren, vérification d'identité, demande de profil « Business » | M. THIAM | 20 min | ligne dédiée de Kanuuren (question 1) |
| 5 | Dépôt des pièces sur le portail Wave Business | M. THIAM | 20 min | extrait RCCM de moins de 3 mois, NINEA, statuts, pièce d'identité, justificatif du siège, RIB (liste non officielle, fiche du 7 novembre, section 3) |

Les gestes 2 et 3 ne dépendent de rien : ils peuvent être faits demain même si la ligne dédiée manque.

## 4. Message à M. THIAM, prêt (tutoiement, comme pour L0-H2)

> Bonjour Christian,
>
> Comme convenu, c'est toi qui ouvres le compte marchand Wave de Kanuuren SUARL. Trois choses, si possible avant la fin de la semaine :
>
> 1. le formulaire « Contacter l'équipe commerciale » sur wave.com/fr/business : je t'envoie le texte à coller ;
> 2. dans l'application Wave, sur la ligne de Kanuuren (pas ton numéro personnel) : vérification de ton identité, puis demande de passage en profil « Business » ;
> 3. sur le portail Wave Business : extrait RCCM de moins de 3 mois, NINEA, statuts, ta pièce d'identité, justificatif du siège et RIB de la société.
>
> Une fois le compte validé, n'ajoute aucune adresse IP dans la section développeur : l'équipe technique te donnera la liste complète, car Wave ne permet pas de revenir en arrière. Et ne communique aucun code ni mot de passe, ni à nous ni par téléphone.
>
> Moustapha

## 5. Questions au titulaire (réponse courte)

1. **Ligne dédiée** : le numéro de la société cité dans la demande D-U-N-S (+221 77 205 61 35) est-il une ligne de Kanuuren SUARL utilisable pour Wave, ou faut-il en ouvrir une ? (Le mobile personnel de M. THIAM reste exclu, réponse du 1er novembre.)
2. **Formulaire commercial** : envoyé par M. THIAM, ou par toi pour le compte de Kanuuren ?

## 6. Effet sur le lot 1

- Le paiement Wave du lot 1 se recette sur bouchon (planning, ligne L1-PAY-02). Le compte réel ne conditionne aucun critère de G2 démontré en recette ; il conditionne le pilote.
- Sans environnement de test officiel, l'agent `architecte` prépare la proposition d'ADR déjà annoncée (bouchon au lot 1, essai réel de faible montant par le titulaire avant le pilote). L'ajout de la liste blanche (section 2) y entre comme contrainte de déploiement pour l'agent `devops`.

## 7. Cases pour #12

- [x] Décision D8 consignée et gestes du 13 novembre décrits ; liste blanche IP irréversible relevée (12 novembre)
- [ ] Message envoyé à M. THIAM
- [ ] Formulaire commercial envoyé (date à consigner)
- [ ] Appel au service entreprises fait
- [ ] Ligne dédiée de Kanuuren SUARL
- [ ] Profil Business demandé dans l'application Wave
- [ ] Pièces déposées sur le portail Wave Business

— Équipe FIDJU (agent product-owner)

## 8. Complément du 13 novembre 2026 : délai de vérification et pièces lisibles

État à 07 h 40 (heure de Dakar) : aucun geste consigné dans #12 ; les gestes de la section 3 sont dus aujourd'hui.

Source non officielle, à confirmer pendant l'appel (geste 3) : [Kolonell, « Wave Business API onboarding, KYC timeline », 31 juillet 2026](https://kolonell.com/en/blog/wave-business-api-onboarding-kyc-timeline-2026).

| Point | Ce que dit la source | Usage pour FIDJU |
| --- | --- | --- |
| Pièces | RCCM, NINEA et pièce d'identité du gérant pour un compte entreprise vérifié | Déjà dans la liste du geste 5 |
| Délai | vérification en 3 à 10 jours ouvrés après dépôt d'un dossier complet | Dépôt le 13 novembre : compte vérifié entre le 18 et le 27 novembre |
| Refus | environ 15 % des demandes refusées, « almost always for missing or unreadable documents » | Scans en couleur, pages entières, RCCM de moins de 3 mois, nom identique sur toutes les pièces |
| Clé de test | « The Wave sandbox key is instant » | Contredit la documentation officielle relue le 12 novembre (aucun environnement de test) : ne pas s'y fier ; poser la question pendant l'appel |

Consigne ajoutée au message de la section 4, avant l'envoi à M. THIAM :

> Avant de déposer les pièces : scans en couleur et lisibles, pages entières, extrait RCCM de moins de 3 mois, même nom « KANUUREN SUARL » partout. Wave refuse surtout les dossiers incomplets ou illisibles.

Effet sur le planning : le compte réel n'est attendu pour aucun critère de G2 démontré en recette (section 6) ; un dépôt après le 20 novembre repousse la vérification au-delà de début décembre et réduit la marge avant le pilote.

### Cases pour #12

- [x] Délai de vérification et cause principale de refus relevés, consigne de lisibilité ajoutée (13 novembre)

— Équipe FIDJU (agent product-owner)

## 9. Complément du 14 novembre 2026 : webhooks de Wave, signature et adresses à accepter

État à 07 h 40 (heure de Dakar) : aucun geste de la section 3 consigné dans #12 ; la question 1 (ligne de Kanuuren) reste sans réponse. Le dépôt prévu le 13 novembre n'est pas confirmé : la vérification (3 à 10 jours ouvrés, section 8) part du jour du dépôt réel.

Source officielle : [docs.wave.com/webhook](https://docs.wave.com/webhook), relue le 14 novembre 2026. Elle répond à une partie de la liste des informations techniques de #12 (environnement de test, webhooks, signature).

| Point | Ce que dit Wave | Destinataire |
| --- | --- | --- |
| Signature | en-tête `Wave-Signature` avec `t=` (horodatage) et un ou plusieurs `v1=` ; HMAC-SHA256 de l'horodatage suivi du corps brut, avec le secret du webhook | agent `backend` (adaptateur Wave, L1-PAY-02) |
| Rejeu | rejeter une requête de plus de 5 minutes ; les exemples de Wave ne font pas ce contrôle | agent `backend`, test à prévoir |
| Secret | affiché une seule fois à l'enregistrement de l'URL (« you won't be able to see it again ») ; un commentaire de la même page dit qu'un représentant de Wave le fournit | M. THIAM ou le titulaire le saisit directement dans les secrets de recette ; jamais un agent |
| Méthode faible | « Shared Secret » en jeton `Bearer`, jugée moins sûre par Wave | à écarter : signature HMAC seule |
| Adresses de Wave | Wave demande d'accepter toutes ses plages d'adresses publiques, sinon des webhooks sont rejetés au hasard ; une plage nouvelle, `87.192.0.0/19`, est annoncée pour octobre 2026 | agent `devops` : pare-feu du serveur de recette, liste relue avant chaque mise en service |
| Test | aucun environnement de test ; « Webhook Tester » du portail Wave Business et évènement `test.test_event` | recette du webhook possible dès l'ouverture du compte, sans paiement réel |

Deux listes d'adresses distinctes, à ne pas confondre :

- **sortante** (section 2) : les adresses de nos serveurs, déclarées chez Wave ; irréversible ; personne n'y touche avant la liste de `devops` ;
- **entrante** (ce point) : les plages de Wave, acceptées par notre serveur pour recevoir les webhooks ; réversible, tenue par `devops`.

### Questions à ajouter à l'appel au service entreprises (geste 3)

1. Qui délivre le secret de signature du webhook : le portail, à l'enregistrement de l'URL, ou un représentant de Wave ?
2. Une clé d'API limitée au « Webhook Tester » ou à des montants de test existe-t-elle ?

### Cases pour #12

- [x] Signature des webhooks, contrôle du rejeu, plages d'adresses de Wave et outil de test relevés sur la documentation officielle (14 novembre)

## 10. Complément du 15 novembre 2026 : durée d'une session de paiement et erreurs de paiement

État à 07 h 40 (heure de Dakar) : rien de consigné dans #12 depuis le 1er novembre ; dépôt du dossier Wave non confirmé.

Source officielle : [Wave, « Checkout API »](https://docs.wave.com/checkout), consultée le 15 novembre 2026.

| Point | Ce que dit Wave | Destinataire |
| --- | --- | --- |
| Durée d'une session | « By default, checkout sessions expire 30 minutes after their creation » | titulaire (question 45 du point, ADR 0061, décision 6) ; agent `backend` (bouchon local) |
| Montant | positif, sans décimale en XOF ; aucun minimum publié | agent `backend` |
| Environnement de test | aucun mode de test, aucune clé de test sur la page | inchangé (section 9) : seul l'outil de test des webhooks |
| Erreurs d'un paiement refusé (`last_payment_error` du webhook) | `blocked-account`, `cross-border-payment-not-allowed`, `customer-age-restricted`, `insufficient-funds`, `kyb-limits-exceeded`, `payer-mobile-mismatch`, `payment-failure` | agent `backend` (motif d'échec, `failureReason`) ; agent `design` (texte affiché au passager) |
| Plafond du compte marchand | l'erreur `kyb-limits-exceeded` montre que des plafonds liés à la vérification du compte (KYB) refusent des paiements | titulaire : question à l'appel du geste 3 |

Effet pour la question 45 : avec la règle B, une fin de service refusée tant que le dernier paiement est `PENDING` dure au plus 30 minutes, puis la session passe à `EXPIRED`. L'attente maximale du chauffeur est donc bornée par Wave, sans réglage chez FIDJU.

### Question à ajouter à l'appel au service entreprises (geste 3)

3. Quels plafonds (par paiement, par jour, par mois) s'appliquent au compte marchand de Kanuuren SUARL après la vérification, et comment les relever ?

### Cases pour #12

- [x] Durée d'une session de paiement (30 minutes) et motifs d'échec relevés sur la documentation officielle (15 novembre)

— Équipe FIDJU (agent product-owner)

## 11. Complément du 17 novembre 2026 : fermer une session Wave et rembourser un paiement

État à 07 h 40 (heure de Dakar) : rien de consigné dans #12 depuis le 1er novembre ; dépôt du dossier Wave non confirmé ; question 1 (ligne de Kanuuren) sans réponse.

Fait du 16 novembre qui rend ce point utile : le titulaire a arbitré qu'un passager peut relancer son paiement en Orange Money sans bloquer la fin de service (#323, contrat 3.8.1 en #331). Une session Wave encore ouverte peut alors être payée en plus du paiement Orange Money.

Source officielle : [Wave, « Checkout API »](https://docs.wave.com/checkout), consultée le 17 novembre 2026.

| Point | Ce que dit Wave | Destinataire |
| --- | --- | --- |
| Fermer une session | `POST /v1/checkout/sessions/:id/expire` : « Expires an open Checkout Session, preventing it from being completed by any user » ; `409` si la session est déjà payée ou expirée | agent `architecte` (contrat 3.8.1 ou suivant : expirer la session Wave ouverte quand un autre moyen de paiement est lancé ou que les espèces sont encaissées) ; agent `backend` (adaptateur Wave) |
| Paiement en cours au moment de la fermeture | non documenté | titulaire : question 4 à l'appel du geste 3 |
| Rembourser | `POST /v1/checkout/sessions/:id/refund`, sans paramètre : remboursement total seulement ; un second appel ne crée pas de seconde opération | agent `backend` ; agent `architecte` (aucune route de remboursement au contrat) |
| Échec d'un remboursement | erreur `checkout-refund-failed` : paiement non réussi, compte du payeur bloqué, ou solde du compte marchand insuffisant | titulaire : garder un solde sur le compte Wave de Kanuuren ; question 5 à l'appel |
| Statuts | `checkout_status` : `open`, `complete`, `expired` ; `payment_status` : `processing`, `cancelled`, `succeeded` | agent `backend` (correspondance avec `PaymentStatus`) |
| Clé d'idempotence | non documentée ; `client_reference` (255 caractères) sert à relier la session à la course | agent `backend` : `client_reference` = identifiant du paiement FIDJU |

Effets à faire trancher plus tard (aucun n'est codé sans décision) :

1. Double paiement (Wave payé après un paiement Orange Money ou des espèces) : remboursement automatique, remboursement par l'administrateur, ou avoir. L'ADR 0009 (paiement après la course) ne le traite pas. Question à poser au titulaire quand l'agent `architecte` écrira la règle.
2. Le remboursement débite le solde marchand : sans solde, il échoue.

### Questions à ajouter à l'appel au service entreprises (geste 3)

4. Si un passager valide le paiement dans son application Wave au moment où nous fermons la session, le paiement passe-t-il ou est-il refusé ?
5. Un remboursement est-il possible sans limite de durée, et est-il facturé au marchand ?

### Cases pour #12

- [x] Fermeture d'une session, remboursement et statuts Wave relevés sur la documentation officielle (17 novembre)

— Équipe FIDJU (agent product-owner)

## 12. Point du 21 novembre 2026 : encaisser « de bout en bout » sans environnement de test Wave

État à 07 h 40 (heure de Dakar) : rien de consigné dans #12 depuis le 1er novembre ; dépôt du dossier Wave non confirmé ; décisions sur la ligne de Kanuuren (question 9 du point) et sur Orange Money (question 6) sans réponse.

### Fait relevé

[docs.wave.com/checkout](https://docs.wave.com/checkout) et [docs.wave.com/business](https://docs.wave.com/business), relues le 21 novembre 2026 : toujours aucun mode ni clé de test. Les annonces d'un « sandbox » Wave restent celles d'un prestataire ([Kolonell](https://kolonell.com/fr/blog/sandbox-paiement-wave-orange-money-dev-2026), non officielle), déjà écartées aux sections 8 et 9.

### Conflit à faire trancher

- Critère de sortie du lot 1 (dossier de conception, section 11) : une course commandée depuis l'app est « encaissée » de bout en bout.
- `CLAUDE.md` : clés de production de Wave interdites ; « uniquement leurs environnements de test ».
- Sans environnement de test, le critère ne peut être prouvé qu'avec le bouchon local, ou par un paiement réel. Les deux sources se contredisent : aucun agent ne tranche (règle de `CLAUDE.md`) ; décision du titulaire, puis ADR.

### Options

| Option | Ce qui est prouvé au lot 1 | Geste du titulaire | Recommandation |
| --- | --- | --- | --- |
| **A** | Bouchon local pour la CI et la recette ; avant le pilote, un essai réel unique en recette : 3 courses de 100 F payées par le titulaire avec son propre compte Wave, puis remboursées (`/refund`, section 11). Clé de production saisie par le titulaire seul dans l'environnement `recette`, révoquée ou réservée à la production après l'essai. | saisir la clé, payer 3 × 100 F, contrôler le remboursement (30 minutes) | **oui** |
| B | Bouchon seul ; le premier paiement réel a lieu le premier jour du pilote | aucun avant le pilote | non : premier échec possible devant un vrai passager |
| C | Attendre une réponse de Wave sur un environnement de test | relancer Wave (sections 3 à 9) | non : aucune réponse depuis le 1er novembre, aucune échéance |

Conditions de l'option A, à reprendre dans l'ADR par l'agent `architecte` :

1. Aucune clé de production ne passe par un agent ni par le dépôt ; elle vit dans les secrets de l'environnement `recette`, saisis par le titulaire (fiche de #75).
2. Liste blanche d'adresses IP (section 2, irréversible) : y déclarer d'emblée le serveur de recette et le serveur de production.
3. Seuls les comptes Wave du titulaire et de M. THIAM paient ; aucun passager réel.
4. Solde du compte marchand suffisant pour les 3 remboursements (section 11 : sans solde, le remboursement échoue).
5. Preuve jointe à la recette du lot 1 : identifiants des 3 sessions, statuts `succeeded` puis remboursés, webhooks signés reçus.

### Question au titulaire (réponse d'un mot)

Essai réel Wave avant le pilote, à 3 × 100 F remboursés, clé saisie par toi seul en recette : A (oui) / B (bouchon seul) / C (attendre Wave). Recommandation : A. Prérequis inchangé : compte marchand Wave ouvert.

### Cases pour #12

- [x] Conflit entre le critère « encaissée » du lot 1 et l'absence d'environnement de test Wave relevé, options et protocole d'essai réel préparés (21 novembre)
- [ ] Décision du titulaire sur l'essai réel, puis ADR par l'agent `architecte`

— Équipe FIDJU (agent product-owner)
