# Design FIDJU

Dossier de l'équipe design : prototype cliquable des parcours (story L0-05, issue #41), charte des applications. Les textes wolof sont abandonnés (ADR 0057).

| Fichier | Contenu |
| --- | --- |
| `prototype/index.html` | Prototype cliquable des sept parcours clés, cas d'erreur compris |
| `charte.md` | Charte des applications : couleurs et contrastes, typographie, espacements, composants, icônes, carte, états |
| `textes-wolof.md` | Archive : textes des apps en français et en wolof proposé, jamais relus. Abandonné (ADR 0057), non tenu |
| `logo/` | Logo officiel fourni par le client (original JPEG) et ses déclinaisons : logo complet avec le slogan, logo sans slogan, icône ; script qui les produit (charte, section 0) |
| `logo/vectoriel/` | Version vectorielle du logo (SVG, fond transparent), réalisée par l'équipe à partir du logo validé par le client, et son script `generer_vectoriel.py` (charte, section 0) |
| `apercus/` | Scripts qui rendent, depuis le prototype, les aperçus de l'app passager affichés sur le site public (`capturer.js` avec Playwright, puis `convertir.py` en WebP) |
| `apercus/capturer-chauffeur.js` | Captures des écrans de l'app chauffeur en téléphone portrait 360 × 800, avec contrôle des débordements, des zones tactiles et des contrastes (Playwright) |

