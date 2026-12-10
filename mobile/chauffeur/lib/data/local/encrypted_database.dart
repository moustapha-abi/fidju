import 'dart:io';

import 'package:drift/drift.dart';
import 'package:drift/native.dart';
import 'package:sqlite3/sqlite3.dart' as sqlite;

import 'database_key.dart';

/// Pourquoi une base chiffrée n'a pas été ouverte.
enum EncryptedDatabaseProblem {
  /// La bibliothèque SQLite chargée ne sait pas chiffrer : refus d'ouvrir plutôt que
  /// d'ouvrir en clair.
  cipherUnavailable,

  /// La base ne se lit pas avec cette clé (mauvaise clé, ou fichier qui n'est pas une
  /// base chiffrée).
  unreadable,
}

class EncryptedDatabaseException implements Exception {
  const EncryptedDatabaseException(this.problem);

  final EncryptedDatabaseProblem problem;

  @override
  String toString() => 'EncryptedDatabaseException(${problem.name})';
}

/// Schéma de chiffrement : celui de SQLCipher (version 4), fourni par la variante
/// « sqlite3mc » de la bibliothèque (voir `hooks` dans pubspec.yaml).
const String databaseCipherScheme = 'sqlcipher';

/// Chiffre la connexion [raw] avec [hexKey] et vérifie qu'elle lit la base. À appeler
/// avant toute autre requête. Lève [EncryptedDatabaseException] (et ferme [raw]) si le
/// chiffrement est indisponible ou si la clé ne convient pas ; ni la clé ni son
/// hexadécimal ne figurent dans l'exception.
void configureEncryption(sqlite.Database raw, String hexKey) {
  if (!isValidDatabaseKey(hexKey)) {
    raw.close();
    throw ArgumentError('Clé de base invalide.');
  }
  try {
    // Sans bibliothèque chiffrante, ce PRAGMA ne rend aucune ligne.
    if (raw.select('PRAGMA cipher;').isEmpty) {
      throw const EncryptedDatabaseException(EncryptedDatabaseProblem.cipherUnavailable);
    }
    raw.execute("PRAGMA cipher = '$databaseCipherScheme';");
    final sqlite.ResultSet cipher = raw.select('PRAGMA cipher;');
    if (cipher.isEmpty || cipher.first.values.first.toString().toLowerCase() != databaseCipherScheme) {
      throw const EncryptedDatabaseException(EncryptedDatabaseProblem.cipherUnavailable);
    }
    // [hexKey] ne contient que [0-9a-f] (vérifié plus haut) : aucun guillemet possible.
    raw.execute("PRAGMA key = '$hexKey';");
    // Fichiers temporaires de SQLite en mémoire : rien de lisible ne passe par le disque.
    raw.execute('PRAGMA temp_store = MEMORY;');
    // Lecture de la page de schéma : échoue tout de suite avec une mauvaise clé.
    raw.select('SELECT count(*) FROM sqlite_master;');
  } on sqlite.SqliteException {
    raw.close();
    throw const EncryptedDatabaseException(EncryptedDatabaseProblem.unreadable);
  } on EncryptedDatabaseException {
    raw.close();
    rethrow;
  }
}

/// Exécuteur drift sur le fichier chiffré [file], créé s'il n'existe pas.
QueryExecutor openEncryptedExecutor(File file, String hexKey) {
  return NativeDatabase(file, setup: (sqlite.Database raw) => configureEncryption(raw, hexKey));
}

/// Ramène une erreur d'ouverture à [EncryptedDatabaseException] : drift peut envelopper
/// l'exception levée dans `setup` (`DriftWrappedException`, champ `cause`), et une erreur
/// SQLite brute équivaut à une base illisible. Les autres erreurs sont rendues telles quelles.
/// Aucun message d'origine n'est repris : il pourrait citer la requête.
Object unwrapOpenError(Object error) {
  Object current = error;
  for (int depth = 0; depth < 5; depth++) {
    if (current is EncryptedDatabaseException) return current;
    if (current is DriftWrappedException) {
      final Object? cause = current.cause;
      if (cause == null) break;
      current = cause;
      continue;
    }
    break;
  }
  if (current is sqlite.SqliteException) {
    return const EncryptedDatabaseException(EncryptedDatabaseProblem.unreadable);
  }
  return error;
}
