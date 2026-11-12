# Textes wolof à relire

> **À relire par un locuteur natif.** Les textes wolof ci-dessous sont des propositions de l'équipe design pour le prototype L0-05. Ils ne doivent pas être repris dans les apps avant relecture et validation, idéalement par une personne de Ziguinchor. Le besoin en diola ou en mandinka reste à vérifier sur le terrain (section 9 du dossier de conception).

Source unique : `prototype/js/i18n.js`. Ce tableau en est extrait ; en cas de correction, modifier `i18n.js` puis régénérer ce fichier. Les variables entre accolades (`{n}`, `{m}`, `{h}`…) sont remplacées à l'affichage et ne se traduisent pas. Les noms propres (Marché Saint-Maur, quartiers) et les marques (Wave, Orange Money, FIDJU) restent tels quels.

Points de relecture signalés : emprunts au français (« tricycle », « code promo », « matricule », « gestionnaire », « remise », « planning », « rezo »), formules de politesse, tutoiement ou vouvoiement, et longueur des libellés de bouton.

Textes de l'écran de connexion du téléphone du chauffeur (12 novembre 2026, ADR 0056 : `d.cnx.trop`, `d.cnx.reessayer`, `d.cnx.toujours`, et `d.cnx.sous` raccourci) : à relire en priorité par un locuteur natif ; « simili » (minute) et « jéem nga lool » (trop d'essais) sont les points les plus incertains.

Textes marqués « nouveau » : ajoutés ou modifiés après les revues de la PR #54 (montant attendu de la remise ; appels sans affichage du numéro, ADR 0019 ; note du chauffeur « 4,8 ★ » et « Nouveau chauffeur », ADR 0033) l'issue #60 (montant payé sur le reçu, écart rappelé sur la tablette) et la revue de conformité de la PR #67 (position annoncée à l'envoi d'une alerte sans réseau), à relire en priorité par un locuteur natif.

## Commun aux deux apps (8 textes)

| Clé | Français | Wolof proposé | Relu |
| --- | --- | --- | --- |
| `commun.annuler` | Annuler | Neenal | [ ] |
| `commun.appliquer` | Appliquer | Jëfandikoo | [ ] |
| `commun.horsLigne` | Hors connexion. Vos actions seront envoyées au retour du réseau. | Amul rezo. Li nga def dañu koy yónnee bu rezo bi délloo. | [ ] |
| `commun.langue` | Langue | Làkk | [ ] |
| `commun.modifier` | Modifier | Soppi | [ ] |
| `commun.retirer` | Retirer | Dindi | [ ] |
| `commun.retour` | Retour | Dellu | [ ] |
| `commun.sansReseau` | Pas de réseau | Amul rezo | [ ] |

## App passager (117 textes)

