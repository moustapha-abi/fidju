import 'dart:io';

import 'package:chauffeur/data/local/local_databases.dart';
import 'package:flutter_test/flutter_test.dart';

/// Contrôle de configuration (ADR 0014, point 7) : le manifeste Android déclare les deux
/// règles d'exclusion des sauvegardes et elles visent le dossier des bases. Les tests de
/// package s'exécutent depuis mobile/chauffeur.
const String _res = 'android/app/src/main/res/xml';

String _read(String path) => File(path).readAsStringSync();

/// Exclusions `<exclude domain="..." path="..."/>` d'un bloc XML, sous la forme `domain:path`.
Set<String> _excludes(String xml) => RegExp(
  r'<exclude\s+domain="([^"]+)"\s+path="([^"]+)"\s*/>',
).allMatches(xml).map((RegExpMatch m) => '${m[1]}:${m[2]}').toSet();

/// Vrai si [excludes] couvre le sous-dossier des bases du domaine `file` : exclusion du
/// dossier lui-même ou de tout le domaine (chemin « . »).
bool _coversDatabaseFolder(Set<String> excludes) =>
    excludes.contains('file:$localDatabaseDirectoryName') || excludes.contains('file:.');

void main() {
  final String manifest = _read('android/app/src/main/AndroidManifest.xml');

  test('le manifeste déclare les deux règles et coupe allowBackup', () {
    expect(manifest, contains('android:allowBackup="false"'));
    expect(manifest, contains('android:dataExtractionRules="@xml/data_extraction_rules"'));
    expect(manifest, contains('android:fullBackupContent="@xml/backup_rules"'));
  });

  test('Android 12 et plus : sauvegarde cloud et transfert d\'appareil excluent le dossier des bases', () {
    final String rules = _read('$_res/data_extraction_rules.xml');
    final String cloud = RegExp(r'<cloud-backup>(.*?)</cloud-backup>', dotAll: true).firstMatch(rules)!.group(1)!;
    final String transfer = RegExp(
      r'<device-transfer>(.*?)</device-transfer>',
      dotAll: true,
    ).firstMatch(rules)!.group(1)!;

    for (final String block in <String>[cloud, transfer]) {
      final Set<String> excludes = _excludes(block);
      expect(_coversDatabaseFolder(excludes), isTrue);
      expect(excludes, contains('database:.'));
    }
    expect(rules, isNot(contains('<include')));
  });

  test('Android 8 à 11 : fullBackupContent exclut le dossier des bases', () {
    final String rules = _read('$_res/backup_rules.xml');
    final Set<String> excludes = _excludes(rules);

    expect(_coversDatabaseFolder(excludes), isTrue);
    expect(excludes, contains('database:.'));
    expect(rules, isNot(contains('<include')));
  });

  test('le dossier des bases est un sous-dossier du dossier de fichiers de l\'app', () {
    // getApplicationSupportDirectory() est le dossier « files » sous Android : le domaine
    // `file` des règles de sauvegarde.
    expect(localDatabaseDirectoryName, 'fidju_db');
    expect(outboxDatabaseFileName, endsWith('.db'));
    expect(positionsDatabaseFileName, endsWith('.db'));
  });
}
