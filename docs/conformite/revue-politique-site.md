# Revue conformité — Politique de confidentialité du site fidju.sn

Équipe FIDJU, conformité et sécurité · 29 octobre 2026 · story L0-08 (issue #81), point M20 du dossier CDP

> Cette revue accompagne le projet `politique-confidentialite-site.md`. Elle ne vaut pas avis juridique : le texte est à valider par le product owner titulaire, puis à faire relire par un juriste avant l'ouverture au public.

**Avis : conforme avec réserves.** Le projet couvre les rubriques demandées par L0-08 et par l'issue #81. Il ne peut pas être mis en ligne tel quel : il contient des passages entre crochets à trancher ou à retirer (section 2), et les réserves R1 à R4 sont à lever avant la publication.

## 1. Sources utilisées

- **Conformité** : `registre-traitements.md` (T1 à T11), `dossier-cdp.md` (repères juridiques, M1 à M23), `information-chauffeurs.md`, revues des PR #22, #54, #73 et #75.
- **Décisions** : ADR 0001 (chauffeurs salariés), 0003 (tablette comme traceur), 0004 (hébergement OVHcloud en Europe), 0007 (tarif), 0009 (paiement après la course), 0010 et 0021 (connexion et session de la tablette, Keycloak), 0011 (positions hors service), 0013 (dossier chauffeur, codes promotionnels, reçu, remboursement), 0017 et 0027 (Kanuuren SUARL, `contact@fidju.sn`), 0018 (note du chauffeur non montrée), 0019 (appels sans affichage du numéro), 0020 (double facteur du back-office), 0022 (durées des positions), 0024 (alerte dès l'acceptation), 0026 et 0029 (site public, GitHub Pages).
- **Conception et backlog** : dossier de conception §4 (cartographie auto-hébergée), §7 (intégrations), §8 (sécurité), §10 (Crashlytics) ; lot 0 (L0-08) ; lot 1 (L1-ACC-01, L1-TRK-01, L1-SAF-01, L1-NOT-01) ; fiche `docs/backlog/actions/L0-H6-serveur-ovh.md` (Gravelines, sauvegarde à Strasbourg).
- **Références juridiques** : le dépôt cite la loi n° 2008-12 du 25 janvier 2008 sur la protection des données à caractère personnel, le décret n° 2008-721 et la délibération n° 2020-00491/CDP, sous l'intitulé « Commission de protection des Données Personnelles (CDP) ». Le projet reprend ces références. Il ne cite aucun article : le dépôt n'en vérifie aucun (M1).

## 2. Points à confirmer par le product owner titulaire

Chaque point correspond à un passage entre crochets du projet. Un point non tranché à la mise en ligne est retiré du texte publié.

| # | Point | Où | Source ou suivi |
| --- | --- | --- | --- |
| P1 | RCCM de Kanuuren SUARL et adresse complète à Santhiaba | §1, §9, §13 | ADR 0017, 0027 |
| P2 | Âge minimum pour un compte passager | §2 | Aucune décision |
| P3 | Nom d'affichage seul, au lieu du prénom et du nom | §3.1 | #59 |
| P4 | Départ saisi sans autoriser la localisation ; autorisation « pendant l'utilisation » seulement | §3.1 | Contrat 2.0.0, à confirmer à l'implémentation |
| P5 | Fonctionnement des appels sans affichage du numéro, après l'essai sur tablette | §3.1 | ADR 0019 |
| P6 | Photo du chauffeur montrée au passager ou non | §3.1 | L1-DRV-03, #58 |
| P7 | Lien de partage expiré en fin de course, numéro du proche non gardé | §3.2 | Constat C9, R26 |
| P8 | Numéro de téléphone du chauffeur au dossier ; copie de la pièce d'identité | §3.3 | #25 |
| P9 | Vitesse non utilisée pour noter la conduite | §3.3 | #23 |
| P10 | Usage de Firebase Crashlytics | §3.1, §5 | Dossier de conception §10 |
| P11 | Messages promotionnels seulement avec accord préalable, ou aucune campagne | §4 | #32 |
| P12 | Engagement « ni vente de données, ni publicité » | §4 | Engagement de Kanuuren SUARL |
| P13 | Lieux OVHcloud de production (Gravelines, sauvegarde à Strasbourg) | §5, §6 | #15 ; registre et dossier de conception encore à « Marseille » |
| P14 | Prestataire SMS et son pays, sans le nommer avant le choix | §5, §6 | L0-H9, #18 |
| P15 | Fournisseur de gestion des tablettes (MDM) | §5 | L0-H4, #13 |
| P16 | Transmission aux secours ou aux autorités : procédure et formulation | §5 | Registre T7 |
| P17 | Durées autres que les positions : compte, courses, notes, alertes, dossier chauffeur, SMS, journaux, sauvegardes | §7 | M6, M7, #25, #58, #59 |
| P18 | Chiffrement des pièces du dossier chauffeur et des sauvegardes | §8 | #33, fiche L0-H6 §5 |
| P19 | Suppression du compte passager depuis l'app | §9 | Constat B5, M19 : aucune story |
| P20 | Contact des chauffeurs (nom ou fonction) et délai de réponse aux demandes | §9 | M3, M1 |
| P21 | Coordonnées et site officiel de la CDP | §10 | M1 |
| P22 | Pays de GitHub, durée de ses journaux, absence d'accès de FIDJU à ces journaux | §11 | ADR 0029, M24 |
| P23 | Hébergeur de la messagerie de `fidju.sn`, durée de conservation des messages | §11 | Registre T12 |
| P24 | Information dans l'app en cas de changement important de la politique | §12 | Aucune story |

## 3. Réserves

- **R1 — Suppression du compte (P19).** Apple exige qu'une app qui permet de créer un compte permette aussi de le supprimer depuis l'app. Google Play demande en plus une adresse web pour demander cette suppression. Le contrat d'API et le backlog ne le prévoient pas (constat B5). La politique ne promet donc que l'écriture à `contact@fidju.sn`. Recommandation : une story au lot 1 avant la soumission aux stores, et une page « supprimer mon compte » sur le site, à ajouter à L0-08 ou dans une story suivante (décision du product owner titulaire).
- **R2 — `contact@fidju.sn` ne peut pas envoyer (ADR 0027).** C'est l'adresse donnée pour l'exercice des droits ; la réponse doit pouvoir partir d'une adresse de FIDJU. À régler avant la mise en ligne : envoi activé sur la boîte, ou adresse d'envoi désignée.
- **R3 — Pas de mention d'une déclaration à la CDP.** Le dépôt n'est pas fait. Le projet ne dit pas que les traitements sont déclarés. La mention, avec la référence du récépissé, n'est ajoutée qu'après le dépôt (§6 du projet).
- **R4 — Registre et dossier CDP en retard sur les décisions.** Ils indiquent encore « responsable de traitement à confirmer », « Marseille » et des durées de positions « à décider ». La politique suit, elle, les ADR 0017, 0022 et la fiche L0-H6. Cette PR ajoute seulement le site public (T12, M24) et met M20 à jour. Les trois alignements sont à faire dans une PR de conformité séparée, avant le dossier CDP.
- **R5 — Durées des positions à faire valider par un juriste.** Elles sont publiées telles que l'ADR 0022 les fixe. Cette ADR prévoit l'avis d'un juriste avant le dépôt CDP. Si l'avis les change, une nouvelle ADR change aussi la politique.
- **R6 — Le texte décrit le fonctionnement prévu.** Les apps ne sont pas encore réalisées. Par exemple : position du passager envoyée à trois moments seulement, numéro masqué à l'opérateur après paiement, effacement du journal d'appels, purge automatique. Avant l'ouverture au public, le texte est à revérifier contre le code et contre les déclarations des stores (`stores.md`, à créer) : confidentialité de l'App Store et section « sécurité des données » de Google Play.
- **R7 — Bases légales.** Le projet reprend les bases envisagées par le registre. Il ne cite aucun article de la loi n° 2008-12. Le juriste confirme les bases, en particulier « protection des véhicules et des recettes » pour la collecte hors service (M23) et l'absence de consentement des chauffeurs.
- **R8 — Langues.** Le texte n'existe qu'en français ; le wolof n'est pas demandé pour le site (#81). Les chauffeurs reçoivent leur note en français et en wolof (`information-chauffeurs.md`). Une version wolof de la politique, ou au moins un résumé, est recommandée pour les passagers de l'app en wolof. Décision du product owner titulaire.
- **R9 — Publication.** Le bloc « À l'attention de l'équipe » et tous les crochets sont retirés de la page publiée. L'agent `design` met la page en forme, sans changer le sens. Toute modification de fond revient à la conformité. La page respecte les critères de L0-08 : ni cookie, ni traceur, ni ressource chargée depuis un tiers. La section 11 de la politique en dépend.

## 4. Changements apportés au registre et au dossier CDP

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