| Clé | Français | Wolof proposé | Relu |
| --- | --- | --- | --- |
| `p.nav.accueil` | Accueil | Kër | [ ] |
| `p.nav.courses` | Mes courses | Sama tukki | [ ] |
| `p.nav.paiement` | Paiement | Fey | [ ] |
| `p.nav.compte` | Compte | Sama kont | [ ] |
| `p.depart` | Départ | Fi ngay jóge | [ ] |
| `p.arrivee` | Arrivée | Fi ngay dem | [ ] |
| `p.maPosition` | Ma position | Fi ma nekk | [ ] |
| `p.departLieu` | Boucotte, près de la pharmacie | Boucotte, ci wetu farmasi bi | [ ] |
| `p.zone.escale` | Escale | Escale | [ ] |
| `p.zone.kande` | Kandé | Kandé | [ ] |
| `p.zone.nema` | Néma | Néma | [ ] |
| `p.rep.marche` | Marché Saint-Maur | Marché Saint-Maur | [ ] |
| `p.rep.gare` | Gare routière | Garaas bi | [ ] |
| `p.rep.hopital` | Hôpital régional | Lopitaal rejonaal bi | [ ] |
| `p.rep.maison` | Maison | Kër | [ ] |
| `p.retourAccueil` | Retour à l'accueil | Dellu ci kër | [ ] |
| `p.accueil.titre` | Où allez-vous ? | Fan nga dem ? | [ ] |
| `p.accueil.champ` | Quartier, repère, adresse | Gox, màndarga, adrees | [ ] |
| `p.accueil.dispo` | {n} tricycles disponibles près de vous | {n} tricycle yu nekk ci sa wet | [ ] |
| `p.accueil.ajuster` | Déplacez la carte pour ajuster le point de départ | Yengal kaart bi ngir jagal fi ngay jóge | [ ] |
| `p.res.marche` | Repère · Escale | Màndarga · Escale | [ ] |
| `p.res.hopital` | Repère · Escale | Màndarga · Escale | [ ] |
| `p.res.gare` | Repère · Kandé | Màndarga · Kandé | [ ] |
| `p.res.carte` | Choisir sur la carte | Tànn ci kaart bi | [ ] |
| `p.res.aide` | Astuce : un repère connu (marché, école, pharmacie) aide le chauffeur à vous trouver. | Xelal : màndarga bu ñu xam (marse, lekool, farmasi) dina dimbali dawalkat bi mu gis la. | [ ] |
| `p.prix.offre` | Tricycle FIDJU | Tricycle FIDJU | [ ] |
| `p.prix.places` | 3 places | 3 palaas | [ ] |
| `p.prix.fixe` | Prix fixé avant le départ | Njëg bi dañu ko tëral bala ngeen dem | [ ] |
| `p.prix.du` | montant dû | li nga war a fey | [ ] |
| `p.prix.promoAjout` | Ajouter un code promo | Yokk code promo | [ ] |
| `p.prix.promoOk` | Code {code} appliqué | Code {code} jël nañu ko | [ ] |
| `p.prix.promoInconnu` | Ce code n'existe pas ou n'est plus valable. Vous pouvez commander sans réduction. | Code bii amul walla jeex na. Mën nga woote te amul wàññi. | [ ] |
| `p.prix.promoHl` | Sans réseau, le code ne peut pas être vérifié. Aucune réduction n'est appliquée. | Amul rezo, mënunu seet code bi. Wàññi amul. | [ ] |
| `p.prix.promoVide` | Saisissez un code. | Bindal code bi. | [ ] |
| `p.prix.payTitre` | Paiement après la course | Fey bu tukki bi jeexee | [ ] |
| `p.prix.intention` | Rien n'est débité maintenant : vous payez à l'arrivée. | Dañu la jëlul dara léegi : bu ngeen agsee nga fey. | [ ] |
| `p.prix.commander` | Commander le tricycle | Woote tricycle bi | [ ] |
| `p.pay.especes` | Espèces | Ci loxo | [ ] |
| `p.pay.lot2` | Bientôt | Ci kanam | [ ] |
| `p.rech.titre` | Recherche d'un chauffeur… | Ñu ngi seet dawalkat… | [ ] |
| `p.rech.texte` | Votre course est proposée au tricycle le plus proche. | Sa tukki dañu koy jox tricycle bi gën a jege. | [ ] |
| `p.rech.annuler` | Annuler la demande | Neenal laaj bi | [ ] |
| `p.aucun.titre` | Tous les tricycles sont occupés | Tricycle yépp dañoo am liggéey | [ ] |
| `p.aucun.texte` | Un opérateur FIDJU a reçu votre demande et vous attribue le prochain tricycle libre. Restez sur cet écran, nous vous prévenons. | Benn operatëru FIDJU jot na sa laaj, dina la jox tricycle bu jëkk bu wàcc. Toogal fii, dinanu la xamal. | [ ] |
| `p.aucun.appeler` | Appeler FIDJU | Woo FIDJU | [ ] |
| `p.aucun.appel` | Appel de FIDJU au 33 000 00 00 (numéro fictif) | Woote FIDJU ci 33 000 00 00 (nimero bu dul dëgg) | [ ] |
| `p.annul.titre` | Course annulée | Tukki bi neenal nañu ko | [ ] |
| `p.annul.texte` | Rien ne vous a été débité. | Dañu la jëlul dara. | [ ] |
| `p.suivi.arrive` | Votre chauffeur arrive dans {min} min | Sa dawalkat dina agsi ci {min} minit | [ ] |
| `p.suivi.surplace` | Votre chauffeur est arrivé | Sa dawalkat agsi na | [ ] |
| `p.suivi.encourse` | En route vers {dest} · arrivée vers {h} | Ñu ngi dem {dest} · agsi ci {h} | [ ] |
| `p.suivi.e1` | Acceptée | Nangu nañu | [ ] |
| `p.suivi.e2` | Sur place | Agsi na | [ ] |
| `p.suivi.e3` | En course | Ci yoon wi | [ ] |
| `p.suivi.tricycle` | Tricycle {n} | Tricycle {n} | [ ] |
| `p.suivi.appeler` | Appeler | Woo | [ ] |
| `p.suivi.partager` | Partager | Séddoo | [ ] |
| `p.suivi.noteA11y` | Note moyenne {n} sur 5 | Nòt bu diggante : {n} ci 5 | [ ] nouveau |
| `p.suivi.nouveau` | Nouveau chauffeur | Dawalkat bu bees | [ ] nouveau |
| `p.suivi.alerte` | Alerte | Alaarm | [ ] |
| `p.suivi.apres` | à payer à l'arrivée | nga fey bu ngeen agsee | [ ] |
| `p.suivi.appelToast` | Appel du chauffeur depuis l'app, sans affichage du numéro (appel fictif) | Woote dawalkat bi ci app bi, te nimero bi du feeñ (woote bu dul dëgg) | [ ] nouveau |
| `p.suivi.partageToast` | Lien de suivi envoyé par SMS au contact choisi | Lien bi yónnee nañu ko ci SMS | [ ] |
| `p.suivi.partageFile` | Pas de réseau : le lien de suivi partira au retour du réseau | Amul rezo : lien bi dina dem bu rezo bi délloo | [ ] |
| `p.alerte.titre` | Déclencher une alerte ? | Yónnee alaarm ? | [ ] |
| `p.alerte.texte` | L'opérateur FIDJU recevra votre position et les informations de la course, et vous rappellera. | Operatëru FIDJU dina jot fi nga nekk ak xibaaru tukki bi, te dina la woo. | [ ] |
| `p.alerte.oui` | Oui, envoyer l'alerte | Waaw, yónnee alaarm bi | [ ] |
| `p.alerte.envoyee` | Alerte envoyée | Alaarm bi dem na | [ ] |
| `p.alerte.envoyeeTexte` | L'opérateur FIDJU a reçu votre position et les informations de la course. Il vous rappelle tout de suite. | Operatëru FIDJU jot na fi nga nekk ak xibaaru tukki bi. Dina la woo léegi. | [ ] |
| `p.alerte.hlTitre` | Alerte en attente d'envoi | Alaarm bi mungiy xaar | [ ] |
| `p.alerte.hlTexte` | Pas de réseau : l'alerte partira dès le retour du réseau. Appelez l'opérateur maintenant, l'appel ne demande pas de données. | Amul rezo : alaarm bi dina dem bu rezo bi délloo. Woo operatër bi léegi, woote bi soxlawul internet. | [ ] |
| `p.alerte.position` | Votre position est partagée avec l'opérateur | Operatër bi gis na fi nga nekk | [ ] |
| `p.alerte.positionFile` | Votre position partira avec l'alerte, au retour du réseau. | Fi nga nekk dina ànd ak alaarm bi, bu rezo bi délloo. | [ ] nouveau |
| `p.alerte.appeler` | Appeler l'opérateur | Woo operatër bi | [ ] |
| `p.alerte.appelToast` | Appel de l'opérateur FIDJU au 33 000 00 00 (numéro fictif) | Woote operatëru FIDJU ci 33 000 00 00 (nimero bu dul dëgg) | [ ] |
| `p.alerte.retour` | Retour au suivi | Dellu ci topp gi | [ ] |
| `p.arr.titre` | Vous êtes arrivé | Agsi nga | [ ] |
| `p.arr.du` | Montant dû | Li nga war a fey | [ ] |
| `p.arr.detail` | Prix {p} · réduction −{r} | Njëg {p} · wàññi −{r} | [ ] |
| `p.arr.payerWave` | Payer {m} avec Wave | Fey {m} ak Wave | [ ] |
| `p.arr.payerEspeces` | Payer en espèces au chauffeur | Fey ci loxo, jox dawalkat bi | [ ] |
| `p.arr.especes` | Payez {m} en espèces au chauffeur. | Fey {m} ci loxo, jox ko dawalkat bi. | [ ] |
| `p.arr.chauffeurConfirme` | Le chauffeur confirme l'encaissement sur sa tablette. | Dawalkat bi dina dëggal fey bi ci tablet bi. | [ ] |
| `p.wave.titre` | Validation dans Wave | Dëggal ci Wave | [ ] |
| `p.wave.texte` | Confirmez le paiement de {m} dans l'application Wave, puis revenez ici. | Dëggal fey bu {m} ci Wave, te nga dellusi fii. | [ ] |
| `p.wave.delai` | Sans confirmation dans le délai prévu, vous paierez en espèces. | Su dëggalul ci diir bi, dinga fey ci loxo. | [ ] |
| `p.wave.annuler` | Annuler et payer en espèces | Neenal te fey ci loxo | [ ] |
| `p.wref.titre` | Paiement Wave refusé | Fey Wave bi antuwul | [ ] |
| `p.wref.texte` | Aucun montant n'a été débité de votre compte Wave. | Jëlunu dara ci sa kontu Wave. | [ ] |
| `p.wref.payez` | Payez | Fey | [ ] |
| `p.wref.especes` | en espèces, au chauffeur | ci loxo, jox dawalkat bi | [ ] |
| `p.wref.reessayer` | Réessayer avec Wave | Jéemaat ak Wave | [ ] |
| `p.esp.titre` | Payez {m} en espèces | Fey {m} ci loxo | [ ] |
| `p.esp.texte` | Remettez le montant au chauffeur. Il confirme l'encaissement sur sa tablette et vous recevez votre reçu. | Jox dawalkat bi xaalis bi. Dina ko dëggal ci tablet bi, nga jot sa kayitu fey. | [ ] |
| `p.recu.titre` | Course payée, merci ! | Fey nga, jërëjëf ! | [ ] |
| `p.recu.sous` | Votre reçu est aussi dans « Mes courses ». | Sa kayitu fey mungi itam ci « Sama tukki ». | [ ] |
| `p.recu.recu` | Reçu | Kayitu fey | [ ] |
| `p.recu.date` | Date | Bés | [ ] |
| `p.recu.prix` | Prix annoncé | Njëg bi | [ ] |
| `p.recu.reduc` | Réduction ({code}) | Wàññi ({code}) | [ ] |
| `p.recu.mode` | Paiement | Fey | [ ] |
| `p.recu.ref` | Référence | Referaans | [ ] |
| `p.recu.paye` | Montant payé | Li nga fey | [ ] nouveau |
| `p.recu.sms` | Recevoir le reçu par SMS | Jot kayitu fey bi ci SMS | [ ] |
| `p.recu.smsToast` | Reçu envoyé par SMS au 77 000 00 01 (numéro fictif) | Kayitu fey bi yónnee nañu ko ci SMS ci 77 000 00 01 (nimero bu dul dëgg) | [ ] |
| `p.recu.smsFile` | Pas de réseau : le reçu partira par SMS au retour du réseau | Amul rezo : SMS bi dina dem bu rezo bi délloo | [ ] |
| `p.note.titre` | Notez votre course | Joxe sa xalaat ci tukki bi | [ ] |
| `p.note.comm` | Un commentaire ? (facultatif) | Am nga lu nga bëgg wax ? (du warugar) | [ ] |
| `p.note.envoyer` | Envoyer et terminer | Yónnee te jeexal | [ ] |
| `p.hl.accueil` | Hors connexion. La disponibilité des tricycles n'est plus à jour. | Amul rezo. Xibaaru tricycle yi yeesaatul. | [ ] |
| `p.hl.recherche` | Hors connexion. Seuls les repères enregistrés sont proposés. | Amul rezo. Màndarga yi nu denc rekk lanuy wone. | [ ] |
| `p.hl.prix` | Hors connexion. Le code promo ne peut pas être vérifié. | Amul rezo. Mënunu seet code promo bi. | [ ] |
| `p.hl.commande` | Commande impossible sans réseau. Réessayez au retour du réseau ou appelez FIDJU au 33 000 00 00. | Mënoo woote tricycle te amul rezo. Jéemaatal bu rezo bi délloo walla woo FIDJU ci 33 000 00 00. | [ ] |
| `p.hl.suivi` | Hors connexion. Vos actions seront envoyées au retour du réseau. | Amul rezo. Li nga def dañu koy yónnee bu rezo bi délloo. | [ ] |
| `p.hl.suiviPos` | Hors connexion · dernière position il y a 40 s | Amul rezo · fi mu mujje nekk, am na 40 segond | [ ] |
| `p.hl.paiement` | Pas de réseau : payez en espèces au chauffeur. | Amul rezo : fey ci loxo, jox dawalkat bi. | [ ] |
| `p.hl.recu` | Hors connexion. Votre reçu reste consultable. | Amul rezo. Mën ngaa xool sa kayitu fey. | [ ] |

