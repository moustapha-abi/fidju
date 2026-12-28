import 'dart:io';

import 'package:fidju_shared/fidju_shared.dart';

/// Nom du fichier de l'identifiant d'installation, dans le dossier « Application Support » :
/// supprimé avec l'app et exclu des sauvegardes (mêmes exclusions que le marqueur de premier
/// lancement), donc propre à une installation.
const String installationIdFileName = 'fidju_installation_id.v1';

/// Identifiant d'installation de l'app (UUID du contrat, `installationId`).
abstract interface class InstallationIdStore {
  /// Identifiant gardé, ou `null` s'il n'a jamais été créé.
  Future<String?> read();

  /// Identifiant gardé, créé au premier appel.
  Future<String> readOrCreate();

  /// Remplace l'identifiant (`409 PUSH_DEVICE_OWNED_BY_ANOTHER_ACCOUNT`).
  Future<String> renew();
}

/// [InstallationIdStore] dans un fichier. L'identifiant est un UUID v4 aléatoire, sans lien
/// avec l'appareil ni avec le passager.
class FileInstallationIdStore implements InstallationIdStore {
  FileInstallationIdStore(this.directory);

  final Future<Directory> Function() directory;

  Future<File> _file() async {
    final Directory dir = await directory();
    return File('${dir.path}${Platform.pathSeparator}$installationIdFileName');
  }

  @override
  Future<String?> read() async {
    final File file = await _file();
    if (!await file.exists()) return null;
    final String value = (await file.readAsString()).trim();
    return IdempotencyKey.isValid(value) ? value : null;
  }

  @override
  Future<String> readOrCreate() async => await read() ?? await renew();

  @override
  Future<String> renew() async {
    // Même générateur d'UUID v4 que les clés d'idempotence.
    final String value = IdempotencyKey.generate();
    final File file = await _file();
    await file.parent.create(recursive: true);
    await file.writeAsString(value, flush: true);
    return value;
  }
}
