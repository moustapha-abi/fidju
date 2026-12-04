import 'dart:io';

import 'package:fidju_shared/fidju_shared.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_riverpod/misc.dart' show Override;
import 'package:path_provider/path_provider.dart';

import 'api_providers.dart';

/// Nom du fichier marqueur, dans le dossier « Application Support » de l'app :
/// supprimé avec l'app à la désinstallation, jamais purgé par le système, hors
/// du trousseau iOS. Le contenu « 1 » est une version de format, sans donnée
/// personnelle.
///
/// Le marqueur dépend de l'exclusion des sauvegardes : ce dossier est exclu de la
/// sauvegarde iCloud par `ios/Runner/AppDelegate.swift` (`isExcludedFromBackup`)
/// et, sur Android, par `allowBackup="false"` et les règles d'extraction. Une
/// restauration ne ramène donc pas le marqueur et demande une reconnexion. Ne pas
/// retirer ces exclusions sans revoir L1-ACC-04 (ADR 0066).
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

/// Surcharges de la session de l'app passager, sans les configurations lues dans
/// l'environnement : session Keycloak puis contrôle du premier lancement. Liste
/// commune à `main.dart` et au test de branchement.
List<Override> passengerSessionAndFirstLaunchOverrides() => [
  ...passengerSessionOverrides,
  ...passengerFirstLaunchOverrides,
];
