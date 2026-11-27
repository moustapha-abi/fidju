# L0-H9 · Écrit de Kanuuren SUARL avant le premier SMS réel (et pour la MDM)

- Issue : #18 (L0-H9, passerelle SMS) ; touche aussi #13 (L0-H4, MDM)
- Préparé le 27 novembre 2026 par l'agent `product-owner`
- Dernier geste : M. THIAM Christian, gérant de Kanuuren SUARL (signature) ; Moustapha (envoi du message, conservation de l'original hors dépôt)

## 1. Pourquoi cet écrit bloque le lot 1

- **ADR 0061, décision 2, et ADR 0062, décision 1** : aucun SMS ne part vers un numéro réel, téléphone d'un membre de l'équipe compris, avant un écrit de Kanuuren SUARL (clause M12 du contrat de sous-traitance ABI–Kanuuren, ou mandat). Il doit couvrir : LAfricaMobile comme sous-traitant ultérieur d'ABI, la tenue du nom d'expéditeur « Fidju » par ABI, sa restitution ou son transfert à la fin du contrat.
- **ADR 0045, décision 2, et ADR 0053** : le même écrit est exigé pour les comptes de la MDM tenus par ABI (ManageEngine, entreprise Android Enterprise, compte Google de réactivation) jusqu'à la commande en série.
- **Planning du lot 1, section 0.5** : S4 (premier SMS réel, prévu le 24 novembre) et S5 (connexion du passager par SMS réel, prévue le 27 novembre) en dépendent. Ce sont les critères 2 et 3 de G2 pour le SMS réel. Aucun écrit n'a été signalé reçu dans #18 au 27 novembre.
- Le contrat de sous-traitance ABI–Kanuuren (M12 du dossier CDP) n'existe pas encore : « Issue à ouvrir », exploitant, ABI et juriste (`docs/conformite/dossier-cdp.md`, ligne M12).

## 2. Options

| Option | Contenu | Délai | Limite |
| --- | --- | --- | --- |
| **A. Lettre d'autorisation signée maintenant** (modèle en section 4) | Une page, signée par le gérant ; couvre SMS et MDM ; reprise ensuite dans le contrat M12 | Signature dans la semaine du 30 novembre, en même temps que le créneau des comptes des stores (#11) | Texte préparé par un agent, sans relecture juridique : à faire relire si possible avant la signature |
| B. Attendre le contrat de sous-traitance complet (M12) | Contrat rédigé avec un juriste, toutes les clauses d'un coup | Non daté : aucun juriste désigné | S4 et S5 restent bloqués ; la connexion par SMS réel n'est pas démontrée au 22 décembre |
| C. Courriel du gérant reprenant les points de la section 4 | Accord écrit par courriel depuis l'adresse de M. THIAM | Le jour même | Preuve plus faible qu'une lettre signée ; à remplacer par A ou M12 |

**Recommandation : A**, avec le message de la section 5 envoyé à M. THIAM avec celui du créneau des stores (#11), et C en repli si la signature ne peut pas se faire avant le 4 décembre. Ce n'est pas un avis juridique : le modèle reprend les exigences des ADR, il ne remplace pas la relecture d'un juriste prévue pour M12.

## 3. Ce qui reste à faire après la signature

| Étape | Qui | Remarque |
| --- | --- | --- |
| Lettre signée conservée hors dépôt ; date de signature notée dans #18 | Moustapha | Ni scan ni copie dans le dépôt |
| S2 : identifiants du compte LAfricaMobile d'ABI dans les secrets de l'environnement `recette` | Moustapha ou ABI | Aucun agent ne les lit ni ne les crée |
| Adresse de l'API (`https://lamsms.lafricamobile.com/api`) confirmée | ABI, auprès de LAfricaMobile | Question ouverte depuis le 13 novembre (ADR 0062, décision 5) |
| Pile de recette ouverte à l'adaptateur réel, avec liste fermée de numéros et plafond quotidien | agent `devops`, issue à ouvrir | Voir section 6 : la pile impose aujourd'hui le faux fournisseur |
| S4 puis S5 : premier SMS réel, puis connexion de bout en bout | agents `devops`, `backend`, `qa` | 80 SMS de crédit au plus pour tout le plan de test |
| S6 : registre et politique (LAfricaMobile sous-traitant ultérieur d'ABI) | agent `conformite` | Avant tout SMS vers un passager réel |

## 4. Modèle de lettre d'autorisation (à compléter et signer)

> **Kanuuren SUARL**
> RCCM SN.ZGR.2026.B.2253 · NINEA 013380093
> Quartier Santhiaba, Lot N°51, Ziguinchor, Sénégal
>
> À l'attention d'Africa Blue Interaction (ABI), [adresse d'ABI à compléter]
>
> Ziguinchor, le [date]
>
> **Objet : autorisation de sous-traitance ultérieure et de tenue de comptes pour la plateforme FIDJU**
>
> Je soussigné, THIAM Christian, gérant de Kanuuren SUARL, exploitant du service FIDJU, déclare, pour la durée de la réalisation et du pilote de la plateforme FIDJU par ABI et jusqu'à la signature du contrat de sous-traitance entre Kanuuren SUARL et ABI, qui reprendra ces engagements :
>
> 1. **SMS.** Autoriser ABI à recourir à LAfricaMobile, en sous-traitant ultérieur, pour l'envoi des SMS du service FIDJU : codes de connexion des passagers, messages des étapes de course et alertes de sécurité. Le nom d'expéditeur « Fidju » est déclaré sur le compte LAfricaMobile d'ABI, qui le tient pour le compte de Kanuuren SUARL. ABI utilise pour FIDJU un identifiant d'API propre, limite l'accès au journal des envois aux personnes qui en ont besoin et n'utilise ces envois à aucune autre fin.
> 2. **Gestion des téléphones des tricycles (MDM).** Autoriser ABI à tenir, pour le compte de Kanuuren SUARL, le compte de la console ManageEngine, l'entreprise Android Enterprise et le compte Google de réactivation, et à recourir à ManageEngine et à Google en sous-traitants ultérieurs, jusqu'à la commande en série des téléphones. Le compte Google de réactivation est gardé par Moustapha, d'ABI, pour le compte de Kanuuren SUARL. Kanuuren SUARL peut consulter la console sur demande, sans partage des identifiants (présentation par le technicien d'ABI ou export du journal).
> 3. **Restitution.** ABI transfère à Kanuuren SUARL, ou à la personne qu'elle désigne, le nom d'expéditeur « Fidju » et les comptes du point 2, avec leurs codes de secours, à la première demande écrite de Kanuuren SUARL, à la fin du contrat entre Kanuuren SUARL et ABI et, pour les comptes du point 2, à la commande en série.
> 4. **Information.** ABI informe Kanuuren SUARL par écrit avant de changer de prestataire pour l'un de ces services, et lui communique, à sa demande, le pays de traitement et la durée de conservation des messages par LAfricaMobile.
>
> Fait à Ziguinchor, en deux exemplaires.
>
> Pour Kanuuren SUARL, THIAM Christian, gérant · signature et cachet
>
> Pour ABI, [nom, fonction] · signature

## 5. Message prêt à envoyer à M. THIAM

À envoyer par Moustapha, de préférence avec le message du créneau des comptes des stores (#11, section 13 de `L0-H2-reception-duns.md`), pour une seule rencontre :

> Bonjour Christian,
>
> Pour envoyer les premiers SMS réels de FIDJU (codes de connexion des passagers, en test), et pour la gestion des téléphones des tricycles, il nous faut ton autorisation écrite comme gérant de Kanuuren : les SMS partent sous le nom « Fidju » depuis le compte LAfricaMobile d'ABI, et ABI tient les comptes de gestion des téléphones pour Kanuuren jusqu'à la commande en série.
>
> Je t'envoie une lettre d'une page à signer (et à tamponner). Elle sera reprise plus tard dans le contrat entre Kanuuren et ABI. On peut la signer pendant le créneau des comptes Apple et Google, entre le 30 novembre et le 4 décembre.
>
> Si la signature doit attendre, une réponse écrite par courriel qui reprend les quatre points de la lettre suffit pour démarrer les tests.
>
> Merci,
> Moustapha

## 6. Constat sur la pile de recette (pour l'agent `devops`)

- `infra/recette/compose.yaml` fixe `FIDJU_SMS_PROVIDER: fake` « pour qu'une modification de .env ne puisse pas brancher un vrai fournisseur », et `infra/recette/README.md` écrit que les fournisseurs SMS sont des faux fournisseurs, sans clé de fournisseur réel (R17).
- Le cœur lit `FIDJU_NOTIFICATION_SMS_PROVIDER` (et `FIDJU_NOTIFICATION_SMS_LAFRICAMOBILE_*`), pas `FIDJU_SMS_PROVIDER` (`backend/src/main/resources/application.yml`, `backend/README.md`, « Adaptateur LAfricaMobile ») : la variable de la pile n'a pas d'effet ; le faux fournisseur est actif par la valeur par défaut.
- L'ADR 0062 (décision 4) et le planning (S2, S4, S5) prévoient des SMS réels en recette, limités à une liste fermée de numéros de test avec un plafond quotidien. La règle R17 de la pile de recette et ces sources se contredisent : le point est signalé dans #18, sans être tranché ici.

## Sources

- ADR 0045, 0053, 0061 (décision 2), 0062 (décisions 1, 4 et 5)
- `docs/backlog/planning-lot-1.md`, section 0.5 (S1 à S6) et section 0.7
- `docs/conformite/dossier-cdp.md`, ligne M12
- `infra/recette/compose.yaml`, `infra/recette/README.md`, `backend/README.md`
