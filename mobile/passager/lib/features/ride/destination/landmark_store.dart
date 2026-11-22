import 'dart:convert';
import 'dart:io';

import 'landmark.dart';

/// Copie locale de la liste des repères et date de sa récupération.
class StoredLandmarks {
  /// Crée une copie.
  const StoredLandmarks({required this.fetchedAt, required this.items});

  /// Instant de la dernière récupération réussie.
  final DateTime fetchedAt;

  /// Repères récupérés.
  final List<Landmark> items;
}

/// Stockage de la copie locale.
abstract interface class LandmarkStore {
  /// Copie enregistrée, ou `null` s'il n'y en a pas ou si elle est illisible.
  Future<StoredLandmarks?> read();

  /// Remplace la copie. Peut lever [FileSystemException].
  Future<void> write(StoredLandmarks stored);
}

/// Copie en fichier JSON dans le dossier de support de l'app.
///
/// Le fichier ne contient que la liste publique des repères (identifiant, nom,
/// quartier, point) et la date de récupération : aucune donnée personnelle.
class FileLandmarkStore implements LandmarkStore {
  /// [directory] donne le dossier de support de l'app (injectable en test).
  const FileLandmarkStore(this._directory);

  final Future<Directory> Function() _directory;

  /// Nom du fichier.
  static const String fileName = 'landmarks.json';

  /// Version du format du fichier ; une autre version est ignorée.
  static const int version = 1;

  Future<File> _file(String name) async =>
      File('${(await _directory()).path}${Platform.pathSeparator}$name');

  @override
  Future<StoredLandmarks?> read() async {
    try {
      final File file = await _file(fileName);
      if (!await file.exists()) return null;
      final Object? json = jsonDecode(await file.readAsString());
      if (json is! Map<String, Object?> || json['version'] != version) return null;
      final Object? fetchedAt = json['fetchedAt'];
      final Object? items = json['items'];
      if (fetchedAt is! String || items is! List<Object?>) return null;
      return StoredLandmarks(
        fetchedAt: DateTime.parse(fetchedAt),
        items: items.map(Landmark.fromJson).toList(growable: false),
      );
    } on FileSystemException {
      return null;
    } on FormatException {
      return null;
    }
  }

  @override
  Future<void> write(StoredLandmarks stored) async {
    final File target = await _file(fileName);
    final File temporary = await _file('$fileName.tmp');
    await temporary.parent.create(recursive: true);
    await temporary.writeAsString(
      jsonEncode(<String, Object?>{
        'version': version,
        'fetchedAt': stored.fetchedAt.toUtc().toIso8601String(),
        'items': stored.items.map((Landmark l) => l.toJson()).toList(),
      }),
      flush: true,
    );
    await temporary.rename(target.path);
  }
}
