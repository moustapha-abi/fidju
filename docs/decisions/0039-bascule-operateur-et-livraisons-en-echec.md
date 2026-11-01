# 0039 — Bascule chez l'opérateur et livraisons d'événements en échec

- Statut : acceptée
- Date : 1er novembre 2026
- Décideur : Moustapha, product owner (réponses du 1er novembre 2026 : « 1-je confirme, 2- oui » pour les décisions 1 et 2, puis « Option A » pour la décision 3)

## Contexte

La partie 1 de L1-DSP-02 (issue #154, PR #158) a soulevé trois questions pour le product owner titulaire.

- Le backlog indiquait « Validation humaine : non » pour L1-DSP-02. Or la story transmet au chauffeur le nom et les lieux du client, et elle modifie le contrôle d'accès. Le label `validation-humaine` avait été posé par prudence, à confirmer.
- Le dossier de conception (section 6) bascule une course chez l'opérateur « faute de candidat », c'est-à-dire quand aucun chauffeur n'est disponible. Tant que l'attribution automatique (L1-DSP-01) n'est pas livrée, une course créée alors qu'un chauffeur est disponible reste en `RECHERCHE`. Personne ne la propose au chauffeur, et l'opérateur ne la voit pas.
- La règle 11 de `docs/conception/evenements-modules.md` garde au registre les publications d'événements en échec, sous supervision. La question 5 de la section 5 laissait ouverte leur durée maximale de conservation. La PR #158 introduit ce registre et rejoue les livraisons en échec chaque minute.

## Décision

1. **Validation humaine de L1-DSP-02** (issue #154). Options : oui / non. **Réponse : oui, confirmée.** La story transmet au chauffeur le nom et les lieux du client (données personnelles) et modifie le contrôle d'accès. Le label `validation-humaine` reste sur toutes les pull requests de la story.
2. **Course en `RECHERCHE` avant L1-DSP-01** (issue #154). Options : bascule immédiate chez l'opérateur / course laissée en `RECHERCHE` jusqu'à L1-DSP-01. Recommandation de l'agent `product-owner` : bascule immédiate. Avec 3 tricycles, sans attribution automatique ni app chauffeur, aucune course ne doit rester invisible de l'opérateur. **Réponse : bascule immédiate.** Tant que L1-DSP-01 n'est pas livrée, toute course qui entre en `RECHERCHE` passe aussitôt en `DISPATCH_OPERATEUR`, même si un chauffeur est disponible. La règle « faute de candidat » du dossier s'appliquera de nouveau avec L1-DSP-01.
3. **Livraisons d'événements en échec** (question 5 de `evenements-modules.md`). Options :
   - A : alerte d'exploitation dès 5 minutes d'échec ; réessais automatiques chaque minute pendant 1 heure, puis arrêt ; livraison en échec gardée 30 jours pour le diagnostic, puis supprimée (recommandée) ;
   - B : comme A, avec une conservation alignée sur celle de la course ;
   - C : réessais sans limite, alerte à 5 minutes.

   **Réponse : option A.** Une livraison en échec ne contient que des identifiants pseudonymes : ni nom, ni numéro de téléphone, ni position.

## Conséquences

- **Back-end** : la PR #158 applique les points 2 et 3 dans le cœur (bascule immédiate, réessais limités à 1 heure, marqueur d'alerte à 5 minutes, purge à 30 jours), avec tests.
- **DevOps** : l'agent `devops` branche la supervision d'exploitation sur le marqueur d'alerte des livraisons en échec.
- **Architecte** : l'agent `architecte` met à jour `docs/conception/evenements-modules.md` : question 5 de la section 5 tranchée, règle 11 complétée par les durées de l'option A.
- **Conformité** : l'agent `conformite` ajoute au registre des traitements la conservation de 30 jours des livraisons en échec.
- **Backlog** : L1-DSP-02 passe en validation humaine et reçoit un critère sur la bascule immédiate. L1-DSP-01, à sa livraison, rétablit la règle « faute de candidat » et retire la bascule immédiate.
