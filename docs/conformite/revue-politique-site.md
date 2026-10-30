# Revue conformité — Politique de confidentialité du site fidju.sn

Équipe FIDJU, conformité et sécurité · 29 octobre 2026, mise à jour le 30 octobre 2026 · story L0-08 (issue #81), point M20 du dossier CDP

> Cette revue accompagne le projet `politique-confidentialite-site.md`. Elle ne vaut pas avis juridique : le texte est à valider par le product owner titulaire, puis à faire relire par un juriste avant l'ouverture au public.

**Avis : conforme avec réserves.** Le projet couvre les rubriques demandées par L0-08 et par l'issue #81. Les décisions du product owner titulaire du 30 octobre 2026 sont appliquées (section 2). Le texte ne peut pas encore être mis en ligne : il garde **42 passages entre crochets**, qui attendent tous une information manquante (section 3), et les réserves de la section 4 sont à lever avant la publication.

## 1. Sources utilisées

- **Conformité** : `registre-traitements.md` (T1 à T11), `dossier-cdp.md` (repères juridiques, M1 à M23), `information-chauffeurs.md`, revues des PR #22, #54, #73 et #75.
- **Décisions** : ADR 0001 (chauffeurs salariés), 0003 (tablette comme traceur), 0004 (hébergement OVHcloud en Europe), 0007 (tarif), 0009 (paiement après la course), 0010 et 0021 (connexion et session de la tablette, Keycloak), 0011 (positions hors service), 0013 (dossier chauffeur, codes promotionnels, reçu, remboursement), 0017 et 0027 (Kanuuren SUARL, `contact@fidju.sn`), 0018 (note du chauffeur non montrée), 0019 (appels sans affichage du numéro), 0020 (double facteur du back-office), 0022 (durées des positions), 0024 (alerte dès l'acceptation), 0026 et 0029 (site public, GitHub Pages).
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
