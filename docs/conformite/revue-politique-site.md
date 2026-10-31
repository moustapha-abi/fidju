# Revue conformité — Politique de confidentialité du site fidju.sn

Équipe FIDJU, conformité et sécurité · 29 octobre 2026, mise à jour le 30 octobre 2026 (version publiée du 31 octobre 2026, section 6 ; note du chauffeur, section 7) · story L0-08 (issue #81), point M20 du dossier CDP

> Cette revue accompagne le projet `politique-confidentialite-site.md`. Elle ne vaut pas avis juridique : le texte est à valider par le product owner titulaire, puis à faire relire par un juriste avant l'ouverture au public.

**Avis sur la version publiée du 31 octobre 2026 : conforme avec réserves (section 6).** La version publiée ne garde aucun crochet ni bandeau : les passages tranchés le 30 octobre 2026 sont intégrés, les autres sont retirés ou remplacés par une phrase générale exacte. Les sections 2 à 5 ci-dessous décrivent le projet du 30 octobre 2026 et ses 42 crochets ; elles restent comme historique.

## 1. Sources utilisées

- **Conformité** : `registre-traitements.md` (T1 à T11), `dossier-cdp.md` (repères juridiques, M1 à M23), `information-chauffeurs.md`, revues des PR #22, #54, #73 et #75.
- **Décisions** : ADR 0001 (chauffeurs salariés), 0003 (tablette comme traceur), 0004 (hébergement OVHcloud en Europe), 0007 (tarif), 0009 (paiement après la course), 0010 et 0021 (connexion et session de la tablette, Keycloak), 0011 (positions hors service), 0013 (dossier chauffeur, codes promotionnels, reçu, remboursement), 0017 et 0027 (Kanuuren SUARL, `contact@fidju.sn`), 0018 (note du chauffeur non montrée ; remplacée pour la note par l'ADR 0033 du 31 octobre 2026, section 7), 0019 (appels sans affichage du numéro), 0020 (double facteur du back-office), 0022 (durées des positions), 0024 (alerte dès l'acceptation), 0026 et 0029 (site public, GitHub Pages).
- **Conception et backlog** : dossier de conception §4 (cartographie auto-hébergée), §7 (intégrations), §8 (sécurité), §10 (Crashlytics) ; lot 0 (L0-08) ; lot 1 (L1-ACC-01, L1-TRK-01, L1-SAF-01, L1-NOT-01) ; fiche `docs/backlog/actions/L0-H6-serveur-ovh.md` (Gravelines, sauvegarde à Strasbourg).
- **Références juridiques** : le dépôt cite la loi n° 2008-12 du 25 janvier 2008 sur la protection des données à caractère personnel, le décret n° 2008-721 et la délibération n° 2020-00491/CDP, sous l'intitulé « Commission de protection des Données Personnelles (CDP) ». Le projet reprend ces références. Il ne cite aucun article : le dépôt n'en vérifie aucun (M1).

## 2. Décisions du product owner titulaire du 30 octobre 2026

Décisions de Moustapha, product owner titulaire, appliquées dans `politique-confidentialite-site.md` et dans `site/confidentialite.html` (textes identiques sur le fond, mêmes crochets).

| # | Décision | Application dans la politique | Points fermés |
| --- | --- | --- | --- |
| D1 | Suppression du compte : une story est ajoutée au lot 1 (bouton « Supprimer mon compte » dans l'app passager, page web de demande sur fidju.sn) | §9 : les deux moyens sont annoncés ; `contact@fidju.sn` reste indiqué tant qu'ils ne sont pas en service ; rappel que les pièces comptables sont gardées pendant la durée légale | P19, R1 (en partie) |
| D2 | `contact@fidju.sn` pourra envoyer : l'envoi va être activé | Aucun changement de texte : l'adresse reste celle de l'exercice des droits | R2 (en partie) |
| D3 | Durées de conservation non fixées par l'ADR 0022 : propositions de la conformité retenues, sous réserve de la relecture du juriste | §7 : compte passager (jusqu'à suppression, ou 24 mois sans connexion), courses (12 mois, puis départ et arrivée supprimés ou arrondis au quartier), notes et signalements (12 mois), alertes (12 mois après clôture), pièce remplacée du dossier chauffeur (30 jours, proposition du registre T4), journal des SMS et notifications (3 mois, numéro masqué, sans texte), journaux techniques (30 jours), sauvegardes (30 jours glissants) | P17, sauf deux durées (section 3) |
| D4 | Engagements de Kanuuren SUARL validés | §2 : service réservé aux 18 ans et plus ; §3.3 : la vitesse n'est pas utilisée pour noter la conduite des chauffeurs ; §4 : messages promotionnels seulement avec accord préalable ; §4 : FIDJU ne vend pas vos données | P2, P9, P11, P12 |

Deux précisions sur l'application :

- **« Ni publicité » retiré.** Le projet disait « ne vend pas vos données et ne les utilise pas pour de la publicité ». La décision D4 porte sur la vente de données. La mention « publicité » n'est pas tranchée et pourrait se lire contre les messages promotionnels admis avec accord : elle est retirée. Si Kanuuren SUARL veut s'engager à ne céder aucune donnée à des tiers à des fins publicitaires, le product owner titulaire le confirme et la phrase est complétée.
- **Durées du dossier chauffeur.** La durée après le départ du chauffeur n'avait pas de proposition chiffrée : le registre (T4) et la revue de la PR #22 la renvoient au juriste. Elle reste entre crochets.

**Identification de l'exploitant (P1, fermé le 30 octobre 2026).** Les informations du RCCM de Kanuuren SUARL, transmises par le product owner titulaire et consignées dans l'issue #11, sont reportées :

- politique (§1, §9, §13) et page `site/confidentialite.html` : adresse « quartier Santhiaba, lot n° 51, Ziguinchor, Sénégal » et RCCM SN.ZGR.2026.B.2253, à côté du NINEA 013380093 déjà présent ;
- page d'accueil `site/index.html`, bloc « Exploitant du service » : même adresse, RCCM et NINEA.

La forme et le capital (SUARL au capital de 1 000 000 FCFA) ne sont pas ajoutés : aucun crochet ne les demande. Aucune donnée personnelle du gérant n'est publiée : elle n'est pas nécessaire à l'information des personnes. Les mentions qu'un éditeur de site doit afficher en droit sénégalais (forme, capital, directeur de la publication, notamment) sont à vérifier par le juriste avant la mise en ligne.

## 3. Crochets restants : 42 passages, et qui doit répondre

Chaque ligne regroupe des passages entre crochets de la politique (même nombre dans la page, classe `a-trancher`). Un passage qui n'est pas tranché à la mise en ligne est retiré du texte publié, jamais publié tel quel.

| # | Information manquante | Où | Crochets | Qui répond | Suivi |
| --- | --- | --- | --- | --- | --- |
| P0 | Date de mise en ligne | En-tête | 1 | Product owner titulaire, le jour de la publication | L0-08 |
| P3 | Nom d'affichage seul, au lieu du prénom ou du nom | §3.1 | 1 | Product owner titulaire | #59 |
| P4 | Départ saisi sans autoriser la localisation ; autorisation « pendant l'utilisation » seulement | §3.1 | 2 | Agent `mobile` à l'implémentation, puis conformité | Contrat 2.0.0 |
| P5 | Appels sans affichage du numéro, après l'essai sur tablette | §3.1 | 1 | Agents `mobile` et `qa`, essai sur tablette réelle | ADR 0019 |
| P6 | Photo du chauffeur montrée au passager ou non | §3.1 | 1 | Product owner titulaire | L1-DRV-03, #58 |
| P7 | Lien de partage expiré en fin de course, numéro du proche non gardé | §3.2 | 1 | Agent `architecte` (contrat), agent `backend` | Constat C9, R26 |
| P8 | Numéro de téléphone du chauffeur au dossier ; copie de la pièce d'identité | §3.3 | 2 | Product owner titulaire, avec l'avis du juriste sur la copie | #25 |
| P10 | Usage de Firebase Crashlytics (ligne de données et ligne de prestataire) | §3.1, §5 | 5 | Agent `architecte`, validation du product owner titulaire | Dossier de conception §10 |
| P13 | Lieux OVHcloud de production (Gravelines, sauvegarde à Strasbourg) | §5 | 1 | Product owner titulaire, à la commande du serveur de production | #15, fiche L0-H6 |
| P14 | Prestataire SMS et son pays | §5, §6 | 3 | Product owner titulaire, au choix du prestataire | L0-H9, #18 |
| P15 | Fournisseur de gestion des tablettes (MDM) et son lieu | §5 | 2 | Product owner titulaire | L0-H4, #13 |
| P16 | Transmission aux secours ou aux autorités : procédure et formulation | §5 | 1 | Juriste ; procédure écrite par le product owner titulaire | Registre T7 |
| P18 | Chiffrement des pièces du dossier chauffeur et des sauvegardes | §8 | 1 | Agents `backend` et `devops`, à l'implémentation | #33, fiche L0-H6 §5 |
| P20 | Contact des chauffeurs (nom ou fonction) ; délai de réponse aux demandes | §9 | 2 | Kanuuren SUARL (contact) ; juriste (délai) | M3, M1 |
| P21 | Coordonnées et site officiel de la CDP | §10 | 1 | Conformité, à vérifier à la source ; relecture du juriste | M1 |
| P22 | Pays de GitHub, durée de ses journaux, absence d'accès de FIDJU à ces journaux | §11 | 3 | Conformité (déclaration de GitHub) ; agent `devops` (accès) | ADR 0029, M24 |
| P23 | Hébergeur de la messagerie de `fidju.sn`, durée de conservation des messages | §11 | 1 | Product owner titulaire, avec l'activation de l'envoi (D2) | Registre T12, M24 |
| P24 | Information dans l'app en cas de changement important de la politique | §12 | 1 | Product owner titulaire (story à créer ou phrase retirée) | Aucune story |
| P25 | Orange Money cité avant son ouverture | §3.1, §5 | 2 | Product owner titulaire : retirer ces mentions tant qu'Orange Money n'est pas proposé (lot 2) | Lot 2 |
| P26 | Lieu de traitement des paiements Wave | §5 | 1 | Product owner titulaire, d'après le contrat marchand Wave | L0-H3, contrat marchand Wave |
| P27 | Qualification du rôle de Wave et d'Orange Money | §5 | 1 | Juriste | M1 |
| P28 | Apple (APNs) pour les notifications iPhone ; pays de traitement de Google | §5, §6 | 3 | Agent `architecte` (APNs) ; conformité (conditions de Google et d'Apple) | Dossier de conception §7 |
| P29 | Mention de la déclaration des transferts à la CDP | §6 | 1 | Product owner titulaire, après le dépôt et le récépissé | R3 |
| P30 | Durée légale de conservation des pièces comptables | §7 | 1 | Comptable de Kanuuren SUARL | M6 |
| P31 | Durée de conservation du dossier chauffeur après le départ | §7 | 1 | Juriste | #25 |
| P32 | Bases légales au regard de la loi n° 2008-12 ; liste et délais des droits | §4, §9 | 2 | Juriste | M1, R7 |

Total : 42 passages. Points fermés le 30 octobre 2026 : P1, P2, P9, P11, P12, P17 (sauf P31), P19.

## 4. Réserves

- **R1 — Suppression du compte : décidée, à réaliser.** La story du lot 1 couvre l'exigence d'Apple (suppression depuis l'app) et celle de Google Play (adresse web de demande). Trois suites :
  - quand la page de demande existe, son adresse est ajoutée au §9 et donnée à Google Play ;
  - le site ne contient aucun formulaire : la CSP (`form-action 'none'`), le contrôle `infra/site/verifier_site.py` et le §11 de la politique (« pas de formulaire ») l'interdisent. Une page qui renvoie vers `contact@fidju.sn` reste compatible. Un formulaire demanderait de changer ces trois éléments et une nouvelle revue de conformité ;
  - la story précise ce qui est effacé et ce qui est gardé (pièces comptables), comme le dit le §9.
- **R2 — Envoi depuis `contact@fidju.sn` : décidé, à vérifier.** Avant la mise en ligne, vérifier qu'un message part bien de l'adresse et arrive. L'hébergeur de la messagerie traite alors aussi les messages envoyés : il est à nommer (P23) et à porter au registre (T12) et au dossier CDP (M24).
- **R3 — Pas de mention d'une déclaration à la CDP.** Le dépôt n'est pas fait. La mention, avec la référence du récépissé, n'est ajoutée qu'après le dépôt (P29).
- **R4 — Registre, dossier CDP et note des chauffeurs en retard sur les décisions.** Le registre et le dossier CDP indiquent encore « responsable de traitement à confirmer », « Marseille » et des durées « à décider ». La note d'information des chauffeurs garde la vitesse et la pièce remplacée entre crochets. La politique suit, elle, les ADR 0017, 0022, la fiche L0-H6 et les décisions du 30 octobre 2026. Ces alignements sont à faire dans une PR de conformité séparée, avant le dossier CDP et avant la remise de la note aux chauffeurs.
- **R5 — Durées à faire valider par un juriste.** Les durées des positions (ADR 0022) et celles retenues le 30 octobre 2026 (D3) sont publiées sous réserve de la relecture du juriste. Si l'avis les change, la politique change aussi, avec une nouvelle ADR pour les positions.
- **R6 — Le texte décrit le fonctionnement prévu.** Les apps ne sont pas encore réalisées. Par exemple : position du passager envoyée à trois moments seulement, numéro masqué à l'opérateur après paiement, effacement du journal d'appels, purge automatique selon les durées du §7, suppression du compte. Avant l'ouverture au public, le texte est à revérifier contre le code et contre les déclarations des stores (`stores.md`, à créer) : confidentialité de l'App Store et section « sécurité des données » de Google Play.
- **R7 — Bases légales.** Le projet reprend les bases envisagées par le registre. Il ne cite aucun article de la loi n° 2008-12. Le juriste confirme les bases, en particulier « protection des véhicules et des recettes » pour la collecte hors service (M23) et l'absence de consentement des chauffeurs.
- **R8 — Langues.** Le texte n'existe qu'en français ; le wolof n'est pas demandé pour le site (#81). Les chauffeurs reçoivent leur note en français et en wolof (`information-chauffeurs.md`). Une version wolof de la politique, ou au moins un résumé, est recommandée pour les passagers de l'app en wolof. Décision du product owner titulaire.
- **R9 — Publication.** Le bloc « À l'attention de l'équipe » et tous les crochets sont retirés de la page publiée. L'agent `design` met la page en forme, sans changer le sens. Toute modification de fond revient à la conformité. La page respecte les critères de L0-08 : ni cookie, ni traceur, ni ressource chargée depuis un tiers. La section 11 de la politique en dépend.
- **R10 — Réservé aux 18 ans et plus : à traduire dans le produit.** La politique l'annonce, mais aucune story ne le prévoit encore : mention à l'inscription dans l'app passager et dans les conditions d'utilisation, classement d'âge des stores, consigne pour l'opérateur qui prend une commande par téléphone. Recommandation : une ligne dans la story d'inscription du lot 1 (L1-ACC-01), à décider par le product owner titulaire.

## 5. Changements apportés au registre et au dossier CDP

- **Registre** :
  - nouveau traitement T12, « Site public `fidju.sn` et boîte `contact@fidju.sn` », dans la vue d'ensemble, en fiche et dans le récapitulatif des durées ;
  - GitHub et l'hébergeur de la messagerie dans la section 3 ;
  - transfert des journaux de visite vers GitHub dans la section 4 ;
  - T1 renvoie à la politique en projet.
- **Dossier CDP** :
  - T12 dans les formalités pressenties et dans le dossier A ;
  - GitHub dans les sous-traitants, les transferts et la description du dossier C ;
  - pièce « politique de confidentialité » et M20 mis à jour ;
  - nouveau point M24 : qualification de GitHub et hébergeur de la messagerie.

## 6. Version publiée du 31 octobre 2026

Décision du product owner titulaire, postée dans la PR #92 le 30 octobre 2026 : les passages du groupe A sont tranchés ; les coordonnées de la CDP et la messagerie de `contact@fidju.sn` sont complétées ; tous les autres passages entre crochets sont retirés et remplacés, si besoin, par des phrases générales exactes ; le bandeau « Version de travail » est retiré. La source (`politique-confidentialite-site.md`) et la page (`site/confidentialite.html`) portent le même texte, mot pour mot hors mise en forme.

**Avis : conforme avec réserves** (section 6.4). Aucun crochet, bandeau, passage `a-trancher`, commentaire interne ni `noindex` ne reste dans la page : `infra/site/verifier_site.py site --publication` rend 0.

### 6.1 Passages tranchés et intégrés

| # | Passage | Texte publié |
| --- | --- | --- |
| P0 | Date de mise en ligne | « Dernière mise à jour : 31 octobre 2026 » |
| P3 | Nom d'affichage | « Un nom d'affichage (prénom ou nom, facultatif) » ; le chauffeur voit « votre nom d'affichage » (§3.1, §5). Cohérent avec L1-ACC-03 (« numéro, nom d'affichage, langue »). |
| P4 | Localisation | Autorisation demandée « pendant l'utilisation de l'app seulement ». Le départ saisi sans autoriser la localisation est **retiré** : aucune story ne le prévoit (L1-RID-01 : « Le départ est ma position, modifiable sur la carte »). |
| P6 | Photo du chauffeur montrée au passager | **Retirée** : c'est une question ouverte de L1-DRV-03, pas un critère du lot 1. La photo du dossier chauffeur (§3.3), critère de L1-DRV-03, reste. |
| P7 | Lien de partage | « Le lien cesse de fonctionner à la fin de la course. Le numéro du proche n'est pas gardé après l'envoi : seul le journal des SMS en garde une forme masquée (section 7). » La précision sur le journal des SMS évite une affirmation inexacte : ce journal garde le numéro masqué pendant 3 mois (ADR 0030). |
| P8 | Numéro de téléphone du chauffeur | Gardé au §3.3. La note sur la copie de la pièce d'identité est retirée (X6). |
| P10 | Rapports de plantage (Firebase Crashlytics) | **Retirés** partout : ligne de données, ligne de prestataire, transferts. Rien n'est décidé. |
| P21 | CDP | « Commission de Protection des Données Personnelles (CDP), autorité de contrôle du Sénégal, www.cdp.sn », avec un lien. Ni adresse postale ni téléphone : non vérifiés. |
| P23 | Messagerie de `contact@fidju.sn` | « reçus par une redirection gérée chez OVHcloud vers les boîtes de Kanuuren SUARL, l'exploitant, et d'ABI, son sous-traitant ». Aucune durée de conservation. |
| P24 | Changement important de la politique | « les utilisateurs des apps en sont informés dans l'application » |
| P25 | Orange Money | « quand il sera proposé » (ADR 0032), au §3.1 et au §5 |
| P28 | Apple pour les notifications | « Google (Firebase Cloud Messaging) et Apple, pour les iPhone » : une notification vers un iPhone passe par le service de notification d'Apple, même envoyée par Firebase Cloud Messaging (registre §3). Pays de traitement non cités. |

### 6.2 Passages retirés

Les 27 passages retirés, avec leur texte d'origine et la personne qui doit trancher, sont listés dans le bloc réservé à l'équipe de `politique-confidentialite-site.md` (X1 à X27). En résumé :

- **Juriste** : bases légales par finalité (remplacées par un paragraphe de principe : service, obligations légales, sécurité), phrase sur le consentement des chauffeurs, qualification de Wave et d'Orange Money, transmission aux autorités et aux secours, liste et délais des droits, délai de réponse, durée du dossier chauffeur après le départ, qualification de GitHub.
- **Comptable** : durée légale des pièces comptables (la mention « durée légale de conservation des pièces comptables » reste, sans chiffre).
- **Product owner** : lieux OVHcloud de production (Gravelines, Strasbourg), pays de Wave, fournisseur SMS et son pays, fournisseur de gestion des tablettes, mention de la déclaration à la CDP, contact désigné des chauffeurs, durée de conservation des messages.
- **Architecte** : pays de Google et d'Apple, vérifications contre le code (position, appels sans numéro), chiffrement des pièces du dossier chauffeur.
- **Devops** : chiffrement des sauvegardes, accès de FIDJU aux journaux de GitHub, blocage et effacement à distance des tablettes.

Un passage sans crochet a aussi été retiré : « et peuvent être bloquées ou effacées à distance en cas de vol » (§8). Ce blocage dépend d'un fournisseur de gestion des tablettes, qui n'est pas choisi (X13, X21).

### 6.3 Pourquoi cette version est acceptable

- **Retirer ne rend pas le texte inexact.** Chaque phrase publiée vient d'une décision (ADR, décision du 30 octobre 2026) ou est une phrase générale vraie. Aucune ne cite un pays, une durée ou un fournisseur non vérifié. Les durées publiées au §7 sont celles des ADR 0022 et 0030.
- **L'information essentielle reste complète** : responsable du traitement, finalités, catégories de données, destinataires par catégorie, possibilité de transferts hors du Sénégal, durées, droits, CDP, contact.
- **Ce qui est réellement en service le 31 octobre 2026**, c'est le site et la boîte `contact@fidju.sn` (§11). Les apps ne sont pas diffusées et aucune donnée de passager ou de chauffeur n'est traitée en production. Pour les apps, le texte décrit le fonctionnement prévu (R6) et sera revérifié avant chaque soumission aux stores.
- **Les compléments suivent le circuit normal** : avis du juriste, choix des prestataires, dépôt à la CDP entrent dans le texte par une PR `validation-humaine`, jamais entre crochets sur la page publiée.

### 6.4 Réserves sur la version publiée

- **V1 — Engagements publiés sans critère d'acceptation.** Le texte promet : (a) le lien de partage coupé à la fin de la course et le numéro du proche non gardé, alors que L1-RID-04 dit seulement « Le passager peut partager son trajet par lien SMS » ; (b) l'autorisation de localisation « pendant l'utilisation de l'app » seulement, absente de L1-RID-01 ; (c) l'information dans l'app en cas de changement important, sans story ; (d) le service réservé aux 18 ans et plus (R10). Recommandation : le product owner titulaire ajoute ces critères aux stories du lot 1 avant leur développement. Sinon, le texte est corrigé avant la diffusion des apps.
- **V2 — Gestion des tablettes.** Si un fournisseur de gestion des tablettes est retenu (L0-H4, #13), il est ajouté au §5 avant la mise en service des tablettes (X13, X21), et toute localisation propre à cet outil est désactivée (registre §3).
- **V3 — Rapports de plantage.** Avant toute version d'app qui intègre un outil de rapports de plantage, le §3.1, le §5 et le §6 sont complétés (X2).
- **V4 — Messagerie.** La redirection gérée chez OVHcloud vient de la décision du 30 octobre 2026 ; le dépôt n'en garde pas d'autre trace. Le product owner titulaire la confirme avant la fusion. Les hébergeurs des boîtes de destination de Kanuuren SUARL et d'ABI reçoivent aussi les messages : ils sont à nommer au registre (T12), avec une durée de conservation à décider.
- **V5 — Site de la CDP.** L'adresse www.cdp.sn vient de la décision du 30 octobre 2026. La conformité n'a pas pu ouvrir la page (accès sortant refusé depuis son poste). Le product owner titulaire ouvre le lien une fois avant la fusion.
- **V6 — Transferts.** Le §6 dit que les transferts « sont soumis aux règles que la loi n° 2008-12 fixe pour les transferts de données hors du Sénégal ». La formule est volontairement plus prudente que « avec les garanties prévues par la loi » : le dépôt à la CDP n'est pas fait (R3, X17), et le texte ne doit pas laisser croire qu'un transfert est déjà déclaré ou autorisé.
- **V7 — Relecture du juriste.** Elle reste requise avant l'ouverture des apps au public (R5, R7), en particulier sur les points X7, X8, X14, X15, X19, X22, X24 et la liste des droits du §9.
- **V8 — Tests du contrôle.** `infra/site/test_verifier_site.py` partait de la page en version de travail. Ils partent maintenant de la page publiée et y injectent les marques de travail. Les vérifications R11, R13 et R15 sont les mêmes, avec deux essais de plus (version de travail refusée en publication, acceptée par les contrôles bloquants). Ce fichier relève de l'agent `devops`, qui le relit.
- Les réserves R4 (alignement du registre, du dossier CDP et de la note des chauffeurs) et R8 (version wolof) restent ouvertes.

## 7. Modification du 31 octobre 2026 : note du chauffeur montrée au passager (ADR 0033)

Le 31 octobre 2026, le product owner titulaire a décidé que le passager voit la note moyenne du chauffeur (ADR 0033, qui remplace l'ADR 0018 pour la note). La version publiée le même jour disait le contraire à deux endroits (§3.1 « Vous ne voyez ni son nom de famille, ni sa note » ; §3.3 « La note n'est pas montrée aux passagers »). Le texte est corrigé dans `politique-confidentialite-site.md` et dans `site/confidentialite.html`, de façon identique :

| Où | Avant | Après |
| --- | --- | --- |
| §3.1, « Ce que vous voyez du chauffeur » | « Vous ne voyez ni son nom de famille, ni sa note. » | « Vous ne voyez pas son nom de famille. » |
| §3.1, nouveau paragraphe « La note du chauffeur » | — | Note moyenne pendant la course (« 4,8 ★ »), moyenne des 12 derniers mois, à partir de 5 notes, « Nouveau chauffeur » en dessous, ni nombre de notes ni commentaires. La phrase « elle ne joue aucun rôle dans l'attribution des courses » n'est pas publiée : le contrat montre encore la note à l'opérateur dans la liste des chauffeurs qui sert à l'attribution manuelle (constat C84 de l'avis de la PR) |
| §3.3, ligne « Qualité de service » | « La note n'est pas montrée aux passagers. » | Note moyenne vue par le passager pendant la course, 12 mois, à partir de 5 notes, sans nombre ni commentaires |
| §4, finalités | — | « Informer le passager de la note moyenne de son chauffeur pendant la course » (chauffeurs ; passagers qui les notent) |
| §5, « le passager » | « la position du tricycle pendant sa course » | « la position du tricycle et la note moyenne du chauffeur pendant sa course » |

Rien d'autre ne change : en-tête, pied de page, date (« 31 octobre 2026 », même jour), §7 (durée des notes, 12 mois, déjà publiée). Le §12 prévoit l'information dans l'application en cas de changement important : aucune app n'est encore diffusée, il n'y a donc personne à informer dans l'app. Les chauffeurs, eux, sont informés par la note d'information (section 6 de `information-chauffeurs.md`), avant tout affichage.

Contrôles : `python3 infra/site/verifier_site.py site` et `--publication` rendent 0 ; les 16 tests de `infra/site/` passent. L'avis sur cette modification est celui de la pull request de l'ADR 0033.

### 7.1 Arbitrages du 31 octobre 2026 (issue #58)

Le même jour, le product owner titulaire a tranché les constats C83, C84 et la réserve R107 de l'avis de conformité (dernier commentaire de l'issue #58). L'architecte les a portés dans l'ADR 0033, le contrat 2.2.0 et la conception. Le texte est complété dans les deux fichiers, de façon identique :

| Où | Avant | Après |
| --- | --- | --- |
| §3.3, ligne « Qualité de service » | Note vue par le passager pendant la course, 12 mois, à partir de 5 notes, sans nombre ni commentaires | Même texte, puis : « Le chauffeur voit sa propre note, mise à jour une fois par jour. Au back-office, seuls le gestionnaire de flotte et l'administrateur la voient : l'opérateur ne la voit pas. La note ne joue aucun rôle dans l'attribution des courses. » La phrase sur l'attribution, retenue le matin (C84), est désormais exacte : `listDrivers` ne renvoie plus la note à l'opérateur ni au support, et `dispatch` ne la lit pas |
| §7, durées | « Notes, commentaires et signalements : 12 mois » | « Notes et commentaires : 12 mois » ; « Signalements : 12 mois après leur dépôt » |

Rien d'autre ne change : en-tête, pied de page, date (« 31 octobre 2026 »). La purge nocturne prévue par la conception (donnée supprimée dans les 24 heures qui suivent ses 12 mois) ne demande pas de modifier le texte : la phrase « Passé ces durées, les données sont supprimées automatiquement ou rendues anonymes » la couvre. Une précision du type « au plus tard la nuit suivante » n'est pas ajoutée : elle vaudrait pour toutes les durées du tableau, et la cadence des autres suppressions (positions, journaux) n'est pas encore fixée.

Contrôles : `python3 infra/site/verifier_site.py site` et `--publication` rendent 0 ; les 16 tests de `infra/site/` passent.
