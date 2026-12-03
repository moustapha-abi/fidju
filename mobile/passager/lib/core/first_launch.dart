import 'dart:io';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:path_provider/path_provider.dart';

/// Nom du fichier marqueur, dans le dossier « Application Support » de l'app :
/// supprimé avec l'app à la désinstallation, jamais purgé par le système, hors
/// du trousseau iOS. Le contenu « 1 » est une version de format, sans donnée
/// personnelle.
const String firstLaunchMarkerFileName = 'fidju_first_launch.v1';

/// [FirstLaunchMarker] sous forme d'un petit fichier (ADR 0066, L1-ACC-04).
class FileFirstLaunchMarker implements FirstLaunchMarker {
  /// [directory] donne le dossier de l'app (injectable en test).
  const FileFirstLaunchMarker(this.directory);

  final Future<Directory> Function() directory;

  Future<File> _file() async {
    final Directory dir = await directory();
    return File('${dir.path}${Platform.pathSeparator}$firstLaunchMarkerFileName');
  }

  @override
  Future<bool> isSet() async => (await _file()).exists();

  @override
  Future<void> set() async {
    final File file = await _file();
    await file.parent.create(recursive: true);
    await file.writeAsString('1', flush: true);
  }
}

/// Marqueur de premier lancement de l'app passager.
final Provider<FirstLaunchMarker> firstLaunchMarkerProvider = Provider<FirstLaunchMarker>(
  (Ref ref) => const FileFirstLaunchMarker(getApplicationSupportDirectory),
);

/// Branche le stockage des jetons de l'app passager derrière le contrôle du
/// premier lancement : la session héritée d'une installation précédente est
/// effacée avant toute lecture.
final passengerFirstLaunchOverrides = [
  tokenStoreProvider.overrideWith(
    (Ref ref) => FirstLaunchTokenStore(
      inner: SecureTokenStore(FlutterSecureKeyValueStore()),
      marker: ref.watch(firstLaunchMarkerProvider),
    ),
  ),
];