Le site public `fidju.sn` (story L0-08, issue #81, ADR 0026 et 0029) vit hors de ce dossier, dans `site/` à la racine du dépôt : page de présentation (`index.html`), politique de confidentialité (`confidentialite.html`) et feuille de style commune (`style.css`). Il applique cette charte, sert la police Outfit depuis `site/fonts/` (licence OFL, `OFL.txt`) et ne charge aucune ressource tierce. Ses images (`site/images/`) sont le logo officiel décliné en WebP et deux aperçus de l'app passager rendus depuis le prototype (écran de commande à 500 FCFA, suivi du chauffeur), légendés « Aperçu de l'application passager, en préparation », avec les données fictives du prototype. Pour les régénérer : `python3 -I docs/design/logo/generer_declinaisons.py`, puis `node docs/design/apercus/capturer.js <dossier>` et `python3 -I docs/design/apercus/convertir.py <dossier>`. Le texte de la politique s'insère entre les marqueurs `TEXTE-POLITIQUE : DÉBUT` et `TEXTE-POLITIQUE : FIN` de `confidentialite.html`, à la place des blocs « Texte à insérer », en gardant les titres et leurs ancres ; le bandeau « Version de travail » est retiré à ce moment-là.

## Ouvrir le prototype

1. Ouvrir `docs/design/prototype/index.html` dans un navigateur récent (Chrome, Edge, Firefox ou Safari), par un double-clic : aucun serveur, aucune installation, aucune connexion Internet.
2. Choisir un parcours sur la page d'accueil, puis jouer l'écran au clic.
3. Le panneau de droite guide la lecture :
   - **étape** en cours, **statut de course** (`RECHERCHE`, `ACCEPTEE`…) et **écran de référence** (1 à 5) qu'elle décline ;
   - **événement système** à déclencher quand la suite ne dépend pas de l'utilisateur affiché (un chauffeur accepte, Wave confirme…) ;
   - **cas à tester ici** : les cas d'erreur et les variantes accessibles depuis l'étape ;
   - **réseau mobile** : coupe ou rétablit le réseau pour voir l'état hors ligne de n'importe quel écran ;
   - **langue de l'app** : FR · WO, encore présente sur les écrans du passager, à retirer (ADR 0057 : français seul, aucune bascule dans les apps) ;
   - **chemin principal** : liste des étapes, chacune accessible d'un clic.
4. En haut : « Étape précédente », « Recommencer », « Taille réelle » (affiche le cadre à 100 % au lieu de l'ajuster à la fenêtre), « Accueil du prototype ».

Les cadres ont les dimensions des appareils : téléphone du passager 390 × 844, téléphone du chauffeur en portrait 360 × 800 (ADR 0056, écran de connexion migré ; les autres écrans du chauffeur restent pour l'instant en tablette paysage 1180 × 820, issue #301), back-office 1280 × 800. Chaque étape a sa propre adresse (`index.html#p1/prix`), utile pour citer un écran dans un commentaire.

Le prototype est en HTML, CSS et JavaScript, sans dépendance externe ni étape de construction. La carte est un plan schématique de Ziguinchor en SVG, non à l'échelle. La police Outfit s'affiche si elle est installée sur le poste ; sinon une police de repli prend le relais.

## Les sept parcours

Les sept parcours clés sont ceux de la section 2 du dossier de conception (« Parcours clés à concevoir en priorité »). Ils sont joués avec les décisions 0007 (tarif unique de 500 FCFA), 0009 (paiement mobile après la course, repli en espèces, « Courses non payées »), 0010 (connexion du chauffeur par matricule et mot de passe), 0011 (positions hors service) et 0012 (remise de caisse créée par le système), ainsi que les fonctions de l'ADR 0013 (code promotionnel, reçu).

| N° | Parcours | Appareils | Chemin principal | Cas d'erreur et variantes |
| --- | --- | --- | --- | --- |
| 1 | Commande par le passager | Téléphone, tablette | Accueil, prix et paiement (code BIENVENUE, montant dû 400 FCFA, intention Wave), recherche, proposition au chauffeur, suivi (Acceptée, Sur place, En course), arrivée, paiement Wave, reçu et notation | Aucun chauffeur (relais opérateur), course refusée par le chauffeur (relais opérateur), paiement Wave refusé (repli espèces côté téléphone et tablette), paiement en espèces à l'arrivée, espèces choisies à la commande (encaissement sur la tablette jusqu'au reçu), montant encaissé différent (le reçu affiche le montant payé), code promo invalide, alerte depuis le suivi (confirmation et envoi du parcours 6, retour au suivi), perte de réseau, annulation |
| 2 | Commande par l'opérateur | Back-office, tablette | Flotte en direct, création de la course pour un client (tarif affiché), recherche, proposition au chauffeur, suivi et SMS au client, encaissement, course payée et reçu par SMS | Aucun tricycle n'accepte : demande sans chauffeur, attribution manuelle ; course refusée par le chauffeur ; montant encaissé différent (le reçu par SMS donne le montant payé) ; perte de réseau à l'encaissement |
| 3 | Course hélée | Tablette, back-office | Disponible, « Course hélée : démarrer » en un geste (`EN_COURSE`), destination facultative, fin de course, encaissement, retour à Disponible | Montant encaissé différent (motif obligatoire ; la tablette affiche le montant encaissé et rappelle le montant dû), alerte du chauffeur (confirmation et envoi du parcours 6, retour à la course), course visible au back-office, perte de réseau |
| 4 | Prise de service | Tablette | Connexion par matricule et mot de passe, planning, contrôle rapide du véhicule, kilométrage, service ouvert et Disponible | Identifiant ou mot de passe incorrect, kilométrage inférieur au dernier relevé, prise de service hors planning, connexion sans réseau |
| 5 | Fin de service | Tablette, back-office | Fermer mon service, kilométrage de fin, récapitulatif, service fermé et remise créée, déconnexion, validation de la remise par le gestionnaire | Course en cours (fermeture refusée), paiement Wave en attente (deux options à trancher ; encaissée en espèces, la course entre dans le montant attendu), écart de caisse sans commentaire, fermeture hors réseau, courses non payées |
| 6 | Incident | Téléphone, tablette, back-office | Alerte du passager, confirmation, alerte envoyée, réception au back-office, accusé de réception et clôture | Alerte du chauffeur, alerte sans réseau |
| 7 | Usage hors service | Tablette, back-office | Tablette hors service, alerte « circulation hors service » (gestionnaire uniquement), détail et appel du chauffeur, fermeture automatique à l'ouverture d'un service | En dehors des heures d'ouverture : aucune position, aucune alerte |

Les compteurs de la tablette, le récapitulatif de fin de service, l'écran de fermeture et la remise de caisse du back-office sont calculés à partir des courses fictives du service : le montant attendu est la somme des courses payées en espèces, chacune à son montant dû (ADR 0012), et la somme déclarée par le chauffeur s'affiche à côté quand elle diffère. Au parcours 5, encaisser en espèces la course Wave en attente fait passer le montant attendu de 1 900 à 2 400 FCFA, partout.

Après un encaissement en espèces, tous les écrans de reçu reprennent le **montant payé**, c'est-à-dire le montant confirmé par le chauffeur : reçu du passager (parcours 1), écran « Course payée » de la tablette (parcours 1, 2, 3 et 5) et reçu par SMS au client de l'opérateur (parcours 2). Le reçu du passager garde à part le prix annoncé et la réduction (L1-PAY-04) ; quand le montant payé est égal au montant dû, il n'y a pas d'autre ligne.

Le bouton Alerte du suivi passager (parcours 1) et de la course hélée (parcours 3) ouvre la même confirmation que le parcours 6, sur le bon appareil ; « Annuler » et le retour après l'envoi ramènent à l'étape d'où part l'alerte. La réception par l'opérateur au back-office se joue dans le parcours 6.

La page d'accueil du prototype montre, pour chaque parcours, lesquels des cinq écrans de référence il décline. Tous les écrans de référence sont couverts : l'accueil, le prix et paiement et le suivi par le parcours 1 ; la course proposée par les parcours 1 à 6 ; la flotte en direct par les parcours 2, 3, 6 et 7.

## Vérification faite

Le prototype a été joué par script (Playwright, Chromium) en local (`file://`) : les sept parcours de bout en bout, tous les cas d'erreur et variantes listés ci-dessus, la bascule FR · WO sur les deux apps, la bascule réseau, l'étape précédente et le retour à l'accueil. Les montants du parcours 5 sont contrôlés du récapitulatif jusqu'à la validation de la remise, avec et sans la course Wave en attente, et avec un écart déclaré à l'encaissement. Issue #60 : l'encaissement avec écart est joué jusqu'au reçu dans les parcours 1 (espèces avec code BIENVENUE, 300 FCFA payés pour 400 FCFA dus ; Wave refusé puis espèces), 2 (SMS de reçu à 400 FCFA) et 3 (tablette à 400 FCFA), et le montant payé est vérifié sur chaque écran, ainsi que le cas sans écart (montant payé égal au montant dû) ; le bouton Alerte est joué depuis les trois états du suivi du parcours 1 et depuis la course hélée du parcours 3 (confirmation, annulation, envoi, envoi sans réseau, retour) ; sans réseau, l'écran d'alerte du passager (parcours 1 et 6) annonce que la position partira avec l'alerte et ne dit pas qu'elle est partagée, en français et en wolof. Toutes les étapes des sept parcours ont aussi été ouvertes une à une, en français et en wolof : les boutons FR et WO mesurent 48 × 48 px et répondent au clic sur toute leur surface, sans débordement du bandeau noir du suivi ni de l'en-tête de la tablette. Aucune erreur ni aucun avertissement dans la console. Les 289 textes du prototype existent en français et en wolof (les textes wolof ne sont plus tenus, ADR 0057) ; l'écran de connexion du chauffeur en portrait, lui, est en français seul, avec 3 textes `fr` de plus. Écran de connexion du chauffeur en portrait (12 novembre 2026) : joué dans les états nominal, échec, trop d'essais, sans réseau, après fermeture du service et clavier ouvert, en français, à 360 × 800 dp, avec le script `apercus/capturer-chauffeur.js` qui contrôle les débordements, les zones tactiles et les contrastes ; les 150 étapes des sept parcours s'ouvrent sans erreur en français et en wolof.

## Ce qui reste à valider par le product owner

**Validation de la story L0-05** : accord écrit du product owner dans l'issue #41 sur les parcours et les écrans.

**Propositions faites dans le prototype, faute de règle dans les sources**

1. **Contrôle rapide du véhicule** (parcours 4) : quatre points (pneus et freins, feux et klaxon, cabine propre, tablette fixée et alimentée), bouton « Tout est en ordre » et « Signaler un problème ». Le dossier le prévoit, aucune story ne le détaille.
2. **Déconnexion automatique** à la fermeture du service (question ouverte L1-ACC-02).
3. **Fermeture du service avec un paiement Wave en attente** (question ouverte L1-DRV-01) : le prototype montre les deux options. Option A, fermeture refusée tant que le paiement n'est pas reçu ou encaissé. Option B, « Fermer quand même », la course restant dans « Courses non payées ».
4. **Paiement en espèces seulement** pour les courses hélées et les courses saisies par l'opérateur (proposition de L1-PAY-02).
5. **Orange Money affiché grisé, avec la mention « Bientôt »**, sur l'écran prix et paiement : il figure dans la maquette de référence mais arrive au lot 2 (ADR 0009). Autre option : le masquer au lot 1.
6. **Commande impossible sans réseau** : le bouton est désactivé et l'app propose d'appeler FIDJU, plutôt que de mettre la commande en file.
7. **Alerte sans réseau** : l'alerte part au retour du réseau et l'app propose l'appel téléphonique à l'opérateur, qui ne demande pas de données. L'écran ne dit pas que la position est déjà partagée : il annonce qu'elle partira avec l'alerte, au retour du réseau.
8. **Information du chauffeur sur l'écran de connexion** : la tablette rappelle qu'elle envoie une position espacée hors service pendant les heures d'ouverture, et aucune en dehors (à relire aussi par l'agent `conformite`).
9. **Note du chauffeur et avatar** : la note est tranchée par l'ADR 0033, qui remplace l'ADR 0018 sur ce point (arbitrage du product owner du 31 octobre 2026). Le passager voit la note moyenne du chauffeur sur les 12 derniers mois glissants, au format « 4,8 ★ » (une décimale, virgule, étoile après le chiffre, libellé accessible « Note moyenne 4,8 sur 5 »), à partir de 5 notes ; en dessous, il voit « Nouveau chauffeur » (variante de l'étape « Suivi : le chauffeur arrive » du parcours 1). L'avatar porte la seule initiale du prénom (« M »), selon l'ADR 0018, toujours en vigueur sur ce point. La photo reste une question ouverte de L1-DRV-03 (#58).
10. **Montant dû rappelé sur le reçu en cas d'écart** (issue #60) : L1-PAY-04 liste prix annoncé, réduction et montant payé. Quand le chauffeur confirme un montant différent du montant dû (L1-PAY-01), le reçu du passager ajoute la ligne « Montant dû », pour que le prix annoncé moins la réduction reste lisible à côté du montant payé ; la tablette rappelle le montant dû et l'écart, avec « motif enregistré ». Le motif lui-même n'est pas montré au passager. Si la ligne est gardée, aucune formulation du reçu ne doit suggérer un solde restant à payer par le passager : pas de « reste à payer », de « solde » ni de différence affichée côté passager ; la course est payée. Autre option : ne rien ajouter au reçu.
11. **Contenu du SMS au client** d'une course opérateur et du reçu par SMS. Le reçu par SMS est réduit au numéro de reçu, à la date, au montant payé et au mode de paiement, sans départ ni arrivée (recommandation de l'issue #31). **Le contenu de tous les SMS attend l'arbitrage de l'issue #31** ; les mentions légales du reçu restent à fixer (L1-PAY-04).
12. **Appels entre passager et chauffeur à numéro masqué** : la maquette 3 prévoit un bouton Appeler, et le prototype annonçait des appels à numéro masqué, vers le chauffeur depuis l'app passager et vers le passager depuis la tablette. Aucun mécanisme de masquage n'est prévu au dossier ni au contrat d'API (revue de conformité de la PR #54, constat B11 ; issue #26). Tranché par l'ADR 0019 : l'appel est lancé depuis l'app, sans affichage du numéro, avec journal d'appels effacé en fin de course et composeur inaccessible en mode kiosque. Les messages du prototype disent « sans affichage du numéro ».
13. **Alerte du passager possible dès l'état Acceptée** : le bouton Alerte est visible dès la maquette 3, donc pendant l'approche du chauffeur (`ACCEPTEE`), à l'arrivée (`SUR_PLACE`) et en course (`EN_COURSE`). L1-SAF-01 parle d'une alerte « pendant une course », et la tablette ne la propose qu'en course. Le prototype garde le bouton dès `ACCEPTEE` ; à trancher : alerte du passager dès `ACCEPTEE` (une situation de danger peut survenir à la prise en charge) ou seulement en `EN_COURSE`, comme sur la tablette.
14. **« Il vous rappelle tout de suite » sur les écrans d'alerte** : L1-SAF-01 garantit la réception immédiate de l'alerte par l'opérateur et un SMS de secours sans accusé de réception, pas un rappel immédiat du passager. Le texte promet donc plus que la story. Formulation à trancher avec l'issue #59, par exemple « L'opérateur FIDJU a reçu votre alerte. Gardez votre téléphone près de vous. » ; le prototype garde le texte actuel en attendant.

**Valeurs encore à fixer, affichées entre crochets ou en exemple** : délai d'attente du paiement Wave, délai de réponse du chauffeur (15 s en exemple), délai avant SMS de secours d'une alerte non acquittée, seuil de déplacement hors service, heures d'ouverture.

**Charte** : couleurs d'appui et échelle typographique (voir `charte.md`, section 10). Le logo, sa version vectorielle, la plaque blanche et l'icône sont validés (charte, section 0) ; le prototype affiche encore le nom en texte, sauf sur l'écran de connexion du chauffeur qui utilise le logo vectoriel.

**Langues** : français seul (ADR 0057). Le wolof est abandonné ; les textes proposés sont archivés dans `textes-wolof.md`. Un besoin en diola ou en mandinka ne se traite que sur nouvelle décision.

## Écarts avec les sources

- Les sept parcours clés sont bien sept dans le dossier de conception (section 2) : aucun écart sur la liste.
- Maquette de référence 2 : le prix entre crochets devient le tarif unique de 500 FCFA (ADR 0007) ; avec un code promotionnel, l'encart montre le prix barré et le montant dû (ADR 0013).
- Maquette de référence 2 : Orange Money est listé parmi les choix de paiement alors que l'ADR 0009 le place au lot 2 (voir la proposition 5).
- Maquette de référence 5 : elle place le tableau des remises de caisse à valider sur l'écran « Flotte en direct », écran de travail de l'opérateur d'exploitation, alors que l'ADR 0012 réserve la lecture des remises au chauffeur pour les siennes, au gestionnaire de flotte et à l'administrateur. Le prototype suit l'ADR : l'opérateur ne voit ni le tableau ni le menu « Caisse » ; le gestionnaire de flotte et l'administrateur les voient. La maquette 5 est à corriger par le product owner (revue de conformité de la PR #54, constat C23).
- Le back-office du prototype est en français uniquement, et ses textes sont écrits directement dans les écrans du prototype. Dans le back-office Angular, ils passeront par les fichiers de traduction, comme le demande la convention technique.
- Hors des sept parcours, donc non prototypés : la connexion du passager par code SMS (L1-ACC-01), les onglets « Mes courses », « Paiement » et « Compte » de l'app passager, ainsi que les écrans Chauffeurs et services, Véhicules et tablettes, Tarifs et zones et Support du back-office. Un message l'indique quand on les touche.

## Données fictives

Toutes les données du prototype sont inventées et reconnaissables comme telles : personnes « Modou DÉMO », « Awa DÉMO », « Lamine DÉMO », « Pape DÉMO », « Opérateur démo », « Gestionnaire démo » ; numéros 77 000 00 xx et 33 000 00 00 ; plaques DEMO-ZG-0x ; tablettes DEMO-TAB-0x ; matricule DEMO-002 ; courses C-DEMO-xxxx ; remise REM-DEMO-0042 ; référence Wave TEST-WAVE-000123. Les quartiers et repères de Ziguinchor sont des lieux publics, placés de façon indicative.
