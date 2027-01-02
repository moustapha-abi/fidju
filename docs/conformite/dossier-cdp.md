# FIDJU — Projet de dossier pour la Commission de protection des Données Personnelles (CDP)

Équipe FIDJU, conformité et sécurité · projet du 23 octobre 2026, mis à jour le 31 octobre 2026 (M16, note du chauffeur, ADR 0033, et arbitrages du même jour, #58) et le 5 novembre 2026 (M25, carte « Flotte en direct », ADR 0043) et le 22 novembre 2026 (positions hors service suspendues pendant le pilote, dossier chauffeur et reçu reportés, pièces des chauffeurs tenues hors plateforme, propositions de course ; ADR 0064 et 0065, #358 ; M4, M5, M14, M23, M26 à M28) et le 2 janvier 2027 (durées des remboursements, de leur journal d'audit et des essais refusés de code promotionnel, M7 ; L1-PAY-03, #813 ; L1-PRC-02, #818) et le 2 janvier 2027 (partage du trajet : validité du lien, M7 et M29 ; L1-RID-04, #822, ADR 0097) et le 2 janvier 2027, soir (M19 : suppression du compte passager, estimations et usages de codes promotionnels détachés, PR #924, L1-ACC-03, #93 ; garde de « Mes courses » sur le téléphone, choix 3 A, #814 ; M29 : limite par adresse IP et sous-domaine de la page du proche décidés, choix 1 B et 2 oui, masquage au frontal de la recette, PR #925) · story L0-07 (issue #62)

> **Statut : projet préparatoire.** Ce dossier prépare les formalités auprès de la CDP. Il ne vaut pas avis juridique et doit être relu par un juriste. **Le dépôt, la signature et le paiement éventuel sont des gestes du product owner titulaire et du responsable de traitement** : le dossier s'arrête au dernier geste. Le détail des traitements est dans `registre-traitements.md` ; la note remise aux chauffeurs est dans `information-chauffeurs.md`.

## 1. Repères juridiques, à vérifier avant le dépôt

| Repère | Ce qui est établi pour ce dossier | Ce qui reste à vérifier |
| --- | --- | --- |
| Loi n° 2008-12 du 25 janvier 2008 sur la protection des données à caractère personnel | Texte de référence cité par le dossier de conception (section 8) | **Qu'au moment du dépôt, le texte en vigueur est toujours la loi n° 2008-12** : une réforme est annoncée depuis 2021. Si un nouveau texte est entré en vigueur, reprendre la section 3 entière. |
| Décret d'application n° 2008-721 | Texte d'application de la loi | Contenu des formalités (déclaration, autorisation), mentions obligatoires, délais de réponse de la CDP. |
| Délibération de portée générale n° 2020-00491/CDP sur la géolocalisation des véhicules des salariés | Existe ; selon la presse (Le Soleil, janvier 2021), l'employeur qui géolocalise ses véhicules doit faire une déclaration à la CDP | Texte exact : finalités admises, durée de conservation, régime hors temps de travail, information des salariés, éventuelle déclaration simplifiée ou de conformité. |
| Formulaires et procédure de la CDP | — | Sur le site officiel de la CDP au moment du dépôt : dépôt en ligne ou papier, formulaires, pièces, frais éventuels, délais. |

Tout ce qui, dans la suite, n'est ni dans ce tableau ni dans les documents du dépôt est une hypothèse de travail marquée « à vérifier ».

## 2. Qui fait la démarche

- **Déclarant** : le responsable de traitement, c'est-à-dire l'exploitant de FIDJU (M. THIAM Christian ou sa société, **à confirmer**). Si l'exploitation passe par une société encore à créer, la démarche suppose qu'elle existe (raison sociale, NINEA, RCCM).
- **Sous-traitant déclaré** : Africa Blue Interaction (ABI SARL), prestataire qui conçoit, maintient et exploite techniquement la plateforme. ABI ne dépose pas à la place de l'exploitant, sauf mandat écrit dont la possibilité est à vérifier.
- **Gestes réservés au product owner titulaire et au responsable de traitement** : choix du déclarant, signature, création du compte sur le portail de la CDP le cas échéant, dépôt, paiement éventuel, échanges officiels avec la CDP.

## 3. Formalités pressenties

Hypothèse de travail : la loi n° 2008-12 distingue une **déclaration** pour les traitements courants et une **demande d'autorisation** pour certains traitements plus sensibles. Les critères exacts et la liste des traitements soumis à autorisation sont **à vérifier** dans la loi et le décret.

| Traitement (registre) | Formalité pressentie | Motif | Niveau de certitude |
| --- | --- | --- | --- |
| T3 — Géolocalisation des tricycles et des chauffeurs salariés ; propositions de course aux chauffeurs | **Déclaration** | Délibération n° 2020-00491/CDP, selon la presse | Repère de presse ; texte de la délibération à lire. Pendant le pilote, aucune position hors service n'est collectée (ADR 0065) : la question de la collecte hors service pendant les heures d'ouverture (ADR 0011) ne se pose qu'en cas de reprise |
| Transfert vers un pays tiers : serveur OVHcloud en Europe (ADR 0004), Firebase Cloud Messaging, Crashlytics, passerelle SMS si hors du Sénégal | **Demande d'autorisation probable** | Transfert de toutes les données hors du Sénégal | À vérifier : régime des transferts, liste éventuelle des pays reconnus par la CDP, garanties exigées |
| T4 — Dossier chauffeur | Déclaration ; **autorisation possible** si le numéro national d'identification est collecté | Constat B8, #25 | À vérifier. L'ADR 0013 retient la pièce d'identité au dossier. Recommandation : la vérifier sans en garder copie ni numéro, ce qui évite la question ; ce changement demanderait une nouvelle décision. Le dossier dans la plateforme est reporté après le 22 décembre 2026 (ADR 0064) : pendant le pilote, les pièces sont tenues hors plateforme par l'exploitant, selon la consigne de l'ADR 0065, point 3 (`consigne-pieces-chauffeurs.md`). Ce traitement hors plateforme reste à déclarer avec T4 (à vérifier) |
| T7 — Alertes de sécurité | Déclaration ; **régime des données sensibles** si des données de santé sont enregistrées | Compte rendu libre (#59) | À vérifier. Recommandation : compte rendu structuré, sans détail médical |
| T1, T2, T5, T6, T8 — Service de transport aux passagers (comptes, courses et géolocalisation des passagers, paiements, notifications, notation) | Déclaration | Traitements nécessaires au service | Hypothèse à vérifier ; possibilité d'une seule déclaration pour plusieurs finalités liées à vérifier. La notation des chauffeurs et l'affichage de leur note moyenne aux passagers (ADR 0033) concernent aussi les salariés : à décrire dans le dossier A et à rappeler dans le dossier B |
| T11 — Comptes du personnel du back-office | Déclaration, avec T4 | Gestion du personnel | Hypothèse à vérifier |
| T9, T10 — Journaux, supervision, sauvegardes | Décrits comme mesures de sécurité des autres traitements | Pas de finalité propre envers les personnes | Hypothèse à vérifier |
| T12 — Site public `fidju.sn` (GitHub Pages) et boîte `contact@fidju.sn` | Mention dans le dossier A et au dossier C (transfert des journaux de visite vers GitHub) ; pas de formalité propre si GitHub agit pour son propre compte | Le site ne collecte rien lui-même ; GitHub tient les journaux techniques des visites, hors d'Europe (ADR 0029) | À vérifier : qualification de GitHub (M24) |

**Regroupement proposé**, à confirmer selon les formulaires de la CDP :

| Dossier | Contenu | Formalité |
| --- | --- | --- |
| A | Service de transport aux passagers : T1, T2, T5 (côté passager), T6, T7, T8 ; mention du site public et de la boîte de contact (T12) | Déclaration |
| B | Gestion et géolocalisation des chauffeurs salariés : T3, T4, T5 (encaissements et remises de caisse), T11 | Déclaration (délibération n° 2020-00491/CDP) |
| C | Transferts hors du Sénégal de toutes les données des dossiers A et B | Demande d'autorisation, si le régime vérifié l'exige ; sinon rubrique « transferts » des dossiers A et B |

## 4. Informations à fournir

Liste à confronter au formulaire officiel. Les réponses proposées renvoient au registre.

| Rubrique probable du formulaire | Réponse préparée | Source | Manque |
| --- | --- | --- | --- |
| Identité du responsable de traitement | Exploitant de FIDJU | Registre §1 | Raison sociale, NINEA, RCCM, adresse, représentant légal |
| Contact pour l'exercice des droits | — | Registre §1 et §6 | Contact à désigner |
| Sous-traitants | ABI, OVHcloud, passerelle SMS, Google (FCM, Crashlytics), fournisseur MDM, hébergeur de la messagerie de `fidju.sn` ; Wave, Orange Money et GitHub (site public) à qualifier | Registre §3 | Fournisseur SMS (#18), fournisseur MDM (#13), hébergeur de la messagerie, qualification des opérateurs de paiement et de GitHub (M24) |
| Finalités | Par traitement | Registre §5 | Finalité de rapprochement des trajets et usage de la vitesse (T3), à confirmer |
| Catégories de personnes | Passagers, clients sans compte, destinataires d'un lien, chauffeurs salariés, personnel, personnel d'astreinte | Registre §2 et §5 | — |
| Catégories de données | Par traitement | Registre §5 | Pièce d'identité (#25), nom des passagers (#59) |
| Données sensibles | Aucune visée ; risque dans le compte rendu d'alerte | Registre T7 | Arbitrage #59 |
| Destinataires | Par rôle et par prestataire | Registre §3 et §5 | Profondeur de l'historique des courses (B1) |
| Durées de conservation | Propositions ; celles de la politique publiée le 31 octobre 2026 sont annoncées au public (notes et commentaires : 12 mois après leur enregistrement, PR #92 ; signalements : 12 mois après leur dépôt, arbitrage du 31 octobre 2026, #58) ; positions : ADR 0022 ; propositions de course : 3 mois après leur clôture (décision du 21 novembre 2026, #358) ; remboursements et leur journal d'audit : durée des pièces comptables (ADR 0063, décision 17 ; choix 875-1 B du 29 décembre 2026) ; essais refusés de code promotionnel : 15 minutes, purge horaire (#818) ; lien de partage du trajet : 2 heures au plus depuis sa création, arrêt au plus tard 15 minutes après la fin de la course (décisions du 28 décembre 2026, #822) | Registre §8 | **Avis du juriste sur l'ADR 0022 (#17), arbitrages #25, #59 et durées sans issue** ; remboursements : textes libres à 12 mois, colonnes de V79 du journal d'audit et alertes du support à décider (#813) ; partage du trajet : purge des liens expirés et conservation de la réponse mémorisée (M29) |
| Transferts hors du Sénégal | Europe (OVHcloud), Google, passerelle SMS, GitHub (journaux de visite du site public) | Registre §4 | Région OVHcloud (#15), pays des serveurs de Google, du fournisseur SMS et de GitHub, garanties contractuelles |
| Mesures de sécurité | Chiffrement, contrôle d'accès, journal d'audit, mode kiosque, sauvegardes chiffrées | Registre §7, dossier de conception §8 | Lieu de la copie de sauvegarde |
| Information des personnes | Politique de confidentialité des apps passager et chauffeur et du site, publiée sur `https://fidju.sn/confidentialite` ; note d'information des chauffeurs ; script de l'opérateur | Registre §6, `politique-confidentialite-site.md`, `information-chauffeurs.md` | Politique de confidentialité en projet, à valider ; note à valider et à traduire |
| Modalités d'exercice des droits | App passager, support, contact désigné | Registre §6 | Suppression du compte depuis l'app (B5) ; procédure interne |
| Interconnexions | Aucune avec un fichier d'une autre organisation, hors opérateurs de paiement et passerelle SMS | Registre §3 | À confirmer |

### Description proposée du dossier B (géolocalisation des chauffeurs salariés)

Texte à adapter au formulaire, une fois les points ouverts tranchés :

> L'exploitant de FIDJU emploie des chauffeurs salariés qui conduisent des tricycles de transport de passagers à Ziguinchor. Chaque tricycle porte un téléphone Android fixe, avec sa carte SIM, qui fait tourner l'application des chauffeurs et sert de traceur GPS. Pendant le service du chauffeur, le téléphone envoie sa position à intervalles courts, pour attribuer les courses au tricycle le plus proche, montrer au passager l'arrivée du tricycle et, s'il partage son trajet par un lien valable 2 heures au plus, montrer à son proche la dernière position du tricycle pendant la course, superviser la flotte, alerter le gestionnaire de flotte quand le téléphone n'émet plus ou que le tricycle sort de la zone de service, et porter assistance en cas d'alerte. Pour attribuer une course, la plateforme la propose à un chauffeur à la fois, qui peut l'accepter ou la refuser ; chaque proposition est enregistrée (chauffeur, tricycle, temps et distance estimés, réponse, heures), sans coordonnée, et ne sert qu'au fonctionnement et au réglage de l'attribution, sans évaluation individuelle des chauffeurs. **Hors service, quelle que soit l'heure, le téléphone ne mesure ni n'envoie aucune position** ; seules les positions mesurées pendant le service et restées en attente d'envoi à sa fermeture sont envoyées ensuite. Les positions en service sont conservées 3 mois, puis remplacées par des agrégats sans identifiant de chauffeur ni de véhicule ; celles d'une course sont conservées avec la course ; les propositions de course sont conservées 3 mois après leur clôture ; toutes sont ensuite supprimées automatiquement. Elles sont hébergées sur un serveur OVHcloud situé en Europe [région]. Les pièces des chauffeurs (permis, pièce d'identité, photo) sont tenues hors de la plateforme par l'exploitant, sur un support unique et sécurisé, accessible aux seules personnes désignées par écrit [description du support, #25]. Chaque chauffeur reçoit, avant le démarrage, une note d'information écrite, contre accusé de réception.

Ce texte décrit le pilote (ADR 0064 et 0065). Si la collecte hors service et l'alerte de circulation hors service de l'ADR 0011 sont reprises par une nouvelle décision, la description et la déclaration sont à mettre à jour avant la reprise (procédure de modification auprès de la CDP : à vérifier). Les durées citées sont celles de l'ADR 0022 et de la décision du 21 novembre 2026 (#358), sous réserve de l'avis du juriste.

### Description proposée du dossier C (transferts)

> Les données de la plateforme FIDJU sont hébergées par OVHcloud sur un serveur situé en Europe [pays et région], choisi faute d'offre disponible au Sénégal au moment du lancement (ADR 0004). Les notifications des applications passent par Firebase Cloud Messaging (Google) [pays], et les SMS par [fournisseur] [pays]. Le site public `fidju.sn`, qui ne collecte aucune donnée par lui-même, est hébergé par GitHub Pages (GitHub, Inc.) [pays], qui tient les journaux techniques des visites, dont l'adresse IP (ADR 0029). Les données transférées sont décrites par traitement dans le registre. Garanties : contrats de traitement des données des prestataires [références], chiffrement en transit et au repos, accès nominatifs et journalisés, aucune donnée de paiement par carte ou de compte mobile money. Une migration vers une région africaine reste possible sans changement d'architecture.

## 5. Pièces à joindre

Liste probable, **à confirmer sur le site officiel de la CDP**.

| Pièce | État | Qui la fournit |
| --- | --- | --- |
| Formulaire de déclaration (dossiers A et B) et de demande d'autorisation (dossier C), signés | À remplir à partir de ce projet | Product owner titulaire, signature du responsable de traitement |
| Justificatifs du responsable de traitement (RCCM, NINEA, statuts si société) | À fournir | Exploitant |
| Pièce d'identité ou pouvoir du signataire, si exigé | À vérifier | Exploitant |
| Contrat de sous-traitance entre l'exploitant et ABI, avec clauses de protection des données | À rédiger | Exploitant et ABI, relecture juriste |
| Accord de traitement des données d'OVHcloud et localisation du serveur | Après la commande du serveur (#15) | ABI |
| Conditions de traitement des données de Firebase (Google) | À télécharger | ABI |
| Contrat ou conditions de la passerelle SMS | Après le choix du fournisseur (#18) | ABI |
| Contrats marchands Wave (puis Orange Money), clauses sur les données | Après la signature (#12) | Exploitant |
| Note d'information des chauffeurs, version validée, et modèle d'accusé de réception | Brouillon dans `information-chauffeurs.md` | Product owner titulaire, juriste |
| Politique de confidentialité des apps et du site (`https://fidju.sn/confidentialite`) | Projet dans `politique-confidentialite-site.md` (L0-08, #81), à valider | Équipe FIDJU, product owner titulaire, juriste |
| Description des mesures de sécurité | Registre §7, dossier de conception §8 | Équipe FIDJU |
| Schéma des flux de données | Dossier de conception §4, à compléter des prestataires du registre §3 | Équipe FIDJU |
| Registre des traitements, version validée | `registre-traitements.md` | Équipe FIDJU, validation du responsable |

## 6. Points manquants et de qui ils dépendent

| # | Point | Dépend de | Issue |
| --- | --- | --- | --- |
| M1 | Vérifier que la loi n° 2008-12 est toujours le texte en vigueur, lire le décret n° 2008-721 et la délibération n° 2020-00491/CDP, relever formulaires, frais et délais sur le site de la CDP | Juriste ou product owner titulaire | #62 |
| M2 | Identité du responsable de traitement (personne ou société, NINEA, RCCM, adresse, représentant) | M. THIAM Christian, product owner titulaire | Issue à ouvrir |
| M3 | Contact pour l'exercice des droits | Responsable de traitement | Issue à ouvrir |
| M4 | Durées de conservation des positions en service et hors service : **décidées par l'ADR 0022** (en service, 3 mois puis agrégats ; liées à une course, avec la course ; hors service, 7 jours, ou 30 jours après la fermeture d'une alerte). Positions hors service sans objet pendant le pilote (ADR 0065). **Reste à faire** : avis du juriste avant le dépôt | Juriste | #17 (L0-H8) |
| M5 | Dossier chauffeur : copie de la pièce d'identité ou non, accès de l'administrateur, conservation. Dossier dans la plateforme reporté après le 22 décembre 2026 (ADR 0064) ; pendant le pilote, pièces tenues hors plateforme selon la consigne de l'ADR 0065, point 3. **Reste à faire** : support retenu et personnes désignées par écrit, à fournir par l'exploitant ; durée de conservation ; sort des pièces à la reprise du dossier | Product owner titulaire, exploitant, juriste | #25 |
| M6 | Autres durées de conservation (comptes, courses, journaux, sauvegardes, SMS, personnel) | Product owner titulaire | Issue à ouvrir (registre §8) |
| M7 | Durée légale des pièces comptables, qui fixe aussi celle des remboursements et de leur journal d'audit (choix 875-1 B) | Comptable de l'exploitant | Issue à ouvrir |
| M8 | Région du serveur OVHcloud et lieu de la copie de sauvegarde | ABI, commande du serveur | #15 (L0-H6) |
| M9 | Fournisseur de la passerelle SMS et pays de traitement | ABI | #18 (L0-H9) |
| M10 | Fournisseur MDM, localisation propre désactivée | Product owner titulaire, technicien terrain | #13 (L0-H4) |
| M11 | Contrats Wave et Orange Money : données reçues dans les notifications, qualification (sous-traitant ou responsable distinct) | Exploitant, juriste | #12 (L0-H3) |
| M12 | Contrat de sous-traitance entre l'exploitant et ABI | Exploitant, ABI, juriste | Issue à ouvrir |
| M13 | Emplacement du dépôt où stationnent les tricycles hors service | Product owner titulaire | #23 |
| M14 | Heures d'ouverture et cadences en service. Cadence hors service et seuil de déplacement : suspendus avec la collecte hors service et l'alerte (ADR 0064 et 0065), à fixer seulement en cas de reprise | Product owner titulaire | L1-TRK-01, L1-TRK-03 |
| M15 | Finalité de rapprochement des trajets et des courses, usage de la vitesse | Product owner titulaire | #23 |
| M16 | Note du chauffeur montrée au passager : **décidée le 31 octobre 2026 (ADR 0033)**. Finalité : informer le passager pendant sa course. Garde-fous : moyenne sur 12 mois glissants, affichée à partir de 5 notes (« Nouveau chauffeur » en dessous), arrondie à une décimale par le serveur en nombres entiers, ni nombre de notes ni commentaires montrés au passager. **Arbitrages du 31 octobre 2026 (#58)**, portés dans l'ADR 0033 et le contrat 2.2.0 : au back-office, seuls le gestionnaire de flotte et l'administrateur voient la note, avec le même calcul ; l'opérateur et le support ne la voient pas ; elle ne sert pas à l'attribution des courses ; le chauffeur voit sa propre note, même valeur, recalculée une fois par nuit. Conservation : notes et commentaires 12 mois après leur enregistrement (politique publiée, PR #92) ; signalements 12 mois après leur dépôt (arbitrage du 31 octobre 2026) ; purge chaque nuit. **Reste à faire** : remise de la note d'information à chaque chauffeur avant le premier affichage (M21) ; base légale de l'affichage à qualifier par le juriste ; usage des notes par l'employeur, note abusive, notes d'un passager qui supprime son compte (L1-ACC-03, question 9) ; règle de lecture des notes une à une au back-office avant d'ouvrir une route (réserve R113) | Product owner titulaire, juriste | #58 |
| M17 | Compte rendu d'alerte structuré, nom d'affichage du passager, SMS d'escalade, conservation | Product owner titulaire | #59 |
| M18 | Numéro du passager : course jamais payée, mode d'appel | Product owner titulaire, architecture | #26, #56 |
| M19 | Suppression du compte passager (L1-ACC-03) : demande depuis l'app ou reçue par le support, désactivation immédiate ; effacement à l'échéance livré pour les comptes, les courses (PR #912), les notes, signalements et alertes (PR #903), les notifications et la tarification (PR #924 : estimations supprimées, usages de codes promotionnels gardés sans compte ni auteur, essais refusés supprimés). **L'effacement à l'échéance reste fermé** (`erasure-enabled` à `false`) tant que les paiements gardent le lien au compte. Choix consignés le 2 janvier 2027 : 93-1 A (départ et arrivée d'une course détachée gardés jusqu'à l'anonymisation à 12 mois), 93-2 B (motif d'annulation du passager effacé), ACC9 A (notes, signalements et alertes gardés 12 mois, détachés). Liste et reçus de « Mes courses » gardés chiffrés sur le téléphone, effacés au plus tard 30 jours après la dernière ouverture, à la déconnexion et à la suppression du compte (choix 3 A, #814). **Reste à faire** : effacement dans les paiements ; durée de conservation des usages de codes promotionnels (question au titulaire, registre T2 : A, celle de la course, recommandée ; B, 12 mois après l'usage) ; moment de l'effacement de « Mes courses » sur le téléphone à la suppression du compte (question au titulaire, registre T2) ; information des personnes (politique, §9, page de suppression, déclaration Google Play) ; registre T7 et T8 pour ACC9 A | Product owner titulaire, agents `backend` et `conformite` | #93, #814 |
| M20 | Politique de confidentialité des apps passager et chauffeur, publiée sur le site public : projet rédigé (`politique-confidentialite-site.md`), points à confirmer dans `revue-politique-site.md` | Product owner titulaire, juriste | #81 (L0-08) |
| M21 | Validation de la note d'information, traduction et relecture en wolof | Product owner titulaire, juriste, locuteur natif | #23 |
| M22 | Service oublié : fermeture automatique ou forcée | Product owner titulaire | #24 |
| M23 | Qualification de la collecte hors service au regard de la délibération (temps de travail ou non). Sans objet pendant le pilote, aucune position hors service n'étant collectée (ADR 0065) ; à reprendre avant toute reprise de cette collecte | Juriste | #23 |
| M24 | Site public sur GitHub Pages : qualification de GitHub (sous-traitant ou responsable distinct des journaux de visite), pays, durée de conservation des journaux ; hébergeur de la messagerie de `fidju.sn` | Juriste, agent `devops` | #81 (L0-08) |
| M25 | Carte « Flotte en direct » : **tranché le 5 novembre 2026 (#123, ADR 0043)**. Constat B3/F4 des avis de conformité sur les PR #193 et #194 arbitré (option B) : un tricycle hors service reste affiché, grisé, à la dernière position de son dernier service, avec son heure ; les positions hors service ne sont toujours pas affichées. Constat C5 de la revue du contrat v1 tranché : le support et l'administrateur gardent le suivi en direct, comme l'opérateur et le gestionnaire de flotte. Registre T3 et note d'information mis à jour. **Reste à faire** : reprendre ces deux points dans la description du dossier B (§4) au moment de la finaliser ; nouvelle remise de la note aux chauffeurs déjà informés (M21) | Product owner titulaire (décidé), juriste (relecture) | #123 |
| M26 | Propositions de course aux chauffeurs (`dispatch_offers`) : **décidé le 21 novembre 2026** (Q3 = A et Q4 = A) : conservation 3 mois après la clôture de la proposition, proposition en attente jamais supprimée (purge livrée par la PR #384) ; l'historique des refus et des expirations ne sert qu'à l'exploitation et au réglage. Rangées en T3 (dossier B). **Reste à faire** : motif libre du refus prévu par le contrat (`DispatchOfferDecline.reason`), non conservé aujourd'hui, à trancher avant les routes de réponse du chauffeur ; avis du juriste sur la durée | Product owner titulaire, juriste | #358 |
| M27 | Reçu de paiement reporté après le 22 décembre 2026 (L1-PAY-04, ADR 0064) : pendant le report, une preuve de paiement se demande au support. **Reste à faire** : contenu et canal de cette preuve, vérification du demandeur (à décider, sans issue) ; mentions du reçu à sa reprise (#31) | Product owner titulaire | Issue à ouvrir |
| M28 | Pièces des chauffeurs tenues hors plateforme pendant le pilote : consigne écrite stricte (ADR 0065, point 3), rédigée dans `consigne-pieces-chauffeurs.md`, à valider et à remettre au gestionnaire avant le pilote | Product owner titulaire, exploitant | #25 |
| M29 | Partage du trajet par lien (T2, finalité déjà déclarée) : **validité décidée le 28 décembre 2026** (2 heures au plus depuis la création, arrêt au plus tard 15 minutes après la fin de la course, statut seul pendant ces 15 minutes) ; page du proche sur un sous-domaine de `fidju.sn`, servie par le serveur OVHcloud (ADR 0097), donc sans nouveau transfert ; vue publique sans numéro, nom, départ, destination ni prix. Le proche, sans compte, est une personne concernée du dossier A, et la position du tricycle qu'il voit concerne aussi le chauffeur salarié (dossier B). **Reste à faire** : plafonds de liens et de SMS (question 130) et texte du SMS (question 132), à fixer par le titulaire (limite par adresse IP, 60 par 15 minutes, et sous-domaine `partage.fidju.sn`, décidés le 2 janvier 2027, choix 1 B et 2 oui) ; masquage aux journaux du frontal en recette (PR #925), à fusionner et à reprendre pour le sous-domaine de la page ; purge des liens expirés ; conservation de la réponse mémorisée (30 jours dans le cœur, 72 heures au contrat) ; identifiant interne du véhicule dans la vue (question 138) ; remise de la note d'information aux chauffeurs avant tout lien réel (M21) | Product owner titulaire, architecte | #822 |

## 7. Ordre des démarches

1. **Vérifier le cadre** (M1) : texte en vigueur, délibération n° 2020-00491/CDP, formulaires et procédure sur le site de la CDP. Adapter ce dossier si le cadre a changé.
2. **Fixer le déclarant** (M2, M3) : identité du responsable de traitement et contact.
3. **Trancher les points de produit** qui changent le contenu de la déclaration : durées (M4 à M7), dossier chauffeur (M5), dépôt et paramètres (M13, M14), finalités de T3 (M15), points restants de la notation (M16), alertes (M17), numéro du passager (M18), suppression du compte (M19), service oublié (M22).
4. **Choisir et contractualiser les prestataires** (M8 à M12) : serveur OVHcloud et région, passerelle SMS, MDM, opérateurs de paiement, contrat de sous-traitance avec ABI. Rassembler leurs conditions de traitement des données.
5. **Mettre à jour le registre** avec ces décisions et le faire relire par le juriste, avec ce dossier (M23).
6. **Rédiger la politique de confidentialité** de l'app passager (M20) et **valider la note d'information** des chauffeurs (M21), version wolof comprise.
7. **Remplir les formulaires** à partir des sections 3 et 4. L'équipe prépare les textes ; le product owner titulaire les relit.
8. **Dépôt** des dossiers A, B et, si le régime l'exige, de la demande d'autorisation C. *Gestes humains : signature, dépôt, paiement éventuel.*
9. **Suivre la réponse** : récépissé de déclaration, décision d'autorisation. Ce qui peut commencer avant la réponse (récépissé exigé ou non avant la mise en œuvre) est **à vérifier** ; par prudence, ne pas traiter de données réelles avant le récépissé ou l'autorisation concernés.
10. **Remettre la note d'information** à chaque chauffeur, contre accusé de réception, avec une présentation orale en wolof, **avant le premier service réel**. La collecte hors service est suspendue pendant le pilote (ADR 0065) ; si elle est reprise par une nouvelle décision, une nouvelle version de la note est remise avant sa reprise (L1-TRK-01, ADR 0011, ADR 0065). **Remettre la consigne** des pièces des chauffeurs au gestionnaire avant le pilote (M28).
11. **Mise en production** des traitements couverts, puis mise à jour des déclarations à chaque changement : nouveau prestataire, changement de pays d'hébergement (migration vers une région africaine, ADR 0004), lot 2 (Orange Money, réservations, support).

**Tests sur le terrain** : un test en recette avec un vrai chauffeur et une vraie tablette est déjà un traitement de données réelles (positions d'un salarié). Prévoir la note d'information avant ces tests, ou ne les faire qu'avec des membres de l'équipe informés, et purger leurs positions après le test.

## 8. Ce que l'équipe ne fait pas

- Elle ne dépose aucune déclaration ni demande d'autorisation, ne signe rien et ne paie rien.
- Elle ne crée pas de compte sur le portail de la CDP et ne correspond pas avec elle.
- Elle ne tranche pas les questions juridiques : ce dossier rassemble les éléments, un juriste ou le product owner titulaire valide.
