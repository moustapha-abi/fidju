import 'dart:io';

import 'package:flutter_test/flutter_test.dart';

/// Entrées vers le paiement par le QR fixe du marchand (ADR 0089, L1-RID-03) : un seul écran
/// de l'app construit « Paiement par Wave » (`WaveQrScreen`), celui de la course, et ses deux
/// boutons sont gardés par le réglage du cœur (`waveQrOfferedProvider`). Aucun autre écran
/// (encaissement en espèces, fermeture du service, file d'attente, rappel, course hélée) n'y
/// mène : ce contrôle des sources prévient une entrée ajoutée sans la garde.
void main() {
  test('seul l’écran de la course construit « Paiement par Wave »', () {
    final List<String> builders = <String>[
      for (final FileSystemEntity entity in Directory('lib').listSync(recursive: true))
        if (entity is File && entity.path.endsWith('.dart') && entity.readAsStringSync().contains('WaveQrScreen('))
          entity.path.replaceAll(r'\', '/'),
    ]..sort();

    expect(builders, <String>['lib/features/payment/wave_qr_screen.dart', 'lib/features/ride/ride_screen.dart']);
  });

  test('l’écran de la course ne l’ouvre que sous la garde du réglage', () {
    final String source = File('lib/features/ride/ride_screen.dart').readAsStringSync();

    expect(source, contains('ref.watch(waveQrOfferedProvider)'));
    // Les deux boutons (course terminée, attente du paiement en ligne) : deux gardes.
    expect(RegExp(r'onPressed: \(\) => _openWaveQr\(ride\)').allMatches(source), hasLength(2));
    expect(RegExp(r'waveQrOffered &&|&& waveQrOffered').allMatches(source), hasLength(2));
  });
}
