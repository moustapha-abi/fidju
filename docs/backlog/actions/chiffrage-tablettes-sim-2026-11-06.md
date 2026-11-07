# Chiffrage tablettes embarquées et cartes SIM : 3 et 8 tricycles

Décision du product owner titulaire du 5 novembre 2026 : achat d'une seule Galaxy Tab Active5 SM-X306B pour l'essai, commande en série après l'essai (ADR 0045).

*Établi le 6 novembre 2026, pour les issues #13 (L0-H4) et #14 (L0-H5). Les ADR 0003, 0019 et 0040 ont été relues.*

**Légende.** **[C]** : prix confirmé, relevé en ligne à la date indiquée. **[E]** : estimation de l'équipe, à vérifier.
**Taux utilisés.** 1 € = 655,957 FCFA (parité fixe). 1 £ = 1,20 € (cours du 30 octobre 2026). 1 $ ≈ 570 FCFA : cours estimé, aucun cours BCE récent n'a pu être consulté.

---

## 0. Ce que les décisions imposent au matériel

Trois contraintes s'ajoutent aux critères de l'arbitrage du 29 octobre (4G avec SIM, GPS, IP65, 500 nits, fonctionnement sans batterie, Android Enterprise, support à clé) :

1. **La tablette doit pouvoir passer des appels vocaux avec sa SIM** (ADR 0019 : l'appel au passager est lancé depuis l'app chauffeur). C'est un critère **éliminatoire**. Aucune fiche officielle consultée ne le confirme pour les modèles étudiés : il faut le tester en boutique.
2. **La SIM a besoin de minutes de voix en plus de la data.** Un forfait data seul ne suffit pas.
3. **Le magasin de clés Android doit être matériel** (ADR 0040 : clé EC P-256 dans l'Android Keystore, matérielle si possible). À vérifier sur la tablette achetée, avant l'enrôlement.

---

## 1. Tablettes : modèles comparés

| | **A. Samsung Galaxy Tab Active5 5G, SM-X306B (8")** | **B. Samsung Galaxy Tab A11 LTE, SM-X135 (8,7")** |
| --- | --- | --- |
| Type | Tablette durcie professionnelle | Tablette grand public |
| Résistance | IP68 et MIL-STD-810H [C] | Aucune certification IP [C] ; coque durcie à ajouter |
| Écran | 600 nits avec Vision Booster [C] | Luminosité jugée insuffisante par Notebookcheck [C] |
| Batterie et chaleur | Amovible ; **« No Battery Mode »** avec une alimentation USB-C PD de 9 V / 2,3 A au moins [C] | Scellée et chargée en permanence au soleil : risque de gonflement |
| 4G et GPS | Deux SIM nano ; bandes LTE 1/3/7/8/20/28… ; GPS, Galileo, BeiDou [C] | 4G [C] |
| Gestion du parc | Listée « Android Enterprise Recommended » [C, relais de l'annuaire Google] ; Knox | Android Enterprise, à vérifier |
| Suivi logiciel | Android 14 au lancement (janvier 2024) ; Android 16 reçu en octobre 2025 ; One UI 8.5 en mai 2026 [C] ; au moins 2 versions d'Android annoncées après Android 15 [C] | Jusqu'à 7 ans annoncés par Samsung dans une réponse à un avis client, sans engagement officiel [C] |
| Appel vocal avec la SIM | **Non confirmé** : à tester | Non confirmé officiellement ; des avis clients disent que oui |
| **Prix unitaire** | **611 731 FCFA livré au Sénégal** (desertcart.sn, en stock, consulté le 6 novembre 2026) [C]<br>Import professionnel : ≈ 340 000 FCFA [E], soit 374,90 € HT en France (rupture de stock) + transport + environ 30 % de droits et taxes [E] | Pas de prix trouvé au Sénégal. ≈ 210 000 FCFA [E], par analogie avec la **Tab A9 LTE SM-X115 à 208 831 FCFA sur desertcart.sn** [C]. En Europe : 119 à 179 € [C] |

**À ne pas confondre :**
- la **SM-X300** est la version Wi-Fi seule de la Tab Active5 : elle est exclue ;
- la **Tab Active5 Pro** proposée sur desertcart.sn (SM-X350) est aussi en Wi-Fi seul : elle est exclue.

**Réserve sur desertcart.sn.** C'est une place de marché d'import. La garantie est « Limited », sans durée indiquée, et l'état de l'appareil n'est pas précisé. La garantie Samsung au Sénégal n'est donc pas assurée.

## 2. Fixation à clé et alimentation 12 V (par tricycle)

| Poste | **F1 : dock RAM à clé, recharge par broches POGO** | **F2 : berceau aluminium à clé et câble USB-C** |
| --- | --- | --- |
| Support | Dock RAM-GDS-DOCKL-SAM62CPU : 213,99 £ TTC [C], soit ≈ 140 400 FCFA HT | Arkon TAB4382XMAMPS, tablettes de 7 à 10" : 166,50 $ [C], soit ≈ 95 000 FCFA |
| Coque exigée | IntelliSkin Next Gen : 78,94 € HT [C], soit ≈ 51 800 FCFA | Non (coque durcie seulement pour l'option B) |
| Bras, base, verrou | Bras, base et adaptateur AMPS ≈ 39 400 FCFA [E] ; bouton à clé RAM-KNOB3LU : 39,99 £ TTC [C] | Bras et base AMPS inclus [C] |
| Alimentation | Convertisseur 12 V vers USB-C PD **27 W au moins (9 V / 3 A)** ≈ 25 € [E]<br>Coupure basse tension réglable : 8,39 € [C]<br>Fusible, gaine, câblage ≈ 10 000 FCFA [E] | Mêmes éléments, plus un câble USB-C coudé renforcé ≈ 15 € [E] |
| Visière et pose | ≈ 20 000 FCFA [E] | ≈ 20 000 FCFA [E] |
| Import (transport, droits, taxes) | ≈ 30 % [E] | ≈ 30 % [E] |
| **Total par tricycle** | **≈ 393 500 FCFA** [E] | **≈ 194 700 FCFA** [E] |

**Point technique.** Le convertisseur trouvé en ligne (18,55 €) sort 9 V / 2,22 A, en dessous des 9 V / 2,3 A exigés par le No Battery Mode. Il faut prendre un modèle de 27 W au moins. Le dock RAM annonce 5 à 12 V, 3 A, 15 W au maximum : la compatibilité du dock avec le No Battery Mode de la Tab Active5 n'est pas confirmée.

## 3. Coût d'achat du matériel (tablettes, fixation et alimentation)

Une tablette de rechange compte la tablette seule, plus l'IntelliSkin pour F1 (≈ 67 300 FCFA importée). Toutes les lignes sont des estimations [E], construites sur les prix [C] ci-dessus.

| Scénario | 3 tricycles | 3 + 1 rechange | 3 + 2 rechanges | 8 tricycles | 8 + 1 rechange | 8 + 2 rechanges |
| --- | --- | --- | --- | --- | --- | --- |
| **A + F2, prix desertcart** (haut) | 2 419 000 | 3 031 000 | 3 643 000 | 6 451 000 | 7 063 000 | 7 675 000 |
| **A + F2, import professionnel** (bas) | 1 602 000 | 1 941 000 | 2 280 000 | 4 271 000 | 4 610 000 | 4 950 000 |
| A + F1, prix desertcart | 3 016 000 | 3 695 000 | 4 374 000 | 8 042 000 | 8 721 000 | 9 400 000 |
| B + F2 (A11, coque à 20 000) | 1 274 000 | 1 504 000 | 1 734 000 | 3 398 000 | 3 628 000 | 3 858 000 |

*Montants en FCFA TTC, arrondis au millier.*

**Gestion du parc (MDM)** : 0 FCFA avec ManageEngine MDM Plus Free (jusqu'à 25 appareils), retenue sous réserve d'essai (ADR 0045) ; de l'ordre de 120 à 240 USD par an si la gratuité disparaît.

## 4. Cartes SIM

### Volume de données estimé par tablette [E]

Les cadences d'envoi ne sont pas encore fixées dans le contrat d'API (`ReportingIntervals`). Hypothèses : 10 h de service par jour ; 4 h en course avec un envoi toutes les 5 s ; 6 h en service hors course avec un envoi toutes les 15 s ; 4 h hors service avec un envoi toutes les 60 s (hypothèse : l'ADR 0011 ne fixe pas cette cadence) ; environ 1 Ko par envoi.

| Poste | Volume par mois |
| --- | --- |
| Positions GPS (≈ 4 600 envois par jour) | ≈ 140 Mo |
| WebSocket (signaux de vie, courses) et renouvellement des jetons Keycloak (toutes les 300 s) | ≈ 50 Mo |
| Fonds de carte OSM (en cache, Ziguinchor est une petite zone) | 100 à 300 Mo |
| Mises à jour de l'app chauffeur | 50 à 120 Mo |
| Mises à jour Android et Google Play, si la MDM ne les réserve pas au Wi-Fi | 300 à 600 Mo |
| **Total** | **≈ 0,6 à 1,2 Go ; jusqu'à 1,8 Go avec les mises à jour système** |

**Voix (ADR 0019)** : environ 200 à 250 minutes par mois [E]. Hypothèse : un appel d'une minute pour 20 % des courses.

### Offres relevées (sites des opérateurs ou comparateur, consultés le 6 novembre 2026)

| Opérateur | Offre (30 jours) | Prix | Source |
| --- | --- | --- | --- |
| **Orange** | Pass Mois 6 Go (data seule) | 2 000 F [C] | orange.sn |
| Orange | Pass Mois 12 Go, par Orange Money uniquement (dont 3 Go en 5G) | 3 000 F [C] | orange.sn |
| **Orange** | **Illimix 2 500 F : 330 min, 500 SMS, 5 Go (dont 2 Go en 5G)** | 2 500 F [C] | orange.sn |
| Orange | Illimix 4 500 F : 600 min, 16 Go (dont 8 Go en 5G) | 4 500 F [C] | orange.sn |
| Yas | Pass 30 jours, 5 Go (data seule) | 2 000 F [C] | comparek.sn |
| Expresso | Pass 30 jours, 5 Go / 10 Go (data seule) | 2 000 F / 3 000 F [C] | comparek.sn |

**À faire préciser en agence.** La part « en 5G » d'un forfait est probablement inutilisable à Ziguinchor : Holafly cite la 5G d'Orange à Dakar, Saint-Louis et Thiès seulement. L'Illimix 2 500 F laisserait alors environ 3 Go en 4G, ce qui couvre l'estimation.

### Couverture à Ziguinchor

- Orange a lancé la 4G à Ziguinchor en décembre 2017 [C].
- Sur la data, les tests de l'ARTP placent Orange devant :
  - campagne nationale 2024-2025 : Yas et Expresso sous les seuils, Orange non cité parmi les opérateurs en défaut ;
  - Magal du 31 juillet 2026 : Orange meilleur sur la data ; Yas a le meilleur débit descendant moyen mais n'atteint aucun seuil ; Expresso est le plus faible.
- **Aucune mesure publiée ne porte sur Ziguinchor.** Le test terrain de l'issue #14 reste nécessaire.

### Lignes au nom de Kanuuren SUARL

- L'ARTP limite une personne physique à **3 SIM par opérateur** [C] : dès 4 lignes, il faut une souscription au nom de l'entreprise.
- Pièces demandées à une entreprise : registre de commerce (RCCM) et NINEA [C].
- La pièce d'identité du gérant et l'éventuel cachet sont probablement demandés aussi : à confirmer en agence.
- Aucun plafond de lignes n'est publié pour une entreprise.
- Les offres postpayées ou « flotte » d'Orange Business ne sont pas publiques : à demander en agence (message 2 de l'issue #14).

### Coût mensuel

*Montants en FCFA par mois, lignes en prépayé.*

| Formule par ligne | 4 lignes | 5 lignes | 9 lignes | 10 lignes |
| --- | --- | --- | --- | --- |
| **Orange Illimix 2 500 F** (recommandé) | 10 000 | 12 500 | 22 500 | 25 000 |
| Orange Illimix 4 500 F (marge confortable) | 18 000 | 22 500 | 40 500 | 45 000 |
| Data seule à 2 000 F (Orange, Yas ou Expresso), sans voix | 8 000 | 10 000 | 18 000 | 20 000 |

- **Lignes de rechange.** Si leur SIM reste sans forfait jusqu'à l'enrôlement (ADR 0040, point 10), il ne faut compter que les lignes actives : **7 500 F par mois pour 3 tricycles et 20 000 F par mois pour 8 tricycles** avec l'Illimix 2 500 F.
- **Achat des cartes SIM** : prix non relevé, de l'ordre de quelques centaines de FCFA à 1 000 FCFA par carte [E].

## 5. Recommandations

1. **Tablette : Galaxy Tab Active5 5G (SM-X306B)**, à condition qu'elle passe un appel vocal avec la SIM.
   - Ce n'est pas le modèle le moins cher. C'est le seul étudié qui remplit tous les critères du 29 octobre : IP68, 600 nits, No Battery Mode, batterie amovible, Android Enterprise Recommended et mises à jour en cours.
   - Le No Battery Mode supprime le risque de batterie gonflée par la chaleur.
   - Achat : chercher un vendeur local avec facture et garantie. À défaut, desertcart.sn (611 731 FCFA, livré), ou un import professionnel (≈ 340 000 FCFA [E]).
2. **Fixation F2 (berceau aluminium à clé et alimentation USB-C PD 27 W)** pour le pilote : environ 200 000 FCFA de moins par tricycle que F1.
   - F1 reste la solution la plus propre, sans port USB-C exposé aux vibrations, si le budget le permet.
3. **Repli** si la Tab Active5 est introuvable ou hors budget : **Galaxy Tab A11 LTE** (plutôt que la A9, au suivi logiciel annoncé plus court), avec une coque durcie, une visière et une rechange en stock.
   - Risques acceptés : chaleur et batterie, lisibilité au soleil.
4. **Opérateur : Orange par défaut**, avec l'**Illimix 2 500 F** (voix et data), sous réserve du test terrain de l'issue #14.
   - Souscription au nom de Kanuuren SUARL.
   - Demander d'abord l'offre flotte ou postpayée d'Orange Business (facture unique, pas d'expiration).
   - Sinon, prépayé rechargé chaque mois par Orange Money (#144#). Le reliquat est reporté si le pass est racheté dans les 30 jours [C].

## 6. Points à vérifier sur place

**En boutique, avant de payer la tablette :**
1. La référence est bien **SM-X306B** (et non SM-X300) et l'emplacement SIM est présent.
2. **Un appel vocal passe avec une SIM Orange** (critère éliminatoire, ADR 0019).
3. La 4G s'affiche avec la SIM de l'opérateur retenu, si possible à Ziguinchor.
4. La version d'Android est 16 au moins et le correctif de sécurité a moins de 3 mois. L'appareil est neuf et scellé, et le modèle n'est pas importé hors circuit au risque de bloquer les mises à jour. Garantie écrite et facture au nom de Kanuuren SUARL.
5. L'option « No Battery Mode » est présente dans les réglages.
6. L'écran est lisible en plein soleil, à midi, en extérieur.
7. Après l'achat, transmettre la référence exacte :
   - pour l'enrôlement Android Enterprise, sans compte Google restant ;
   - pour le test du magasin de clés matériel (attestation TEE ou StrongBox, ADR 0040) ;
   - pour vérifier les maquettes sur 8 pouces en 1920 × 1200 (#43).

**Par le technicien, sur les tricycles :**
- la tension de la batterie (12 V) et l'emplacement du support, à l'abri de la pluie ;
- un convertisseur PD de 27 W au moins (9 V / 3 A), un fusible et une coupure basse tension réglée vers 11,8 V ;
- un câble sous gaine, inaccessible au passager.

**En agence (opérateur) :**
- l'offre flotte ou postpayée et son prix pour 4-5 et 9-10 lignes ;
- les pièces à fournir ;
- le prix des cartes SIM ;
- la part réellement utilisable en 4G des forfaits « dont X Go en 5G » ;
- le délai avant désactivation d'une ligne prépayée non rechargée (lignes de rechange) ;
- le test terrain des trois opérateurs (protocole de l'issue #14).

**Avec un transitaire :** le taux réel des droits et taxes sur une tablette 4G importée (estimé ici à environ 30 %).

## Sources (consultées le 6 novembre 2026, sauf date indiquée)

- [desertcart.sn : Samsung SM-X306B Galaxy Tab Active5 8.0 5G 128 Go](https://www.desertcart.sn/products/641719796-samsung-sm-x306b-galaxy-tab-active5-8-0-5g-128gb)
- [desertcart.sn : Samsung Tab A9 SM-X115 LTE](https://www.desertcart.sn/products/625858962-samsung-tab-a9-sm-x115-4-64gb-8-7-lte)
- [desertcart.sn : Galaxy Tab Active5 Pro (Wi-Fi, SM-X350)](https://www.desertcart.sn/products/740588180-galaxy-tab-active5-pro-10-1-6-128gb-work-tablet)
- [HEM France : Galaxy Tab Active 5 5G Enterprise Edition (374,90 € HT)](https://hemfrance.com/en/tablets/12394-samsung-x306b-galaxy-tab-active-5-5g-8-128-gb-6-gb-ram-enterprise-edition-green-black)
- [Samsung Afrique : fiche Galaxy Tab Active5 5G](https://www.samsung.com/n_africa/business/tablets/galaxy-tab-active/galaxy-tab-active5-5g-sm-x306bzgamwd)
- [GSMArena : Samsung Galaxy Tab Active5](https://m.gsmarena.com/samsung_galaxy_tab_active5-12785.php)
- [SamMobile : la Tab Active5 reçoit One UI 8 (30 octobre 2025)](https://www.sammobile.com/news/another-rugged-galaxy-tablet-gets-the-one-ui-8-treatment/)
- [SamMobile : Enterprise Editions et durée des mises à jour (mars 2024)](https://www.sammobile.com/news/samsung-galaxy-enterprise-editions-eight-years-os-security-updates/)
- [9to5Google : annonce de 8 ans de mises à jour retirée (mars 2024)](https://9to5google.com/2024/03/21/samsung-briefly-said-it-will-provide-8-years-of-android-updates-to-enterprise-galaxy-tab/)
- [SmartWorld : One UI 8.5 en déploiement (27 mai 2026)](https://www.smartworld.it/news/one-ui-8-5-samsung-galaxy-aggiornamento-rollout.html)
- [Android Enterprise Devices (Telegram) : Galaxy Tab Active5 ajoutée aux appareils recommandés](https://t.me/s/AndroidEnterpriseDevices/2822)
- [Notebookcheck : Galaxy Tab A11 (15 octobre 2025)](https://www.notebookcheck.com/Samsungs-guenstiges-Tablet-haette-mehr-verdient.1138924.0.html)
- [Samsung France : Galaxy Tab A11 4G](https://www.samsung.com/fr/tablets/galaxy-tab-a/galaxy-tab-a11-gray-64gb-4g-sm-x135fzaaeub/buy/)
- [RAM Mounts UK : Locking GDS Tough-Dock pour Tab Active5](https://ram-mount.co.uk/products/ram-gds-dockl-sam62cpu)
- [RAM Mounts UK : X-Grip 7-8" avec bras (prix du bouton à clé)](https://ram-mount.co.uk/products/ram-hol-un8b-201u)
- [Barcodesite : IntelliSkin Next Gen RAM-GDS-SKIN-SAM90-NG](https://www.barcodesite.eu/ram-mounts-cradles-ram-gds-skin-sam90-ng.html)
- [Arkon TAB4382XMAMPS : support aluminium à clé](https://reach.dog/shop/synergy-mounting-systems/products/arkon-tab4382xmamps-locking-aluminum-tablet-mount-with-key-lock-1)
- [OnBuy : chargeur étanche USB-C PD 20 W 12-100 V](https://www.onbuy.com/ie/p/waterproof-ebike-usb-charger-type-c-pd20w-with-black~p248941016/)
- [Fruugo : module de coupure basse tension 12-36 V](https://www.fruugo.fr/module-de-protection-de-tension-12v-36v-dc-deconnexion-de-protecteur-basse-tension-numerique/p-399508675-850674086)
- [France Transactions : taux EUR/GBP (30 octobre 2026)](https://www.francetransactions.com/devises-263/taux-change-euro-livre-sterling-gbp.html)
- [Orange Sénégal : Pass Internet](https://www.orange.sn/pass-internet)
- [Orange Sénégal : Illimix](https://www.orange.sn/offres-mobiles/illimix)
- [Comparek : forfaits mobiles (Expresso, Yas)](https://comparek.sn/telecom/offres/mobile)
- [Comparek : Comparek Score (Yas)](https://comparek.sn/telecom/scores)
- [Osiris : contrôle ARTP Orange, Yas, Expresso (Magal, 2 août 2026)](https://www.osiris.sn/orange-yas-expresso-les-resultats-du-controle-de-l-artp-sur-la-qualite-des.html)
- [Osiris : résultats ARTP 2024-2025 (1er juillet 2025)](https://www.osiris.sn/couverture-et-la-qos-voix-donnees-et-sms-2g-3g-4g-au-senegal-les-resultats-de.html)
- [Osiris : Ziguinchor à l'ère de la 4G (14 décembre 2017)](https://www.osiris.sn/ziguinchor-a-l-ere-de-la-4g-sonatel-investit-dans-le-sud.html)
- [Holafly : carte SIM Sénégal (mise à jour mai 2026)](https://esim.holafly.com/fr/internet-mobile/carte-sim-senegal/)
- [Senego : nombre de cartes SIM par personne, règles ARTP (20 janvier 2025)](https://senego.com/voici-le-nombre-de-cartes-sim-quune-personne-peut-detenir-au-senegal-lartp-rappelle-les-regles_1795126.html)

— Équipe FIDJU (agent product-owner)
