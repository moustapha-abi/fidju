import 'package:chauffeur/l10n/generated/app_localizations.dart';
import 'package:flutter_test/flutter_test.dart';

import '../features/service/service_fakes.dart' show frTexts;

/// Textes des cartes gardées et de la file, repris à la lettre du tableau de la
/// proposition 63 (`docs/design/README.md`, option A du 17 décembre 2026) : une formule
/// vraie avec ou sans réseau, « partira seul dès que possible », sans durée.
void main() {
  final AppLocalizations fr = frTexts();

  test('cartes de paiement gardées', () {
    expect(
      fr.cashQueuedNotPaid,
      'Encaissement enregistré sur le téléphone. Il partira seul dès que possible. Gardez le téléphone allumé.',
    );
    expect(
      fr.waveQrQueuedText,
      'Déclaration enregistrée sur le téléphone. Elle partira seule dès que possible. Gardez le téléphone allumé.',
    );
  });

  test('paiement déjà en file pour la course : l\'autre mode est refusé', () {
    expect(
      fr.cashWaveQueuedText,
      'Une déclaration Wave de cette course est déjà en file sur le téléphone. Elle partira seule dès que possible. '
      'N’encaissez pas en espèces.',
    );
    expect(
      fr.waveQrOtherQueuedText,
      'Un encaissement en espèces de cette course est déjà en file sur le téléphone. Il partira seul dès que possible. '
      'Ne déclarez pas de paiement Wave.',
    );
  });

  test('actions en attente d\'envoi', () {
    expect(
      fr.queueSubWaiting(1),
      '1 action est gardée sur le téléphone. Elle part seule dès que possible.',
    );
    expect(
      fr.queueSubWaiting(3),
      '3 actions sont gardées sur le téléphone. Elles partent seules dès que possible.',
    );
    expect(fr.queueSubDone, 'Les actions ont été envoyées.');
  });

  test('aucun de ces textes ne promet un retour du réseau ni ne dit que le réseau est revenu', () {
    for (final String text in <String>[
      fr.cashQueuedNotPaid,
      fr.waveQrQueuedText,
      fr.cashWaveQueuedText,
      fr.waveQrOtherQueuedText,
      fr.queueSubWaiting(1),
      fr.queueSubWaiting(2),
      fr.queueSubDone,
    ]) {
      expect(text, isNot(contains('retour du réseau')));
      expect(text, isNot(contains('réseau est revenu')));
    }
  });

  test('accueil sans service lu : titre neutre', () {
    expect(fr.serviceUnreadTitle, 'Votre service');
    expect(fr.serviceLoadFailedText, 'Impossible de lire l’état du service. Touchez « Actualiser ».');
  });
}
