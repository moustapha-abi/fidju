# FIDJU — Registre des traitements de données personnelles

Équipe FIDJU, conformité et sécurité · projet du 23 octobre 2026, mis à jour le 31 octobre 2026 (T8 : note du chauffeur montrée au passager, ADR 0033, et arbitrages du même jour, #58) et le 5 novembre 2026 (T3 : tricycle hors service affiché à la dernière position de son dernier service, suivi en direct par le support et l'administrateur ; arbitrage du product owner titulaire, #123, ADR 0043) et le 13 novembre 2026 (T2 et T5 : numéro du client d'une course opérateur au back-office et liste des courses non payées ; décisions du product owner titulaire du 12 novembre 2026, PR #269, et du 13 novembre 2026, ADR 0061, décisions 7 à 9, #29 ; séjour de 90 jours dans la liste des courses non payées) et le 22 novembre 2026 (T3 : positions hors service suspendues pendant le pilote, alerte de circulation hors service reportée, durées de l'ADR 0022 reportées, propositions de course `dispatch_offers` conservées 3 mois après leur clôture ; T4 : dossier chauffeur reporté et consigne pour les pièces tenues hors plateforme ; T2, T5 et T6 : reçu reporté ; ADR 0064 et 0065, décision du product owner titulaire du 21 novembre 2026 sur les propositions, #358, PR #384) et le 28 novembre 2026 (T2, T6 et section 6 : brouillon du script d'appel de l'opérateur, R11, `script-appel-operateur.md`) · story L0-07 (issue #62)

> **Statut : projet de travail.** Ce registre prépare la déclaration à la Commission de protection des Données Personnelles (CDP, voir `dossier-cdp.md`). Il ne vaut pas avis juridique : il est à valider par le product owner titulaire et par un juriste. Les mentions « à vérifier » signalent ce qui n'est établi ni par les repères juridiques cités, ni par les documents du dépôt. Les mentions « à décider » renvoient à l'issue où l'arbitrage est attendu.

## 1. Identification

| Rubrique | Contenu |
| --- | --- |
| Responsable de traitement | L'exploitant de FIDJU : M. THIAM Christian, ou la société qu'il exploite. **À confirmer** : personne physique ou société, raison sociale, forme, NINEA, RCCM, adresse, représentant légal. |
| Sous-traitant principal | Africa Blue Interaction (ABI SARL), Dakar : conception, développement et maintenance de la plateforme, exploitation technique des serveurs. Identifiants (NINEA, RCCM, adresse) à reporter. Contrat de sous-traitance avec clauses de protection des données **à établir** (contenu exigé par la loi : à vérifier). |
| Autres sous-traitants et destinataires externes | Section 3. |
| Contact pour les données personnelles | **À désigner** par le responsable de traitement (nom de fonction, adresse, téléphone). L'existence d'un correspondant à la protection des données au sens de la loi sénégalaise est à vérifier. |
| Lieu d'hébergement | Serveur cloud OVHcloud en Europe, de préférence Marseille (ADR 0004). Région exacte fixée à la commande (L0-H6, #15). |
| Périmètre | Pilote de Ziguinchor (ville) : 3 tricycles, chauffeurs salariés de FIDJU (ADR 0001, 0002), app passager Android et iOS, app chauffeur sur tablette fixe, back-office web. Lot 2 signalé quand il ajoute un traitement. |

**Repères juridiques**, à faire vérifier (aucun accès aux textes officiels lors de la rédaction) :

- loi n° 2008-12 du 25 janvier 2008 sur la protection des données à caractère personnel, et son décret d'application n° 2008-721 ;
- une réforme de cette loi est annoncée depuis 2021 : **vérifier qu'au moment du dépôt, le texte en vigueur est toujours la loi n° 2008-12** ;
- délibération de portée générale n° 2020-00491/CDP sur la géolocalisation des véhicules des salariés. Selon la presse (Le Soleil, janvier 2021), l'employeur qui géolocalise ses véhicules doit faire une déclaration à la CDP. Le contenu exact de la délibération (finalités admises, durée de conservation, régime hors temps de travail) est **à vérifier sur son texte** ;
- formulaires et procédure de la CDP (en ligne ou papier) : à vérifier sur le site officiel de la CDP au moment du dépôt.

**Sources dans le dépôt** : ADR 0001 à 0013 et 0016, ADR 0022, 0053, 0061, 0064 et 0065, dossier de conception (sections 5, 6, 7, 8 et 10), backlogs des lots 0 et 1, contrat d'API 2.0.0 (`docs/api/openapi.yaml`), revues de conformité de `docs/conformite/`, issues #17, #19, #23 à #35, #50 à #59.

## 2. Vue d'ensemble

| N° | Traitement | Personnes concernées | Formalité pressentie (voir `dossier-cdp.md`) | Conservation |
| --- | --- | --- | --- | --- |
| T1 | Comptes et authentification des passagers | Passagers | Déclaration (hypothèse) | À décider |
| T2 | Courses et géolocalisation des passagers | Passagers, clients sans compte, destinataires d'un lien de partage | Déclaration (hypothèse) | À décider |
| T3 | Géolocalisation des tricycles et des chauffeurs salariés ; propositions de course aux chauffeurs | Chauffeurs salariés ; passagers pendant la course | Déclaration, au vu de la délibération n° 2020-00491/CDP (repère à vérifier) | Positions : ADR 0022, sous réserve du juriste (#17) ; aucune position hors service pendant le pilote (ADR 0065) ; propositions : 3 mois après leur clôture (#358) |
| T4 | Dossier et gestion des chauffeurs | Chauffeurs salariés | Déclaration ; autorisation possible si numéro national d'identification (à vérifier, #25) | À décider (#25) ; dossier reporté (ADR 0064), pièces tenues hors plateforme selon l'ADR 0065 |
| T5 | Paiements (Wave, Orange Money, espèces), reçus (reportés, ADR 0064), remboursements, remises de caisse | Passagers, clients sans compte, chauffeurs, personnel | Déclaration (hypothèse) | Pièces comptables : durée légale (à vérifier) ; reste à décider |
| T6 | SMS et notifications | Passagers, clients sans compte, chauffeurs, personnel d'astreinte | Déclaration (hypothèse), avec T1 et T2 | À décider |
| T7 | Alertes de sécurité | Passagers, chauffeurs, personnel d'astreinte | Déclaration ; régime renforcé si données de santé (à vérifier, #59) | À décider (#59) |
| T8 | Support, réclamations, notation et signalements | Passagers, chauffeurs | Déclaration (hypothèse) | Notes et commentaires : 12 mois après leur enregistrement (politique publiée, PR #92) ; signalements : 12 mois après leur dépôt (arbitrage du 31 octobre 2026, #58) ; tickets du lot 2 : à décider |
| T9 | Journaux techniques, journal d'audit et supervision | Tous les utilisateurs, personnel | Mesure de sécurité des autres traitements (à vérifier) | À décider |
| T10 | Sauvegardes | Toutes les personnes des traitements T1 à T9 | Mesure de sécurité des autres traitements (à vérifier) | À décider |
| T11 | Comptes et accès du personnel du back-office | Opérateurs, gestionnaires, support, administrateurs | Déclaration, avec T4 (hypothèse) | À décider |
| T12 | Site public `fidju.sn` (présentation, politique de confidentialité) et boîte `contact@fidju.sn` | Visiteurs du site, personnes qui écrivent à `contact@fidju.sn` | À vérifier : mention dans la déclaration du dossier A, ou aucune formalité propre si GitHub agit pour son propre compte | Journaux : selon GitHub (à vérifier) ; messages : à décider |

Transferts hors du Sénégal : tous les traitements, par l'hébergement OVHcloud en Europe ; T1, T2, T6 et T7 aussi par Firebase Cloud Messaging ; T12 par GitHub Pages, hors d'Europe (ADR 0029). Voir section 4.

Hors plateforme et hors de ce registre : paie, contrat de travail, déclarations sociales des chauffeurs. Ces traitements relèvent du registre de l'employeur et ne passent pas par FIDJU.

## 3. Sous-traitants et destinataires externes

| Prestataire | Rôle | Traitements | Données reçues | Pays de traitement | Qualification et état |
| --- | --- | --- | --- | --- | --- |
| Africa Blue Interaction (ABI SARL) | Conception, développement, maintenance, exploitation technique | Tous | Accès technique à toutes les données, pour la maintenance et les incidents | Sénégal (accès à distance au serveur en Europe) | Sous-traitant. Contrat à établir ; accès nominatifs, journalisés, limités au besoin. |
| OVHcloud | Serveur cloud : calcul, stockage, sauvegardes | Tous | Toutes les données, chiffrées sur disque | Europe, Marseille de préférence (ADR 0004) | Sous-traitant. Accord de traitement des données d'OVHcloud à joindre (L0-H6, #15). |
| Wave | Paiement des courses (lot 1) | T5 | Montant, référence marchande de la course ; FIDJU reçoit en retour la référence de transaction et le statut | À vérifier dans le contrat marchand | Sous-traitant ou responsable distinct pour ses propres opérations : **à qualifier par le juriste**. Contrat marchand en cours (L0-H3, #12). Données renvoyées par la notification serveur (numéro du payeur ou non) : à vérifier dans la documentation Wave. |
| Orange Money | Paiement des courses (lot 2) | T5 | Comme Wave | À vérifier | Comme Wave (L0-H3, #12). |
| Passerelle SMS | Codes de connexion, SMS de course, reçus (reportés, ADR 0064), SMS d'escalade | T1, T2, T5, T6, T7 | Numéro de téléphone et texte du message | **À vérifier** selon le fournisseur | Sous-traitant. Fournisseur à choisir (L0-H9, #18). Exiger : pays de traitement, durée de conservation des messages, absence de réutilisation. |
| Google, Firebase Cloud Messaging (FCM) | Notifications push vers les apps | T1, T2, T6, T7 | Jeton d'installation, contenu de la notification | Hors du Sénégal, pays à vérifier dans les conditions de Google | Sous-traitant (conditions de traitement des données de Firebase à joindre). Pour iOS, FCM passe par le service de notification d'Apple : à vérifier et à mentionner. |
| Google, Firebase Crashlytics | Remontée des plantages des apps (dossier §10) | T9 | Identifiant d'installation, modèle d'appareil, version, trace du plantage | Hors du Sénégal, à vérifier | Sous-traitant. Usage à confirmer ; s'assurer qu'aucune donnée de course ni numéro n'entre dans les traces. |
| Opérateur des cartes SIM des tablettes | Connectivité des 3 tablettes | T3 | Données de connexion et de localisation propres à l'opérateur télécom | Sénégal | Responsable distinct pour ses obligations d'opérateur (à vérifier). Choix en cours (L0-H5, #14). |
| Fournisseur de gestion des tablettes (MDM, Android Enterprise) | Mode kiosque, mises à jour, verrouillage et effacement à distance | T3, T4 | Identifiants de l'appareil ; selon l'outil, localisation de l'appareil | À vérifier | Sous-traitant. Fournisseur à choisir avec la tablette (L0-H4, #13). **Désactiver toute localisation propre au MDM**, sinon elle devient un second traitement de géolocalisation à déclarer. |
| Comptable de l'exploitant | Tenue de la comptabilité | T5 | Reçus, encaissements, remboursements, remises de caisse | Sénégal (à confirmer) | Destinataire. |
| Apple App Store, Google Play | Diffusion des apps | — | Aucune donnée de la plateforme ; données propres aux stores | Hors du Sénégal | Hors registre ; déclarations de confidentialité des stores à préparer (`stores.md`, à créer). |
| GitHub, Inc. (GitHub Pages) | Hébergement du site public `fidju.sn` (ADR 0029) | T12 | Journaux techniques des visites : adresse IP, date et heure, page demandée, navigateur (liste à vérifier) | Hors d'Europe, États-Unis à vérifier | **À qualifier par le juriste** : selon sa déclaration de confidentialité (à vérifier), GitHub collecte ces journaux pour la sécurité de son service et ses obligations légales, donc sans doute pour son propre compte. Durée de conservation des journaux et accès de FIDJU à ces journaux : à vérifier. |
| Messagerie de `fidju.sn` | Réception des messages adressés à `contact@fidju.sn` : redirection gérée chez OVHcloud vers les boîtes de Kanuuren SUARL et d'ABI (décision du product owner titulaire du 30 octobre 2026, PR #92) | T12 | Adresse et contenu des messages reçus | **À préciser** : pays de la redirection OVHcloud et des hébergeurs des boîtes de destination | Sous-traitants. Hébergeurs des boîtes de destination de Kanuuren SUARL et d'ABI, pays et durée de conservation des messages à reporter. |

Cartographie : tuiles OpenStreetMap, géocodage (Nominatim ou Photon) et itinéraires (OSRM) sont auto-hébergés sur le serveur (dossier §4 et §7). Aucune position n'est envoyée à un service de carte tiers. La police Outfit est embarquée dans les apps et le back-office, pour ne transmettre l'adresse IP de personne à un tiers (revue de la PR #54, R24). Toute carte ou police chargée depuis un service tiers ajouterait un destinataire à ce tableau.

## 4. Transferts hors du Sénégal

| Destination | Prestataire | Données | Traitements | Base du transfert |
| --- | --- | --- | --- | --- |
| Europe, Marseille de préférence (ADR 0004) | OVHcloud | Toutes les données de la plateforme | T1 à T11 | **À vérifier** : régime de la loi n° 2008-12 pour un transfert vers un État tiers (niveau de protection du pays, autorisation de la CDP). Hypothèse de travail : demande d'autorisation (voir `dossier-cdp.md`, dossier C). |
| Pays des serveurs de Google, à vérifier | Firebase Cloud Messaging | Jeton d'installation, texte des notifications | T1, T2, T6, T7 | Même vérification. Réduire le texte des notifications au strict nécessaire (statut, sans adresse ni numéro). |
| Pays des serveurs de Google, à vérifier | Firebase Crashlytics | Données techniques de plantage | T9 | Même vérification, si l'usage est confirmé. |
| À vérifier selon le fournisseur | Passerelle SMS | Numéro et texte du message | T1, T2, T5, T6, T7 | Préférer un fournisseur qui traite au Sénégal ; sinon même vérification. |
| Hors d'Europe, États-Unis à vérifier | GitHub (GitHub Pages) | Journaux techniques des visites du site public, dont l'adresse IP | T12 | Même vérification ; à mentionner au dossier C. Aucune donnée de la plateforme ne passe par GitHub Pages : l'ADR 0004 reste valable pour T1 à T11. |

L'ADR 0004 prévoit une migration possible vers une région africaine d'OVHcloud ; si le pays change, la déclaration est à mettre à jour (à vérifier : procédure de modification auprès de la CDP).

## 5. Fiches des traitements

### T1 — Comptes et authentification des passagers

- **Finalités** : créer le compte du passager à sa première connexion ; l'authentifier par un code reçu par SMS ; gérer son profil (langue, nom) et ses sessions ; lutter contre l'envoi abusif de codes.
- **Base légale envisagée** : exécution du contrat de transport et des conditions d'utilisation acceptées par le passager (à vérifier par le juriste).
- **Personnes** : passagers qui installent l'app.
- **Données** : numéro de téléphone ; prénom et nom facultatifs (contrat `UserProfile`), réduits à un nom d'affichage selon la recommandation de #59 ; langue (`fr`, `wo`) ; identifiant Keycloak ; note moyenne reçue (T8 ; renvoyée par `getMyProfile` sans règle de calcul ni décalage, constat C85) ; demandes de code : horodatage, nombre d'essais, blocage ; adresse IP de l'appelant, en mémoire, le temps de la fenêtre de comptage, jamais journalisée par ces limites. Le code n'est jamais journalisé ni renvoyé (L1-ACC-01).
- **Source** : le passager.
- **Destinataires internes** : le passager ; le support pour l'assistance ; l'administrateur pour la gestion des comptes.
- **Sous-traitants** : ABI, OVHcloud, passerelle SMS (envoi du code), FCM (installation push, T6).
- **Transferts** : Europe (OVHcloud) ; pays de la passerelle SMS (à vérifier).
- **Conservation** : **à décider, pas d'issue ouverte**. Proposition : compte conservé tant qu'il est utilisé, supprimé à la demande du passager ou après 24 mois sans connexion ; traces des demandes de code 30 jours ; clés d'idempotence sans jeton dans le corps mémorisé (constat B2 de la revue du contrat v1), durée courte à fixer.
- **Mesures de sécurité** : Keycloak (OIDC), code SMS réservé au rôle `PASSENGER` (ADR 0010), blocage temporaire après essais erronés, limites de demandes de code par numéro (ADR 0031), par adresse IP et globale (ADR 0078), limite de vérifications de code par adresse IP (ADR 0090 ; valeur décidée, réglage du cœur à poser, route encore fermée), TLS 1.2 minimum, chiffrement au repos.
- **Information des personnes** : politique de confidentialité des apps passager et chauffeur, publiée sur `https://fidju.sn/confidentialite` (exigée aussi par les stores) ; projet rédigé dans `politique-confidentialite-site.md` (L0-08, #81), à valider.
- **Points ouverts** : droit d'accès et de suppression du compte depuis l'app, sans story ni issue (constat B5 de la revue du contrat v1, exigence de l'App Store) ; paramètres du code SMS (question 3 de la même revue).

### T2 — Courses et géolocalisation des passagers

- **Finalités** : commander une course, annoncer le prix, attribuer un chauffeur, suivre la course et la position du tricycle, gérer les annulations, tenir l'historique « Mes courses » ; commande par l'opérateur pour un client sans application ; course hélée enregistrée par le chauffeur ; partage du trajet par lien SMS ; codes promotionnels.
- **Base légale envisagée** : exécution du contrat de transport (à vérifier).
- **Personnes** : passagers ; clients sans compte d'une course saisie par l'opérateur (numéro saisi) ; passagers d'une course hélée (aucune donnée d'identité) ; destinataires d'un lien de partage (numéro saisi par le passager).
- **Données** : point de départ (position détectée par le téléphone, modifiable) et d'arrivée, avec leur libellé ; statuts et horodatages de chaque étape ; événements de course avec position ; position de l'appareil à l'annulation (constat C6, à retirer de la vue du chauffeur) ; prix annoncé, réduction, montant dû, code promotionnel utilisé, mode de paiement prévu ; chauffeur et véhicule ; numéro du passager ; positions du tricycle pendant la course (T3), qui sont le trajet du passager ; usages des codes promotionnels (code, course, passager, réduction). Réponses mémorisées des routes idempotentes de l'attribution (`dispatch_idempotent_requests`), **à la fusion de la partie 4b de L1-DSP-01** (branche `lot1/dispatch-reponses-chauffeur`, constat C4 de la revue de conformité) : la réponse mémorisée du refus d'une proposition (`declineDispatchOffer`, schéma `DispatchOffer`) contient les points et les libellés du départ et de l'arrivée de la course ; la réponse mémorisée de l'acceptation (`acceptDispatchOffer`) sera réduite à l'identifiant de la course.
- **Position du passager** : l'app passager ne transmet pas de position en continu. Elle n'envoie une position qu'à la commande (départ), à l'annulation et au déclenchement d'une alerte (T7), selon le contrat 2.0.0 : à confirmer à l'implémentation.
- **Source** : le passager ; l'opérateur (course par téléphone) ; le chauffeur (course hélée) ; la tablette (positions).
- **Destinataires internes** :
  - passager : ses propres courses ;
  - chauffeur à qui la course est proposée (attribution automatique, L1-DSP-01) : départ, arrivée, prix annoncé, montant dû et mode de paiement prévu, sans nom ni numéro du passager, pendant le délai de réponse (schéma `DispatchOffer` du contrat, route `getCurrentDispatchOffer` réservée au rôle `DRIVER`). Les routes de réponse du chauffeur ne sont pas encore livrées (partie 4b de L1-DSP-01). La proposition elle-même est décrite en T3 ;
  - chauffeur attribué : prénom du passager, départ, arrivée pendant la course. Numéro du passager : plus visible une fois la course payée (arbitrage du product owner du 23 octobre 2026, #26) ; cas des courses jamais payées et mode d'appel à trancher (#26, #56) ;
  - opérateur, gestionnaire de flotte et support : toutes les courses, en cours et passées (`getRide`, `listRides`, `/topic/fleet/rides`), avec le départ et l'arrivée et, pour une course opérateur, le nom et le numéro du client, quel que soit le statut, y compris après `PAYEE` ou `ANNULEE` (`RideViews.PassengerSummary.of`). Finalités : suivi de la course, relance des impayés, réclamations et litiges. Le masquage du numéro après `PAYEE` ou `ANNULEE` (C28) n'est pas retenu : la politique publiée est corrigée dans ce sens (décision du product owner titulaire du 13 novembre 2026, ADR 0061) ;
  - opérateur, gestionnaire de flotte, support et administrateur : liste des courses terminées non payées (`listUnpaidRides`, L1-PAY-02), avec le nom et le numéro du client, le départ et l'arrivée, jusqu'au paiement et au plus 90 jours après la fin de la course (ADR 0061, décision 9) ; accès du support journalisé (compte, nombre et identifiants des courses, sans nom, numéro ni position) ; administrateur inclus par décision du 12 novembre 2026 (PR #269). La vue minimale demandée par #29 (C13) n'est pas retenue : état actuel gardé (option A, décision du 13 novembre 2026, ADR 0061). L'administrateur ne lit pas `getRide` ni `/topic/fleet/rides` (ADR 0048, point 4) : cette liste est sa seule vue de course avec le client ;
  - support : historique ; accès aux trajets des passagers journalisé (`listRides`, `listUnpaidRides`) ;
  - profondeur de l'historique accessible à l'opérateur, au gestionnaire et à l'administrateur : à arbitrer (constat B1 de la revue du contrat v1, question 1).
- **Sous-traitants** : ABI, OVHcloud, passerelle SMS (étapes de course au client sans compte, lien de partage), FCM.
- **Transferts** : Europe (OVHcloud) ; FCM et passerelle SMS (pays à vérifier).
- **Conservation** : **à décider, pas d'issue ouverte**. Propositions : courses et événements 12 mois, puis anonymisation (départ et arrivée supprimés ou arrondis au quartier), la partie comptable restant en T5 ; positions liées à une course conservées avec la course (proposition de #17) ; lien de partage expiré à la fin de la course (constat C9) ; numéro du destinataire d'un lien non conservé après l'envoi (R26) ; nom et numéro du client d'une course opérateur supprimés à l'anonymisation de la course, à 12 mois (ADR 0061, décision 8 ; politique, version du 13 novembre 2026). Une course impayée sort de la liste des courses non payées 90 jours après sa fin et reste dans l'historique jusqu'à cette anonymisation (ADR 0061, décision 9). Mise en œuvre à prévoir (#322) : la contrainte `rides_operator_ck` (migration V11) exige un numéro sur toute course opérateur et empêche aujourd'hui de l'effacer ; aucune purge des courses n'existe encore dans le cœur. Réponses mémorisées de l'attribution, à la fusion de la partie 4b de L1-DSP-01 : 30 jours, puis suppression (purge de `dispatch_idempotent_requests`, ADR 0047, point 6 ; avis du juriste sur cette durée recommandé avant toute donnée réelle, même ADR). Pendant ces 30 jours, la réponse mémorisée d'un refus garde le départ et l'arrivée de la course.
- **Mesures de sécurité** : contrôle d'accès par rôle sur chaque route, ressource d'autrui renvoyée en `404` ; restriction « ses propres données » à écrire dans le contrat (constat C1) ; journal d'audit de l'accès aux trajets d'un passager (dossier §8, constat C7) ; aucun numéro ni jeton de partage dans les URL (C8) ; diffusion temps réel filtrée à l'émission (#19). Réponses mémorisées (constat C4, partie 4b de L1-DSP-01) : règle **proposée par la conformité, à confirmer par le product owner titulaire** : « une réponse mémorisée ne contient le numéro ou le nom d'un client que si le rejeu en a besoin ». La réponse d'acceptation réduite à l'identifiant de la course la respecte. Recommandation : réexaminer aussi celle du refus, qui garde le départ et l'arrivée (minimisation des positions du passager).
- **Information des personnes** : politique de confidentialité de l'app ; script d'appel de l'opérateur pour le client sans compte (R11), brouillon du 28 novembre 2026 dans `script-appel-operateur.md`, à valider avant le premier SMS réel à un client : données notées, SMS de suivi aux étapes Acceptée et Sur place, conservation de 12 mois puis effacement, politique et contact ; le reçu, reporté après le 22 décembre 2026 (ADR 0064), n'y est pas annoncé ; questions ouvertes en fin de document (refus du SMS, variante courte, droits par téléphone, langue, course pour un tiers, course annulée) ; question 11 du script, ouverte : aucun SMS ne part au statut `ANNULEE`, le client prévenu qu'un chauffeur arrive n'apprend pas l'annulation, et le rappel par l'opérateur reste à décider par le product owner titulaire ; page publique du lien de partage, sans numéro.
- **Points ouverts** : #26, #56, B1 (profondeur de l'historique), C9 (expiration du lien de partage) ; #29 tranché le 13 novembre 2026 : vue et numéro gardés (option A, ADR 0061, décision 7), ancienneté de la liste tranchée, 90 jours (décision 9) ; anonymisation à 12 mois du nom, du numéro, du départ et de l'arrivée d'une course (#322, contrainte `rides_operator_ck`).

### T3 — Géolocalisation des tricycles et des chauffeurs salariés ; propositions de course aux chauffeurs

La tablette fixée au tricycle sert de traceur GPS (ADR 0003). C'est un téléphone Android fixe avec carte SIM (ADR 0056), appelé « tablette » dans ce registre. Elle est rattachée au véhicule et partagée par les chauffeurs de ce tricycle. Pendant un service, ses positions sont liées au chauffeur connecté.

**Pendant le pilote, aucune position hors service n'est collectée** (ADR 0065, point 1, qui remplace en partie l'ADR 0011 pour la durée de la suspension). L'alerte de circulation hors service, seule finalité de ces positions, est reportée après le 22 décembre 2026 (ADR 0064, point 4). La collecte hors service ne revient qu'avec cette alerte, par une nouvelle décision, et après une nouvelle remise de la note d'information aux chauffeurs. Les règles de l'ADR 0011 sont gardées plus bas, marquées « suspendu », pour cette reprise éventuelle.

**Propositions de course** (`dispatch_offers`, L1-DSP-01, #358). Elles sont rangées dans ce traitement, et non en T2, pour trois raisons : elles servent la finalité 1 (attribution au tricycle le plus proche) ; elles sont calculées à partir de la dernière position en service du tricycle (temps d'arrivée et distance d'itinéraire estimés) ; elles décrivent l'activité du chauffeur (proposition reçue, acceptée, refusée ou laissée sans réponse), et non celle du passager, dont elles ne gardent ni l'identité ni les lieux. Elles relèvent ainsi du dossier B de la déclaration (chauffeurs salariés, `dossier-cdp.md`).

- **Finalités** :
  1. attribuer la course au tricycle disponible le plus proche (dispatch) : classement des chauffeurs en service par temps d'arrivée estimé, proposition au premier, puis au suivant sans réponse dans le délai, bascule chez l'opérateur faute de candidat (L1-DSP-01) ;
  2. montrer au passager l'approche du tricycle et le temps d'arrivée, pendant sa course ;
  3. superviser la flotte en direct pendant le service (opérateur, gestionnaire de flotte, support, administrateur ; décision du 5 novembre 2026, ADR 0043). Sur la même carte, un tricycle hors service reste affiché, grisé, à la dernière position de son dernier service, avec l'heure de cette position, jusqu'à l'ouverture du service suivant (même décision) ;
  4. alerter le gestionnaire quand une tablette n'émet plus pendant un service, ou quand le tricycle sort de la zone de service (alerte `OUT_OF_ZONE`, PR #357 et #368) ;
  5. **suspendue pendant le pilote** (ADR 0064, point 4 ; ADR 0065, point 1) : repérer, hors service et pendant les heures d'ouverture, un déplacement du tricycle (alerte « circulation hors service », ADR 0011) pour protéger le véhicule et les recettes. Ni alerte ni collecte avant une nouvelle décision ;
  6. porter assistance lors d'une alerte de sécurité (T7).
  - Finalité à confirmer par le product owner : rapprocher les trajets de la tablette et les courses pour repérer des courses faites hors application (dossier §12, tableau des risques). Si elle est retenue, elle doit figurer dans la note d'information et dans la déclaration.
  - Propositions de course : l'historique des refus et des expirations ne sert qu'à l'exploitation et au réglage de l'attribution (décision du product owner titulaire du 21 novembre 2026, Q4 = A, citée par `DispatchOfferPurge` et `backend/README.md`). Aucune évaluation individuelle des chauffeurs n'en est tirée : constat du 22 novembre 2026 sur `backend/src/main/java/sn/fidju/dispatch/`, où les propositions ne sont lues que par course ou pour les propositions en attente, jamais regroupées par chauffeur, et où aucune route du back-office ne les rend.
  - Toutes ces finalités sont à confronter à la liste des finalités admises par la délibération n° 2020-00491/CDP (à vérifier).
- **Base légale envisagée** : exécution du contrat de travail et protection des biens et des recettes de l'employeur (à vérifier). Le consentement des chauffeurs n'est pas retenu comme base, faute d'être libre dans une relation de travail (à vérifier).
- **Personnes** : chauffeurs salariés ; passagers, dont le trajet se lit dans les positions de la course.
- **Données** :
  - positions : identité de la tablette (IMEI, numéro de SIM ; le compte de service Keycloak propre et le rôle `TABLET` ne sont pas activés pendant le pilote, ADR 0065, conséquences) ; véhicule ; service et chauffeur rattachés ; catégorie de la position (en service ; la catégorie « hors service » reste dans le modèle mais ne reçoit aucun point pendant le pilote) ; horodatage de la mesure ; point GPS ; vitesse ; cap ; précision ; alertes (type, véhicule, chauffeur, position, statut, note du gestionnaire) ;
  - propositions de course (migration V34) : course, chauffeur, véhicule et service concernés ; rang de la proposition pour la course ; statut (`PENDING` en attente, puis `ACCEPTED`, `DECLINED`, `EXPIRED` ou `WITHDRAWN`) ; temps d'arrivée et distance d'itinéraire estimés jusqu'au départ ; heures de la proposition, de l'échéance et de la clôture. **Aucune coordonnée** n'y est gardée : le départ de la course se relit dans la course (T2).
- **Règles de collecte pendant le pilote** (ADR 0065, point 1 ; L1-TRK-01) :
  - pendant un service ouvert : positions fréquentes, plus en course qu'au repos ; cadences paramétrables, valeurs à fixer ;
  - service ouvert en dehors des heures d'ouverture : la tablette envoie ses positions de service ; le service ouvert prime (ADR 0061, point 5). La seule borne de la collecte est alors la fermeture du service : fermeture automatique ou forcée d'un service oublié exigée avant toute donnée réelle (#24) ;
  - sans service ouvert, quelle que soit l'heure : la tablette ne mesure et n'envoie aucune nouvelle position. Le cœur refuse toute position qui n'est pas rattachée à un service ouvert **à l'heure de sa mesure** (rôle `TABLET` refusé) ;
  - positions mesurées pendant le service et restées en file à sa fermeture (coupure réseau) : renvoyées et acceptées après la fermeture. Le critère est l'heure de la mesure, pas celle de l'envoi ; ce n'est pas une collecte hors service ;
  - pour un tricycle hors service, les routes de dernière position (`listLatestVehiclePositions`, `getLatestVehiclePosition`) renvoient la dernière position **en service** de son dernier service ; la carte « Flotte en direct » l'affiche grisée, avec son heure, sans chauffeur rattaché, jusqu'à l'ouverture du service suivant (décision du 5 novembre 2026, option B, ADR 0043 ; PR #193 et #194). Ce point n'est pas une position hors service et ne bouge pas tant que le tricycle est hors service.
- **Règles suspendues pendant le pilote** (ADR 0011, L1-TRK-01, L1-TRK-03), applicables seulement si une nouvelle décision reprend la collecte hors service avec l'alerte :
  - suspendu : hors service, pendant les heures d'ouverture, position espacée, envoyée sous l'identité de la tablette ; cadence à fixer. Hors service, les tricycles stationnent au dépôt de FIDJU, dont l'emplacement reste à définir (réponse du product owner du 23 octobre 2026, #23) ;
  - suspendu : règle de détection de l'alerte « circulation hors service » (ADR 0011). Le point de référence est la dernière position du véhicule à la fermeture de son dernier service ou, à défaut, la première position hors service de la plage d'ouverture ; le dépôt n'est pas le point de mesure. Une position à plus du seuil de déplacement de ce point crée l'alerte, sauf si sa précision est moins bonne que le seuil. Une seule alerte ouverte par véhicule, fermée automatiquement à l'ouverture d'un service ;
  - suspendu : les positions hors service ne seraient ni affichées en direct ni renvoyées par les routes de dernière position, et ne serviraient qu'à l'alerte, visible du seul gestionnaire de flotte (dossier §8 ; correction de la PR #22, #23) ;
  - suspendu : la collecte hors service ne serait activée en production qu'après l'information écrite des chauffeurs (L1-TRK-01, ADR 0011) ; l'ADR 0065 exige en outre une nouvelle remise de la note d'information.
- **Usage de la vitesse** : enregistrée avec chaque point. Son usage pour évaluer la conduite n'est prévu par aucune story : **à confirmer par le product owner**. Recommandation : ne pas l'utiliser au pilote et l'écrire dans la note d'information.
- **Destinataires internes** :
  - opérateur, gestionnaire de flotte, support et administrateur : carte « Flotte en direct » des tricycles en service, et dernière position de service, grisée, des tricycles hors service (rôles du contrat 3.3.0) ;
  - gestionnaire : alertes de sortie de zone et de tablette silencieuse ; l'alerte de circulation hors service est reportée (ADR 0064) ;
  - passager : position du tricycle de `ACCEPTEE` à `EN_COURSE` de sa course ;
  - support et administrateur : suivi en direct conservé, comme l'opérateur et le gestionnaire de flotte (décision du product owner titulaire du 5 novembre 2026, #123, ADR 0043). Le constat C5 de la revue du contrat v1, qui recommandait de le retirer au lot 1, est tranché dans ce sens ;
  - propositions de course : le chauffeur, pour la seule proposition en attente qui lui est faite (`getCurrentDispatchOffer`, rôle `DRIVER`, et message `/user/queue/dispatch/offers`) ; aucun rôle du back-office n'a de route de lecture des propositions (contrat, constat du 22 novembre 2026). Le journal de la purge ne donne que le nombre de lignes et la date limite, sans identifiant de chauffeur, de course ni de véhicule.
- **Sous-traitants** : ABI, OVHcloud, opérateur SIM (connectivité), fournisseur MDM (sans localisation propre, à vérifier).
- **Transferts** : Europe (OVHcloud).
- **Conservation** : durées décidées par l'ADR 0022 (option A, 25 octobre 2026, #17), **à valider par un juriste** avant le dépôt du dossier CDP et à confronter à la délibération n° 2020-00491/CDP :
  - positions en service : points bruts 3 mois, puis agrégats sans identifiant de chauffeur ni de véhicule ;
  - positions liées à une course : conservées avec la course (T2) ;
  - positions hors service : 7 jours ; 30 jours après la fermeture de l'alerte `OFF_DUTY_MOVEMENT` qu'elles fondent. **Sans objet pendant le pilote**, aucune n'étant collectée ; la purge à 7 jours est quand même livrée avec son test, comme garde-fou (ADR 0065, conséquences ; L1-TRK-01) ;
  - alertes et notes du gestionnaire : durée de l'alerte, à fixer avec #23 ;
  - propositions de course : **3 mois après la clôture de la proposition** (`closed_at`), puis suppression (décision du product owner titulaire du 21 novembre 2026, Q3 = A, #358 ; purge livrée par la PR #384). Une proposition en attente (`PENDING`) n'est jamais supprimée : elle est d'abord close à l'échéance de son délai de réponse. La purge passe une fois par heure. La durée est réglable (`fidju.dispatch.offers.retention`, 3 mois par défaut) : toute autre valeur impose de mettre à jour ce registre, la note d'information des chauffeurs et la politique de confidentialité. Une proposition supprimée disparaît des sauvegardes à leur rotation (T10) ;
  - mise en œuvre des positions : compression TimescaleDB après 7 jours (dossier §9), purge automatique par politique de rétention, distincte par catégorie (dossier §5).
- **Mesures de sécurité** : tablette en mode kiosque, verrouillage et effacement à distance (dossier §8) ; identité propre à chaque tablette, révocable en cas de vol, sans accès aux courses (ADR 0011, #27) ; compte de service des téléphones non activé dans Keycloak de recette et de production pendant le pilote : un téléphone volé ne peut pas obtenir de jeton par ce compte (ADR 0065, conséquences) ; positions acceptées seulement de la tablette du véhicule (constat C2) et seulement rattachées à un service ouvert à l'heure de leur mesure ; fermeture automatique ou forcée d'un service oublié, pour ne pas traiter un chauffeur absent comme « en service » (#24, bloquant) ; contrôle d'accès par rôle ; filtrage des diffusions à l'émission (#19) ; TLS, chiffrement au repos.
- **Information des personnes** : note d'information remise à chaque chauffeur contre accusé de réception, avant le démarrage (`information-chauffeurs.md`) ; rappel sur l'écran de connexion de la tablette, dont le texte devient « Hors service, le téléphone n'envoie pas sa position à FIDJU. » (ADR 0065, point 2, qui remplace l'ADR 0059, point 2) ; politique de confidentialité de l'app passager pour la position du tricycle pendant la course.
- **Points ouverts** : #23 (préalables), #24 (service oublié), #27 (identité de la tablette), finalité de rapprochement des trajets, usage de la vitesse, heures d'ouverture et cadences en service ; avis du juriste sur les durées de l'ADR 0022 (#17) ; besoin du support et de l'administrateur dans le suivi en direct, à écrire dans la déclaration à partir de l'ADR 0043 ; dernière position de service d'un tricycle resté longtemps hors service, au regard de la durée de conservation des positions en service (#17, ADR 0022) ; nouvelle remise de la note d'information aux chauffeurs déjà informés (ADR 0043, ADR 0065) ; service « Précision de la localisation Google » coupé ou gardé selon l'essai (ADR 0053, point 5), à inscrire ici s'il est gardé ; propositions de course : motif libre du refus (`DispatchOfferDecline.reason`, 500 caractères au plus dans le contrat), sans colonne dans la migration V34, donc non conservé aujourd'hui : **à décider** avant les routes de réponse (partie 4b de L1-DSP-01, #358), car un motif conservé serait un texte libre sur le chauffeur, à décrire ici et dans la note d'information ; reprise éventuelle de la collecte hors service et de l'alerte (après le 22 décembre 2026, par une nouvelle décision ; emplacement du dépôt, cadence hors service et seuil de déplacement resteraient alors à fixer).

### T4 — Dossier et gestion des chauffeurs

- **Finalités** : vérifier que le chauffeur est en règle pour conduire (permis valide, alerte avant expiration) ; l'identifier ; créer son compte de connexion à la tablette ; planifier ses services et enregistrer ses prises et fins de service ; relever le kilométrage ; suivre les courses réalisées ; suivre la qualité de service (notes des passagers, T8).
- **Base légale envisagée** : exécution du contrat de travail ; obligation de l'employeur de s'assurer que le conducteur détient un permis valide (à vérifier).
- **Personnes** : chauffeurs salariés.
- **Données** :
  - identité : nom, prénom, matricule (identifiant de connexion, ADR 0010), numéro de téléphone (le contrat `User` le rend obligatoire : à confirmer pour un chauffeur), langue ;
  - contact montré au passager de `ACCEPTEE` à `TERMINEE` : prénom et numéro à appeler (`DriverSummary.contactPhoneNumber`). Numéro de la carte SIM de la tablette ou numéro du chauffeur : à confirmer avec #56 ; recommandation : jamais le numéro personnel du chauffeur ;
  - compte : mot de passe dans Keycloak, jamais vu par le cœur ni journalisé (ADR 0010) ;
  - pièces du dossier (L1-DRV-03, ADR 0013) : pièce d'identité (numéro, dates, copie), permis (numéro, date de délivrance, date d'expiration, copie), photo. Fichiers chiffrés, numéro de pièce chiffré (#33). **Reporté après le 22 décembre 2026** (ADR 0064, point 1) : aucune pièce n'est enregistrée dans la plateforme avant la reprise de L1-DRV-03, fixée par le product owner titulaire après cette date. Pendant le pilote, les pièces sont tenues hors plateforme (ci-dessous) ;
  - activité : créneaux planifiés, saisis et modifiés au back-office (parties faites de L1-DRV-04) ; services (début, fin, véhicule, kilométrage) ; courses réalisées ; propositions de course reçues et réponses (T3). **Reportés après le 22 décembre 2026** (ADR 0064, points 1 et 2) : la consultation du planning par le chauffeur dans son application, l'indicateur et l'alerte de prise de service hors planning, l'alerte de permis bientôt expiré ;
  - évaluation : notes et commentaires des passagers (T8) ; note moyenne montrée au passager pendant sa course, à partir de 5 notes sur 12 mois glissants, vue aussi par le gestionnaire de flotte et l'administrateur, et par le chauffeur lui-même (ADR 0033, T8) ;
  - caisse : encaissements, écarts déclarés et remises de caisse (T5).
- **Destinataires internes** : gestionnaire de flotte et administrateur pour le dossier, avec consultations journalisées (dossier §8). Recommandation : pas d'accès de l'administrateur aux fichiers (#25) ; ce changement demanderait une nouvelle décision remplaçant en partie l'ADR 0013. Alerte de prise de service hors planning réservée au gestionnaire de flotte, alerte de permis bientôt expiré au gestionnaire et à l'administrateur ; ni l'opérateur ni le support ne les voient (contrat 2.0.0, #34) ; ces deux alertes sont reportées (ADR 0064). Le planning est consultable et modifiable au back-office ; le chauffeur ne le voit pas dans son application tant que la fin de L1-DRV-04 est reportée (ADR 0064, conséquences). Le chauffeur voit ses remises.
- **Pièces tenues hors plateforme pendant le pilote** (ADR 0064, conséquences ; ADR 0065, point 3) : sans le dossier chauffeur, le gestionnaire tient le permis, la pièce d'identité et la photo des chauffeurs hors de la plateforme, sans le chiffrement ni le journal des consultations prévus par L1-DRV-03. Ces pièces suivent une consigne écrite stricte, remise au gestionnaire avant le pilote (`consigne-pieces-chauffeurs.md`) :
  - un seul support, sécurisé et identifié ;
  - jamais sur un téléphone personnel, jamais dans une messagerie (WhatsApp, courriel, SMS) ;
  - accès limité aux personnes de Kanuuren SUARL désignées par écrit par l'exploitant (gestionnaire de flotte compris) ; jamais ABI ni ses agents ;
  - conservation : celle de ce registre (#25) ; tant qu'elle n'est pas fixée, pièces remplacées détruites dans les 30 jours, dossier d'un chauffeur parti gardé jusqu'à l'avis du juriste.
  - Ce traitement reste celui du responsable de traitement, même hors plateforme : il est à décrire dans le dossier B de la déclaration (à vérifier par le juriste). ABI, OVHcloud et le fournisseur MDM n'y ont aucun accès. Le support retenu (nature, lieu, protection) est **à préciser** par l'exploitant (#25).
- **Sous-traitants** : ABI, OVHcloud, MDM (compte sur la tablette). Aucun pour les pièces tenues hors plateforme.
- **Transferts** : Europe (OVHcloud). Aucun pour les pièces tenues hors plateforme, si le support retenu reste au Sénégal (à préciser avec le support, #25).
- **Conservation** : **à décider (#25)**. Propositions : pièces remplacées supprimées dans les 30 jours ; dossier après le départ du chauffeur : durée fixée par le juriste ; planning et services : avec les remises de caisse (T5) ; notes : voir T8. Pendant le pilote, pour les pièces tenues hors plateforme, la règle d'attente de l'ADR 0065 (point 3) s'applique : pièces remplacées détruites dans les 30 jours, dossier d'un chauffeur parti gardé jusqu'à l'avis du juriste.
- **Mesures de sécurité** : fichiers chiffrés, clé hors base et hors dépôt, contrôle du type par le contenu, ré-encodage des images et suppression des métadonnées EXIF, `Content-Disposition: attachment`, taille maximale (#33) ; aucun lien public ; journal sans numéro de pièce ni nom de fichier ; comptes Keycloak gérés par l'administrateur, console de compte fermée (#51) ; blocage progressif après échecs (#28).
- **Information des personnes** : note d'information des chauffeurs (`information-chauffeurs.md`).
- **Points ouverts** : #25 (finalité de la copie de la pièce d'identité, régime du numéro national d'identification, accès de l'administrateur, conservation ; support des pièces tenues hors plateforme et personnes désignées par écrit) ; #33 ; #34 ; #58 ; photo du chauffeur montrée au passager ou non (L1-DRV-03) ; reprise de L1-DRV-03 et de la fin de L1-DRV-04 après le 22 décembre 2026 (ADR 0064), avec le sort des pièces tenues hors plateforme à cette reprise (à décider, #25).

### T5 — Paiements Wave, Orange Money et espèces, reçus, remboursements, remises de caisse

- **Finalités** : encaisser le prix de la course après la course (ADR 0009) ; confirmer le paiement mobile ; replier en espèces ; suivre les courses non payées ; rembourser ; émettre les reçus (**reporté après le 22 décembre 2026**, L1-PAY-04, ADR 0064, point 3 : pendant le report, aucun reçu n'est disponible dans l'app passager ni envoyé par SMS, et une preuve de paiement se demande au support) ; contrôler les recettes en espèces par la remise de caisse validée (ADR 0012) ; tenir la comptabilité.
- **Base légale envisagée** : exécution du contrat de transport ; obligations comptables de l'exploitant ; exécution du contrat de travail pour la remise de caisse (à vérifier).
- **Personnes** : passagers ; clients sans compte ; chauffeurs (encaissements, écarts, remises) ; personnel qui valide ou rembourse.
- **Données** : course, montant en francs CFA entiers, mode de paiement, référence de transaction de l'opérateur, statut et révisions du paiement ; montant remboursé, motif, mode, auteur ; reçu (numéro, date, envois par SMS), reporté avec L1-PAY-04 ; remise de caisse (nombre de courses en espèces, montant attendu, montant déclaré, montant remis, écart, commentaire, valideur) ; liste des courses non payées (`listUnpaidRides`), qui sert la vue `Ride` du back-office (`RideReader.FLEET_RIDES_AUDIENCE`) : nom et numéro du client d'une course opérateur, départ et arrivée précis, montant dû, mode, dernier paiement (motif d'écart servi au seul gestionnaire de flotte et à l'administrateur).
- **Données exclues** : aucune donnée de carte ni de compte mobile money n'est stockée, seulement la référence de transaction (dossier §8, L1-PAY-02, L1-PAY-04). Le champ libre d'un remboursement manuel doit l'interdire explicitement (#30).
- **Destinataires internes** : passager (ses paiements ; ses reçus à la reprise de L1-PAY-04) ; chauffeur (encaissements de ses services, ses remises) ; gestionnaire (remises à valider) ; opérateur, gestionnaire de flotte, support et administrateur : liste des courses terminées non payées (L1-PAY-02), avec le nom et le numéro du client, le départ et l'arrivée, jusqu'au paiement et au plus 90 jours après la fin de la course ; accès du support journalisé ; administrateur inclus par décision du 12 novembre 2026 (PR #269) ; état gardé par la décision du 13 novembre 2026 (option A, ADR 0061, #29) ; support et administrateur (remboursements) ; comptable de l'exploitant.
- **Sous-traitants et destinataires externes** : Wave (lot 1), Orange Money (lot 2), qualification à faire (section 3) ; passerelle SMS (reçu, à la reprise de L1-PAY-04) ; ABI ; OVHcloud.
- **Transferts** : Europe (OVHcloud) ; pays de traitement des opérateurs de paiement et de la passerelle SMS (à vérifier).
- **Conservation** :
  - pièces comptables (reçus à la reprise de L1-PAY-04, encaissements, remboursements, remises validées) : durée légale de conservation des pièces comptables, **à vérifier par le comptable** (10 ans selon l'Acte uniforme OHADA relatif au droit comptable, à confirmer). Cette durée ne justifie pas de garder le trajet : les éléments comptables sont conservés sans départ ni arrivée au-delà de la durée de T2 ;
  - corps bruts des notifications des opérateurs : **à décider**, proposition 90 jours, seuls les champs utiles restant ensuite ;
  - courses non payées : une course sort de la liste dès qu'elle passe `PAYEE`, et au plus tard 90 jours après la fin de la course ; elle n'est plus relancée et reste dans l'historique des courses jusqu'à l'anonymisation à 12 mois (T2, #322). Durée de séjour : paramètre d'administration, valeur 90 jours, toujours inférieur à 12 mois ; toute autre valeur impose de mettre à jour la politique de confidentialité et ce registre (ADR 0061, décision 9). Mise en œuvre à prévoir dans le cœur (L1-PAY-02) : aujourd'hui, une course jamais payée reste dans la liste sans limite.
- **Mesures de sécurité** : vérification de signature des notifications serveur et traitement idempotent (dossier §7) ; rapprochement de la notification avec la session de paiement, le montant dû et la devise, avec fenêtre d'horodatage (constat B4) ; secrets des opérateurs hors du dépôt ; environnements de test seulement jusqu'à la validation humaine ; double validation et plafond des remboursements manuels (#30) ; signalement d'un encaissement rejoué après validation de la remise (#35) ; journal d'audit des validations de caisse et des remboursements.
- **Information des personnes** : politique de confidentialité de l'app passager ; reçu, à la reprise de L1-PAY-04 ; note d'information des chauffeurs (encaissements et écarts de caisse, #34).
- **Points ouverts** : #12 (contrats et documentation des opérateurs), #30, #31 (mentions légales du reçu : celles de l'exploitant), #35, B4 ; preuve de paiement donnée par le support pendant le report du reçu (ADR 0064) : contenu, canal d'envoi et vérification que la demande vient bien du payeur **à décider**, sans issue ouverte. Recommandation : ni départ ni arrivée, comme pour le reçu par SMS (T6), et aucune donnée de compte Wave.

### T6 — SMS et notifications

- **Finalités** : envoyer le code de connexion des passagers ; prévenir des étapes de course par notification push, avec SMS de secours si l'appareil n'est pas joignable (L1-NOT-01) ; informer le client d'une course opérateur ; envoyer le reçu par SMS (reporté après le 22 décembre 2026 avec L1-PAY-04, ADR 0064 : aucun SMS de reçu pendant le report) ; envoyer un lien de partage ; proposer une course au chauffeur ; prévenir l'équipe d'astreinte (T7).
- **Base légale envisagée** : exécution du contrat de transport (à vérifier). Tout message promotionnel, par exemple la diffusion d'un code promotionnel par SMS, est de la prospection : consentement préalable à recueillir et à vérifier avant la première campagne (#32).
- **Personnes** : passagers, clients sans compte, destinataires d'un lien de partage, chauffeurs, personnel d'astreinte.
- **Données** : numéro de téléphone, gabarit et texte du message (français ou wolof selon le profil), statut d'envoi, horodatage ; installations push : identifiant d'installation, jeton FCM, plateforme, version de l'app.
- **Contenu minimal des messages** : reçu par SMS sans départ ni arrivée (recommandation de #31, reprise par le prototype, arbitrage formel attendu à la reprise de L1-PAY-04) ; SMS d'escalade sans nom ni numéro du passager (#59) ; gabarits fixes, pas de texte libre de l'opérateur (#29) ; notifications push sans adresse ni numéro.
- **Destinataires internes** : aucun, hors support pour les incidents d'envoi (numéros masqués).
- **Sous-traitants** : passerelle SMS (L0-H9, #18) ; Google FCM, et le service de notification d'Apple pour iOS (à vérifier) ; ABI ; OVHcloud.
- **Transferts** : pays de la passerelle SMS et de FCM (à vérifier) ; Europe (OVHcloud).
- **Conservation** : **à décider, pas d'issue ouverte**. Propositions : journal des envois (numéro masqué, gabarit, statut, horodatage) 3 mois, texte complet non conservé ; jetons FCM supprimés à la déconnexion, à la suppression du compte ou quand FCM les déclare invalides.
- **Mesures de sécurité** : faux fournisseur en développement et en recette (L1-NOT-01 ; L1-PAY-04 à sa reprise) ; clé de la passerelle hors du dépôt ; numéros masqués dans les journaux ; limitation de débit des routes qui déclenchent un SMS (constat C10) ; installation push liée à son jeton (R4).
- **Information des personnes** : politique de confidentialité de l'app ; script de l'opérateur pour le client sans compte (R11, `script-appel-operateur.md`, brouillon à valider ; voir T2).

### T7 — Alertes de sécurité

- **Finalités** : permettre au passager ou au chauffeur de demander de l'aide pendant une course ; transmettre l'alerte à l'opérateur avec la course, les personnes et la position ; prévenir l'équipe d'astreinte par SMS sans accusé de réception (L1-SAF-01).
- **Base légale envisagée** : sauvegarde de l'intérêt vital ou de la sécurité des personnes, exécution du contrat de transport (à vérifier).
- **Personnes** : passagers, chauffeurs, personnel d'astreinte (numéros des destinataires du SMS d'escalade, `SafetySettings.escalationPhoneNumbers`).
- **Données** : course, véhicule, chauffeur, passager (nom d'affichage, numéro), position du déclenchement (téléphone du passager ou tablette), positions de la tablette pendant l'alerte, horodatages, accusé de réception, compte rendu de clôture.
- **Données sensibles** : le compte rendu libre peut recevoir des informations de santé. Recommandation : compte rendu structuré (fausse alerte, incident résolu, intervention de secours, autre), texte libre facultatif avec la consigne « ne notez pas de détail médical » (#59). Si des données de santé restent possibles, le régime de la CDP pour les données sensibles est à vérifier.
- **Destinataires internes** : opérateur (L1-SAF-01) ; gestionnaire, support et administrateur à restreindre (constat C4) ; équipe d'astreinte (SMS minimal) ; transmission éventuelle aux secours ou aux forces de l'ordre : procédure à écrire (à vérifier).
- **Sous-traitants** : passerelle SMS, FCM, ABI, OVHcloud.
- **Transferts** : Europe (OVHcloud) ; FCM et passerelle SMS (à vérifier).
- **Conservation** : **à décider (#59)**. Proposition : alertes et comptes rendus 12 mois après la clôture ; positions de l'alerte conservées avec elle.
- **Mesures de sécurité** : confirmation avant envoi ; diffusion limitée ; SMS d'escalade minimal (numéro d'alerte, tricycle, quartier, heure) ; journal d'audit des consultations.
- **Information des personnes** : message affiché avant confirmation (« L'opérateur FIDJU recevra votre position et les informations de la course », prototype L0-05) ; politique de confidentialité ; note d'information des chauffeurs.

### T8 — Support, réclamations, notation et signalements

- **Finalités** : lot 1 : notation mutuelle après la course ; information du passager sur la note moyenne de son chauffeur, pendant sa course (ADR 0033) ; signalement d'un problème par le passager ou d'un passager par le chauffeur (enregistré sans traitement par le support avant le lot 2, ADR 0013) ; remboursements (T5). Lot 2 : tickets de réclamation, objets perdus, historique client (dossier §3). Traitement des demandes d'accès et de suppression des personnes (dossier §8).
- **Base légale envisagée** : exécution du contrat de transport ; pour la notation des chauffeurs, exécution du contrat de travail (évaluation de la qualité de service), à vérifier. Pour l'affichage de la note moyenne aux passagers, base à qualifier par le juriste : ce n'est pas une nécessité du contrat de transport, et le consentement du chauffeur salarié ne serait pas libre (M16 du dossier CDP).
- **Personnes** : passagers, chauffeurs.
- **Données** : note de 1 à 5, commentaire libre (1 000 caractères au plus), auteur, personne notée, course, date d'enregistrement ; note moyenne d'un chauffeur montrée au passager, calculée à chaque lecture et jamais enregistrée (ADR 0033) ; signalement (description libre, 2 000 caractères au plus) ; échanges avec le support (lot 2).
- **Notation des chauffeurs salariés** : c'est une évaluation du personnel. La conformité recommandait de ne pas montrer la note moyenne au passager (constat C24 de la revue de la PR #54, ADR 0018). Le product owner titulaire en a décidé autrement le 31 octobre 2026 : **ADR 0033, qui remplace l'ADR 0018 pour la note**.
  - **Finalité de l'affichage** : informer le passager sur le chauffeur qui vient le chercher. La note ne sert pas à l'attribution des courses, ni automatique ni manuelle (ADR 0033, arbitrage du 31 octobre 2026, #58) : `dispatch` ne la lit pas, et l'opérateur ne la voit pas (constat C84, traité).
  - **Ce qui est montré** : la note moyenne, arrondie à une décimale (« 4,8 ★ »), sur les écrans de suivi de la course du passager (`ACCEPTEE`, `SUR_PLACE`, `EN_COURSE`) et nulle part ailleurs pour le passager : ni reçu, ni historique (`DriverSummary.averageRating`, contrat 2.2.0). Ce champ reste vide dans la vue de la course du chauffeur et dans les vues du back-office.
  - **Back-office** (arbitrage du 31 octobre 2026, constat C84) : la note moyenne n'est vue que par le gestionnaire de flotte et l'administrateur, dans la liste des chauffeurs (`Driver.averageRating`, `listDrivers`), avec le même calcul que pour le passager. Le champ est absent de la réponse pour l'opérateur et le support.
  - **Le chauffeur, pour sa propre note** (arbitrage du 31 octobre 2026, constat C83) : même valeur que celle du passager, mais recalculée une fois par nuit, sur les notes enregistrées pendant les 12 mois qui précèdent le dernier passage de minuit (`Africa/Dakar`) ; « Nouveau chauffeur » sous 5 notes (`UserProfile.averageRating`, rôle `DRIVER`). Le chauffeur ne peut donc pas relier une variation de sa note à sa dernière course ni retrouver le passager qui l'a notée. Ni le nombre de notes, ni les notes, ni les commentaires ne lui sont montrés sur la tablette.
  - **Garde-fous** : moyenne sur les notes des 12 derniers mois glissants ; affichage à partir de 5 notes sur la période, « Nouveau chauffeur » en dessous ; calcul, seuil et arrondi faits par le serveur, en nombres entiers à partir du nombre et de la somme des notes (constat C82, traité) ; le passager ne reçoit ni le nombre de notes, ni les notes une à une, ni les commentaires, ni l'identité des auteurs. Fenêtre et seuil sont des valeurs de configuration du serveur fixées par l'ADR 0033, pas des paramètres d'administration : les changer demande une nouvelle décision et la mise à jour de la politique publiée et de la note d'information.
  - **Information des chauffeurs** : la note d'information (`information-chauffeurs.md`, section 6) décrit la finalité, l'affichage, le seuil, la période, ce qui n'est jamais montré et la conservation. **L'affichage aux passagers ne commence pas avant sa remise à chaque chauffeur**, contre accusé de réception.
  - **Points ouverts** : usage des notes par l'employeur (entretien, évaluation, sanction) ; traitement d'une note abusive ; sort des notes d'un passager qui supprime son compte (question 9 de L1-ACC-03) : #58. Lecture des notes une à une et des commentaires au back-office : aucune route au lot 1 ; à définir avant d'en ouvrir une, pour que le support ne puisse pas reconstituer la note moyenne (réserve R113).
- **Destinataires internes** : support ; gestionnaire pour les notes et signalements concernant les chauffeurs ; note moyenne d'un chauffeur : gestionnaire de flotte et administrateur seulement au back-office, ni opérateur ni support ; passager, pour la seule note moyenne de son chauffeur pendant sa course ; chauffeur, pour sa propre note, recalculée une fois par nuit (ADR 0033, arbitrages du 31 octobre 2026, #58).
- **Sous-traitants** : ABI, OVHcloud.
- **Transferts** : Europe (OVHcloud).
- **Conservation** :
  - **notes et commentaires : 12 mois après leur enregistrement**. Durée annoncée par la politique de confidentialité publiée le 31 octobre 2026 (§7, « Notes, commentaires et signalements : 12 mois »), retenue par le product owner titulaire le 30 octobre 2026 sous réserve de l'avis du juriste et approuvée à la fusion de la PR #92. La note moyenne n'est pas conservée : elle est recalculée à chaque lecture sur les notes des 12 derniers mois glissants (ADR 0033). La durée de conservation ne doit pas être plus courte que la fenêtre de calcul ;
  - **signalements : 12 mois après leur dépôt**. Point de départ fixé par le product owner titulaire le 31 octobre 2026 (#58) et écrit dans la politique publiée (§7). Le dépôt est l'heure de réception par le serveur, jamais l'heure de l'appareil ;
  - **purge** : chaque nuit, au passage de minuit (`Africa/Dakar`), elle supprime les notes et commentaires enregistrés, et les signalements déposés, plus de 12 mois avant (conception, module `safety`). Une donnée est ainsi supprimée dans les 24 heures qui suivent ses 12 mois, puis disparaît des sauvegardes à leur rotation (T10). Le cœur refuse de démarrer si la fenêtre de calcul dépasse la conservation des notes ;
  - tickets du lot 2 : à fixer avec le module Support.
- **Mesures de sécurité** : commentaires et signalements non visibles de la personne notée sans modération (à décider) ; consigne de ne pas saisir de donnée sensible ; contrôle d'accès par rôle ; la note moyenne passe par `DriverPublicRating` (`driver`), qui ne renvoie ni le nombre de notes, ni les notes, ni les commentaires, et n'est renseignée que dans la vue du passager (test d'API sur chaque vue, L1-RID-04) ; `Driver.averageRating` absent pour l'opérateur et le support (tests d'API par rôle, L1-SAF-02 et L1-DSP-02) ; note du chauffeur pour lui-même lue par la SPI `DriverOwnRatingProvider`, sans nombre ni détail des notes ; horodatage par le serveur ; purge nocturne des notes, commentaires et signalements à 12 mois, avec un test de purge (L1-SAF-02).
- **Information des personnes** : politique de confidentialité (§3.1 « La note du chauffeur », §3.3, §4 et §5, modifiés le 31 octobre 2026 ; §3.3 et §7 complétés après les arbitrages du même jour) ; note d'information des chauffeurs (section 6), remise avant l'affichage.

### T9 — Journaux techniques, journal d'audit et supervision

- **Finalités** : sécurité des systèmes, diagnostic des incidents, disponibilité ; preuve des actions sensibles (journal d'audit) ; détection des abus (envoi massif de codes, essais de connexion).
- **Base légale envisagée** : obligation de sécurité du responsable de traitement (à vérifier).
- **Personnes** : tous les utilisateurs et le personnel.
- **Données** :
  - journaux applicatifs centralisés (Loki) et journaux d'accès du proxy : adresse IP, route, horodatage, identifiant de l'utilisateur ;
  - métriques (Prometheus), en principe sans donnée personnelle ;
  - événements de connexion et d'administration de Keycloak, à activer en recette et en production (R18) ;
  - journal d'audit (dossier §8) : validation de caisse, modification de tarif, codes promotionnels, remboursements, correction de kilométrage, accès aux trajets d'un passager, consultation du dossier chauffeur (à la reprise de L1-DRV-03, ADR 0064) ; journal des transitions de course ;
  - plantages des apps (Crashlytics), si l'usage est confirmé.
- **Règles** : jamais de numéro de téléphone complet, de jeton, de code SMS, de mot de passe, de numéro de pièce, ni de position précise d'un passager hors besoin ; pas de numéro ni de jeton dans les URL (constat C8).
- **Destinataires internes** : ABI (exploitation technique), administrateur ; journal d'audit consultable par l'administrateur et, pour sa partie, par le gestionnaire.
- **Sous-traitants** : ABI, OVHcloud, Google (Crashlytics).
- **Transferts** : Europe (OVHcloud) ; Crashlytics (à vérifier).
- **Conservation** : **à décider, pas d'issue ouverte**. Propositions : journaux applicatifs et du proxy 30 jours ; événements Keycloak 90 jours ; journal d'audit 12 mois, ou la durée de l'objet audité quand elle est plus longue (pièces comptables).
- **Mesures de sécurité** : accès restreint et nominatif ; journaux sur le serveur de production, sans copie vers un poste ; durée de rétention configurée dans Loki et Keycloak.

### T10 — Sauvegardes

- **Finalités** : restaurer les données après un incident (sauvegarde quotidienne et restauration à un instant donné par pgBackRest, test de restauration mensuel, dossier §10).
- **Base légale envisagée** : obligation de sécurité (à vérifier).
- **Personnes et données** : copie de la base PostgreSQL (toutes les données des traitements T1 à T9), de la base Keycloak et des fichiers du dossier chauffeur (emplacement de stockage des fichiers à préciser par l'architecture ; aucun fichier tant que L1-DRV-03 est reportée, ADR 0064 ; les pièces tenues hors plateforme ne sont pas dans ces sauvegardes, T4).
- **Lieu** : OVHcloud en Europe. Lieu de la copie hors site (même région ou autre région) **à décider** avec la commande du serveur (L0-H6, #15).
- **Conservation** : **à décider, pas d'issue ouverte**. Proposition : 30 jours glissants. Conséquence à écrire dans la politique de confidentialité et dans la note d'information : une donnée supprimée ou purgée en base reste dans les sauvegardes jusqu'à la fin de leur rotation ; après une restauration, les suppressions et purges intervenues depuis la sauvegarde sont rejouées.
- **Mesures de sécurité** : sauvegardes chiffrées, clé hors du serveur sauvegardé ; accès restreint ; test de restauration dans un environnement isolé, détruit après le test, jamais dans l'environnement de recette ni sur un poste de développement (R17).

### T11 — Comptes et accès du personnel du back-office

- **Finalités** : authentifier le personnel (opérateurs, gestionnaires de flotte, support, administrateurs) et contrôler ses droits ; tracer ses actions sensibles (T9).
- **Base légale envisagée** : exécution du contrat de travail ou du contrat de prestation ; obligation de sécurité (à vérifier).
- **Personnes** : personnel de l'exploitant ; personnel d'ABI qui détient un rôle d'administration.
- **Données** : nom, prénom, adresse électronique, numéro de téléphone, rôles, secret du double facteur (Keycloak), sessions, journal d'audit.
- **Destinataires internes** : administrateurs.
- **Sous-traitants** : ABI, OVHcloud.
- **Transferts** : Europe (OVHcloud).
- **Conservation** : **à décider, pas d'issue ouverte**. Proposition : compte désactivé au départ de la personne, supprimé 12 mois après ; journal d'audit selon T9.
- **Mesures de sécurité** : mot de passe et double facteur imposé par le flux de connexion pour les quatre rôles du back-office (#50) ; rôles limités par client (#50) ; console de compte fermée et connexion par adresse électronique désactivée (#51) ; secret du cœur et droits d'administration des comptes encadrés (#52).

### T12 — Site public fidju.sn et boîte contact@fidju.sn

Ajouté le 29 octobre 2026 (story L0-08, #81 ; ADR 0026 et 0029).

- **Finalités** : présenter le service FIDJU et son exploitant ; publier la politique de confidentialité des apps (adresse donnée à Apple, à Google Play et à Wave) ; recevoir les questions et les demandes d'exercice des droits adressées à `contact@fidju.sn`.
- **Base légale envisagée** : pour les messages reçus, traitement de la demande de la personne ; pour les journaux de l'hébergeur, sécurité du service (à vérifier).
- **Personnes** : visiteurs du site ; personnes qui écrivent à `contact@fidju.sn`.
- **Données** :
  - site : aucune donnée collectée par FIDJU. Ni formulaire, ni compte, ni cookie, ni traceur, ni mesure d'audience, ni police, script ou image chargés depuis un tiers (critères de L0-08) ;
  - journaux techniques tenus par GitHub Pages : adresse IP, date et heure, page demandée, navigateur (liste à vérifier dans la documentation de GitHub) ;
  - messages : adresse électronique de l'expéditeur, contenu du message et pièces jointes éventuelles.
- **Source** : le visiteur, l'expéditeur.
- **Destinataires internes** : personnes qui relèvent la boîte `contact@fidju.sn` (à désigner) ; aucun pour les journaux du site, si FIDJU n'y a pas accès (à vérifier).
- **Sous-traitants et destinataires** : GitHub, Inc. (qualification à faire, section 3) ; OVHcloud pour la redirection de `contact@fidju.sn` vers les boîtes de Kanuuren SUARL et d'ABI, et hébergeurs de ces boîtes (à préciser).
- **Transferts** : hors d'Europe pour les journaux du site (GitHub, États-Unis à vérifier) ; pays de l'hébergeur de la messagerie (à préciser).
- **Conservation** : journaux du site selon la politique de GitHub (à vérifier) ; messages : **à décider**, proposition 12 mois après la réponse, demandes d'exercice des droits conservées avec leur trace (procédure du §6).
- **Mesures de sécurité** : site statique, publié depuis `main` après pull request et revue (ADR 0029) ; HTTPS imposé ; domaine vérifié dans les réglages GitHub contre la prise de contrôle du domaine (recommandation de l'ADR 0029).
- **Information des personnes** : section « Le site fidju.sn » de la politique de confidentialité (`politique-confidentialite-site.md`).
- **Points ouverts** : qualification de GitHub ; accès de FIDJU aux journaux de visite ; hébergeurs des boîtes de destination de la redirection ; durée de conservation des messages. L'envoi depuis `contact@fidju.sn` est décidé (ADR 0030) : vérifier qu'un message part et arrive (revue de la politique, R2).
- **Politique publiée** : version du 31 octobre 2026 ; passages retirés en attente d'avis listés dans `politique-confidentialite-site.md` (X1 à X27).

## 6. Droits des personnes

- **Droits** : la loi n° 2008-12 reconnaît aux personnes des droits sur leurs données. La liste exacte (information, accès, opposition, rectification, suppression), les délais de réponse et la possibilité de saisir la CDP sont **à vérifier** par le juriste.
- **Passagers** : exercice depuis l'app (accès et suppression du compte, constat B5, sans story à ce jour) ou auprès du support (dossier §8).
- **Chauffeurs** : auprès du contact désigné par l'exploitant (note d'information).
- **Clients sans compte, destinataires d'un lien de partage, personnel d'astreinte** : auprès du contact désigné ; modalités d'information à prévoir (script de l'opérateur, brouillon dans `script-appel-operateur.md` ; page du lien de partage). Exercice des droits par un client sans compte qui n'a pas d'adresse électronique : à décider (question 4 du script).
- **Procédure interne à rédiger** : réception de la demande, vérification de l'identité sans collecter de pièce supplémentaire si possible, délai, réponse, trace de la demande.

## 7. Mesures de sécurité communes

Reprises du dossier de conception (section 8) et des revues de conformité :

- authentification centralisée par Keycloak ; contrôle d'accès par rôle déclaré sur chaque écran et chaque route ;
- chiffrement en transit (TLS 1.2 minimum) et au repos (disques, sauvegardes) ;
- aucune donnée de carte ni de compte mobile money ;
- secrets hors du dépôt, posés par un humain ; environnements de test des opérateurs de paiement jusqu'à la validation humaine ;
- tablettes en mode kiosque, verrouillage et effacement à distance, identité propre révocable ;
- journal d'audit des actions sensibles ; journaux sans numéro complet, jeton ni position précise du passager ;
- données fictives seulement en développement et en recette ;
- revue de conformité des pull requests `validation-humaine` et accord écrit du product owner titulaire avant fusion (ADR 0008).

## 8. Récapitulatif des durées de conservation

| Données | État | Proposition (à valider par un juriste) | Suivi |
| --- | --- | --- | --- |
| Positions en service | Décidée (ADR 0022), sous réserve du juriste | Points bruts 3 mois, puis agrégats sans identifiant ; position liée à une course conservée avec la course | #17 (L0-H8) |
| Positions hors service | Décidée (ADR 0022), sous réserve du juriste ; **sans objet pendant le pilote**, aucune collecte (ADR 0065) | 7 jours sans alerte ; points d'une alerte jusqu'à 30 jours après sa fermeture ; purge à 7 jours livrée comme garde-fou | #17, #23 |
| Alertes de circulation hors service et notes du gestionnaire | À décider ; alerte reportée après le 22 décembre 2026 (ADR 0064) | Durée de l'alerte | #23 |
| Propositions de course (`dispatch_offers`) | Décidée le 21 novembre 2026 (Q3 = A), sous réserve du juriste ; purge livrée (PR #384) | 3 mois après la clôture de la proposition ; proposition en attente jamais supprimée ; purge une fois par heure | #358 |
| Pièces du dossier chauffeur | À décider ; dossier reporté (ADR 0064) ; pièces tenues hors plateforme pendant le pilote (ADR 0065, point 3) | Pièces remplacées supprimées sous 30 jours ; après départ du chauffeur : durée fixée par le juriste. En attendant, hors plateforme : pièces remplacées détruites dans les 30 jours, dossier d'un chauffeur parti gardé jusqu'à l'avis du juriste (ADR 0065) | #25 |
| Compte passager | À décider | Jusqu'à suppression, ou 24 mois sans connexion | Issue à ouvrir (avec B5) |
| Courses et événements | À décider | 12 mois, puis anonymisation | Issue à ouvrir |
| Pièces comptables | Durée légale ; aucun reçu émis tant que L1-PAY-04 est reportée (ADR 0064) | Durée légale des pièces comptables (10 ans selon l'Acte uniforme OHADA, à confirmer par le comptable), sans trajet | Issue à ouvrir |
| Notifications brutes des opérateurs de paiement | À décider | 90 jours | Issue à ouvrir |
| Alertes de sécurité et comptes rendus | À décider | 12 mois après clôture | #59 |
| Notes et commentaires | Annoncée dans la politique publiée (PR #92), sous réserve du juriste | 12 mois après leur enregistrement ; note moyenne jamais conservée, recalculée sur 12 mois glissants (ADR 0033) | #58 |
| Signalements | Annoncée dans la politique publiée, sous réserve du juriste ; point de départ fixé le 31 octobre 2026 | 12 mois après leur dépôt | #58 |
| Journal des SMS et notifications | À décider | 3 mois, numéro masqué | Issue à ouvrir |
| Journaux techniques | À décider | 30 jours (applicatifs, proxy), 90 jours (Keycloak) | Issue à ouvrir |
| Journal d'audit | À décider | 12 mois, ou durée de l'objet audité | Issue à ouvrir |
| Sauvegardes | À décider | 30 jours glissants | Issue à ouvrir, avec #15 |
| Comptes du personnel | À décider | Suppression 12 mois après désactivation | Issue à ouvrir |
| Journaux de visite du site public | Selon GitHub | Durée de GitHub, à vérifier ; FIDJU n'en tient aucune copie | #81 |
| Messages reçus sur `contact@fidju.sn` | À décider | 12 mois après la réponse | Issue à ouvrir |

Recommandation : regrouper les durées « issue à ouvrir » dans une seule issue `validation-humaine`, arbitrée en même temps que #17, pour que la déclaration à la CDP porte des durées fermes.

## 9. Tenue du registre

- Mettre à jour ce registre à chaque nouveau traitement, nouveau destinataire, nouveau sous-traitant, changement de pays d'hébergement ou de durée de conservation, et à chaque lot (le lot 2 ajoute Orange Money, les réservations, les tableaux de bord et le support).
- Toute pull request `validation-humaine` qui modifie un traitement indique si le registre change.
- Version validée : à dater et à faire approuver par le responsable de traitement.
