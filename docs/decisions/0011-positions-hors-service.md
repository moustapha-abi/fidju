# 0011 — Position espacée hors service, limitée aux heures d'ouverture

- Statut : acceptée
- Date : 23 octobre 2026
- Décideur : Moustapha, product owner (arbitrage écrit du product owner du 23 octobre 2026)
- Remplace en partie : ADR 0001, pour la conséquence « géolocalisation limitée aux heures de service »

## Contexte

Le parcours 7 du dossier et le module flotte prévoient une alerte « circulation hors service », pour repérer les courses faites en dehors de l'application. La story L1-TRK-01 imposait au contraire que la tablette n'envoie rien hors service, et l'ADR 0001 limitait la géolocalisation des chauffeurs salariés aux heures de service. Sans position hors service, cette alerte ne pouvait pas être détectée.

## Décision

- Pendant un service, la tablette envoie des positions fréquentes, comme prévu.
- Hors service mais pendant les heures d'ouverture de FIDJU, la tablette envoie une position espacée. La cadence est paramétrable ; sa valeur reste à fixer.
- En dehors des heures d'ouverture, la tablette n'envoie rien.
- Les heures d'ouverture et la cadence hors service sont des paramètres d'administration.
- Ces positions servent à l'alerte « circulation hors service » : un tricycle qui se déplace hors service pendant les heures d'ouverture déclenche une alerte au gestionnaire. Le seuil de déplacement est paramétrable.
- Les chauffeurs sont informés par écrit de cette collecte avant le démarrage (note d'information, dossier CDP). La durée de conservation des positions hors service est fixée avec la conformité. Elle peut être plus courte que celle des positions en service.

## Conséquences

- **Règle de détection** : seules comptent les positions hors service reçues pendant les heures d'ouverture. Le point de référence est la dernière position du véhicule à la fermeture de son dernier service ; à défaut, la première position hors service de la plage d'ouverture. Une position située à plus du seuil de déplacement de ce point crée une alerte `OFF_DUTY_MOVEMENT`, sauf si sa précision est moins bonne que le seuil. Une seule alerte reste ouverte par véhicule ; elle se ferme automatiquement à l'ouverture d'un service sur ce véhicule.
- **Identité de la tablette** : hors service, aucun chauffeur n'est connecté (ADR 0010). La tablette envoie donc ses positions hors service sous sa propre identité, un compte de service Keycloak propre à chaque tablette (rôle `TABLET`), provisionné par la gestion des tablettes (MDM). Le secret de ce compte ne figure jamais dans le dépôt. Le mécanisme exact d'authentification de l'appareil reste à acter.
- **Minimisation** : les positions hors service ne sont ni diffusées en direct sur la carte du back-office, ni renvoyées par les routes de dernière position. Elles ne sont visibles qu'à travers l'alerte de circulation hors service.
- **Modèle de données** : chaque position garde l'indication en service ou hors service, pour appliquer une durée de conservation propre à chaque catégorie.
- **Données personnelles** : la déclaration à la CDP et la note d'information des chauffeurs doivent couvrir cette collecte hors service. L'agent `conformite` relit la note avant le démarrage du pilote. La story L1-TRK-01 et la section 8 du dossier de conception sont mises à jour.
- **Contrat d'API** : le lot de positions accepte des points hors service ; les paramètres de suivi portent les heures d'ouverture, la cadence hors service et le seuil de déplacement.
