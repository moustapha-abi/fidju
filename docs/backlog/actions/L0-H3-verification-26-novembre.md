# L0-H3 · Barème Wave et voie Orange Money relus (26 novembre 2026)

Action humaine L0-H3, issue [#12](https://github.com/moustapha-abi/fidju/issues/12). Suite de `L0-H3-frais-pilote-23-novembre.md` (relecture du barème Wave impossible le 23 novembre) et de `L0-H3-orange-money-19-novembre.md`.

## 1. Wave : ce que dit la page publique

Source : [wave.com/fr/business](https://www.wave.com/fr/business/), relue le 26 novembre 2026.

| Point | Texte de Wave | Portée |
| --- | --- | --- |
| Frais de réception | « Les premiers 20 000 CFA de paiement sont gratuits pour vous chaque jour, avec des frais de 1 % par la suite. » | bloc de l'appli Business, paiements en point de vente |
| API Checkout | « Augmentez les ventes sur votre site web » ; aucun tarif, aucun environnement de test, aucune documentation publique sur la page | paiement depuis l'app passager |
| Accès | bouton « Contacter l'équipe commerciale » | — |

Conséquence : le calcul du 23 novembre (seuil de 40 courses par jour, puis 5 F par course) repose sur le barème du **point de vente**. Le barème de l'**API Checkout**, celle qu'utilise FIDJU (ADR 0061), n'est pas publié. Le calcul reste une hypothèse jusqu'à la réponse de Wave.

## 2. Orange Money : voie inchangée

Source : [developer.orange.com/apis/om-webpay](https://developer.orange.com/apis/om-webpay), relue le 26 novembre 2026 (page modifiée pour la dernière fois en septembre 2024).

- Sénégal toujours couvert par Web Payment / M Payment.
- Abonnement « in an Orange store in their country of business », marchand enregistré et « fully KYA compliant », documentation complète selon la loi locale.
- Aucune mention de « Max It » sur la page d'Orange : le nom et le portail cités par un prestataire le 19 novembre restent non confirmés. Une app « Max It Partenaires » existe sur l'App Store ; sa page n'a pas pu être lue, son éditeur n'est pas vérifié. Aucun usage avant confirmation en boutique.

L'option A du 19 novembre (passage de M. THIAM en boutique Orange de Ziguinchor) reste la recommandation.

## 3. Question à ajouter à l'appel au service entreprises de Wave (geste 3)

4. Quel est le barème de l'API Checkout pour un marchand de transport : le seuil de 20 000 FCFA gratuits par jour s'applique-t-il aux paiements reçus par l'API, ou seulement en point de vente ?

(Questions 1 à 3 : `L0-H3-frais-pilote-23-novembre.md`, section 5.)

## 4. Question à ajouter en boutique Orange (option A)

7. L'application « Max It Partenaires » est-elle l'outil officiel d'Orange Sénégal pour gérer le compte marchand et l'offre Web Payment ? Quelle adresse de portail est officielle ?

(Questions 1 à 6 : `L0-H3-orange-money-19-novembre.md`, section 5.)

## Cases pour #12

- [x] Barème Wave relu : 1 % au-delà de 20 000 FCFA par jour publié pour le point de vente seulement ; barème de l'API Checkout non publié (26 novembre)
- [x] Voie Orange Money relue : abonnement en boutique, inchangé (26 novembre)
- [ ] Barème de l'API Checkout confirmé par Wave (question 4, geste 3)
- [ ] Message à M. THIAM pour la boutique Orange envoyé (section 6 du 19 novembre)

— Équipe FIDJU (agent product-owner)
