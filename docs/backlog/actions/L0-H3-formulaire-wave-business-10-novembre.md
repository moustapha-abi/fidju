# L0-H3 · Wave : canal officiel « équipe commerciale » et formulaire prêt, 10 novembre 2026

Issue : [#12](https://github.com/moustapha-abi/fidju/issues/12). Préparé le 10 novembre 2026 par l'agent `product-owner`. Fait suite à `L0-H3-relance-wave-7-novembre.md`. Aucun agent ne remplit le formulaire, n'appelle, n'envoie de message ni ne crée de compte.

## 1. État au 10 novembre

- Messages 1 et 2 partis la semaine du 2 novembre : aucune réponse de Wave consignée dans #12.
- Option C de la fiche du 7 novembre (ouverture en libre-service par M. THIAM, plus appel au 200 600) : pas encore choisie par le titulaire.
- Critère de sortie concerné : paiement Wave du lot 1. Recette possible aujourd'hui sur bouchon seulement.

## 2. Fait nouveau : un canal officiel vers l'équipe commerciale

Relu le 10 novembre sur le site de Wave (sources officielles) :

| Constat | Source |
| --- | --- |
| La page Wave Business renvoie, sous « Commencez avec Wave Business », vers un seul bouton « Contacter l'équipe commerciale ». | [wave.com/fr/business](https://www.wave.com/fr/business/) |
| Ce bouton ouvre un formulaire « Wave Business » (« Merci de l'intérêt que vous portez à Wave Business ! »), hébergé par monday.com. | [wkf.ms/3yzaobQ](https://wkf.ms/3yzaobQ) |
| Frais affichés pour les paiements reçus : 20 000 FCFA par jour gratuits, puis 1 %. | [wave.com/fr/business](https://www.wave.com/fr/business/) |
| Clés API gérées dans la section développeur du portail Wave Business, accessible aux seuls administrateurs ; si la section n'apparaît pas, le support API l'active. | [docs.wave.com/business](https://docs.wave.com/business) |
| Aucun environnement de test cité ; exemples en production (`api.wave.com`). | [docs.wave.com/business](https://docs.wave.com/business), [docs.wave.com/checkout](https://docs.wave.com/checkout) |

Conséquence : le formulaire commercial est le seul canal officiel écrit vers un interlocuteur marchand. Il complète l'option C sans la remplacer : il vise le contact commercial et la question du test, l'application vise le compte lui-même.

## 3. Options mises à jour

| Option | Geste | Qui | Limite |
| --- | --- | --- | --- |
| A. Attendre | aucun | — | 8 jours sans réponse |
| B. Formulaire « Contacter l'équipe commerciale » seul | 10 minutes, réponses de la section 4 | M. THIAM, ou le titulaire pour le compte de Kanuuren | délai de réponse inconnu |
| C. Formulaire, plus ouverture en libre-service (fiche du 7 novembre) | formulaire le même jour ; ligne dédiée de Kanuuren, profil Business, pièces | M. THIAM | demande la ligne dédiée de Kanuuren |

**Recommandation : C.** Le formulaire est gratuit, écrit, et laisse une trace datée ; l'ouverture du compte reste le seul chemin vers la section développeur.

## 4. Réponses prêtes pour le formulaire

Les champs exacts du formulaire ne s'affichent qu'à l'ouverture dans un navigateur. Textes à reprendre selon les champs proposés :

- **Entreprise** : Kanuuren SUARL (marque FIDJU), Ziguinchor.
- **Secteur** : transport de passagers en tricycle (pilote de 3 véhicules).
- **Contact** : M. THIAM Christian, gérant ; adresse `contact@fidju.sn`.
- **Besoin** (texte libre) :

> Bonjour,
>
> Kanuuren SUARL lance FIDJU, un service de transport de passagers en tricycle à Ziguinchor (pilote de 3 véhicules). Nos clients paieront leurs courses depuis notre application mobile avec l'API Checkout de Wave.
>
> Nous souhaitons :
> 1. ouvrir le compte Wave Business de la société ;
> 2. obtenir l'accès à la section développeur du portail ;
> 3. savoir s'il existe un environnement ou des clés de test, ou à défaut la façon recommandée de faire des essais de faible montant avant l'ouverture au public ;
> 4. connaître les conditions des webhooks (signature, liste blanche d'adresses IP).
>
> Volume attendu pendant le pilote : quelques dizaines de courses par jour, de quelques centaines de francs CFA chacune.
>
> Merci de nous indiquer la marche à suivre et la personne à contacter.
>
> Christian THIAM, gérant de Kanuuren SUARL

Aucun numéro de pièce, RCCM, NINEA ou RIB dans le formulaire : ces pièces se déposent sur le portail une fois le compte ouvert.

## 5. Cases pour #12

- [x] Canal officiel « équipe commerciale » identifié, réponses du formulaire prêtes (10 novembre)
- [ ] Option choisie par le titulaire (B ou C)
- [ ] Formulaire envoyé (date à consigner)
- [ ] Ligne dédiée de Kanuuren SUARL
- [ ] Profil Business demandé dans l'application Wave
- [ ] Pièces déposées sur le portail Wave Business

— Équipe FIDJU (agent product-owner)