## App chauffeur (165 textes)

| Clé | Français | Wolof proposé | Relu |
| --- | --- | --- | --- |
| `d.tete.service` | Tricycle {n} · service depuis {h} | Tricycle {n} · liggéey dale ci {h} | [ ] |
| `d.tete.avant` | Tricycle {n} · service non ouvert | Tricycle {n} · liggéey tàmbaliwul | [ ] |
| `d.tete.ferme` | Tricycle {n} · service fermé | Tricycle {n} · liggéey bi tëju na | [ ] |
| `d.fermerService` | Fermer mon service | Tëj sama liggéey | [ ] |
| `d.cpt.courses` | Courses du jour | Tukki yu tey | [ ] |
| `d.cpt.especes` | Espèces à remettre | Xaalis bi ngay delloo | [ ] |
| `d.hl.titre` | Hors réseau | Amul rezo | [ ] |
| `d.hl.file` |  · {n} action(s) en attente d'envoi |  · {n} jëf yu xaar ñu yónnee | [ ] |
| `d.hl.rien` |  · les actions seront envoyées au retour du réseau |  · jëf yi dinañu dem bu rezo bi délloo | [ ] |
| `d.st.horsService` | Hors service | Liggéeyul | [ ] |
| `d.st.dispo` | Disponible | Pare | [ ] |
| `d.st.vers` | Vers le passager | Jëm ci passaasé bi | [ ] |
| `d.st.surplace` | Sur place | Agsi na | [ ] |
| `d.st.encourse` | En course | Ci tukki | [ ] |
| `d.st.encourseHelee` | En course · hélée | Ci tukki · ñu woo ci yoon | [ ] |
| `d.st.terminee` | Course terminée | Tukki bi jeex na | [ ] |
| `d.st.payee` | Payée | Fey nañu | [ ] |
| `d.st.payeeFile` | Payée · en file | Fey nañu · mungiy xaar | [ ] |
| `d.st.fin` | Fin de service | Jeexital liggéey | [ ] |
| `d.st.alerte` | Alerte envoyée | Alaarm dem na | [ ] |
| `d.cnx.titre` | Connexion chauffeur | Duggu dawalkat | [ ] |
| `d.cnx.sous` | Déconnectez-vous en fin de service. | Génnal bu sa liggéey jeexee. | [ ] |
| `d.cnx.ident` | Identifiant (matricule) | Identifiant (matricule) | [ ] |
| `d.cnx.mdp` | Mot de passe | Baatu jàll | [ ] |
| `d.cnx.afficher` | Afficher | Wone | [ ] |
| `d.cnx.btn` | Se connecter | Dugg | [ ] |
| `d.cnx.erreur` | Identifiant ou mot de passe incorrect. Vérifiez et réessayez. | Identifiant bi walla baatu jàll bi baaxul. Seetal te jéemaat. | [ ] |
| `d.cnx.hl` | Pas de réseau : la connexion demande le réseau. Réessayez dans un instant. | Amul rezo : dugg soxla na rezo. Jéemaatal ci kanam. | [ ] |
| `d.cnx.deconnecte` | Service fermé, vous êtes déconnecté. Bonne fin de journée ! | Liggéey bi tëju na, génn nga. Yendul ak jàmm ! | [ ] |
| `d.cnx.oubli` | Mot de passe oublié ? Adressez-vous au gestionnaire de flotte. | Fàtte nga baatu jàll bi ? Laajal gestionnaire bi. | [ ] |
| `d.cnx.date` | Jeudi 23 octobre | Alxamis 23 oktoobar | [ ] |
| `d.cnx.tricycle` | Tricycle {n} | Tricycle {n} | [ ] |
| `d.cnx.tablette` | tablette | tablet | [ ] |
| `d.cnx.horsService` | Hors service : pendant les heures d'ouverture, la tablette envoie une position espacée ; aucune en dehors. | Bu liggéey bi tëjee : ci waxtu yi FIDJU ubbi, tablet bi day yónnee fi mu nekk yoon yu sore ; bu FIDJU tëjee, dara. | [ ] |
| `d.cnx.trop` | Trop d'essais. Réessayez dans quelques minutes, ou appelez le gestionnaire de flotte. | Jéem nga lool. Xaaral ay simili laata nga jéemaat, walla woote gestionnaire bi. | [ ] |
| `d.cnx.reessayer` | Réessayer | Jéemaat | [ ] |
| `d.cnx.toujours` | Toujours pas de réseau. | Amul rezo ba tey. | [ ] |
| `d.pl.titre` | Votre planning | Sa planning | [ ] |
| `d.pl.auj` | Aujourd'hui | Tey | [ ] |
| `d.pl.dem` | Demain | Ëllëg | [ ] |
| `d.pl.sam` | Samedi 25 | Gaawu 25 | [ ] |
| `d.pl.ceTricycle` | Tricycle {n} | Tricycle {n} | [ ] |
| `d.pl.repos` | Repos | Noflaay | [ ] |
| `d.pl.hl` | Planning reçu le 23/10 à 06:12 (hors connexion) | Planning bi jot nañu ko 23/10 ci 06:12 (amul rezo) | [ ] |
| `d.pl.commencer` | Commencer la prise de service | Tàmbali liggéey | [ ] |
| `d.pl.pasMoi` | Ce n'est pas moi | Du man | [ ] |
| `d.pl.position` | Position du tricycle 02 | Fi tricycle 02 nekk | [ ] |
| `d.ctl.titre` | Contrôle rapide du véhicule | Seet tricycle bi gaaw | [ ] |
| `d.ctl.sous` | Touchez chaque point vérifié. | Bësal lu nekk lu nga seet. | [ ] |
| `d.ctl.pneus` | Pneus et freins | Pneu yi ak frein yi | [ ] |
| `d.ctl.feux` | Feux et klaxon | Lamp yi ak klaxon bi | [ ] |
| `d.ctl.proprete` | Cabine propre | Cabine bi set na | [ ] |
| `d.ctl.tablette` | Tablette fixée et alimentée | Tablet bi takk na te am na kuuraŋ | [ ] |
| `d.ctl.ok` | Tout est en ordre, continuer | Lépp baax na, ñu dem | [ ] |
| `d.ctl.signaler` | Signaler un problème | Xamle jafe-jafe | [ ] |
| `d.ctl.signalToast` | Le problème sera signalé au gestionnaire | Dinañu ko xamal gestionnaire bi | [ ] |
| `d.km.titre` | Kilométrage de début | Kilomeetar yu njëlbéen | [ ] |
| `d.km.titreFin` | Kilométrage de fin | Kilomeetar yu mujj | [ ] |
| `d.km.dernier` | Dernier relevé : {km} km | Kontëër bu mujj : {km} km | [ ] |
| `d.km.erreur` | Le kilométrage ne peut pas être inférieur au dernier relevé ({km} km). Vérifiez le compteur. | Kilomeetar yi mënuñoo yées kontëër bu mujj ({km} km). Seetal kontëër bi. | [ ] |
| `d.km.valider` | Valider le kilométrage | Dëggal kilomeetar yi | [ ] |
| `d.km.aide` | Relevez le compteur du tricycle. | Jàngal kontëëru tricycle bi. | [ ] |
| `d.hp.titre` | Hors planning | Nekkul ci planning bi | [ ] |
| `d.hp.texte` | Ce service n'est pas prévu à votre planning. Vous pouvez l'ouvrir : le gestionnaire en sera averti. | Liggéey bii nekkul ci sa planning. Mën nga ko ubbi : gestionnaire bi dina ko xam. | [ ] |
| `d.hp.ouvrir` | Ouvrir quand même | Ubbi ba pare | [ ] |
| `d.dispo.ouvert` | Service ouvert à {h} | Liggéey bi tàmbali na ci {h} | [ ] |
| `d.dispo.attente` | En attente d'une course | Ñu ngi xaar tukki | [ ] |
| `d.dispo.sous` | Une nouvelle course s'affichera ici. | Tukki bu bees dina feeñ fii. | [ ] |
| `d.helee.btn` | Course hélée : démarrer | Kiliyaan ci yoon : tàmbali | [ ] |
| `d.offre.titre` | Nouvelle course | Tukki bu bees | [ ] |
| `d.offre.temps` | {s} s pour répondre | {s} segond ngir tontu | [ ] |
| `d.offre.dist` | {km} km · {min} min de vous | {km} km · {min} minit ci yow | [ ] |
| `d.offre.prix` | Montant dû | Li mu war a fey | [ ] |
| `d.offre.promo` | Code promo : −100 FCFA | Code promo : −100 FCFA | [ ] |
| `d.offre.paiement` | Paiement | Fey | [ ] |
| `d.offre.apres` | après la course | bu tukki bi jeexee | [ ] |
| `d.offre.refuser` | Refuser | Bañ | [ ] |
| `d.offre.accepter` | Accepter | Nangu | [ ] |
| `d.offre.legende` | Itinéraire vers la prise en charge | Yoon wi jëm ci passaasé bi | [ ] |
| `d.offre.refusee` | Course refusée : elle est proposée au tricycle suivant. | Bañ nga tukki bi : dañu koy jox beneen tricycle. | [ ] |
| `d.offre.revoir` | Revoir la proposition | Xoolaat tukki bi | [ ] |
| `d.origine.app` | App passager | App passaasé | [ ] |
| `d.origine.op` | Opérateur | Operatër | [ ] |
| `d.lieu.gare` | Gare routière · entrée principale | Garaas bi · bunt bu mag bi | [ ] |
| `d.vers.prise` | Prise en charge | Fi ngay jël passaasé bi | [ ] |
| `d.vers.passager` | Passager : {p} | Passaasé : {p} | [ ] |
| `d.vers.appeler` | Appeler le passager | Woo passaasé bi | [ ] |
| `d.vers.appelToast` | Appel du passager depuis l'app, sans affichage du numéro (appel fictif) | Woote passaasé bi ci app bi, te nimero bi du feeñ (woote bu dul dëgg) | [ ] nouveau |
| `d.vers.arrive` | Je suis arrivé | Agsi naa | [ ] |
| `d.vers.annuler` | Annuler la course | Neenal tukki bi | [ ] |
| `d.nav.instr` | Dans 300 m, tournez à gauche | Ci 300 m, jaddal ci càmmoñ | [ ] |
| `d.nav.instr2` | Continuez tout droit sur 600 m | Jëmal ci kanam 600 m | [ ] |
| `d.nav.reste` | {km} km · {min} min | {km} km · {min} minit | [ ] |
| `d.sp.titre` | Vous êtes sur place | Agsi nga | [ ] |
| `d.sp.monte` | Le passager monte à bord | Passaasé bi mungiy dugg | [ ] |
| `d.sp.sous` | Démarrez quand tout le monde est installé. | Tàmbalil bu ñépp toogee. | [ ] |
| `d.sp.demarrer` | Démarrer la course | Tàmbali tukki bi | [ ] |
| `d.sp.absent` | Passager absent ? Annuler la course | Passaasé bi nekku fi ? Neenal tukki bi | [ ] |
| `d.ec.prix` | {m} · à encaisser à l'arrivée | {m} · ngay jot bu ngeen agsee | [ ] |
| `d.ec.terminer` | Terminer la course | Jeexal tukki bi | [ ] |
| `d.ec.alerte` | Alerte | Alaarm | [ ] |
| `d.helee.demarree` | Course hélée démarrée à {h} | Tukki bi tàmbali na ci {h} | [ ] |
| `d.helee.depart` | Position actuelle · Lyndiane | Fi nga nekk · Lyndiane | [ ] |
| `d.helee.ajouterDest` | Ajouter la destination | Yokk fi ngay dem | [ ] |
| `d.helee.prixFixe` | Prix : {m}, fixé au départ | Njëg : {m}, tëral nañu ko | [ ] |
| `d.helee.destTitre` | Destination | Fi ngay dem | [ ] |
| `d.helee.destSous` | Facultatif : sans effet sur le prix. | Du warugar : soppiwul njëg bi. | [ ] |
| `d.helee.plusTard` | Plus tard | Ci kanam | [ ] |
| `d.pay.du` | Montant dû | Li mu war a fey | [ ] |
| `d.pay.waveAttente` | Paiement Wave en attente | Fey Wave mungiy xaar | [ ] |
| `d.pay.waveTexte` | Le passager valide sur son téléphone. Si le paiement n'aboutit pas, encaissez en espèces. | Passaasé bi dafay dëggal ci telefoonam. Su antuwul, jotal xaalis ci loxo. | [ ] |
| `d.pay.delai` | Délai d'attente : [paramètre à fixer] | Diir bu xaar : [paramètre à fixer] | [ ] |
| `d.pay.encaisserEsp` | Encaisser en espèces | Jot xaalis ci loxo | [ ] |
| `d.pay.waveRefuse` | Paiement Wave refusé | Fey Wave bi antuwul | [ ] |
| `d.pay.refusTexte` | Le passager doit payer en espèces. | Passaasé bi dafa war a fey ci loxo. | [ ] |
| `d.pay.encaisserMontant` | Encaisser {m} en espèces | Jot {m} ci loxo | [ ] |
| `d.pay.especesTitre` | Paiement en espèces | Fey ci loxo | [ ] |
| `d.pay.heleeEsp` | Course hélée : paiement en espèces. | Kiliyaan ci yoon : fey ci loxo. | [ ] |
| `d.enc.titre` | Encaissement en espèces | Jot xaalis ci loxo | [ ] |
| `d.enc.propose` | Montant dû | Li mu war a fey | [ ] |
| `d.enc.confirmer` | Confirmer {m} encaissés | Dëggal {m} yi nga jot | [ ] |
| `d.enc.different` | Le montant reçu est différent | Xaalis bi nga jot wuute na | [ ] |
| `d.enc.recu` | Reçu | Li nga jot | [ ] |
| `d.enc.ecart` | Écart | Wuute | [ ] |
| `d.enc.motifObl` | Choisissez le motif de l'écart : | Tànnal lu waral wuute bi : | [ ] |
| `d.enc.m1` | Le passager n'avait pas assez | Passaasé bi amul lu doy | [ ] |
| `d.enc.m2` | Monnaie manquante | Weccit amul | [ ] |
| `d.enc.m3` | Autre motif | Leneen | [ ] |
| `d.paye.titre` | Course payée | Tukki bi fey nañu ko | [ ] |
| `d.paye.file` | Enregistré sur la tablette : envoi au retour du réseau. | Denc nañu ko ci tablet bi : dina dem bu rezo bi délloo. | [ ] |
| `d.paye.retour` | Je suis disponible | Pare naa | [ ] |
| `d.paye.ecart` | Montant dû {du} · écart −{e}, motif enregistré | Li mu war a fey {du} · wuute −{e}, lu ko waral denc nañu ko | [ ] nouveau |
| `d.al.titre` | Déclencher une alerte ? | Yónnee alaarm ? | [ ] |
| `d.al.texte` | L'opérateur recevra votre position et les informations de la course. | Operatër bi dina jot fi nga nekk ak xibaaru tukki bi. | [ ] |
| `d.al.oui` | Envoyer l'alerte | Yónnee alaarm bi | [ ] |
| `d.al.envoyee` | Alerte envoyée à l'opérateur | Alaarm bi dem na ci operatër bi | [ ] |
| `d.al.envoyeeTexte` | L'opérateur a votre position et la course. Il vous appelle. | Operatër bi gis na fi nga nekk ak tukki bi. Dina la woo. | [ ] |
| `d.al.hl` | Alerte en attente d'envoi | Alaarm bi mungiy xaar | [ ] |
| `d.al.retour` | Revenir à la course | Dellu ci tukki bi | [ ] |
| `d.al.hlTexte` | Pas de réseau : l'alerte partira dès le retour du réseau. Appelez l'opérateur. | Amul rezo : alaarm bi dina dem bu rezo bi délloo. Woo operatër bi. | [ ] |
| `d.rec.titre` | Récapitulatif du service | Tënku liggéey bi | [ ] |
| `d.rec.horaire` | Horaire | Waxtu | [ ] |
| `d.rec.km` | Kilométrage | Kilomeetar | [ ] |
| `d.rec.courses` | Courses | Tukki | [ ] |
| `d.rec.coursesVal` | {n} (dont {h} hélées) | {n} (ci lañu woo ci yoon : {h}) | [ ] |
| `d.rec.especes` | Payées en espèces | Fey ci loxo | [ ] |
| `d.rec.especesVal` | {n} courses | {n} tukki | [ ] |
| `d.rec.nonPayees` | Terminées non payées | Jeex te feyuñu | [ ] |
| `d.rec.attendu` | Montant attendu de la remise | Xaalis bi ñu xaar ci remise bi | [ ] nouveau |
| `d.rec.declare` | Déclaré aux encaissements : {m} | Li nga yégle ci fey yi : {m} | [ ] nouveau |
| `d.rec.remiseAuto` | La remise de caisse est créée automatiquement à la fermeture. Vous n'avez aucun montant à saisir. | Remise bi dañu koy defar ci boppam bu ñu tëjee. Bindoo dara. | [ ] |
| `d.rec.hl` | Hors réseau : la fermeture partira après les encaissements en attente, pour que la remise les inclue. | Amul rezo : tëj bi dina dem ginnaaw fey yi xaar, ngir remise bi boole leen. | [ ] |
| `d.rec.fermer` | Fermer et me déconnecter | Tëj te génn | [ ] |
| `d.rec.continuer` | Revenir au service | Dellu ci liggéey bi | [ ] |
| `d.finr.titre` | Une course est en cours | Am na tukki bu jeexagul | [ ] |
| `d.finr.texte` | Terminez la course en cours avant de fermer votre service. | Jeexal tukki bi nga nekk bala ngay tëj sa liggéey. | [ ] |
| `d.finr.retour` | Revenir à la course | Dellu ci tukki bi | [ ] |
| `d.finw.titre` | Paiement Wave en attente | Fey Wave mungiy xaar | [ ] |
| `d.finw.texte` | Le paiement Wave de la course {id} ({m}) n'est pas encore reçu. | Fey Wave bu tukki {id} ({m}) agsiagul. | [ ] nouveau |
| `d.finw.laisser` | Fermer quand même (course non payée) | Tëj ba pare (tukki bu ñu feyul) | [ ] |
| `d.ferme.titre` | Service fermé à {h} | Liggéey bi tëju na ci {h} | [ ] |
| `d.ferme.remise` | Remise de caisse {id} créée automatiquement. | Remise {id} defar nañu ko ci boppam. | [ ] |
| `d.ferme.remettre` | Remettez les espèces au gestionnaire. | Jox gestionnaire bi xaalis bi. | [ ] |
| `d.ferme.deconnexion` | Déconnexion de la tablette… | Ñu ngi génne tablet bi… | [ ] |
| `d.ferme.ok` | Terminer | Jeexal | [ ] |
