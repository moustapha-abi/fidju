# Design FIDJU

Dossier de l'équipe design : prototype cliquable des parcours (story L0-05, issue #41), charte des applications et textes wolof à relire.

| Fichier | Contenu |
| --- | --- |
| `prototype/index.html` | Prototype cliquable des sept parcours clés, cas d'erreur compris |
| `charte.md` | Charte des applications : couleurs et contrastes, typographie, espacements, composants, icônes, carte, états |
| `textes-wolof.md` | Tous les textes des apps passager et chauffeur, en français et en wolof proposé, à relire par un locuteur natif |

## Ouvrir le prototype

1. Ouvrir `docs/design/prototype/index.html` dans un navigateur récent (Chrome, Edge, Firefox ou Safari), par un double-clic : aucun serveur, aucune installation, aucune connexion Internet.
2. Choisir un parcours sur la page d'accueil, puis jouer l'écran au clic.
3. Le panneau de droite guide la lecture :
   - **étape** en cours, **statut de course** (`RECHERCHE`, `ACCEPTEE`…) et **écran de référence** (1 à 5) qu'elle décline ;
   - **événement système** à déclencher quand la suite ne dépend pas de l'utilisateur affiché (un chauffeur accepte, Wave confirme…) ;
   - **cas à tester ici** : les cas d'erreur et les variantes accessibles depuis l'étape ;
   - **réseau mobile** : coupe ou rétablit le réseau pour voir l'état hors ligne de n'importe quel écran ;
   - **langue de l'app** : FR · WO (aussi présente dans les apps elles-mêmes) ;
   - **chemin principal** : liste des étapes, chacune accessible d'un clic.
4. En haut : « Étape précédente », « Recommencer », « Taille réelle » (affiche le cadre à 100 % au lieu de l'ajuster à la fenêtre), « Accueil du prototype ».

Les cadres ont les dimensions des appareils : téléphone 390 × 844, tablette paysage 1180 × 820, back-office 1280 × 800. Chaque étape a sa propre adresse (`index.html#p1/prix`), utile pour citer un écran dans un commentaire.

Le prototype est en HTML, CSS et JavaScript, sans dépendance externe ni étape de construction. La carte est un plan schématique de Ziguinchor en SVG, non à l'échelle. La police Outfit s'affiche si elle est installée sur le poste ; sinon une police de repli prend le relais.

## Les sept parcours

Les sept parcours clés sont ceux de la section 2 du dossier de conception (« Parcours clés à concevoir en priorité »). Ils sont joués avec les décisions 0007 (tarif unique de 500 FCFA), 0009 (paiement mobile après la course, repli en espèces, « Courses non payées »), 0010 (connexion du chauffeur par matricule et mot de passe), 0011 (positions hors service) et 0012 (remise de caisse créée par le système), ainsi que les fonctions de l'ADR 0013 (code promotionnel, reçu).

| N° | Parcours | Appareils | Chemin principal | Cas d'erreur et variantes |
| --- | --- | --- | --- | --- |
| 1 | Commande par le passager | Téléphone, tablette | Accueil, prix et paiement (code BIENVENUE, montant dû 400 FCFA, intention Wave), recherche, proposition au chauffeur, suivi (Acceptée, Sur place, En course), arrivée, paiement Wave, reçu et notation | Aucun chauffeur (relais opérateur), paiement Wave refusé (repli espèces côté téléphone et tablette), paiement en espèces, code promo invalide, perte de réseau, annulation |
| 2 | Commande par l'opérateur | Back-office, tablette | Flotte en direct, création de la course pour un client (tarif affiché), recherche, proposition au chauffeur, suivi et SMS au client, encaissement, course payée et reçu par SMS | Aucun tricycle n'accepte : demande sans chauffeur, attribution manuelle ; perte de réseau à l'encaissement |
| 3 | Course hélée | Tablette, back-office | Disponible, « Course hélée : démarrer » en un geste (`EN_COURSE`), destination facultative, fin de course, encaissement, retour à Disponible | Montant encaissé différent (motif obligatoire), course visible au back-office, perte de réseau |
| 4 | Prise de service | Tablette | Connexion par matricule et mot de passe, planning, contrôle rapide du véhicule, kilométrage, service ouvert et Disponible | Identifiant ou mot de passe incorrect, kilométrage inférieur au dernier relevé, prise de service hors planning, connexion sans réseau |
| 5 | Fin de service | Tablette, back-office | Fermer mon service, kilométrage de fin, récapitulatif, service fermé et remise créée, déconnexion, validation de la remise par le gestionnaire | Course en cours (fermeture refusée), paiement Wave en attente (deux options à trancher), écart de caisse sans commentaire, fermeture hors réseau, courses non payées |
| 6 | Incident | Téléphone, tablette, back-office | Alerte du passager, confirmation, alerte envoyée, réception au back-office, accusé de réception et clôture | Alerte du chauffeur, alerte sans réseau |
| 7 | Usage hors service | Tablette, back-office | Tablette hors service, alerte « circulation hors service » (gestionnaire uniquement), détail et appel du chauffeur, fermeture automatique à l'ouverture d'un service | En dehors des heures d'ouverture : aucune position, aucune alerte |

La page d'accueil du prototype montre, pour chaque parcours, lesquels des cinq écrans de référence il décline. Tous les écrans de référence sont couverts : l'accueil, le prix et paiement et le suivi par le parcours 1 ; la course proposée par les parcours 1 à 6 ; la flotte en direct par les parcours 2, 3, 6 et 7.

## Vérification faite

Le prototype a été joué par script (Playwright, Chromium) en local (`file://`) : les sept parcours de bout en bout, tous les cas d'erreur et variantes listés ci-dessus, la bascule FR · WO sur les deux apps, la bascule réseau, l'étape précédente et le retour à l'accueil. Aucune erreur ni aucun avertissement dans la console. Les 282 textes des apps existent en français et en wolof.

## Ce qui reste à valider par le product owner

**Validation de la story L0-05** : accord écrit du product owner dans l'issue #41 sur les parcours et les écrans.

**Propositions faites dans le prototype, faute de règle dans les sources**

1. **Contrôle rapide du véhicule** (parcours 4) : quatre points (pneus et freins, feux et klaxon, cabine propre, tablette fixée et alimentée), bouton « Tout est en ordre » et « Signaler un problème ». Le dossier le prévoit, aucune story ne le détaille.
2. **Déconnexion automatique** à la fermeture du service (question ouverte L1-ACC-02).
3. **Fermeture du service avec un paiement Wave en attente** (question ouverte L1-DRV-01) : le prototype montre les deux options. Option A, fermeture refusée tant que le paiement n'est pas reçu ou encaissé. Option B, « Fermer quand même », la course restant dans « Courses non payées ».
4. **Paiement en espèces seulement** pour les courses hélées et les courses saisies par l'opérateur (proposition de L1-PAY-02).
5. **Orange Money affiché grisé, avec la mention « Bientôt »**, sur l'écran prix et paiement : il figure dans la maquette de référence mais arrive au lot 2 (ADR 0009). Autre option : le masquer au lot 1.
6. **Commande impossible sans réseau** : le bouton est désactivé et l'app propose d'appeler FIDJU, plutôt que de mettre la commande en file.
7. **Alerte sans réseau** : l'alerte part au retour du réseau et l'app propose l'appel téléphonique à l'opérateur, qui ne demande pas de données.
8. **Information du chauffeur sur l'écran de connexion** : la tablette rappelle qu'elle envoie une position espacée hors service pendant les heures d'ouverture, et aucune en dehors (à relire aussi par l'agent `conformite`).
9. **Note moyenne du chauffeur montrée au passager** (4,8) et **initiales à la place de la photo** (question ouverte L1-DRV-03 sur la photo).
10. **Contenu du SMS au client** d'une course opérateur et du reçu par SMS (mentions légales du reçu encore à fixer, L1-PAY-04).

