# 0036 — M. THIAM titulaire des comptes des stores, ABI par habilitations nominatives

- Statut : acceptée
- Date : 31 octobre 2026
- Décideur : Moustapha, product owner (réponse écrite du 31 octobre 2026, à la réception du mandat signé)
- Remplace : ADR 0027, pour l'inscription chez Apple et Google. Les autres points de l'ADR 0027 (demandeur du D-U-N-S, envoi du message 1 à Wave, téléphone de la société) restent en vigueur.
- Précise l'ADR 0017 : le titulaire des comptes Apple et Google est M. THIAM.

## Contexte

L'ADR 0027 faisait d'ABI le titulaire du compte Apple (« Account Holder »), sous mandat, avec M. THIAM en référence. Le mandat préparé dans ce sens a été signé par M. THIAM et revenu le 31 octobre 2026. Il est daté du « 30 Novembre 2026 », une date postérieure à sa signature, et ne porte pas encore la signature d'ABI.

À sa réception, le product owner titulaire a fixé un autre partage des rôles : « Kanuuren SUARL mandate ABI pour préparer et suivre les démarches d'obtention du numéro D-U-N-S, d'inscription aux programmes Apple Developer et Google Play Console, et de publication des applications FIDJU. M. Christian THIAM demeure le titulaire des rôles principaux et accomplit personnellement les vérifications d'identité et acceptations contractuelles réservées au titulaire par les plateformes. ABI intervient au moyen d'habilitations nominatives accordées par Kanuuren. »

C'était l'option 1 présentée le 26 octobre (recommandation de l'agent à l'époque). Elle répond au risque relevé par l'ADR 0027 : Apple peut refuser l'habilitation d'une personne extérieure à l'organisation.

## Décision

- **Titulaire.** M. Christian THIAM, gérant de Kanuuren SUARL, est le titulaire des rôles principaux : « Account Holder » de l'Apple Developer Program, propriétaire du compte de la Google Play Console.
- **Gestes personnels du titulaire.** M. THIAM fait lui-même les vérifications d'identité et accepte lui-même les conditions et contrats réservés au titulaire par les plateformes. ABI ne les fait pas à sa place.
- **ABI.** ABI prépare et suit les démarches : D-U-N-S, inscriptions Apple et Google, publication des applications FIDJU. Elle intervient avec des habilitations nominatives accordées par Kanuuren SUARL dans chaque console, révocables à tout moment.
- **Mandat.** Le mandat signé le 31 octobre (daté du 30 novembre) est remplacé par un nouveau mandat qui suit ce partage, signé par les deux parties et daté du jour de sa signature. Il ratifie la demande de D-U-N-S faite par ABI le 30 octobre 2026.

## Conséquences

- **Apple.** M. THIAM crée son identifiant Apple, avec la validation en deux étapes, et inscrit Kanuuren SUARL après la reconnaissance du D-U-N-S (au plus tôt le 9 novembre 2026). Il vérifie son identité, accepte les contrats, puis invite la personne d'ABI dans l'équipe avec un rôle nominatif. Les frais annuels se règlent à l'inscription.
- **Google.** Le compte Google `contact@fidju.sn` (ADR 0035, point 2) devient celui du titulaire. Le mot de passe et la validation en deux étapes passent sous le contrôle de M. THIAM avant la création de la Play Console. M. THIAM crée la Play Console avec ce compte, fait la vérification d'identité, puis ajoute ABI comme utilisateur nominatif. La vérification de `fidju.sn` dans Search Console, faite sur ce compte, reste valable.
- **Publication.** Chaque première publication garde l'accord écrit du gérant. La soumission par ABI se fait avec son habilitation, jamais avec les identifiants du titulaire.
- **Juriste.** Le nouveau mandat est joint au message au juriste à la place de l'ancien projet.
- **Calendrier.** L'inscription chez Apple ne dépend plus d'un mandat accepté par Apple. Elle dépend de la disponibilité de M. THIAM pour les gestes personnels.
