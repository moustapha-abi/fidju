import 'dart:math';

import 'package:fidju_shared/fidju_shared.dart';

/// Nom de l'entrée du stockage sécurisé (Android Keystore) qui garde la clé des bases
/// locales du chauffeur. La clé n'est écrite nulle part ailleurs : ni dépôt, ni base,
/// ni préférences, ni journaux (ADR 0014, point 7).
const String databaseKeyStorageName = 'fidju.chauffeur.local_database_key';

/// Longueur de la clé en octets (256 bits).
const int databaseKeyBytes = 32;

final RegExp _hexKey = RegExp(r'^[0-9a-f]{64}$');

/// Vrai si [value] est une clé de 32 octets écrite en 64 caractères hexadécimaux minuscules.
bool isValidDatabaseKey(String value) => _hexKey.hasMatch(value);

/// Tire une clé de 32 octets d'un générateur cryptographique ([Random.secure] par défaut),
/// rendue en hexadécimal minuscule.
String generateDatabaseKey([Random? random]) {
  final Random source = random ?? Random.secure();
  final StringBuffer buffer = StringBuffer();
  for (int i = 0; i < databaseKeyBytes; i++) {
    buffer.write(source.nextInt(256).toRadixString(16).padLeft(2, '0'));
  }
  return buffer.toString();
}

/// Pourquoi la clé n'a pas pu être fournie. Aucun cas ne porte la clé.
enum DatabaseKeyProblem {
  /// Des bases chiffrées existent mais le stockage sécurisé n'a plus la clé (appareil
  /// restauré, données du stockage effacées). Une nouvelle clé ne les rendrait pas
  /// lisibles : l'app refuse d'en créer une sans le dire.
  missingWithData,

  /// Le stockage sécurisé n'a pas pu être lu, ou la clé écrite n'a pas pu être relue.
  unreadable,

  /// La valeur stockée n'est pas une clé de 32 octets.
  invalid,
}

class DatabaseKeyException implements Exception {
  const DatabaseKeyException(this.problem);

  final DatabaseKeyProblem problem;

  @override
  String toString() => 'DatabaseKeyException(${problem.name})';
}

/// Fournit la clé des bases locales : tirée une seule fois au premier lancement, puis
/// relue du stockage sécurisé.
class DatabaseKeyManager {
  DatabaseKeyManager(this._store, {this.random});

  final SecureKeyValueStore _store;
  /// Générateur de la clé ; [Random.secure] quand il est absent (tests seulement).
  final Random? random;

  /// Rend la clé. [encryptedDataExists] dit si des bases chiffrées existent déjà sur
  /// l'appareil : sans clé stockée dans ce cas, la méthode lève
  /// [DatabaseKeyProblem.missingWithData] au lieu de créer une clé qui laisserait les
  /// données en file illisibles sans que personne le sache.
  Future<String> obtain({required bool encryptedDataExists}) async {
    final String? stored;
    try {
      stored = await _store.read(databaseKeyStorageName);
    } on Object {
      throw const DatabaseKeyException(DatabaseKeyProblem.unreadable);
    }
    if (stored != null) {
      if (!isValidDatabaseKey(stored)) {
        throw const DatabaseKeyException(DatabaseKeyProblem.invalid);
      }
      return stored;
    }
    if (encryptedDataExists) {
      throw const DatabaseKeyException(DatabaseKeyProblem.missingWithData);
    }
    final String created = generateDatabaseKey(random);
    try {
      await _store.write(databaseKeyStorageName, created);
      // Jamais de base ouverte avec une clé qui n'aurait pas été conservée.
      if (await _store.read(databaseKeyStorageName) != created) {
        throw const DatabaseKeyException(DatabaseKeyProblem.unreadable);
      }
    } on DatabaseKeyException {
      rethrow;
    } on Object {
      throw const DatabaseKeyException(DatabaseKeyProblem.unreadable);
    }
    return created;
  }

  /// Oublie la clé (remise à zéro volontaire des données locales).
  Future<void> forget() => _store.delete(databaseKeyStorageName);
}
