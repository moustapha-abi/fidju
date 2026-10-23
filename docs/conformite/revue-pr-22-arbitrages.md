# Revue conformité — PR #22 « Arbitrages du 23 octobre »

Agent `conformite` · 23 octobre 2026 · avis préparatoire, à valider par le product owner et un juriste ; il ne remplace pas la relecture humaine ni l'accord écrit du product owner titulaire (ADR 0008).

## Périmètre

- PR #22 « Arbitrages du 23 octobre : ADR 0009 à 0013, contrat 2.0.0, backlog du lot 1 », branche `lot0/arbitrages-23-octobre`, labels `validation-humaine` et `lot-0`.
- Revu au commit de tête `7e6744e`, sur la base `origin/main` `a60bf10` (`git diff origin/main...HEAD`).
- Fichiers : `docs/decisions/0009` à `0013`, `docs/api/openapi.yaml` (2.0.0), `docs/api/websocket.md`, `docs/api/README.md`, `docs/backlog/lot-0.md`, `docs/backlog/lot-1.md`, `docs/conception/dossier-conception.md`.
- Référentiels : `CLAUDE.md` (ADR 0008, boucle de revue Codex), `.claude/agents/conformite.md`, revue précédente `docs/conformite/revue-contrat-api-v1.md`, ADR 0001 à 0013, dossier de conception (section 8), OWASP API Security Top 10 (2023), OWASP Mobile Top 10 (2024) pour la tablette.
- Hors périmètre : les deux remarques Codex P1 ouvertes sur cette PR (correction du kilométrage par le gestionnaire, fusion d'un paiement remboursé dans `websocket.md`), à traiter par l'architecte dans la boucle Codex.
- `docs/conformite/registre-traitements.md` n'existe pas encore (L0-07) : il n'est pas créé par cette revue. Les traitements à y porter sont listés en R12.

## Suivi des constats de la revue précédente

| # | Statut | Ce que change la PR #22 |
| --- | --- | --- |
| B1 | Aggravé | `listUnpaidRides` (`OPERATOR`, `FLEET_MANAGER`, `SUPPORT`, `ADMIN`) renvoie l'objet `Ride` complet (numéro du passager, départ, arrivée), sans limite d'ancienneté. `ADMIN`, qui n'avait pas accès aux courses, lit désormais `listUnpaidRides`, `listRidePayments` et `getPayment`. `getRideReceipt` est ouvert à `OPERATOR` sans restriction. La contradiction avec le dossier §8 (« historique de trajet visible du passager et du support habilité ») demeure. |
| B2 | Inchangé | `verifyOtp` exige toujours `Idempotency-Key` et la description générale mémorise toujours le corps de réponse, donc les jetons. |
| B3 | Inchangé | Amélioration : le code SMS est réservé aux passagers (ADR 0010), ce qui ferme la prise de contrôle d'un compte chauffeur ou back-office par SMS. Le périmètre du blocage et les plafonds par adresse IP et globaux restent absents. |
| B4 | Partiellement traité | L1-PAY-02 exige désormais qu'une notification dont le montant diffère du montant dû ne fasse pas passer la course à `PAYEE`. Le contrat (`receiveWaveWebhook`, tag `payment`) ne l'écrit pas, ni le rapprochement avec la session de paiement, ni la devise, ni la fenêtre d'horodatage. La même route traitera les notifications de remboursement : même exigence. |
| B5 | Inchangé | Aucune route ni story pour l'accès et la suppression du compte passager ; l'ADR 0013 ajoute six fonctions au lot 1 mais pas celle-ci. |
| C1 | Inchangé | Les neuf opérations citées n'ont pas été précisées. Les nouvelles opérations le sont correctement (`getRideReceipt`, `sendRideReceiptSms`, `listMyPlannedShifts`, `getTabletReportingConfig`, `closeShift`). |
| C2 | Aggravé | `ShiftOpen.vehicleId` et `PositionPoint.source` restent déclarés par le client. Avec l'ADR 0010, un matricule et un mot de passe suffisent, par le client public de l'app chauffeur, depuis n'importe quel appareil ; avant, il fallait au moins le téléphone qui recevait le SMS. La recommandation 6 de la revue précédente n'est pas reprise. Voir C11. |
| C3 | Aggravé, reclassé bloquant (B9) | Avec l'ADR 0009, `TERMINEE` devient l'état d'attente du paiement, sans borne pour une course non payée : le numéro du passager reste visible du chauffeur pendant toute cette durée. |
| C4 | Inchangé | Le même mode de diffusion est reproduit pour `OFF_DUTY_MOVEMENT` (B6) et `OFF_SCHEDULE_SHIFT` (C18). |
| C5 | Partiellement traité | Les positions hors service sont exclues des diffusions en direct et des routes de dernière position, conformément à l'ADR 0011. `SUPPORT` et `ADMIN` gardent le suivi en direct de la flotte. |
| C6 | Inchangé | — |
| C7 | Partiellement traité | Le dossier §8 étend le journal d'audit (codes promotionnels, dossier chauffeur) et chaque route du dossier chauffeur est journalisée. L'accès aux trajets n'est toujours journalisé que pour `SUPPORT` ; la nouvelle route `listUnpaidRides` ne l'est pas. |
| C8 | Inchangé | — |
| C9 | Inchangé | — |
| C10 | Partiellement traité, aggravé sur un point | `sendRideReceiptSms` déclare `429`. En revanche, `createPriceEstimate` accepte désormais `promoCode` sans limitation de débit, et ses erreurs distinguent code inconnu, épuisé et limite atteinte : les codes peuvent être devinés par essais successifs. |
| R1 | Confirmé | Points conformes complétés en R7. |
| R2 | Partiellement traité | Chaque position porte sa catégorie (en service, hors service), ce qui permet des durées distinctes. Aucune durée n'est fixée ; s'y ajoutent : positions hors service, pièces du dossier chauffeur (y compris remplacées), alertes de circulation hors service, reçus, remboursements, usages des codes. |
| R3 | Inchangé | Le client d'une course opérateur reçoit aussi son reçu par SMS (R11). |
| R4 | Inchangé | — |
| R5 | Inchangé | L'exemple `PAYMENT_STATUS_CHANGED` garde `amountXof: 0` sur un paiement `FAILED`, alors que `Payment.amountXof` vaut désormais « le montant dû de la course » pour un paiement mobile. |
| R6 | Inchangé | — |

## Nouveaux constats

### Bloquant avant mise en production

| # | Emplacement | Constat et impact | Règle |
| --- | --- | --- | --- |
| B6 | `websocket.md` 3.3 et 4 ; `listAlerts`, `getAlert` ; `Alert.position` ; tag `tracking`, règle 4 | L'alerte `OFF_DUTY_MOVEMENT` porte le nom du chauffeur du dernier service et sa position est mise à jour à chaque point hors service (`ALERT_UPDATED`). Elle est diffusée à `OPERATOR`, `FLEET_MANAGER`, `SUPPORT` et `ADMIN` et reste consultable sans limite. Cela revient à un suivi en direct hors service par quatre rôles, alors que l'ADR 0011 et L1-TRK-03 visent une alerte « au gestionnaire » : contradiction entre l'ADR et le contrat, que le contrat doit corriger. Tous les points hors service des heures d'ouverture sont conservés, même sans déplacement. Les préalables de l'ADR ne sont pas remplis : la note d'information des chauffeurs n'existe pas (`docs/conformite/information-chauffeurs.md`), la durée de conservation n'est pas fixée et la déclaration CDP n'est pas préparée. Enfin, le lieu de stationnement des tricycles hors service n'est pas connu : si un chauffeur garde le tricycle chez lui, ces positions décrivent sa vie privée. | ADR 0011 « Minimisation » ; dossier §8 ; `CLAUDE.md` « Sources de vérité » ; loi n° 2008-12 (proportionnalité, information préalable) |
| B7 | README, question 8 ; L1-ACC-02, question « expiration pendant un service ouvert » ; L1-TRK-01, question « le service ouvert prime » ; `submitPositions` (points `TABLET` rattachés au service ouvert) ; `/topic/fleet/positions` | Aucune fermeture forcée ni automatique d'un service. Un service oublié, ou une session expirée sans fermeture, laisse le véhicule « en service » : positions à la cadence de service, diffusées en direct et rattachées au chauffeur, y compris en dehors des heures d'ouverture et de son temps de travail réel. La proposition « la session n'expire pas tant qu'un service est ouvert » contredit l'ADR 0010 et laisse la tablette partagée ouverte au nom d'un chauffeur absent : encaissements et courses imputés à la mauvaise personne. Pas de remise de caisse tant que le service reste ouvert (ADR 0012). | Grille `conformite` « positions collectées uniquement pendant le service » ; ADR 0010, 0011 ; OWASP API2 |
| B8 | L1-DRV-03 ; `uploadDriverDocument`, `downloadDriverDocumentFile` (`FLEET_MANAGER`, `ADMIN`) ; `DriverDocumentType.ID_CARD` ; statut `REPLACED` | La copie et le numéro de la pièce d'identité sont conservés sans finalité établie (la capacité à conduire relève du permis), sans durée de conservation, et les pièces `REPLACED` restent conservées sans limite. `ADMIN`, rôle d'administration technique qui peut être tenu par le prestataire, accède aux fichiers. Le traitement d'un numéro national d'identification pourrait relever d'un régime d'autorisation préalable de la CDP plutôt que d'une simple déclaration : point à vérifier par le juriste avant toute collecte. | Dossier §8 « Minimisation » ; ADR 0013 ; loi n° 2008-12 |
| B9 | Ex-C3 : `PassengerSummary`, `getRide`, `websocket.md` 3.4 et 5 (relecture par la tablette d'une course `TERMINEE`) | Le chauffeur voit le numéro du passager de `ACCEPTEE` à `TERMINEE`. Depuis l'ADR 0009, une course non payée reste `TERMINEE` sans limite : le numéro reste lisible du chauffeur, y compris après la fermeture de son service. Le paiement a lieu en présence du passager ; le numéro n'est plus nécessaire après la dépose. | `CLAUDE.md` et grille `conformite` « numéro visible uniquement pendant la course » ; dossier §8 |

### À corriger au lot 1

| # | Emplacement | Constat et impact | Règle |
| --- | --- | --- | --- |
| C11 | Rôle `TABLET` ; README, question 22 ; ADR 0010 (client public) | Le mode d'authentification de la tablette est ouvert. Il faut une clé propre à chaque tablette, générée dans l'Android Keystore, avec authentification du client Keycloak par JWT signé, sans secret partagé entre tablettes ; une révocation par le MDM en cas de vol ; des jetons courts ; un refus par défaut de toute route autre que `submitPositions` et `getTabletReportingConfig`, vérifié par des tests. Proposition : utiliser cette identité d'appareil aussi pour la connexion du chauffeur (un client confidentiel par tablette) ; le serveur déduit alors le véhicule du client émetteur du jeton, ce qui lève C2. | OWASP API2, API5 ; OWASP Mobile M1, M3, M9 |
| C12 | Tag `account`, flux du chauffeur ; L1-ACC-02 | Le « flux OIDC standard » n'est pas précisé : préférer le code d'autorisation avec PKCE à la saisie directe du mot de passe par l'app (flux abandonné par OAuth 2.1). Le blocage par compte après plusieurs échecs permet à un tiers qui connaît un matricule de bloquer un chauffeur : blocage temporaire progressif plutôt que définitif. Règles de mot de passe, mot de passe initial temporaire à changer à la première connexion (question 23), durées de session : à fixer avant le codage. | OWASP API2 ; ADR 0010 |
| C13 | `UnpaidRide.ride` ; `listUnpaidRides` | Vue complète de la course pour quatre rôles, au lieu des seuls champs utiles au suivi (date, véhicule, chauffeur, montant dû, mode, état du dernier paiement). Le numéro du passager, s'il sert à la relance, doit être réservé au support, avec journal d'accès. Ancienneté de la liste à borner. | OWASP API3 ; dossier §8 |
| C14 | `createRefund`, `RefundCreate.manualDetails` ; L1-PAY-03 | `manualDetails` est un texte libre qui peut recevoir le numéro de compte Wave du passager, ce que la grille interdit : le contrat doit l'exclure explicitement. Un remboursement manuel est `SUCCEEDED` dès sa saisie, par une seule personne, sans plafond ni double validation, et sans effet sur la caisse : risque de fraude interne. Le contrat autorise le remboursement partiel alors que L1-PAY-03 laisse la question ouverte : contradiction entre sources, signalée sans la trancher. | Grille `conformite` « Paiement » ; OWASP API6 ; `CLAUDE.md` « Sources de vérité » |
| C15 | `sendRideReceiptSms`, `Receipt` ; L1-PAY-04 | Le SMS du reçu contiendrait départ et arrivée : ces lieux passent par la passerelle SMS (fournisseur non choisi, L0-H9) et restent sur le téléphone destinataire. Limiter le SMS au numéro de reçu, à la date, au montant, au mode et à la référence. `getRideReceipt` est ouvert à `OPERATOR` pour toute course (voir B1). Les mentions légales doivent être celles de l'exploitant de FIDJU (raison sociale, NINEA, RCCM), et non celles du prestataire : à faire valider par le comptable ou le juriste. | Minimisation, dossier §8 ; OWASP API1 |
| C16 | `createPriceEstimate.promoCode` ; `PromoCodeRedemption.passenger` | Codes devinables par essais successifs (C10). Le journal des usages expose le numéro du passager à `ADMIN`, alors que l'identifiant suffit. La limite « par passager » se contourne avec plusieurs numéros (flux métier sensible). Toute diffusion de codes par SMS aux passagers serait de la prospection, qui demande un consentement préalable : à vérifier avant la première campagne. | OWASP API3, API4, API6 |
| C17 | `uploadDriverDocument`, `downloadDriverDocumentFile` ; README, question 27 | Le contrat doit imposer : contrôle du type par le contenu du fichier et non par le type déclaré ; ré-encodage des images et suppression des métadonnées EXIF (une photo prise au téléphone peut contenir sa position GPS) ; réponse `Content-Disposition: attachment` et `X-Content-Type-Options: nosniff` ; taille maximale fixée. La clé de chiffrement doit être gardée hors de la base et du dépôt, les sauvegardes chiffrées, et la suppression appliquée aussi aux sauvegardes. `documentNumber` doit être chiffré. Le journal ne contient ni le numéro de la pièce ni le nom du fichier. | OWASP API8 ; dossier §8 « Chiffrement » |
| C18 | `/topic/alerts`, `listAlerts` : `OFF_SCHEDULE_SHIFT` | La prise de service hors planning (retard, autre véhicule) est une donnée de contrôle de l'activité des salariés, diffusée à `OPERATOR` et `SUPPORT`. La réserver à `FLEET_MANAGER` et `ADMIN`, comme `DRIVER_LICENSE_EXPIRING`. La note d'information des chauffeurs doit couvrir le planning, le kilométrage et les écarts de caisse. | Dossier §8 « Minimisation » |
| C19 | `recordCashPayment` (`409 CASH_HANDOVER_ALREADY_VALIDATED`) ; L1-DRV-02 | Un encaissement rejoué après la validation de la remise est refusé : l'argent reçu n'apparaît plus nulle part, hormis la course restée dans les impayés. Prévoir un signalement au gestionnaire. La correction d'une remise validée et l'effet d'un remboursement en espèces sur la caisse restent ouverts ; ils doivent être tranchés avant la recette pour garder la traçabilité des espèces. | ADR 0012 ; journal d'audit, dossier §8 |

### Remarques

| # | Emplacement | Constat |
| --- | --- | --- |
| R7 | Ajouts de la PR | Points vérifiés conformes : code SMS réservé aux passagers, avec une réponse identique quel que soit le rôle ; mot de passe du chauffeur jamais vu par le cœur ni journalisé ; jeton `TABLET` refusé au WebSocket et `Idempotency-Key` obligatoire ; positions hors service rejetées et non conservées en dehors des heures d'ouverture, jamais diffusées en direct ; collecte hors service activée seulement après l'information écrite des chauffeurs (L1-TRK-01) ; alertes de permis sur une destination réservée, sans numéro de permis ni fichier ; dossier chauffeur réservé, journalisé, `no-store`, sans lien public ; montants `int64` en XOF sur tous les nouveaux schémas, réduction séparée du prix annoncé, montant dû jamais négatif ; reçu et remboursement sans donnée de compte (hors C14) ; numéro masqué dans `ReceiptSmsDispatch` ; reçu envoyé au seul numéro de la course ; remise de caisse calculée par le serveur. |
| R8 | README, « Historique des versions » | Une version 2.0.0 servie sous `/api/v1` est acceptable tant qu'aucune app n'est installée ; cette tolérance doit prendre fin avant la recette (OWASP API9). |
| R9 | ADR 0011 ; `Alert.driver` | Le chauffeur du dernier service n'est pas forcément l'auteur du déplacement. La note d'information et la procédure du gestionnaire doivent dire que l'alerte n'est pas une preuve et que le chauffeur peut s'expliquer. |
| R10 | L1-ACC-02, `getTabletReportingConfig` | Sur la tablette partagée, le planning et le récapitulatif d'un chauffeur ne doivent rester affichés ni après sa déconnexion ni dans le cache de l'app (OWASP Mobile M9). |
| R11 | `createOperatorRide` | Le reçu part automatiquement par SMS au client d'une course opérateur : prévoir l'information du client dans le script d'appel de l'opérateur. |
| R12 | Registre des traitements (L0-07) | Traitements à porter au registre et au dossier CDP dès leur création : positions hors service, dossier chauffeur, planning, relevés de kilométrage, codes promotionnels et usages, remboursements, reçus et leurs SMS, courses non payées, identité des tablettes. |

## Questions à arbitrer par le product owner

1. **Positions hors service (B6)** : où stationnent les tricycles hors service, et qui doit voir l'alerte ? Recommandation : si les chauffeurs ramènent le tricycle chez eux, ne pas activer la collecte hors service avant l'avis du juriste ; sinon, alerte réservée à `FLEET_MANAGER` (et `ADMIN` pour l'exploitation), avec position mise à jour seulement tant que l'alerte est ouverte. Conservation proposée, à valider par un juriste : 7 jours pour les points hors service sans alerte ; pour une alerte, ses points sont gardés jusqu'à 30 jours après sa fermeture.
2. **Service resté ouvert et session de la tablette (B7)** : recommandation : verrouillage après 30 minutes d'inactivité hors course (ressaisie du mot de passe), durée maximale de session de 12 heures ; fermeture automatique du service à la fin du créneau planifié plus la tolérance, ou à la durée maximale ; route de fermeture par le gestionnaire ; à l'expiration de la session, la tablette repasse au régime hors service. Retirer de L1-ACC-02 la proposition « la session n'expire pas pendant un service ».
3. **Numéro du passager après la course (B9)** : recommandation : masqué dès `TERMINEE`, ou au plus jusqu'à l'échéance du délai de paiement, et jamais après la fermeture du service ; relance des impayés par le support seulement.
4. **Dossier chauffeur (B8)** : recommandation : permis et photo seulement ; pièce d'identité vérifiée sans copie (ou numéro seul, si le juriste le confirme) ; pas d'accès de `ADMIN` aux fichiers ; pièces remplacées supprimées dans les 30 jours ; durée après le départ du chauffeur fixée par le juriste.
5. **Remboursements (C14)** : recommandation : remboursement total seulement au lot 1, double validation des remboursements manuels (saisie par le support, validation par l'administrateur).
6. **Reçu par SMS (C15)** : recommandation : SMS sans départ ni arrivée.
7. Les questions 1 (profondeur de l'historique), 2 (suppression du compte passager), 3 (paramètres du code SMS) et 7 (durée de conservation des positions) de la revue précédente restent ouvertes.

## Conclusion

Les arbitrages règlent plusieurs points de la revue précédente : code SMS réservé aux passagers, remise de caisse calculée par le serveur, positions hors service exclues du direct et rejetées en dehors des heures d'ouverture. Mais ils ouvrent trois sujets neufs sur les données des salariés (B6, B7, B8) et prolongent l'exposition du numéro du passager (B9). Aucun des cinq bloquants précédents n'est levé, et B1 et C2 s'aggravent.

Pour la mise en production, restent bloquants B1, B4, B5 et B6 à B9. B2, B3, C1 et C2 doivent être corrigés dans le contrat avant le codage des routes concernées, comme le demandait la revue précédente.

## Avis sur la fusion de la PR #22

**`conforme avec réserves`**, au sens de la fusion de cette PR de documentation (et non de la mise en production). Réserves :

1. Contradiction entre l'ADR 0011 et le contrat sur la diffusion de `OFF_DUTY_MOVEMENT` (B6) : à corriger dans cette PR, ou par une issue ouverte avant la fusion et traitée avant le codage de L1-TRK-03.
2. Proposition de L1-ACC-02 « la session n'expire pas tant qu'un service est ouvert » : contraire à l'ADR 0010, à retirer ou à marquer comme telle avant la fusion (B7).
3. Contradiction entre le contrat (remboursement partiel autorisé) et L1-PAY-03 (question ouverte) : à signaler dans l'issue (C14).
4. Une issue par bloquant (B6 à B9) et par constat C11 à C19, ouverte avant la fusion pour que rien ne se perde.
5. Accord écrit du product owner titulaire, et remarques Codex P1 traitées, avant la fusion (ADR 0008).