**Valeurs encore à fixer, affichées entre crochets ou en exemple** : délai d'attente du paiement Wave, délai de réponse du chauffeur (15 s en exemple), délai avant SMS de secours d'une alerte non acquittée, seuil de déplacement hors service, heures d'ouverture.

**Charte** : couleurs d'appui, logo FIDJU (le prototype affiche le nom en texte), échelle typographique (voir `charte.md`, section 10).

**Wolof** : relecture de tous les textes par un locuteur natif (`textes-wolof.md`), et besoin éventuel en diola ou en mandinka.

## Écarts avec les sources

- Les sept parcours clés sont bien sept dans le dossier de conception (section 2) : aucun écart sur la liste.
- Maquette de référence 2 : le prix entre crochets devient le tarif unique de 500 FCFA (ADR 0007) ; avec un code promotionnel, l'encart montre le prix barré et le montant dû (ADR 0013).
- Maquette de référence 2 : Orange Money est listé parmi les choix de paiement alors que l'ADR 0009 le place au lot 2 (voir la proposition 5).
- Le back-office du prototype est en français uniquement, et ses textes sont écrits directement dans les écrans du prototype. Dans le back-office Angular, ils passeront par les fichiers de traduction, comme le demande la convention technique.
- Hors des sept parcours, donc non prototypés : la connexion du passager par code SMS (L1-ACC-01), les onglets « Mes courses », « Paiement » et « Compte » de l'app passager, ainsi que les écrans Chauffeurs et services, Véhicules et tablettes, Tarifs et zones et Support du back-office. Un message l'indique quand on les touche.

## Données fictives

Toutes les données du prototype sont inventées et reconnaissables comme telles : personnes « Modou DÉMO », « Awa DÉMO », « Lamine DÉMO », « Pape DÉMO », « Opérateur démo », « Gestionnaire démo » ; numéros 77 000 00 xx et 33 000 00 00 ; plaques DEMO-ZG-0x ; tablettes DEMO-TAB-0x ; matricule DEMO-002 ; courses C-DEMO-xxxx ; remise REM-DEMO-0042 ; référence Wave TEST-WAVE-000123. Les quartiers et repères de Ziguinchor sont des lieux publics, placés de façon indicative.
