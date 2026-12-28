import 'dart:io';

import 'package:chauffeur/features/tracking/driver_position_config.dart';
import 'package:flutter_test/flutter_test.dart';

/// Garde du workflow `mobile.yml` (ADR 0087) : les trois réglages de l'APK chauffeur de recette
/// n'existent que pour `chauffeur`, et aucun identifiant de client n'est figé dans l'APK. Lancé depuis
/// `mobile/chauffeur` (`flutter test`) ; `choisir-paquets.sh` lance déjà les trois paquets quand
/// `mobile.yml` change, donc ce contrôle tourne à chaque modification du workflow.
void main() {
  const String stepName = 'Compilation Android de débogage pour la recette';
  const List<String> settings = <String>[
    'FIDJU_RECETTE_MISE_EN_SERVICE',
    'FIDJU_DRIVER_KEYCLOAK_ORIGIN',
    'FIDJU_DRIVER_REDIRECT_URI',
  ];

  final File workflow = File('../../.github/workflows/mobile.yml');

  /// Lignes du workflow sans les commentaires entiers (les commentaires citent l'identifiant du client).
  List<String> codeLines() => workflow
      .readAsLinesSync()
      .where((String line) => !line.trimLeft().startsWith('#'))
      .toList();

  /// Lignes de l'étape de compilation de recette, jusqu'à l'étape suivante.
  List<String> buildStep() {
    final List<String> lines = codeLines();
    final int start = lines.indexWhere((String l) => l.contains('- name: $stepName'));
    expect(start, isNonNegative, reason: 'étape « $stepName » introuvable dans mobile.yml');
    final int next = lines.indexWhere((String l) => l.trimLeft().startsWith('- name:'), start + 1);
    return lines.sublist(start, next == -1 ? lines.length : next);
  }

  /// Lignes du bloc `if [ "$PACKAGE" = "chauffeur" ]; then … fi` de l'étape.
  List<String> chauffeurBlock() {
    final List<String> step = buildStep();
    final int open = step.indexWhere((String l) => RegExp(r'if \[ "\$PACKAGE" = "chauffeur" \]; then').hasMatch(l));
    expect(open, isNonNegative, reason: 'le bloc réservé à chauffeur manque');
    final int close = step.indexWhere((String l) => l.trim() == 'fi', open + 1);
    expect(close, greaterThan(open), reason: 'le bloc réservé à chauffeur n\'est pas fermé');
    return step.sublist(open + 1, close);
  }

  String defineOf(String setting) => '--dart-define=$setting=';

  const String positionTrialWorkflow = 'apk-chauffeur-essai-positions.yml';

  test('le workflow existe et l\'étape de compilation de recette est lue', () {
    expect(workflow.existsSync(), isTrue);
    expect(buildStep().join('\n'), contains('flutter build apk --debug'));
  });

  test('les trois réglages sont passés à chauffeur', () {
    final String block = chauffeurBlock().join('\n');
    for (final String setting in settings) {
      expect(block, contains(defineOf(setting)), reason: '$setting manque pour chauffeur');
    }
    expect(block, contains('${defineOf('FIDJU_RECETTE_MISE_EN_SERVICE')}true'));
  });

  test('les deux adresses viennent de valeurs non vides, sans chemin pour l\'origine de Keycloak', () {
    final String step = buildStep().join('\n');
    final RegExpMatch? origin = RegExp(r'^\s*FIDJU_DRIVER_KEYCLOAK_ORIGIN:\s*(\S+)\s*$', multiLine: true).firstMatch(step);
    final RegExpMatch? redirect = RegExp(r'^\s*FIDJU_DRIVER_REDIRECT_URI:\s*(\S+)\s*$', multiLine: true).firstMatch(step);
    expect(origin, isNotNull, reason: 'origine de Keycloak non définie dans l\'étape');
    expect(redirect, isNotNull, reason: 'adresse de retour non définie dans l\'étape');
    expect(Uri.parse(origin!.group(1)!).path, isEmpty);
    expect(redirect!.group(1)!, isNotEmpty);
    final String block = chauffeurBlock().join('\n');
    expect(block, contains(r'FIDJU_DRIVER_KEYCLOAK_ORIGIN="$FIDJU_DRIVER_KEYCLOAK_ORIGIN"'));
    expect(block, contains(r'FIDJU_DRIVER_REDIRECT_URI="$FIDJU_DRIVER_REDIRECT_URI"'));
  });

  test('aucun des trois réglages n\'est passé à passager : un seul passage, dans le bloc de chauffeur', () {
    final Set<String> block = chauffeurBlock().toSet();
    for (final String setting in settings) {
      final List<String> lines = codeLines().where((String l) => l.contains(defineOf(setting))).toList();
      expect(lines, hasLength(1), reason: '$setting doit être passé une seule fois');
      expect(block, contains(lines.single), reason: '$setting est passé hors du bloc réservé à chauffeur');
    }
    // Ni en réglage commun du job ou du workflow (env), ni dans la commande de compilation elle-même.
    final String command = buildStep().skipWhile((String l) => !l.contains('flutter build apk')).join('\n');
    for (final String setting in settings) {
      expect(command, isNot(contains(setting)), reason: '$setting est dans la commande commune aux deux apps');
    }
  });

  test('aucun identifiant de client dans l\'APK : FIDJU_DRIVER_CLIENT_ID n\'apparaît nulle part', () {
    expect(codeLines().join('\n'), isNot(contains('FIDJU_DRIVER_CLIENT_ID')));
  });

  test('aucun workflow ne pose le réglage des positions : elles restent éteintes (ADR 0087, C34)', () {
    final Directory workflows = Directory('../../.github/workflows');
    expect(workflows.existsSync(), isTrue);
    final List<File> files = workflows
        .listSync()
        .whereType<File>()
        .where((File f) => f.path.endsWith('.yml') || f.path.endsWith('.yaml'))
        .toList();
    expect(files, isNotEmpty);
    // Seule exception (réponse « #731 B » du titulaire, issue #762) : l'APK d'essai à part, pour le
    // téléphone de test, jamais publié sur /apk/. Ses garde-fous sont contrôlés par le test suivant.
    for (final File file in files.where((File f) => f.uri.pathSegments.last != positionTrialWorkflow)) {
      expect(
        file.readAsStringSync(),
        isNot(contains(DriverPositionConfig.settingName)),
        reason: '${file.path} pose le réglage des positions : il faut l\'option A de C34 ou une décision écrite',
      );
    }
  });

  test('le workflow d\'essai des positions ne part qu\'à la main et ne publie rien (#731 B, #762)', () {
    final List<String> lines = File('../../.github/workflows/$positionTrialWorkflow')
        .readAsLinesSync()
        .where((String l) => l.trim().isNotEmpty && !l.trimLeft().startsWith('#'))
        .toList();

    // Bloc `on:` : de la clé à la prochaine clé de premier niveau. Un seul déclencheur, à la main.
    final int on = lines.indexOf('on:');
    expect(on, isNonNegative, reason: 'bloc « on: » attendu, sur plusieurs lignes');
    final List<String> triggers = lines
        .skip(on + 1)
        .takeWhile((String l) => l.startsWith(' '))
        .where((String l) => RegExp(r'^  \S').hasMatch(l))
        .map((String l) => l.trim())
        .toList();
    expect(triggers, <String>['workflow_dispatch:']);

    // Rien de ce qui sert à publier sur /apk/ (voir apk-recette.yml).
    final String code = lines.join('\n');
    for (final String marker in <String>['publier-apk', 'fidju-deploiement', 'RECETTE_SSH', 'ssh ']) {
      expect(code, isNot(contains(marker)), reason: '« $marker » : le workflow d\'essai ne publie rien');
    }
  });
}
