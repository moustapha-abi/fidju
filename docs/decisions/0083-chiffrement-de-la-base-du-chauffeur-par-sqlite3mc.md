# 0083 — Chiffrement de la base locale du chauffeur par `sqlite3mc`

- Statut : acceptée
- Date : 10 décembre 2026
- Décideur : Moustapha, product owner titulaire. Réponse « A » donnée dans la session de l'exécution le 10 décembre 2026, vers 06 h 20 UTC, à la question O1 posée le 9 décembre 2026 sur la PR #571 ([commentaire](https://github.com/moustapha-abi/fidju/pull/571#issuecomment-7553823853)), consignée dans la PR le même jour.
- Complète l'ADR 0014 (son texte n'est pas modifié) : la ligne « Paquets » de ses conséquences, qui nomme `sqlcipher_flutter_libs` à la place de `sqlite3_flutter_libs` dans l'app chauffeur, est remplacée par la décision 1 ci-dessous. L'alinéa « Chiffrement de la base » du point 7 de l'ADR 0014 et l'arbitrage 2 restent inchangés.
- Numérotation : 0083 était libre sur `main` et sur les branches distantes le 10 décembre 2026 (dernière ADR : 0082).
- Issues et pull requests : #286 (L1-MOB-00f), PR #571 (fusionnée le 10 décembre 2026, `1a03e78`).

## Contexte

L'ADR 0014 (point 7) chiffre la base locale du téléphone du chauffeur par SQLCipher, clé générée sur l'appareil et conservée dans l'Android Keystore. Sa ligne « Paquets » nomme le paquet `sqlcipher_flutter_libs`.

Sur `main`, l'app chauffeur utilise `sqlite3` 3.9.1 avec drift 2.35.4 (`mobile/chauffeur/pubspec.lock`) ; l'app passager est aussi en `sqlite3` 3.x. Avec cette version majeure, `sqlcipher_flutter_libs` ne s'utilise plus : le chiffrement passe par la variante `sqlite3mc` du paquet `sqlite3`, qui ouvre la base au format SQLCipher 4 (schéma `sqlcipher`). La PR #571 a appliqué cette variante sans décision écrite ; la question a été posée au titulaire avant la fusion (ADR 0049, point 2).

Options soumises le 9 décembre 2026 :

| Option | Effet |
| --- | --- |
| **A** : `sqlite3mc`, schéma `sqlcipher` | Garde `sqlite3` 3.x et drift à jour pour les deux apps. Même format que SQLCipher 4 : AES-256 par page, HMAC-SHA512, PBKDF2-HMAC-SHA512, journal et WAL chiffrés (avis `conformite` sur la PR #571). |
| **B** : `sqlcipher_flutter_libs` | Redescendre `sqlite3` en 2.x et drift sur une version plus ancienne, pour les deux apps. |

## Décision

1. **Paquet de chiffrement de l'app chauffeur** : `sqlite3` 3.x avec sa variante `sqlite3mc`, base ouverte avec le schéma `sqlcipher` (format SQLCipher 4). Il remplace `sqlcipher_flutter_libs` dans la ligne « Paquets » de l'ADR 0014.
2. **Inchangé** : la clé est générée sur l'appareil et conservée dans l'Android Keystore par `flutter_secure_storage` ; la base est exclue des sauvegardes ; la base de l'app passager n'est pas chiffrée au pilote (ADR 0014, point 7 et arbitrage 2).

## Option écartée

- **B, `sqlcipher_flutter_libs`** : imposerait de revenir sur des versions plus anciennes de `sqlite3` et de drift dans les deux apps, sans gain de sécurité selon l'avis `conformite`. Non retenue par le titulaire.

## Conséquences

- **Agent `mobile`** : `mobile/chauffeur/pubspec.yaml` garde la source `sqlite3mc` (fait dans la PR #571). Un retour à `sqlcipher_flutter_libs` est refusé en revue, comme tout autre paquet de chiffrement non décidé.
- **Agent `conformite`** : contrôle, à chaque montée de version de `sqlite3` ou de drift, que la base reste chiffrée avec le schéma `sqlcipher` (format SQLCipher 4) : contrôle du schéma à l'ouverture dans `mobile/chauffeur/lib/data/local/encrypted_database.dart`, tests du chiffrement dans `mobile/chauffeur/test/data/local/encrypted_database_test.dart`.
- Questions encore ouvertes, hors de cette décision et sans règle supposée : celles de l'issue #286 sur la perte de la clé ou une base illisible, le nouvel essai si le Keystore est momentanément illisible, la remise à zéro des données locales et l'information du gestionnaire.
- Aucune autre ADR n'est modifiée.
